package com.odel.academic.client;

import com.odel.academic.dto.CloseDtos.ResultsClose;
import com.odel.academic.dto.CloseDtos.StudentResults;
import com.odel.common.ApiException;
import com.odel.common.internal.InternalClient;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.UUID;

/** results-service: are there scores under a session's grading rules (B6; none until it answers), and the semester close data (B11). */
@Component
public class ResultsClient {
    public record ScoresExist(boolean exist, int sheets) {}

    private final InternalClient internal;
    private final String baseUrl;

    public ResultsClient(InternalClient internal, @Value("${ODEL_RESULTS_URL:http://127.0.0.1:9312}") String baseUrl) {
        this.internal = internal;
        this.baseUrl = baseUrl;
    }

    /** B11: the semester's sheets, open change requests, open Incomplete grades and each student's outcome. */
    public ResultsClose closeData(UUID semesterId) {
        return internal.getAt(baseUrl, "/internal/results/semesters/" + semesterId + "/close", ResultsClose.class);
    }

    /** B11: a student's published semesters (the semester-closed card). */
    public StudentResults student(UUID studentId) {
        return internal.getAt(baseUrl, "/internal/results/students/" + studentId, StudentResults.class);
    }

    public boolean scoresExist(UUID sessionId, UUID programmeId) {
        if (sessionId == null) return false;
        try {
            ScoresExist s = internal.getAt(baseUrl, "/internal/results/scores-exist?sessionId=" + sessionId
                    + (programmeId == null ? "" : "&programmeId=" + programmeId), ScoresExist.class);
            return s != null && s.exist();
        } catch (ApiException e) {
            return false;
        }
    }
}
