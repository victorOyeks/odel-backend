/*
 * CBT answer-sync load test (B5 "done when": 500 candidates at once, 30% dropping offline, no answer lost).
 *
 *   java scripts/load/CbtSyncLoad.java --gateway http://localhost:9300 --host <slug>.localhost:3000 \
 *        --candidates 500 --offline 0.3 --answers 40 --pace-ms 400
 *
 * Needs cbt-service in the dev profile: POST /api/v1/dev/cbt/load/setup makes a started sitting with stand-in candidates already seated
 * and slipped (the host must be a university that exists) and gives each room a setup code. Each candidate is a virtual thread playing
 * the exam-hall browser: set up its computer for the room with that code (POST /cbt/hall/computers, then X-Cbt-Computer on every call),
 * sign in with matric number and slip code, download the paper, then answer (a random question, a random choice, sometimes changing an earlier
 * answer), keeping every change in an outbox with a per-candidate sequence number and syncing it in batches. A share of candidates
 * (--offline) loses the internet for a burst in the middle and keeps answering; when back they send the whole outbox, in random order,
 * with random replays of what was already acknowledged. At the end each submits (final + finalSeq) and resends until the server says
 * submitted. Then GET /api/v1/dev/cbt/load/check is compared with what each browser knows: every candidate submitted, every seq stored
 * once, and the stored answer per question is the browser's last one. Exit code 0 only when nothing was lost or duplicated.
 */

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class CbtSyncLoad {
    static String gateway = "http://localhost:9300", host = "wesley.localhost:3000";
    static int candidates = 500, answers = 40, paceMs = 400, burstMs = 8000;
    static double offline = 0.3;
    static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).executor(Executors.newVirtualThreadPerTaskExecutor()).build();
    static final AtomicInteger requests = new AtomicInteger(), failures = new AtomicInteger(), retried = new AtomicInteger();
    static final ConcurrentLinkedQueue<Long> latencies = new ConcurrentLinkedQueue<>();

    record Res(int status, String body) {}

    static Res call(String method, String path, String json, String token) {
        return call(method, path, json, token, null);
    }

    static Res call(String method, String path, String json, String token, String computer) {
        for (int attempt = 0; ; attempt++) {
            long t0 = System.nanoTime();
            try {
                HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(gateway + path)).timeout(Duration.ofSeconds(30)).header("X-Odel-Host", host)
                        .method(method, json == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(json));
                if (json != null) b.header("Content-Type", "application/json");
                if (token != null) b.header("X-Cbt-Token", token);
                if (computer != null) b.header("X-Cbt-Computer", computer);
                HttpResponse<String> r = HTTP.send(b.build(), HttpResponse.BodyHandlers.ofString());
                requests.incrementAndGet();
                if (path.endsWith("/sync")) latencies.add((System.nanoTime() - t0) / 1_000_000);
                if (r.statusCode() >= 500 && attempt < 5) {
                    retried.incrementAndGet();
                    Thread.sleep(200L * (attempt + 1));
                    continue;
                }
                return new Res(r.statusCode(), r.body());
            } catch (Exception e) {
                failures.incrementAndGet();
                if (attempt >= 5) return new Res(0, e.toString());
                try { Thread.sleep(200L * (attempt + 1)); } catch (InterruptedException ignored) { }
            }
        }
    }

    static String str(String json, String key) {
        Matcher m = Pattern.compile("\"" + key + "\"\\s*:\\s*\"([^\"]*)\"").matcher(json);
        return m.find() ? m.group(1) : null;
    }

    static int num(String json, String key) {
        Matcher m = Pattern.compile("\"" + key + "\"\\s*:\\s*(-?\\d+)").matcher(json);
        return m.find() ? Integer.parseInt(m.group(1)) : -1;
    }

    static boolean bool(String json, String key) {
        return json.contains("\"" + key + "\":true");
    }

    record Event(int seq, String q, String choice, Instant at) {
        String json() {
            return "{\"seq\":" + seq + ",\"questionId\":\"" + q + "\",\"answer\":{\"optionIds\":[\"" + choice + "\"]},\"at\":\"" + at + "\"}";
        }
    }

    /** One exam-hall browser. */
    static final class Candidate implements Callable<String> {
        final String matric, code, hallKey, setupCode, seat;
        String computer;
        final boolean dropsOffline;
        final Random r;
        String token;
        List<String> questions = new ArrayList<>();
        final TreeMap<Integer, Event> outbox = new TreeMap<>();
        final List<Event> sent = new ArrayList<>();
        final Map<String, Integer> lastSeqPerQuestion = new HashMap<>();
        int seq = 0;
        boolean submitted;

        Candidate(String matric, String code, String hallKey, String setupCode, String seat, boolean dropsOffline, long seed) {
            this.matric = matric;
            this.code = code;
            this.hallKey = hallKey;
            this.setupCode = setupCode;
            this.seat = seat;
            this.dropsOffline = dropsOffline;
            this.r = new Random(seed);
        }

        void sync(boolean fin) {
            List<Event> batch = new ArrayList<>(outbox.values());
            // random replays of acknowledged events, and a shuffled order
            for (int i = 0; i < 3 && !sent.isEmpty(); i++) if (r.nextInt(10) == 0) batch.add(sent.get(r.nextInt(sent.size())));
            Collections.shuffle(batch, r);
            for (int from = 0; from < Math.max(1, batch.size()); from += 25) {
                List<Event> part = batch.isEmpty() ? List.of() : batch.subList(from, Math.min(batch.size(), from + 25));
                StringBuilder sb = new StringBuilder("{\"events\":[");
                for (int i = 0; i < part.size(); i++) sb.append(i == 0 ? "" : ",").append(part.get(i).json());
                sb.append("],\"lastSeq\":").append(seq);
                if (fin) sb.append(",\"final\":true,\"finalSeq\":").append(seq);
                sb.append('}');
                Res res = CbtSyncLoad.call("POST", "/api/v1/cbt/hall/sync", sb.toString(), token, computer);
                if (res.status() != 200) throw new IllegalStateException(matric + " sync " + res.status() + " " + res.body());
                Matcher m = Pattern.compile("\"acked\":\\[([0-9,]*)]").matcher(res.body());
                if (m.find() && !m.group(1).isEmpty()) for (String s : m.group(1).split(",")) {
                    Event e = outbox.remove(Integer.parseInt(s));
                    if (e != null) sent.add(e);
                }
                if (res.body().contains("\"rejected\":[{")) throw new IllegalStateException(matric + " rejected: " + res.body());
                if (bool(res.body(), "submitted")) submitted = true;
            }
        }

        @Override
        public String call() throws Exception {
            Res pc = CbtSyncLoad.call("POST", "/api/v1/cbt/hall/computers",
                    "{\"hallKey\":\"" + hallKey + "\",\"setupCode\":\"" + setupCode + "\",\"label\":\"" + seat + "\"}", null);
            if (pc.status() != 201) throw new IllegalStateException(matric + " computer set-up " + pc.status() + " " + pc.body());
            computer = str(pc.body(), "computerSecret");
            Res in = CbtSyncLoad.call("POST", "/api/v1/cbt/hall/sign-in",
                    "{\"hallKey\":\"" + hallKey + "\",\"matricNumber\":\"" + matric + "\",\"slipCode\":\"" + code + "\",\"deviceId\":\"load\"}", null, computer);
            if (in.status() != 200) throw new IllegalStateException(matric + " sign-in " + in.status() + " " + in.body());
            token = str(in.body(), "token");
            Res paper = CbtSyncLoad.call("GET", "/api/v1/cbt/hall/paper", null, token, computer);
            if (paper.status() != 200) throw new IllegalStateException(matric + " paper " + paper.status());
            Matcher m = Pattern.compile("\"questionId\":\"([^\"]+)\"").matcher(paper.body());
            while (m.find()) questions.add(m.group(1));
            int dropAt = answers / 4 + r.nextInt(Math.max(1, answers / 4));
            long backAt = -1;
            for (int i = 0; i < answers; i++) {
                String q = r.nextInt(5) == 0 && !lastSeqPerQuestion.isEmpty() ? new ArrayList<>(lastSeqPerQuestion.keySet()).get(r.nextInt(lastSeqPerQuestion.size()))
                        : questions.get(r.nextInt(questions.size()));
                Event e = new Event(++seq, q, String.valueOf((char) ('a' + r.nextInt(4))), Instant.now());
                outbox.put(e.seq(), e);
                lastSeqPerQuestion.put(q, e.seq());
                if (dropsOffline && i == dropAt) backAt = System.currentTimeMillis() + burstMs;
                boolean isOffline = backAt > 0 && System.currentTimeMillis() < backAt;
                if (!isOffline) sync(false);
                Thread.sleep(paceMs / 2 + r.nextInt(Math.max(1, paceMs)));
            }
            while (backAt > 0 && System.currentTimeMillis() < backAt) Thread.sleep(200);
            for (int i = 0; i < 20 && !submitted; i++) sync(true);
            if (!submitted) throw new IllegalStateException(matric + " never submitted");
            return matric;
        }
    }

    public static void main(String[] a) throws Exception {
        for (int i = 0; i + 1 < a.length; i += 2) {
            switch (a[i]) {
                case "--gateway" -> gateway = a[i + 1];
                case "--host" -> host = a[i + 1];
                case "--candidates" -> candidates = Integer.parseInt(a[i + 1]);
                case "--offline" -> offline = Double.parseDouble(a[i + 1]);
                case "--answers" -> answers = Integer.parseInt(a[i + 1]);
                case "--pace-ms" -> paceMs = Integer.parseInt(a[i + 1]);
                case "--burst-ms" -> burstMs = Integer.parseInt(a[i + 1]);
                default -> throw new IllegalArgumentException(a[i]);
            }
        }
        System.out.printf("Setting up %d candidates on %s (%s)…%n", candidates, host, gateway);
        Res setup = call("POST", "/api/v1/dev/cbt/load/setup", "{\"candidates\":" + candidates + ",\"objective\":40,\"theory\":2}", null);
        if (setup.status() != 200) throw new IllegalStateException("setup " + setup.status() + " " + setup.body());
        String slotId = str(setup.body(), "slotId");
        List<Candidate> cs = new ArrayList<>();
        String list = setup.body().substring(setup.body().indexOf("\"candidates\":["));
        Matcher m = Pattern.compile("\\{[^{}]*}").matcher(list);
        Random r = new Random(42);
        int n = 0;
        List<String[]> found = new ArrayList<>();
        while (m.find()) found.add(new String[]{str(m.group(), "matricNumber"), str(m.group(), "slipCode"), str(m.group(), "hallKey"), str(m.group(), "setupCode"), str(m.group(), "seat")});
        List<Integer> order = new ArrayList<>();
        for (int i = 0; i < found.size(); i++) order.add(i);
        Collections.shuffle(order, r);
        Set<Integer> drop = new HashSet<>(order.subList(0, (int) Math.round(offline * found.size())));
        for (String[] f : found) { cs.add(new Candidate(f[0], f[1], f[2], f[3], f[4], drop.contains(n), n)); n++; }
        if (cs.isEmpty()) throw new IllegalStateException("no candidates in " + setup.body());
        long offlineCount = cs.stream().filter(c -> c.dropsOffline).count();
        System.out.printf("Slot %s · %d candidates · %d drop offline for %d s · %d answers each%n", slotId, cs.size(), offlineCount, burstMs / 1000, answers);

        long t0 = System.currentTimeMillis();
        List<String> errors = new ArrayList<>();
        try (ExecutorService ex = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<String>> fs = new ArrayList<>();
            for (Candidate c : cs) {
                fs.add(ex.submit(c));
                Thread.sleep(5); // they do not all press Sign in in the same millisecond
            }
            for (Future<String> f : fs) {
                try { f.get(); } catch (ExecutionException e) { errors.add(e.getCause().getMessage()); }
            }
        }
        long took = System.currentTimeMillis() - t0;

        Res check = call("GET", "/api/v1/dev/cbt/load/check?slotId=" + slotId, null, null);
        Map<String, String> latest = new HashMap<>();
        Map<String, Integer> events = new HashMap<>();
        Matcher im = Pattern.compile("\\{\"matricNumber\":\"([^\"]+)\",\"answered\":(\\d+),\"events\":(\\d+),\"ackedThrough\":(\\d+),\"status\":\"([A-Z_]+)\",\"handover\":\"([A-Z]+)\",\"latest\":(null|\"[^\"]*\")}")
                .matcher(check.body());
        Map<String, String> status = new HashMap<>();
        while (im.find()) {
            latest.put(im.group(1), im.group(7).equals("null") ? "" : im.group(7).replace("\"", ""));
            events.put(im.group(1), Integer.parseInt(im.group(3)));
            status.put(im.group(1), im.group(5));
        }
        int lost = 0, dup = 0, wrong = 0, notSubmitted = 0;
        for (Candidate c : cs) {
            if (!"SUBMITTED".equals(status.get(c.matric))) notSubmitted++;
            Integer ev = events.get(c.matric);
            if (ev == null || ev < c.seq) lost++;
            if (ev != null && ev > c.seq) dup++;
            Map<String, Integer> server = new HashMap<>();
            String l = latest.getOrDefault(c.matric, "");
            if (!l.isEmpty()) for (String p : l.split(",")) { String[] kv = p.split("="); server.put(kv[0], Integer.parseInt(kv[1])); }
            if (!server.equals(c.lastSeqPerQuestion)) wrong++;
        }
        List<Long> lat = new ArrayList<>(latencies);
        Collections.sort(lat);
        long p50 = lat.isEmpty() ? 0 : lat.get(lat.size() / 2), p95 = lat.isEmpty() ? 0 : lat.get((int) (lat.size() * 0.95)), max = lat.isEmpty() ? 0 : lat.get(lat.size() - 1);
        System.out.printf("Done in %.1f s · %d requests (%d retried after 5xx, %d transport errors) · sync latency p50 %d ms, p95 %d ms, max %d ms%n",
                took / 1000.0, requests.get(), retried.get(), failures.get(), p50, p95, max);
        System.out.printf("Server: %s%n", check.body().replaceAll(",\"items\":.*$", "}"));
        System.out.printf("Candidates %d · not submitted %d · events lost %d · events duplicated %d · answers not the browser's last %d · client errors %d%n",
                cs.size(), notSubmitted, lost, dup, wrong, errors.size());
        errors.stream().limit(5).forEach(e -> System.out.println("  " + e));
        boolean ok = notSubmitted == 0 && lost == 0 && dup == 0 && wrong == 0 && errors.isEmpty();
        System.out.println(ok ? "PASS: no answer lost or duplicated" : "FAIL");
        System.exit(ok ? 0 : 1);
    }
}
