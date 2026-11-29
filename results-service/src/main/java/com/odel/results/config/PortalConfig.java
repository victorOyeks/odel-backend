package com.odel.results.config;

import com.odel.results.client.FakePortal;
import com.odel.results.client.FilePortal;
import com.odel.results.client.PortalGateway;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** The university portal: ODEL_RESULTS_PORTAL_MODE=fake (local and dev) or csv (a file per batch). */
@Configuration(proxyBeanMethods = false)
public class PortalConfig {
    @Bean
    PortalGateway portalGateway(ResultsProperties props) {
        return "csv".equalsIgnoreCase(props.portalMode()) ? new FilePortal() : new FakePortal();
    }
}
