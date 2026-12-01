package com.odel.common.instrumentation;

import com.odel.common.security.CurrentUser;
import com.odel.common.tenancy.TenantContext;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.security.core.context.SecurityContextHolder;

public final class RequestLoggingSupport {

    /** Request attribute holding describeUser(), set by LoggingInterceptor for BodyLoggingFilter. */
    public static final String USER_ATTRIBUTE = "odel.log.user";

    private RequestLoggingSupport() {
    }

    public static String getClientIp(HttpServletRequest request) {
        return com.odel.common.RequestInfo.clientIp(request.getHeader("X-Real-IP"), request.getHeader("X-Forwarded-For"), request.getRemoteAddr());
    }

    /** "105.112.1.9 (via proxy: 127.0.0.1)" when the call came through nginx or the gateway, otherwise just the address. */
    public static String describeClient(HttpServletRequest request) {
        String client = getClientIp(request);
        String direct = request.getRemoteAddr();
        if (direct == null || direct.equals(client)) {
            return client;
        }
        return client + " (via proxy: " + direct + ")";
    }

    /** The signed-in user's id and active role, or "anonymous": what the request log shows (no names in the log). */
    public static String resolveUserId() {
        var auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth instanceof CurrentUser cu) {
            return cu.userId() + (cu.activeRole() == null ? "" : " " + cu.activeRole().name());
        }
        return "anonymous";
    }

    /** The university the request was for (its id), or "-". */
    public static String resolveTenant() {
        var t = TenantContext.current();
        return TenantContext.NONE.equals(t) ? "-" : t.toString();
    }

    /** "id ROLE | tenant: id", the user part of every request line. */
    public static String describeUser() {
        return resolveUserId() + " | tenant: " + resolveTenant();
    }
}
