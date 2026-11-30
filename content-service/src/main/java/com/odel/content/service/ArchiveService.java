package com.odel.content.service;

import com.odel.common.tenancy.TenantContext;
import com.odel.content.repository.OfferingRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.util.UUID;

/** B11: a closed semester's courses become a read-only archive. Students who took a course keep reading it; nobody edits it. */
@Service
public class ArchiveService {
    public record Archived(int archived) {}

    private final OfferingRepository offerings;
    private final Clock clock;

    public ArchiveService(OfferingRepository offerings, Clock clock) {
        this.offerings = offerings;
        this.clock = clock;
    }

    /** Archives every course of the semester; a second call archives nothing more. */
    @Transactional
    public Archived archiveSemester(UUID semesterId) {
        int archived = offerings.archiveSemester(TenantContext.require(), semesterId, clock.instant());
        return new Archived(archived);
    }
}
