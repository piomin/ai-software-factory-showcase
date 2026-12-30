package com.example.tickets.booking;

import org.springframework.context.annotation.Configuration;
import org.springframework.boot.context.properties.EnableConfigurationProperties;

/**
 * Enables the configurable check-in window (#248, assumption 4) so
 * {@link CheckInProperties} can be overridden per deployment.
 */
@Configuration
@EnableConfigurationProperties(CheckInProperties.class)
class CheckInConfiguration {
}
