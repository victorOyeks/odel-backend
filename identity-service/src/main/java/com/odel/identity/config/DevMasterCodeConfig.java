package com.odel.identity.config;

import com.odel.identity.service.DevMasterCodeSwitch;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;

/** Turns the dev sign-in code on only on the dev profile; refuses to start if it is set anywhere else. */
@Configuration
public class DevMasterCodeConfig {
    private static final Logger log = LoggerFactory.getLogger(DevMasterCodeConfig.class);

    public DevMasterCodeConfig(@Value("${odel.dev.master-code:}") String code, Environment env) {
        if (code == null || code.isBlank()) {
            DevMasterCodeSwitch.off();
            return;
        }
        if (!env.acceptsProfiles(Profiles.of("dev"))) {
            throw new IllegalStateException("ODEL_DEV_MASTER_CODE is set but the dev profile is not active: refusing to start. "
                    + "The dev sign-in code must never be on outside development.");
        }
        String c = code.trim();
        if (!c.matches("\\d{6}")) throw new IllegalStateException("ODEL_DEV_MASTER_CODE must be 6 digits.");
        DevMasterCodeSwitch.on(c);
        log.warn("DEV ONLY: every sign-in code box also accepts the dev code (ODEL_DEV_MASTER_CODE). Never set this in production.");
    }
}
