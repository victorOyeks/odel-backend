package com.odel.cbt.client;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.odel.cbt.dto.ExamDtos.*;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Stand-in exams (dev profile: /dev/cbt/exams): kept in memory until exam-service is merged, and for the journey and the load test.
 * Each student's paper is drawn from a seed (exam + student): the questions and their options in a different order per student, the
 * same paper every time for the same student. Submissions are kept once per attempt (the same again changes nothing).
 */
@Component
public class FakeExams {
    public record Spec(UUID id, UUID tenantId, UUID courseId, String courseCode, String courseTitle, UUID semesterId, String mode, int durationMinutes,
                       int objective, int theory, String title) {}

    private final Map<UUID, Spec> exams = new ConcurrentHashMap<>();
    private final Map<UUID, Submission> submissions = new ConcurrentHashMap<>();
    private final Map<UUID, Integer> submissionCalls = new ConcurrentHashMap<>();
    private final ObjectMapper json;

    public FakeExams(ObjectMapper json) {
        this.json = json;
    }

    public Spec add(Spec s) {
        exams.put(s.id(), s);
        return s;
    }

    public boolean has(UUID id) {
        return id != null && exams.containsKey(id);
    }

    public ExamInfo exam(UUID id) {
        Spec s = id == null ? null : exams.get(id);
        return s == null ? null : info(s);
    }

    static ExamInfo info(Spec s) {
        return new ExamInfo(s.id(), s.courseId(), s.courseCode(), s.courseTitle(), s.semesterId(), s.mode(), s.durationMinutes(),
                s.objective() + s.theory() * 15, "PUBLISHED", s.title());
    }

    public List<ExamInfo> exams(UUID semesterId) {
        return exams.values().stream().filter(s -> s.semesterId().equals(semesterId)).map(FakeExams::info).toList();
    }

    public Paper paper(UUID examId, UUID studentId, UUID attemptId) {
        Spec s = exams.get(examId);
        Random r = new Random(Objects.hash(examId, studentId));
        List<Integer> order = new ArrayList<>();
        for (int i = 1; i <= s.objective(); i++) order.add(i);
        Collections.shuffle(order, r);
        ObjectNode paper = json.createObjectNode();
        paper.put("title", s.title());
        paper.put("instructions", "Answer every question in Section A and the theory questions in Section B.");
        ArrayNode sections = paper.putArray("sections");
        ObjectNode a = sections.addObject();
        a.put("title", "Section A · Objective");
        ArrayNode qa = a.putArray("questions");
        int n = 0;
        for (int q : order) {
            ObjectNode node = qa.addObject();
            node.put("id", "q-o-" + q);
            node.put("number", ++n);
            node.put("type", q % 10 == 0 ? "TRUE_FALSE" : q % 7 == 0 ? "MULTIPLE" : "SINGLE");
            node.put("text", "Objective question " + q + " of " + s.courseCode());
            node.put("marks", 1);
            ArrayNode opts = node.putArray("options");
            List<String> letters = new ArrayList<>(q % 10 == 0 ? List.of("true", "false") : List.of("a", "b", "c", "d"));
            Collections.shuffle(letters, r);
            for (String l : letters) opts.addObject().put("id", l).put("text", "Option " + l.toUpperCase());
        }
        if (s.theory() > 0) {
            ObjectNode b = sections.addObject();
            b.put("title", "Section B · Theory");
            ArrayNode qb = b.putArray("questions");
            for (int t = 1; t <= s.theory(); t++) {
                ObjectNode node = qb.addObject();
                node.put("id", "q-t-" + t);
                node.put("number", ++n);
                node.put("type", "THEORY");
                node.put("text", "Theory question " + t + " of " + s.courseCode());
                node.put("marks", 15);
            }
        }
        String text = paper.toString();
        return new Paper("fake-" + examId + "-" + studentId, examId, "1", "sha256:" + sha(text), paper);
    }

    public void submit(Submission s) {
        submissions.putIfAbsent(s.attemptId(), s);
        submissionCalls.merge(s.attemptId(), 1, Integer::sum);
    }

    public List<Map<String, Object>> submissions(UUID examId) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (Submission s : submissions.values()) {
            if (!s.examId().equals(examId)) continue;
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("attemptId", s.attemptId());
            m.put("studentId", s.studentId());
            m.put("kind", s.kind());
            m.put("late", s.late());
            m.put("answers", s.answers().size());
            m.put("calls", submissionCalls.getOrDefault(s.attemptId(), 0));
            m.put("answerList", s.answers());
            out.add(m);
        }
        return out;
    }

    static String sha(String s) {
        try {
            byte[] d = MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(d);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

}
