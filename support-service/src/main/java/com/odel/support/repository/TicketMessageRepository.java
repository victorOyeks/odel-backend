package com.odel.support.repository;

import com.odel.support.entity.TicketMessage;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.List;
import java.util.UUID;

public interface TicketMessageRepository extends JpaRepository<TicketMessage, UUID> {
    @Query("select x from TicketMessage x where x.ticketId = ?1 order by x.createdAt")
    List<TicketMessage> forTicket(UUID ticketId);

    @Query("select x.internalNote from TicketMessage x where x.id = ?1")
    Boolean isInternal(UUID messageId);
}
