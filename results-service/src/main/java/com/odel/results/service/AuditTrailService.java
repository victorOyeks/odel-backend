package com.odel.results.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.odel.common.security.CurrentUser;
import com.odel.common.security.Role;
import com.odel.common.tenancy.TenantContext;
import com.odel.results.dto.MiscDtos.*;
import com.odel.results.entity.Sheet;
import com.odel.results.repository.SheetRepository;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.*;

/** RS-14: every results action (RESULTS_*) from the shared audit log, filterable by course, person, action and dates (backlog B17). */
@Service
public class AuditTrailService {
    private final JdbcTemplate jdbc;
    private final SheetRepository sheets;
    private final AccessService access;
    private final ObjectMapper json;

    public AuditTrailService(JdbcTemplate jdbc, SheetRepository sheets, AccessService access, ObjectMapper json) {
        this.jdbc = jdbc;
        this.sheets = sheets;
        this.access = access;
        this.json = json;
    }

    static String actionLabel(String a) {
        String s = a.replaceFirst("^RESULTS_", "").replace('_', ' ').toLowerCase(Locale.UK);
        return Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }

    @Transactional(readOnly = true)
    public AuditPage trail(CurrentUser cu, UUID semesterId, UUID courseId, UUID actorId, String action, LocalDate from, LocalDate to, int page, int size) {
        access.requireStaff(cu);
        Role role = cu.activeRole();
        if (role == Role.LECTURER) throw AccessService.readOnly();
        UUID tenant = TenantContext.require();
        StringBuilder where = new StringBuilder(" where tenant_id = ? and action like 'RESULTS\\_%'");
        List<Object> args = new ArrayList<>(List.of(tenant));
        if (semesterId != null) { where.append(" and new_value->>'semesterId' = ?"); args.add(semesterId.toString()); }
        if (courseId != null) { where.append(" and new_value->>'courseId' = ?"); args.add(courseId.toString()); }
        if (actorId != null) { where.append(" and actor_user_id = ?"); args.add(actorId); }
        if (action != null && !action.isBlank()) { where.append(" and action = ?"); args.add(action.trim().toUpperCase(Locale.ROOT)); }
        ZoneId lagos = Labels.LAGOS;
        if (from != null) { where.append(" and created_at >= ?"); args.add(Timestamp.from(from.atStartOfDay(lagos).toInstant())); }
        if (to != null) { where.append(" and created_at < ?"); args.add(Timestamp.from(to.plusDays(1).atStartOfDay(lagos).toInstant())); }
        if (role == Role.HOD || role == Role.DEAN) {
            Set<UUID> scopes = access.scopes(cu.userId(), role);
            List<String> courses = sheets.findAll().stream().filter(s -> scopes.contains(role == Role.HOD ? s.getDepartmentId() : s.getFacultyId()))
                    .map(Sheet::getCourseId).distinct().map(UUID::toString).toList();
            if (courses.isEmpty()) return new AuditPage(List.of(), page, size, 0, new Filters(List.of(), List.of(), List.of()));
            where.append(" and new_value->>'courseId' in (").append(String.join(",", Collections.nCopies(courses.size(), "?"))).append(")");
            args.addAll(courses);
        }
        int sz = Math.max(1, Math.min(200, size));
        Long total = jdbc.queryForObject("select count(*) from app.audit_log" + where, Long.class, args.toArray());
        List<Object> pageArgs = new ArrayList<>(args);
        pageArgs.add(sz);
        pageArgs.add((long) Math.max(0, page) * sz);
        List<AuditItem> items = jdbc.query("select created_at, action, actor_user_id, actor_name, actor_role, summary, old_value::text as o, new_value::text as n from app.audit_log"
                + where + " order by created_at desc limit ? offset ?", (rs, i) -> {
            Object o = read(rs.getString("o")), n = read(rs.getString("n"));
            String course = n instanceof Map<?, ?> m && m.get("courseCode") != null ? m.get("courseCode").toString() : null;
            java.time.Instant at = rs.getTimestamp("created_at").toInstant();
            String actorIdS = rs.getString("actor_user_id");
            return new AuditItem(at, Labels.at(at), rs.getString("action"), actionLabel(rs.getString("action")),
                    new Actor(actorIdS == null ? null : UUID.fromString(actorIdS), rs.getString("actor_name"), rs.getString("actor_role")), course, rs.getString("summary"), o, n);
        }, pageArgs.toArray());
        List<Option> courses = jdbc.query("select distinct new_value->>'courseId' as id, new_value->>'courseCode' as code from app.audit_log" + where
                + " and new_value->>'courseId' is not null order by 2", (rs, i) -> new Option(rs.getString("id"), rs.getString("code")), args.toArray());
        List<Option> people = jdbc.query("select distinct actor_user_id::text as id, actor_name from app.audit_log" + where + " and actor_user_id is not null order by 2",
                (rs, i) -> new Option(rs.getString("id"), rs.getString("actor_name")), args.toArray());
        List<Option> actions = jdbc.query("select distinct action from app.audit_log" + where + " order by 1",
                (rs, i) -> new Option(rs.getString("action"), actionLabel(rs.getString("action"))), args.toArray());
        return new AuditPage(items, page, sz, total == null ? 0 : total, new Filters(courses, people, actions));
    }

    private Object read(String s) {
        if (s == null) return null;
        try {
            return json.readValue(s, Object.class);
        } catch (Exception e) {
            return s;
        }
    }
}
