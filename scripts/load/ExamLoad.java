import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Load test for exam-service's side of a CBT sitting (B5): N candidates at once each draw their paper and hand in their final answers,
 * through the gateway's dev stand-ins for cbt-service (/api/v1/dev/exam/papers and /submissions; dev profile only). A share of the
 * candidates "drop offline": their first submission is sent twice at the same moment (the browser retrying while the first is still in
 * flight), and again after the connection returns, with a pause. At the end every candidate's submission is replayed: each must come
 * back as the one stored submission (duplicate, same id, same score) — no answer lost, none stored twice.
 *
 * Needs a published CBT exam on a university host (e.g. the one ExamJourneyTest prints, or Wesley's on dev). No build step:
 *   java scripts/load/ExamLoad.java --gateway http://localhost:9300 --host wes-exam-xxxx.localhost:3000 --exam <examId> \
 *        --candidates 500 --offline 0.3 --concurrency 100
 * Student ids are made up (papers and submissions do not check registration; that is cbt-service's job).
 */
public class ExamLoad {
    static final Pattern QUESTION = Pattern.compile("\"questionId\":\"([0-9a-f-]{36})\"");
    static final Pattern OPTION = Pattern.compile("\"id\":\"(o\\d+)\"");
    static final Pattern FIELD = Pattern.compile("\"(paperId|submissionId|checksum|objectiveScore|duplicate|revised|section)\":(\"[^\"]*\"|[^,}]+)");

    record Outcome(String candidate, boolean offline, String submissionId, String score, long paperMs, long submitMs, String error) {}

    public static void main(String[] args) throws Exception {
        Map<String, String> a = new HashMap<>();
        for (int i = 0; i + 1 < args.length; i += 2) a.put(args[i].replaceFirst("^--", ""), args[i + 1]);
        String gw = a.getOrDefault("gateway", "http://localhost:9300"), host = a.get("host"), exam = a.get("exam");
        int n = Integer.parseInt(a.getOrDefault("candidates", "500")), conc = Integer.parseInt(a.getOrDefault("concurrency", "100"));
        double offline = Double.parseDouble(a.getOrDefault("offline", "0.3"));
        long offlineMs = Long.parseLong(a.getOrDefault("offline-ms", "2000"));
        if (host == null || exam == null) {
            System.err.println("Usage: java ExamLoad.java --gateway URL --host UNIVERSITY_HOST --exam EXAM_ID [--candidates 500] [--offline 0.3] [--concurrency 100] [--offline-ms 2000]");
            System.exit(2);
        }
        HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).executor(Executors.newFixedThreadPool(Math.max(8, conc))).build();
        ExecutorService pool = Executors.newFixedThreadPool(conc);
        Random seed = new Random(42);
        List<Future<Outcome>> futures = new ArrayList<>();
        AtomicInteger done = new AtomicInteger();
        long t0 = System.nanoTime();
        for (int i = 0; i < n; i++) {
            String student = UUID.randomUUID().toString(), attempt = UUID.randomUUID().toString();
            boolean drop = seed.nextDouble() < offline;
            long rng = seed.nextLong();
            futures.add(pool.submit(() -> {
                try {
                    return candidate(http, gw, host, exam, student, attempt, drop, offlineMs, new Random(rng));
                } catch (Exception e) {
                    return new Outcome(student, drop, null, null, 0, 0, e.toString());
                } finally {
                    int d = done.incrementAndGet();
                    if (d % 100 == 0) System.out.println("  " + d + " candidates submitted");
                }
            }));
        }
        List<Outcome> out = new ArrayList<>();
        for (Future<Outcome> f : futures) out.add(f.get());
        long wall = (System.nanoTime() - t0) / 1_000_000;
        System.out.println("Phase 1: " + n + " candidates in " + wall + " ms");

        // Verification: replay every final submission; it must be the stored one, unchanged.
        int lost = 0, twice = 0, errors = 0;
        Map<String, String> stored = new HashMap<>();
        for (Outcome o : out) if (o.error() != null) { errors++; System.out.println("  error " + o.candidate() + ": " + o.error()); }
        List<Long> paperMs = new ArrayList<>(), submitMs = new ArrayList<>();
        for (Outcome o : out) {
            if (o.error() != null) continue;
            paperMs.add(o.paperMs());
            submitMs.add(o.submitMs());
            if (stored.put(o.candidate(), o.submissionId()) != null) twice++;
        }
        List<Future<String>> checks = new ArrayList<>();
        for (Outcome o : out) {
            if (o.error() != null) continue;
            checks.add(pool.submit(() -> {
                String body = Replay.last.get(o.candidate());
                HttpResponse<String> r = post(http, gw, host, "/api/v1/dev/exam/submissions", body);
                Map<String, String> f = fields(r.body());
                if (r.statusCode() != 200) return "status " + r.statusCode() + " " + r.body();
                if (!"true".equals(f.get("duplicate"))) return "not a duplicate: " + r.body();
                if (!o.submissionId().equals(f.get("submissionId"))) return "another submission: " + r.body();
                if (!Objects.equals(o.score(), f.get("objectiveScore"))) return "score changed: " + o.score() + " -> " + f.get("objectiveScore");
                return null;
            }));
        }
        for (Future<String> c : checks) {
            String problem = c.get();
            if (problem != null) { lost++; System.out.println("  check failed: " + problem); }
        }
        pool.shutdown();
        long offlineCount = out.stream().filter(Outcome::offline).count();
        System.out.printf("Candidates %d (offline bursts %d), errors %d, lost or changed %d, stored twice %d%n", n, offlineCount, errors, lost, twice);
        System.out.printf("Paper draw ms p50 %d p95 %d max %d · submission ms p50 %d p95 %d max %d%n", pct(paperMs, 50), pct(paperMs, 95), pct(paperMs, 100),
                pct(submitMs, 50), pct(submitMs, 95), pct(submitMs, 100));
        System.out.println(errors == 0 && lost == 0 && twice == 0 ? "RESULT: PASS - every answer stored exactly once" : "RESULT: FAIL");
        System.exit(errors == 0 && lost == 0 && twice == 0 ? 0 : 1);
    }

    static final class Replay {
        static final Map<String, String> last = new ConcurrentHashMap<>();
    }

    static Outcome candidate(HttpClient http, String gw, String host, String exam, String student, String attempt, boolean drop, long offlineMs,
                             Random rnd) throws Exception {
        long p0 = System.nanoTime();
        HttpResponse<String> paper = retry(() -> post(http, gw, host, "/api/v1/dev/exam/papers",
                "{\"examId\":\"" + exam + "\",\"studentId\":\"" + student + "\",\"attemptId\":\"" + attempt + "\"}"));
        long paperMs = (System.nanoTime() - p0) / 1_000_000;
        if (paper.statusCode() != 200) throw new IllegalStateException("paper " + paper.statusCode() + " " + paper.body());
        String body = paper.body();
        String paperId = fields(body).get("paperId");
        // One answer per question: an option for objective questions, a sentence for theory.
        StringBuilder answers = new StringBuilder();
        String[] parts = body.split("\"questionId\":");
        for (int i = 1; i < parts.length; i++) {
            String part = "\"questionId\":" + parts[i];
            Matcher q = QUESTION.matcher(part);
            if (!q.find()) continue;
            List<String> opts = new ArrayList<>();
            Matcher o = OPTION.matcher(part);
            while (o.find()) opts.add(o.group(1));
            if (answers.length() > 0) answers.append(',');
            if (opts.isEmpty()) answers.append("{\"questionId\":\"").append(q.group(1)).append("\",\"optionIds\":[],\"text\":\"Answer written on the CBT screen.\"}");
            else answers.append("{\"questionId\":\"").append(q.group(1)).append("\",\"optionIds\":[\"").append(opts.get(rnd.nextInt(opts.size()))).append("\"]}");
        }
        String sub = "{\"attemptId\":\"" + attempt + "\",\"examId\":\"" + exam + "\",\"studentId\":\"" + student + "\",\"paperId\":\"" + paperId
                + "\",\"reason\":\"" + (drop ? "LATE_SYNC" : "SUBMITTED") + "\",\"late\":" + drop + ",\"answers\":[" + answers + "]}";
        Replay.last.put(student, sub);
        long s0 = System.nanoTime();
        HttpResponse<String> r;
        if (drop) {
            // Offline: the browser holds the batch, then sends it twice at once when the connection returns, and once more later.
            Thread.sleep(offlineMs / 2 + rnd.nextInt((int) Math.max(1, offlineMs)));
            CompletableFuture<HttpResponse<String>> one = CompletableFuture.supplyAsync(() -> quiet(() -> post(http, gw, host, "/api/v1/dev/exam/submissions", sub)));
            CompletableFuture<HttpResponse<String>> two = CompletableFuture.supplyAsync(() -> quiet(() -> post(http, gw, host, "/api/v1/dev/exam/submissions", sub)));
            HttpResponse<String> a = one.get(), b = two.get();
            Map<String, String> fa = fields(a.body()), fb = fields(b.body());
            if (a.statusCode() != 200 || b.statusCode() != 200) throw new IllegalStateException("submit " + a.statusCode() + "/" + b.statusCode() + " " + a.body() + b.body());
            if (!Objects.equals(fa.get("submissionId"), fb.get("submissionId"))) throw new IllegalStateException("two submissions for one attempt");
            if ("true".equals(fa.get("duplicate")) == "true".equals(fb.get("duplicate"))) throw new IllegalStateException("exactly one of the two must be new");
            Thread.sleep(rnd.nextInt(200));
            r = retry(() -> post(http, gw, host, "/api/v1/dev/exam/submissions", sub));
        } else {
            r = retry(() -> post(http, gw, host, "/api/v1/dev/exam/submissions", sub));
        }
        long submitMs = (System.nanoTime() - s0) / 1_000_000;
        if (r.statusCode() != 200) throw new IllegalStateException("submit " + r.statusCode() + " " + r.body());
        Map<String, String> f = fields(r.body());
        return new Outcome(student, drop, f.get("submissionId"), f.get("objectiveScore"), paperMs, submitMs, null);
    }

    interface Call {
        HttpResponse<String> run() throws Exception;
    }

    static HttpResponse<String> quiet(Call c) {
        try {
            return retry(c);
        } catch (Exception e) {
            throw new CompletionException(e);
        }
    }

    /** Retries network failures and 5xx (the browser keeps trying), never a 4xx. */
    static HttpResponse<String> retry(Call c) throws Exception {
        Exception last = null;
        for (int i = 0; i < 6; i++) {
            try {
                HttpResponse<String> r = c.run();
                if (r.statusCode() < 500) return r;
                last = new IllegalStateException(r.statusCode() + " " + r.body());
            } catch (java.io.IOException e) {
                last = e;
            }
            Thread.sleep(200L << i);
        }
        throw last;
    }

    static HttpResponse<String> post(HttpClient http, String gw, String host, String path, String json) throws Exception {
        return http.send(HttpRequest.newBuilder(URI.create(gw + path)).timeout(Duration.ofSeconds(60)).header("X-Odel-Host", host)
                .header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(json)).build(), HttpResponse.BodyHandlers.ofString());
    }

    static Map<String, String> fields(String body) {
        Map<String, String> m = new HashMap<>();
        Matcher x = FIELD.matcher(body == null ? "" : body);
        while (x.find()) m.putIfAbsent(x.group(1), x.group(2).replace("\"", ""));
        return m;
    }

    static long pct(List<Long> v, int p) {
        if (v.isEmpty()) return 0;
        List<Long> s = new ArrayList<>(v);
        Collections.sort(s);
        return s.get(Math.min(s.size() - 1, (int) Math.ceil(p / 100.0 * s.size()) - 1 < 0 ? 0 : (int) Math.ceil(p / 100.0 * s.size()) - 1));
    }
}
