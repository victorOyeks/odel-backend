package com.odel.payment.repository;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;

/** B11 snapshots of the fee when a semester was opened (semester_fees), for the record. Plain JDBC with the tenant id passed explicitly, like fee_settings. */
@Repository
public class SemesterFeeRepository {
    private final JdbcTemplate jdbc;

    public SemesterFeeRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public void save(UUID tenantId, UUID semesterId, long amountKobo, String setByName, Instant now) {
        jdbc.update("""
                insert into semester_fees (tenant_id, semester_id, amount_kobo, set_at, set_by_name) values (?, ?, ?, ?, ?)
                on conflict (tenant_id, semester_id) do update set amount_kobo = excluded.amount_kobo, set_at = excluded.set_at,
                    set_by_name = excluded.set_by_name""",
                tenantId, semesterId, amountKobo, Timestamp.from(now), setByName);
    }
}
