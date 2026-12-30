package com.example.tickets.booking;

import org.springframework.context.annotation.Configuration;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import java.util.List;

/**
 * Registers the gateway-header identity resolver for organizer endpoints (#248, req 1.3/1.4 -
 * the event-service pattern of issue #149). Only parameters of type {@link AuthenticatedPrincipal}
 * are resolved this way, which keeps every existing customer endpoint of booking-service untouched.
 */
@Configuration
class IdentityConfiguration implements WebMvcConfigurer {

    @Override
    public void addArgumentResolvers(List<HandlerMethodArgumentResolver> resolvers) {
        resolvers.add(new AuthenticatedPrincipalArgumentResolver());
    }
}
