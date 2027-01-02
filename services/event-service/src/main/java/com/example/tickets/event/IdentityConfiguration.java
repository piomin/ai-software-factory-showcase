package com.example.tickets.event;

import org.springframework.context.annotation.Configuration;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import java.util.List;

/**
 * Registers the gateway-header identity resolver for organizer endpoints (issue #149). Only
 * parameters of type {@link AuthenticatedPrincipal} are resolved this way, which keeps every
 * existing public endpoint of event-service open (N5).
 */
@Configuration
class IdentityConfiguration implements WebMvcConfigurer {

    @Override
    public void addArgumentResolvers(List<HandlerMethodArgumentResolver> resolvers) {
        resolvers.add(new AuthenticatedPrincipalArgumentResolver());
    }
}
