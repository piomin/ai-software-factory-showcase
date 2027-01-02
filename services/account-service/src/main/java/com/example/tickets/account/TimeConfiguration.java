package com.example.tickets.account;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Clock;

/**
 * Exposes the wall clock used for login lockout timing (issue #116) as a bean, mirroring
 * {@code booking.TimeConfiguration}, so tests can control time instead of sleeping.
 */
@Configuration
class TimeConfiguration {

    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }
}
