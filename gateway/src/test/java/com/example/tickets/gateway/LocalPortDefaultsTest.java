package com.example.tickets.gateway;

import org.junit.jupiter.api.Test;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.MutablePropertySources;
import org.springframework.core.env.PropertySourcesPropertyResolver;
import org.springframework.core.env.SystemEnvironmentPropertySource;
import org.springframework.core.io.FileSystemResource;

import java.io.IOException;
import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Issue #84: the gateway reaches the services on their local ports, and k8s still sets the addresses itself.
 * The shipped file is read from {@code src/main}, because test resources may shadow it.
 */
class LocalPortDefaultsTest {

    private static final String ROUTES = "spring.cloud.gateway.server.webflux.routes";

    @Test
    void routesToTheLocalServicePorts() throws IOException {
        assertThat(upstreams(config(Map.of()))).containsExactlyInAnyOrderEntriesOf(Map.of(
                "booking-service-check-in", "http://localhost:8082",
                "booking-service-tickets", "http://localhost:8082",
                "event-service", "http://localhost:8081",
                "booking-service", "http://localhost:8082",
                "account-service", "http://localhost:8083"));
    }

    @Test
    void environmentOverridesTheLocalDefaults() throws IOException {
        Map<String, String> upstreams = upstreams(config(Map.of(
                "EVENT_SERVICE_URL", "http://event-service:8080",
                "BOOKING_SERVICE_URL", "http://booking-service:8080",
                "ACCOUNT_SERVICE_URL", "http://account-service:8080")));

        assertThat(upstreams).hasSize(5);
        assertThat(upstreams.values()).noneMatch(uri -> uri.contains("localhost"));
    }

    private static Map<String, String> upstreams(PropertySourcesPropertyResolver config) {
        Map<String, String> upstreams = new HashMap<>();
        for (int i = 0; config.containsProperty(ROUTES + "[" + i + "].id"); i++) {
            upstreams.put(config.getProperty(ROUTES + "[" + i + "].id"), config.getProperty(ROUTES + "[" + i + "].uri"));
        }
        return upstreams;
    }

    private static PropertySourcesPropertyResolver config(Map<String, Object> environment) throws IOException {
        MutablePropertySources sources = new MutablePropertySources();
        sources.addLast(new SystemEnvironmentPropertySource("environment", environment));
        new YamlPropertySourceLoader()
                .load("application", new FileSystemResource("src/main/resources/application.yml"))
                .forEach(sources::addLast);
        return new PropertySourcesPropertyResolver(sources);
    }
}
