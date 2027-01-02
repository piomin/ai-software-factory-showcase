package com.example.tickets.event;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Wires {@link EventCancellationClient} to the base URL booking-service is reachable at, the same way
 * booking-service points its own client at this service. In the cluster that is the
 * {@code booking-service} Service; locally booking-service listens on 8082.
 */
@Configuration
class EventCancellationClientConfiguration {

    @Value("${booking-service.url:http://localhost:8082}")
    private String baseUrl;

    @Bean
    EventCancellationClient eventCancellationClient() {
        return new EventCancellationClient(baseUrl);
    }
}
