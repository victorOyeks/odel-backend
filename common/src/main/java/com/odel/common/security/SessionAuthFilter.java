package com.odel.common.security;

import com.odel.common.tenancy.TenantContext;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.context.RequestAttributeSecurityContextRepository;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/**
 * Turns the session cookie into a CurrentUser, in every service (sessions live in the shared Redis).
 * A session only counts on the university host it was created on, so a Wesley cookie replayed
 * against another university's host is ignored.
 */
public class SessionAuthFilter extends OncePerRequestFilter {
    private final SessionStore store;

    public SessionAuthFilter(SessionStore store) {
        this.store = store;
    }

    private static final RequestAttributeSecurityContextRepository CONTEXT = new RequestAttributeSecurityContextRepository();

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String token = SessionCookies.read(request, SessionCookies.SESSION);
        var found = store.find(token);
        if (found.isPresent() && found.get().data().tenantId.equals(TenantContext.current())) {
            SessionData data = found.get().data();
            List<SimpleGrantedAuthority> authorities = new ArrayList<>();
            authorities.add(new SimpleGrantedAuthority("STAGE_" + data.stage.name()));
            Role active = data.stage == SessionData.Stage.SIGNED_IN ? data.activeRole : null;
            if (active != null) authorities.add(new SimpleGrantedAuthority("ROLE_" + active.name()));
            SecurityContextHolder.getContext().setAuthentication(new CurrentUser(found.get().key(), data, active, authorities));
            // Tell Spring this request's sign-in came from the session, not a new login: otherwise SessionManagementFilter treats every
            // request as a fresh authentication and its CSRF strategy deletes the XSRF-TOKEN cookie (Max-Age=0) after each write, so
            // the next write without a fresh GET (a keepalive progress save as she leaves the player) was refused as csrf.
            CONTEXT.saveContext(SecurityContextHolder.getContext(), request, response);
            boolean statusPoll = "GET".equals(request.getMethod()) && "/api/v1/session".equals(request.getRequestURI());
            if (!statusPoll) store.touch(found.get().key(), data);
        }
        try {
            chain.doFilter(request, response);
        } finally {
            SecurityContextHolder.clearContext();
        }
    }
}
