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

    /** The paper in exam-service's shape (docs/api-b5-exam.md: paperId, version, checksum, sections, questions[].questionId, options[].id). */
    public JsonNode paper(UUID examId, UUID studentId, int variant) {
        Spec s = exams.get(examId);
        Random r = new Random(Objects.hash(examId, studentId, variant));
        List<Integer> order = new ArrayList<>();
        for (int i = 1; i <= s.objective(); i++) order.add(i);
        Collections.shuffle(order, r);
        ObjectNode paper = json.createObjectNode();
        ArrayNode sections = paper.putArray("sections");
        sections.addObject().put("key", "A").put("title", "Section A · " + s.objective() + " objective questions").put("answerAll", true);
        if (s.theory() > 0) sections.addObject().put("key", "B").put("title", "Section B · theory: answer all " + s.theory()).put("answerCount", s.theory());
        ArrayNode qs = paper.putArray("questions");
        int n = 0;
        for (int q : order) {
            ObjectNode node = qs.addObject();
            node.put("questionId", "q-o-" + q);
            node.put("number", ++n);
            node.put("section", "A");
            boolean tf = q % 10 == 0;
            node.put("type", tf ? "TRUE_FALSE" : q % 7 == 0 ? "MULTIPLE" : "SINGLE");
            node.put("marks", 1);
            node.put("text", "Objective question " + q + " of " + s.courseCode());
            ArrayNode opts = node.putArray("options");
            List<String> ids = new ArrayList<>(tf ? List.of("true", "false") : List.of("a", "b", "c", "d"));
            Collections.shuffle(ids, r);
            int l = 0;
            for (String id : ids) opts.addObject().put("id", id).put("label", String.valueOf((char) ('A' + l++))).put("text", "Option " + id);
            node.put("choose", q % 7 == 0 && !tf ? 2 : 1);
        }
        for (int t = 1; t <= s.theory(); t++) {
            ObjectNode node = qs.addObject();
            node.put("questionId", "q-t-" + t);
            node.put("number", ++n);
            node.put("section", "B");
            node.put("type", "THEORY");
            node.put("marks", 15);
            node.put("text", "Theory question " + t + " of " + s.courseCode());
            node.putNull("choose");
        }
        String checksum = sha(qs.toString());
        ObjectNode out = json.createObjectNode();
        out.put("paperId", UUID.nameUUIDFromBytes((examId + "|" + studentId + "|" + variant).getBytes(StandardCharsets.UTF_8)).toString());
        out.put("examId", examId.toString());
        out.put("studentId", studentId.toString());
        out.put("variant", variant);
        out.put("version", 1);
        out.put("checksum", checksum);
        out.put("durationMinutes", s.durationMinutes());
        out.put("totalMarks", s.objective() + s.theory() * 15);
        out.setAll(paper);
        return out;
    }

    private final Map<UUID, Set<UUID>> absent = new ConcurrentHashMap<>();

    public void absences(UUID examId, List<UUID> studentIds) {
        absent.computeIfAbsent(examId, k -> ConcurrentHashMap.newKeySet()).addAll(studentIds);
    }

    public Set<UUID> absent(UUID examId) {
        return absent.getOrDefault(examId, Set.of());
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
            m.put("reason", s.reason());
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
