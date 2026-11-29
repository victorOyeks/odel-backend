package com.odel.results;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.autoconfigure.security.servlet.UserDetailsServiceAutoConfiguration;

@SpringBootApplication(scanBasePackages = "com.odel", exclude = UserDetailsServiceAutoConfiguration.class)
public class ResultsServiceApplication {
    public static void main(String[] args) {
        SpringApplication.run(ResultsServiceApplication.class, args);
    }
}
