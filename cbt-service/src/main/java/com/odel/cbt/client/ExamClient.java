package com.odel.cbt.client;

import com.fasterxml.jackson.databind.JsonNode;
import com.odel.cbt.config.CbtProperties;
import com.odel.cbt.dto.ExamDtos.*;
import com.odel.common.ApiException;
import com.odel.common.internal.InternalClient;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * exam-service's internal interface (B5 brief): the exam, a candidate's paper and the finished attempt for marking. Stand-in exams
 * (dev profile, {@link FakeExams}) answer first; with ODEL_CBT_EXAM_MODE=fake nothing else is asked.
 */
@Component
public class ExamClient {
    private final InternalClient internal;
    private final CbtProperties props;
    private final FakeExams fake;

    public ExamClient(InternalClient internal, CbtProperties props, FakeExams fake) {
        this.internal = internal;
        this.props = props;
        this.fake = fake;
    }

    public ExamInfo exam(UUID id) {
        ExamInfo f = fake.exam(id);
        if (f != null) return f;
        if (props.examFake()) throw new ApiException(HttpStatus.NOT_FOUND, "not_found", "We could not find that exam.");
        try {
            return internal.getAt(props.examUrl(), "/internal/exam/exams/" + id, ExamInfo.class);
        } catch (ApiException e) {
            if (e.status() == HttpStatus.NOT_FOUND) throw new ApiException(HttpStatus.NOT_FOUND, "not_found", "We could not find that exam.");
            throw unavailable(e);
        }
    }

    /** The semester's exams; exam-service's list is optional (stand-ins only when it is missing or down). */
    public List<ExamInfo> exams(UUID semesterId) {
        List<ExamInfo> out = new ArrayList<>(fake.exams(semesterId));
        if (props.examFake()) return out;
        try {
            ExamList l = internal.getAt(props.examUrl(), "/internal/exam/exams?semesterId=" + semesterId, ExamList.class);
            if (l != null && l.items() != null) out.addAll(l.items());
        } catch (ApiException ignored) {
            // exam-service not there yet: the stand-ins only
        }
        return out;
    }

    public Paper paper(UUID examId, UUID studentId, UUID attemptId, int variant) {
        if (fake.has(examId)) return read(fake.paper(examId, studentId, variant));
        try {
            return read(internal.postAt(props.examUrl(), "/internal/exam/papers", new PaperIn(examId, studentId, attemptId, variant), JsonNode.class));
        } catch (ApiException e) {
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "paper_unavailable",
                    "The exam paper could not be fetched. Ask the invigilator; try again in a minute.");
        }
    }

    static Paper read(JsonNode p) {
        if (p == null || !p.isObject()) throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "paper_unavailable",
                "The exam paper could not be fetched. Ask the invigilator; try again in a minute.");
        return new Paper(text(p, "paperId"), text(p, "version"), text(p, "checksum"), p);
    }

    static String text(JsonNode p, String k) {
        return p.hasNonNull(k) ? p.get(k).asText() : null;
    }

    /** No-shows of an ended sitting (exam-service shows them ABSENT until a submission arrives). Best effort. */
    public void absences(UUID examId, java.util.List<UUID> studentIds) {
        if (studentIds.isEmpty()) return;
        if (fake.has(examId)) {
            fake.absences(examId, studentIds);
            return;
        }
        try {
            internal.postAt(props.examUrl(), "/internal/exam/absences", new Absences(examId, studentIds), java.util.Map.class);
        } catch (RuntimeException ignored) {
            // optional at exam-service; results still show who did not submit
        }
    }

    /** Idempotent by attempt id at exam-service. Throws when it did not accept it (the outbox tries again). */
    public void submit(Submission s) {
        if (fake.has(s.examId())) {
            fake.submit(s);
            return;
        }
        internal.postAt(props.examUrl(), "/internal/exam/submissions", s, java.util.Map.class);
    }

    private static ApiException unavailable(ApiException e) {
        if (e.status() == HttpStatus.SERVICE_UNAVAILABLE) return new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "service_unavailable",
                "The exams part of the platform is not answering. Try again in a minute.");
        return e;
    }
}
