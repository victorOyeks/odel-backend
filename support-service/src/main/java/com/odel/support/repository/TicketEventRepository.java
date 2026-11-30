package com.odel.support.repository;

import com.odel.support.entity.TicketEvent;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.List;
import java.util.UUID;

public interface TicketEventRepository extends JpaRepository<TicketEvent, UUID> {
    @Query("select x from TicketEvent x where x.ticketId = ?1 order by x.createdAt")
    List<TicketEvent> forTicket(UUID ticketId);
}
