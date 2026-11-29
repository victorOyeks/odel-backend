package com.odel.live.controller;

import com.odel.common.security.CurrentUserArg;
import com.odel.common.tenancy.TenantFilter;
import com.odel.live.dto.LiveDtos.GoogleStatus;
import com.odel.live.service.GoogleAccountService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

/**
 * A lecturer's Google connection (LC-02b). connect and handoff are browser navigations on her university's host; callback is Google's
 * redirect URI on the API host (public: the one-time state decides).
 */
@RestController
@RequestMapping("/api/v1/live/google")
public class GoogleController {
    private final GoogleAccountService google;

    public GoogleController(GoogleAccountService google) {
        this.google = google;
    }

    @GetMapping
    public GoogleStatus status(CurrentUserArg.Holder cu) {
        return google.status(cu.user());
    }

    @GetMapping("/connect")
    public ResponseEntity<Void> connect(CurrentUserArg.Holder cu, @RequestParam(required = false) String returnTo, HttpServletRequest request) {
        return redirect(google.connect(cu.user(), TenantFilter.resolved(request), returnTo));
    }

    @GetMapping("/callback")
    public ResponseEntity<String> callback(@RequestParam(required = false) String state, @RequestParam(required = false) String code,
                                           @RequestParam(required = false) String error) {
        String target = google.callback(state, code, error);
        if (target == null) {
            return ResponseEntity.status(HttpStatus.BAD_REQUEST).contentType(MediaType.TEXT_HTML)
                    .body("<!doctype html><meta name=viewport content='width=device-width'><title>Link expired</title>"
                            + "<p style='font-family:sans-serif;padding:24px'>This link has expired. Go back to Live classes and press Connect Google again.</p>");
        }
        return ResponseEntity.status(HttpStatus.FOUND).header(HttpHeaders.LOCATION, target).build();
    }

    @GetMapping("/handoff")
    public ResponseEntity<Void> handoff(CurrentUserArg.Holder cu, @RequestParam(required = false) String code, HttpServletRequest request) {
        return redirect(google.handoff(cu.user(), TenantFilter.resolved(request), code));
    }

    @DeleteMapping
    public ResponseEntity<Void> disconnect(CurrentUserArg.Holder cu) {
        google.disconnect(cu.user());
        return ResponseEntity.noContent().build();
    }

    static ResponseEntity<Void> redirect(String location) {
        return ResponseEntity.status(HttpStatus.FOUND).header(HttpHeaders.LOCATION, location).build();
    }
}
