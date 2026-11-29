package com.odel.cbt.config;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(CbtProperties.class)
public class CbtConfig {
    /** Two scheduler threads: the hand-over to exam-service (network) runs beside the exam clocks, never in front of them. */
    @Bean
    ThreadPoolTaskScheduler taskScheduler() {
        var s = new ThreadPoolTaskScheduler();
        s.setPoolSize(2);
        s.setThreadNamePrefix("cbt-jobs-");
        return s;
    }
}
