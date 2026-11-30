package com.odel.centre.controller;

import com.odel.centre.config.CentreProperties;
import com.odel.centre.dto.CentreDtos.ShiftIn;
import com.odel.centre.entity.CentreSession;
import com.odel.centre.repository.SessionRepository;
import com.odel.centre.service.CentreAccess;
import com.odel.common.ApiException;
import com.odel.common.security.CurrentUserArg;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.time.Duration;
import java.util.Map;
import java.util.UUID;

/**
 * Dev profile only: move a session's start and end by some minutes (the server's clock stays real), so a journey can hold a tutorial
 * "now", pass the late minute, or make it past. Staff of the session's centre who may change it.
 */
@RestController
@RequestMapping("/api/v1/dev/centre")
public class DevCentreController {
    private final CentreProperties props;
    private final SessionRepository sessions;
    private final CentreAccess access;

    public DevCentreController(CentreProperties props, SessionRepository sessions, CentreAccess access) {
        this.props = props;
        this.sessions = sessions;
        this.access = access;
    }

    @PostMapping("/sessions/{id}/shift")
    @Transactional
    public Map<String, Object> shift(CurrentUserArg.Holder cu, @PathVariable UUID id, @RequestBody ShiftIn in) {
        if (!props.devEndpoints()) throw ApiException.notFound();
        CentreSession s = sessions.findInTenant(id).orElseThrow(ApiException::notFound);
        access.centre(cu.user(), s.getCentreId(), CentreAccess.What.WRITE);
        int m = in == null || in.minutes() == null ? 0 : in.minutes();
        if (Math.abs(m) > 60 * 24 * 30) throw new ApiException(HttpStatus.BAD_REQUEST, "invalid", "Shift by at most 30 days.");
        s.setStartsAt(s.getStartsAt().plus(Duration.ofMinutes(m)));
        s.setEndsAt(s.getEndsAt().plus(Duration.ofMinutes(m)));
        sessions.saveAndFlush(s);
        return Map.of("id", s.getId(), "startsAt", s.getStartsAt(), "endsAt", s.getEndsAt());
    }
}
