package com.odel.common.instrumentation;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletOutputStream;
import jakarta.servlet.WriteListener;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpServletResponseWrapper;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.io.PrintWriter;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.ContentCachingRequestWrapper;

/**
 * Logs each request and its response so a call can be understood from the log alone:
 *
 * <pre>
 * REQUEST POST /api/v1/payments from 105.112.1.9 (via proxy: 127.0.0.1) | user: … | tenant: …
 * Headers: {Host=…, X-Real-IP=…, authorization=***}
 * Body:
 * { pretty JSON }
 * RESPONSE Status: 201
 * Body:
 * { pretty JSON }
 * </pre>
 *
 * On with {@code odel.logging.bodies=true} (env {@code ODEL_LOG_BODIES}); meant for dev and staging, never production.
 * Secret-looking headers (authorization, cookies, internal key) and body fields (pass, pin, token, otp, code, secret, card,
 * pan, cvv, id number, API/auth/private/webhook key, bank account number; any case, anywhere in the name) are masked.
 * Bodies are cut at 4 KB. Actuator, swagger, file uploads and webhooks (payment and video providers send card and personal
 * data) are never logged. The response still streams to the client; only its first 4 KB are copied aside for the log.
 */
@Slf4j
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 10)
@ConditionalOnProperty(prefix = "odel.logging", name = "bodies", havingValue = "true")
public class BodyLoggingFilter extends OncePerRequestFilter {

