package com.odel.results.controller;

import com.odel.common.ApiException;
import com.odel.common.tenancy.TenantContext;
import com.odel.results.dto.StudentDtos.Verify;
import com.odel.results.service.StudentResultsService;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

/** Anyone (an employer, another university) checks a statement of result by its verification code, on the university's host. No session. */
@RestController
@RequestMapping("/api/v1/public/results")
public class PublicResultsController {
    private final StudentResultsService results;

    public PublicResultsController(StudentResultsService results) {
        this.results = results;
    }

    @GetMapping("/verify/{code}")
    public Verify verify(@PathVariable String code) {
        if (TenantContext.current().equals(TenantContext.NONE) || TenantContext.current().equals(TenantContext.PLATFORM_TENANT_ID)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "no_university", "Open the check on the university's own address.");
        }
        return results.verify(code);
    }
}
