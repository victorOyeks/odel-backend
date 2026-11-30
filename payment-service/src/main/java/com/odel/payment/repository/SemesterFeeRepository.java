package com.odel.payment.repository;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Each semester's own fee (B11, semester_fees). Plain JDBC with the tenant id passed explicitly, like fee_settings. */
@Repository
public class SemesterFeeRepository {
    private final JdbcTemplate jdbc;

    public SemesterFeeRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** The semester's own fee in kobo, if one was set. */
    public Optional<Long> find(UUID tenantId, UUID semesterId) {
        List<Long> found = jdbc.queryForList("select amount_kobo from semester_fees where tenant_id = ? and semester_id = ?",
                Long.class, tenantId, semesterId);
        return found.stream().findFirst();
    }

    public void save(UUID tenantId, UUID semesterId, long amountKobo, String setByName, Instant now) {
        jdbc.update("""
                insert into semester_fees (tenant_id, semester_id, amount_kobo, set_at, set_by_name) values (?, ?, ?, ?, ?)
                on conflict (tenant_id, semester_id) do update set amount_kobo = excluded.amount_kobo, set_at = excluded.set_at,
                    set_by_name = excluded.set_by_name""",
                tenantId, semesterId, amountKobo, Timestamp.from(now), setByName);
    }
}
