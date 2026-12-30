package com.example.tickets.booking;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.MethodParameter;
import org.springframework.web.bind.support.WebDataBinderFactory;
import org.springframework.web.context.request.NativeWebRequest;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.method.support.ModelAndViewContainer;

/**
 * Resolves an {@link AuthenticatedPrincipal} controller parameter from the identity headers the
 * gateway injects ({@code X-User-Id}, {@code X-User-Role}) - nothing is ever taken from the body
 * and no account-service call is made per request (#248, req 1.3/1.4, 2.1-2.3, N5 - copied from
 * event-service, issue #149).
 *
 * <p>A missing, blank or unparsable user id means the caller cannot be identified and is answered
 * 401; an identified caller whose role is not {@code ORGANIZER} is answered 403. Parameters of any
 * other type are untouched, so the customer endpoints of booking-service stay exactly as before
 * (N5): only the organizer check-in controller declares an {@link AuthenticatedPrincipal} parameter.
 */
class AuthenticatedPrincipalArgumentResolver implements HandlerMethodArgumentResolver {

    static final String USER_ID_HEADER = "X-User-Id";
    static final String USER_ROLE_HEADER = "X-User-Role";
    static final String ORGANIZER_ROLE = "ORGANIZER";

    private static final Logger log = LoggerFactory.getLogger(AuthenticatedPrincipalArgumentResolver.class);

    @Override
    public boolean supportsParameter(MethodParameter parameter) {
        return AuthenticatedPrincipal.class.equals(parameter.getParameterType());
    }

    @Override
    public AuthenticatedPrincipal resolveArgument(MethodParameter parameter, ModelAndViewContainer mavContainer,
                                                  NativeWebRequest webRequest, WebDataBinderFactory binderFactory) {
        String userIdHeader = webRequest.getHeader(USER_ID_HEADER);
        if (userIdHeader == null || userIdHeader.isBlank()) {
            log.debug("Rejected request without {} header: {}", USER_ID_HEADER, webRequest.getDescription(false));
            throw new UnauthorizedException("Missing " + USER_ID_HEADER + " identity header");
        }
        long userId = parseUserId(userIdHeader);
        String roleHeader = webRequest.getHeader(USER_ROLE_HEADER);
        AuthenticatedPrincipal principal =
                new AuthenticatedPrincipal(userId, roleHeader == null ? null : roleHeader.trim());
        if (!principal.hasRole(ORGANIZER_ROLE)) {
            log.debug("Organizer endpoint rejected for user {} with role {}", userId, principal.role());
            throw new ForbiddenException(ORGANIZER_ROLE, "Role " + ORGANIZER_ROLE + " is required");
        }
        return principal;
    }

    /**
     * The header name and the rejected value are never echoed back, so the 401 detail cannot be
     * used to probe the endpoint.
     */
    private static long parseUserId(String headerValue) {
        try {
            return Long.parseLong(headerValue.trim());
        } catch (NumberFormatException ex) {
            log.debug("Rejected unparsable {} header: {}", USER_ID_HEADER, ex.getClass().getSimpleName());
            throw new UnauthorizedException("Invalid " + USER_ID_HEADER + " identity header");
        }
    }
}
