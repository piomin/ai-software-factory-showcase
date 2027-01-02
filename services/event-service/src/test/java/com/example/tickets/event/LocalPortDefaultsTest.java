package com.example.tickets.event;

import org.junit.jupiter.api.Test;
import org.springframework.core.env.MutablePropertySources;
import org.springframework.core.env.PropertySourcesPropertyResolver;
import org.springframework.core.env.SystemEnvironmentPropertySource;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.support.ResourcePropertySource;

import java.io.IOException;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Issue #84: the services run side by side on one machine, and k8s still sets the addresses itself.
 * The shipped file is read from {@code src/main}, because test resources may shadow it.
 */
class LocalPortDefaultsTest {

    @Test
    void hasItsOwnLocalPort() throws IOException {
        PropertySourcesPropertyResolver config = config(Map.of());

        assertThat(config.getProperty("server.port")).isEqualTo("8081");
        assertThat(config.getProperty("booking-service.url")).isEqualTo("http://localhost:8082");
    }

    @Test
    void environmentOverridesTheLocalDefaults() throws IOException {
        PropertySourcesPropertyResolver config = config(Map.of(
                "SERVER_PORT", "8080",
                "BOOKING_SERVICE_URL", "http://booking-service:8080"));

        assertThat(config.getProperty("server.port")).isEqualTo("8080");
        assertThat(config.getProperty("booking-service.url")).isEqualTo("http://booking-service:8080");
    }

    private static PropertySourcesPropertyResolver config(Map<String, Object> environment) throws IOException {
        MutablePropertySources sources = new MutablePropertySources();
        sources.addLast(new SystemEnvironmentPropertySource("environment", environment));
        sources.addLast(new ResourcePropertySource(
                new FileSystemResource("src/main/resources/application.properties")));
        return new PropertySourcesPropertyResolver(sources);
    }
}
