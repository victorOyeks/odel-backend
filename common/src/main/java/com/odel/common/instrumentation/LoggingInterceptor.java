package com.odel.common.instrumentation;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;

/**
 * Two lines per request: "Incoming …" when it starts and "Completed … -> status (time)" when it ends, each with the
 * user id and role and the university (no names in the log). A 4xx ends as WARN and a 5xx as ERROR.
 */
@Component
public class LoggingInterceptor implements HandlerInterceptor {

    private static final Logger log = LoggerFactory.getLogger(LoggingInterceptor.class);
    private static final String START_TIME = "startTime";

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        request.setAttribute(START_TIME, System.currentTimeMillis());
        // BodyLoggingFilter writes after Spring Security has cleared the user, so it reads the user from here.
        request.setAttribute(RequestLoggingSupport.USER_ATTRIBUTE, RequestLoggingSupport.describeUser());
        log.info("Incoming {} {} from {} | user: {}",
                request.getMethod(),
                request.getRequestURI(),
                RequestLoggingSupport.describeClient(request),
                RequestLoggingSupport.describeUser());
        return true;
    }

    @Override
    public void afterCompletion(HttpServletRequest request, HttpServletResponse response, Object handler, Exception ex) {
        long elapsed = -1;
        Object startTime = request.getAttribute(START_TIME);
        if (startTime instanceof Long start) {
            elapsed = System.currentTimeMillis() - start;
        }

        int status = response.getStatus();
        if (ex != null && status < HttpServletResponse.SC_BAD_REQUEST) {
            status = HttpServletResponse.SC_INTERNAL_SERVER_ERROR;
        }

        String method = request.getMethod();
        String path = request.getRequestURI();
        String user = RequestLoggingSupport.describeUser();
        if (status >= 500) {
            String error = ex == null ? "" : " | " + ex.getClass().getSimpleName() + ": " + ex.getMessage();
            log.error("Completed {} {} -> {} ({} ms) | user: {}{}", method, path, status, elapsed, user, error);
        } else if (status >= 400) {
            log.warn("Completed {} {} -> {} ({} ms) | user: {}", method, path, status, elapsed, user);
        } else {
            log.info("Completed {} {} -> {} ({} ms) | user: {}", method, path, status, elapsed, user);
        }
    }
}
