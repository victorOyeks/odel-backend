package com.odel.support.repository;

import com.odel.support.entity.TicketAttachment;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface TicketAttachmentRepository extends JpaRepository<TicketAttachment, UUID> {
    @Query("select x from TicketAttachment x where x.id = ?1")
    Optional<TicketAttachment> findInTenant(UUID id);

    @Query("select x from TicketAttachment x where x.ticketId = ?1 order by x.createdAt")
    List<TicketAttachment> forTicket(UUID ticketId);
}
