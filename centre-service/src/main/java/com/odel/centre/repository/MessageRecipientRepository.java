package com.odel.centre.repository;

import com.odel.centre.entity.MessageRecipient;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

/** Tenant-filtered queries only. */
public interface MessageRecipientRepository extends JpaRepository<MessageRecipient, UUID> {
    @Query("select x from MessageRecipient x where x.messageId = ?1 order by x.copy, lower(x.name)")
    List<MessageRecipient> forMessage(UUID messageId);

    @Query("select x from MessageRecipient x where x.messageId in ?1")
    List<MessageRecipient> forMessages(Collection<UUID> messageIds);
}
