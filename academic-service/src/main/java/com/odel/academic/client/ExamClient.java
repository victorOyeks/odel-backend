package com.odel.academic.client;

import com.odel.academic.dto.CloseDtos.Exams;
import com.odel.academic.dto.CloseDtos.Unsynced;
import com.odel.common.internal.InternalClient;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.UUID;

/** exam-service (the semester's exams) and cbt-service (answers not yet with exam-service), for the close check (B11). */
@Component
public class ExamClient {
    private final InternalClient internal;
    private final String examUrl;
    private final String cbtUrl;

    public ExamClient(InternalClient internal,
                      @Value("${ODEL_EXAM_URL:http://127.0.0.1:9310}") String examUrl,
                      @Value("${ODEL_CBT_URL:http://127.0.0.1:9311}") String cbtUrl) {
        this.internal = internal;
        this.examUrl = examUrl;
        this.cbtUrl = cbtUrl;
    }

    public Exams exams(UUID semesterId) {
        return internal.getAt(examUrl, "/internal/exam/exams?semesterId=" + semesterId, Exams.class);
    }

    public Unsynced unsynced() {
        return internal.getAt(cbtUrl, "/internal/cbt/unsynced", Unsynced.class);
    }
}
