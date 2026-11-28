package com.odel.identity.controller;

import com.odel.common.security.CurrentUserArg;
import com.odel.identity.dto.ConsoleAuthDtos.*;
import com.odel.identity.service.ConsoleAuthService;
import com.odel.identity.service.PasswordRules;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

/**
 * The provider console's sign-in (console host only): email and password, then the authenticator two-step; "Set your
 * password / Forgot password" by a code emailed to the work address. No session needed, except to change the password.
 */
@RestController
public class ConsoleAuthController {
    private final ConsoleAuthService console;

    public ConsoleAuthController(ConsoleAuthService console) {
        this.console = console;
    }

    @PostMapping("/api/v1/auth/console/sign-in")
    public Next signIn(@RequestBody SignInRequest body, HttpServletRequest request, HttpServletResponse response) {
        return new Next(console.signIn(body.email(), body.password(), body.returnTo(), request, response));
    }

    /** The same rules as students' passwords, shown as the person types. */
    @GetMapping("/api/v1/auth/console/password-rules")
    public Map<String, Object> passwordRules() {
        return Map.of("minLength", PasswordRules.MIN_LENGTH, "hint", PasswordRules.HINT, "rules", PasswordRules.RULES);
    }

    @PostMapping("/api/v1/auth/console/password/start")
    public CodeSent start(@RequestBody StartRequest body) {
        return console.startPassword(body.email());
    }

    @PostMapping("/api/v1/auth/console/password/resend")
    public CodeSent resend(@RequestBody FlowRequest body) {
        return console.resendPassword(body.flowId());
    }

    @PostMapping("/api/v1/auth/console/password/verify")
    public CodeVerified verify(@RequestBody VerifyRequest body) {
        return console.verifyPassword(body.flowId(), body.code());
    }

    @PostMapping("/api/v1/auth/console/password/complete")
    public Next complete(@RequestBody CompleteRequest body, HttpServletRequest request, HttpServletResponse response) {
        return new Next(console.completePassword(body.token(), body.password(), body.confirmPassword(), body.returnTo(), request, response));
    }

    /** Signed in on the console: change the password; every other session ends. */
    @PostMapping("/api/v1/me/console-password")
    public Changed change(CurrentUserArg.Holder cu, @RequestBody ChangeRequest body) {
        return console.changePassword(cu.user(), body.currentPassword(), body.newPassword(), body.confirmPassword());
    }
}