    private static final int MAX = 4096;
    private static final ObjectMapper PRETTY = new ObjectMapper().enable(SerializationFeature.INDENT_OUTPUT);
    private static final Set<String> SECRET_HEADERS = Set.of("authorization", "cookie", "set-cookie", "x-internal-key", "x-api-key", "x-xsrf-token", "x-csrf-token", "proxy-authorization");
    /** A JSON key containing a secret-looking fragment, then its string or number value. */
    private static final Pattern SECRETS = Pattern.compile(
            "(\"[^\"]*(?:pass|pin|token|otp|code|secret|card|pan|cvv|authorization|idnumber|id_number|apikey|api_key|authkey|privatekey|webhookkey|accountnumber|account_number|account_no|nuban)[^\"]*\"\\s*:\\s*)"
                    // Possessive quantifiers: a long value (or one cut short at MAX, with no closing quote) is scanned once, never
                    // backtracked through, so it can't overflow the stack.
                    // A value cut short (no closing quote before the end) is masked too, so no secret's start reaches the log.
                    + "(\"(?:[^\"\\\\]++|\\\\.)*+(?:\"|$)|-?\\d[\\d.eE+-]*+)",
            Pattern.CASE_INSENSITIVE);

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String uri = request.getRequestURI();
        String type = request.getContentType();
        return uri.contains("/actuator") || uri.contains("/swagger") || uri.contains("/v3/api-docs") || uri.contains("/webjars")
                || uri.contains("/webhooks/") || uri.contains("/integrations") || uri.contains("/pos-config")
                || (type != null && (type.startsWith("multipart/") || type.startsWith("application/octet-stream")));
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain) throws ServletException, IOException {
        ContentCachingRequestWrapper req = new ContentCachingRequestWrapper(request, MAX);
        BodyCapture res = new BodyCapture(response);
        try {
            chain.doFilter(req, res);
        } finally {
            res.flushWriter();
            // Logging must never break a response: whatever happens here (a body the masking can't handle, even an Error) is
            // dropped with a one-line note.
            try {
                logRequest(req);
                logResponse(res);
            } catch (Throwable t) {
                log.warn("Body of {} {} not logged: {}", request.getMethod(), request.getRequestURI(), t.getClass().getSimpleName());
            }
        }
    }

    private void logRequest(ContentCachingRequestWrapper req) {
        Object user = req.getAttribute(RequestLoggingSupport.USER_ATTRIBUTE);
        if (user == null) {
            user = "anonymous";
        }
        String body = "";
        if (isText(req.getContentType())) {
            body = pretty(body(req.getContentAsByteArray(), req.getCharacterEncoding(), req.getContentLengthLong()));
        }
        log.info("REQUEST {} {} from {} | user: {}\nHeaders: {}\nBody:{}",
                req.getMethod(),
                req.getRequestURI(),
                RequestLoggingSupport.describeClient(req),
                user,
                headers(req),
                body);
    }

    private void logResponse(BodyCapture res) {
        int status = res.getStatus();
        String body;
        if (isText(res.getContentType())) {
            body = pretty(body(res.captured(), res.getCharacterEncoding(), res.total()));
        } else {
            // A PDF, a spreadsheet or an image: its bytes would only fill the log with noise.
            body = "\n(" + res.getContentType() + ", " + res.total() + " bytes, not logged)";
        }
        if (status >= 400) {
            log.warn("RESPONSE Status: {}\nBody:{}", status, body);
        } else {
            log.info("RESPONSE Status: {}\nBody:{}", status, body);
        }
    }

    /** JSON, text or no body at all: worth logging. Anything else (PDF, Excel, images) is not. */
    static boolean isText(String contentType) {
        if (contentType == null) {
            return true;
        }
        String type = contentType.toLowerCase(Locale.ROOT);
        return type.contains("json") || type.startsWith("text/") || type.contains("/xml") || type.contains("+xml") || type.contains("x-www-form-urlencoded");
    }

    /** The request headers as {Name=value, …}, with secret ones masked. */
    static String headers(HttpServletRequest req) {
        Map<String, String> shown = new LinkedHashMap<>();
        for (String name : Collections.list(req.getHeaderNames())) {
            String value = req.getHeader(name);
            if (SECRET_HEADERS.contains(name.toLowerCase(Locale.ROOT))) {
                value = "***";
            }
            shown.put(name, value);
        }
        return shown.toString();
    }

    /** Masked and, when it is complete JSON, indented on its own lines; otherwise the masked text as it is. */
    static String pretty(String body) {
        if (body.isEmpty()) {
            return "";
        }
        String masked = mask(body);
        try {
            Object json = PRETTY.readValue(masked, Object.class);
            return "\n" + PRETTY.writeValueAsString(json);
        } catch (Exception notJson) {
            return "\n" + masked;
        }
    }

    private static String body(byte[] bytes, String encoding, long total) {
        if (bytes == null || bytes.length == 0) {
            return "";
        }
        int len = Math.min(bytes.length, MAX);
        String text = new String(bytes, 0, len, encoding == null ? StandardCharsets.UTF_8 : charset(encoding));
        String trimmed = text.trim();
        long size = Math.max(total, bytes.length);
        if (size > MAX) {
            return trimmed + " …(" + size + " bytes)";
        }
        return trimmed;
    }

    private static Charset charset(String encoding) {
        try {
            return Charset.forName(encoding);
        } catch (RuntimeException e) {
            return StandardCharsets.UTF_8;
        }
    }

    static String mask(String json) {
        return SECRETS.matcher(json).replaceAll("$1\"***\"");
    }

    /** Passes the body straight through to the client and keeps a copy of at most {@link #MAX} bytes for the log. */
    static final class BodyCapture extends HttpServletResponseWrapper {

        private final ByteArrayOutputStream copy = new ByteArrayOutputStream();
        private long total;
        private ServletOutputStream stream;
        private PrintWriter writer;

        BodyCapture(HttpServletResponse response) {
            super(response);
        }

        byte[] captured() {
            return copy.toByteArray();
        }

        long total() {
            return total;
        }

        private void keep(byte[] b, int off, int len) {
            total += len;
            int room = MAX - copy.size();
            if (room > 0) {
                copy.write(b, off, Math.min(room, len));
            }
        }

        @Override
        public ServletOutputStream getOutputStream() throws IOException {
            if (stream == null) {
                ServletOutputStream target = super.getOutputStream();
                stream = new ServletOutputStream() {
                    @Override
                    public void write(int b) throws IOException {
                        target.write(b);
                        keep(new byte[]{(byte) b}, 0, 1);
                    }

                    @Override
                    public void write(byte[] b, int off, int len) throws IOException {
                        target.write(b, off, len);
                        keep(b, off, len);
                    }

                    @Override
                    public void flush() throws IOException {
                        target.flush();
                    }

                    @Override
                    public void close() throws IOException {
                        target.close();
                    }

                    @Override
                    public boolean isReady() {
                        return target.isReady();
                    }

                    @Override
                    public void setWriteListener(WriteListener listener) {
                        target.setWriteListener(listener);
                    }
                };
            }
            return stream;
        }

        @Override
        public PrintWriter getWriter() throws IOException {
            if (writer == null) {
                String enc = getCharacterEncoding();
                writer = new PrintWriter(new OutputStreamWriter(getOutputStream(), enc == null ? StandardCharsets.UTF_8 : charset(enc)));
            }
            return writer;
        }

        @Override
        public void flushBuffer() throws IOException {
            flushWriter();
            super.flushBuffer();
        }

        void flushWriter() {
            if (writer != null) {
                writer.flush();
            }
        }
    }
}
