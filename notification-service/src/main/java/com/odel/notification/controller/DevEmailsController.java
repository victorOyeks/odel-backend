package com.odel.notification.controller;

import com.odel.common.security.Access;
import com.odel.common.security.CurrentUserArg;
import com.odel.common.security.Role;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * Development only (the dev sign-in stand-in is on): the last 20 emails, sent, skipped or logged; ?to= narrows to one address.
 * The emails hold sign-in, activation and reset codes for every university, so only a signed-in platform admin may read them.
 */
@RestController
@ConditionalOnProperty(name = "odel.google.dev-stub", havingValue = "true")
public class DevEmailsController {
    private final JdbcTemplate jdbc;

    public DevEmailsController(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @GetMapping("/api/v1/dev/emails")
    public List<Map<String, Object>> emails(CurrentUserArg.Holder cu, @RequestParam(required = false) String to) {
        Access.require(cu.user(), Role.SUPER_ADMIN);
        return list(to);
    }

    /**
     * The same list for the local journey tests, which must read the provider admin's own "Set your password" code before
     * anyone can sign in to the console. /internal/** needs the internal key and is never routed by the gateway (services
     * listen on 127.0.0.1), so it is not reachable from the internet; and only with the dev sign-in stand-in on.
     */
    @GetMapping("/internal/dev/emails")
    public List<Map<String, Object>> internalEmails(@RequestParam String to) {
        return list(to);
    }

    private List<Map<String, Object>> list(String to) {
        if (to != null && !to.isBlank()) {
            return jdbc.queryForList("""
                    select created_at, tenant_id, to_address, subject, status, last_error, body,
                        (select coalesce(string_agg(a->>'fileName', ', '), '') from jsonb_array_elements(coalesce(attachments, '[]'::jsonb)) a) as attachments
                    from outbound_messages where channel = 'EMAIL' and lower(to_address) = lower(?) order by created_at desc limit 20""", to.trim());
        }
        return jdbc.queryForList("""
                select created_at, tenant_id, to_address, subject, status, last_error, body,
                        (select coalesce(string_agg(a->>'fileName', ', '), '') from jsonb_array_elements(coalesce(attachments, '[]'::jsonb)) a) as attachments
                from outbound_messages where channel = 'EMAIL' order by created_at desc limit 20""");
    }
}
