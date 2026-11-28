package com.odel.e2e;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Assumptions;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Signs the provider admin in on the console the way a person does since 28 Nov 2026: email and password, then the
 * authenticator two-step. When the password is not known (no ODEL_E2E_PROVIDER_PASSWORD, or the account has none yet, as
 * after scratchpad reset-provider-password.sh), it goes through "Set your password": the code is read from the dev email log
 * through notification-service's /internal/dev/emails (internal key, loopback only; nobody can sign in yet to read the
 * public dev email page). The password chosen then is kept for the rest of this test run.
 */
public final class ConsoleSignIn {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Pattern CODE = Pattern.compile("Your ODeL console code: (\\d{6})");
    public static final String EMAIL = Optional.ofNullable(System.getenv("ODEL_E2E_PROVIDER_EMAIL")).orElse("chuka.obi@odel.dev");
    /** The password this run uses (from the env, or chosen by "Set your password" in this run). Never written to a file. */
    public static String password = System.getenv("ODEL_E2E_PROVIDER_PASSWORD");

    private ConsoleSignIn() {}

    /** secret: the authenticator secret (new or from ODEL_E2E_PROVIDER_TOTP_SECRET); backupCodes: only after a new set-up. */
    public record Result(Browser browser, String secret, List<String> backupCodes, boolean setPassword) {}

    /** totp: a fresh, unused authenticator code for a secret (each journey keeps its own used-code list). */
    public static Result signIn(String gw, String console, Function<String, String> totp) {
        Browser b = new Browser(gw, console);
        boolean set = false;
        Browser.Res r = password == null ? null : b.post("/api/v1/auth/console/sign-in", Map.of("email", EMAIL, "password", password, "returnTo", "/"));
        if (r == null || r.status() != 200) {
            assertThat(r == null || r.json().get("error").asText().equals("wrong_password")).as(r == null ? "" : r.body()).isTrue();
            String next = setPassword(b, password != null ? password : newPassword());
            assertThat(next).startsWith("/auth/continue?next=");
            set = true;
        } else {
            assertThat(r.json().get("next").asText()).startsWith("/auth/continue?next=");
        }
        String stage = b.get("/api/v1/session").json().get("stage").asText();
        List<String> backup = new ArrayList<>();
        String secret;
        if (stage.equals("MFA_SETUP")) {
            JsonNode setup = b.post("/api/v1/auth/mfa/setup", Map.of()).json();
            secret = setup.get("secret").asText();
            Browser.Res confirmed = b.post("/api/v1/auth/mfa/setup/confirm", Map.of("code", totp.apply(secret)));
            assertThat(confirmed.status()).as(confirmed.body()).isEqualTo(200);
            confirmed.json().get("backupCodes").forEach(c -> backup.add(c.asText()));
        } else {
            assertThat(stage).isEqualTo("MFA_REQUIRED");
            secret = System.getenv("ODEL_E2E_PROVIDER_TOTP_SECRET");
            Assumptions.assumeTrue(secret != null, "provider already has two-step; run reset-provider-2fa.sh or set ODEL_E2E_PROVIDER_TOTP_SECRET");
            Browser.Res v = b.post("/api/v1/auth/mfa/verify", Map.of("code", totp.apply(secret)));
            assertThat(v.status()).as(v.body()).isEqualTo(200);
        }
        assertThat(b.get("/api/v1/session").json().get("stage").asText()).isEqualTo("SIGNED_IN");
        return new Result(b, secret, backup, set);
    }

    /** "Set your password": email → emailed code → new password. Returns where the browser goes next (the two-step). */
    public static String setPassword(Browser b, String newPassword) {
        Browser.Res started = b.post("/api/v1/auth/console/password/start", Map.of("email", EMAIL));
        assertThat(started.status()).as(started.body()).isEqualTo(200);
        String flowId = started.json().get("flowId").asText();
        Browser.Res verified = b.post("/api/v1/auth/console/password/verify", Map.of("flowId", flowId, "code", latestCode(EMAIL)));
        assertThat(verified.status()).as(verified.body()).isEqualTo(200);
        Browser.Res done = b.post("/api/v1/auth/console/password/complete", Map.of("token", verified.json().get("token").asText(),
                "password", newPassword, "confirmPassword", newPassword, "returnTo", "/"));
        assertThat(done.status()).as(done.body()).isEqualTo(200);
        password = newPassword;
        return done.json().get("next").asText();
    }

    /** The newest console code emailed to this address (dev email log, read over the internal port). */
    public static String latestCode(String to) {
        for (JsonNode e : devEmails(to)) {
            Matcher m = CODE.matcher(e.get("subject").asText());
            if (m.find()) return m.group(1);
        }
        throw new IllegalStateException("No console code emailed to " + to);
    }

    public static JsonNode devEmails(String to) {
        String base = Optional.ofNullable(System.getenv("ODEL_E2E_NOTIFICATION")).orElse("http://127.0.0.1:9303");
        String key = Optional.ofNullable(System.getenv("ODEL_INTERNAL_API_KEY")).orElse("dev-internal-key");
        try {
            HttpRequest req = HttpRequest.newBuilder(URI.create(base + "/internal/dev/emails?to=" + URLEncoder.encode(to, StandardCharsets.UTF_8)))
                    .header("X-Internal-Key", key).GET().build();
            HttpResponse<String> res = HttpClient.newHttpClient().send(req, HttpResponse.BodyHandlers.ofString());
            assertThat(res.statusCode()).as(res.body()).isEqualTo(200);
            return JSON.readTree(res.body());
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    /** A strong password made up for this run (letters and digits; never stored). */
    static String newPassword() {
        SecureRandom r = new SecureRandom();
        StringBuilder sb = new StringBuilder("E2e-");
        String letters = "abcdefghjkmnpqrstuvwxyzABCDEFGHJKMNPQRSTUVWXYZ";
        for (int i = 0; i < 10; i++) sb.append(letters.charAt(r.nextInt(letters.length())));
        return sb.append(r.nextInt(900) + 100).toString();
    }
}
