package com.odel.assessment.service;

import com.odel.common.ApiException;
import org.springframework.http.HttpStatus;

/** Thrown after an attempt whose time ran out was submitted: the submission is kept (no rollback) and the screen is told why. */
public class TimeUpException extends ApiException {
    public TimeUpException() {
        super(HttpStatus.CONFLICT, "time_up", "Time is up. Your saved answers were submitted.");
    }
}
