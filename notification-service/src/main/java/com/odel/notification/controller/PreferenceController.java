package com.odel.notification.controller;

import com.odel.common.security.CurrentUserArg;
import com.odel.notification.dto.PreferenceDtos.PreferenceIn;
import com.odel.notification.dto.PreferenceDtos.Preferences;
import com.odel.notification.service.PreferenceService;
import org.springframework.web.bind.annotation.*;

/** Notification settings (N-01): everyone sees and changes only their own. */
@RestController
@RequestMapping("/api/v1/notifications/preferences")
public class PreferenceController {
    private final PreferenceService preferences;

    public PreferenceController(PreferenceService preferences) {
        this.preferences = preferences;
    }

    @GetMapping
    public Preferences list(CurrentUserArg.Holder cu) {
        return preferences.list(cu.user().userId());
    }

    @PutMapping
    public Preferences set(CurrentUserArg.Holder cu, @RequestBody PreferenceIn in) {
        return preferences.set(cu.user().userId(), in.category(), in.email());
    }
}
