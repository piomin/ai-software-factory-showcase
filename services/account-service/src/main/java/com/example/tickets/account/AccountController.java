package com.example.tickets.account;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.headers.Header;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/accounts")
class AccountController {

    static final String CUSTOMER_ID_HEADER = "X-Customer-Id";

    private final AccountService accountService;
    private final JwtService jwtService;
    private final AuthProperties authProperties;

    AccountController(AccountService accountService, JwtService jwtService, AuthProperties authProperties) {
        this.accountService = accountService;
        this.jwtService = jwtService;
        this.authProperties = authProperties;
    }

    @PostMapping("/register")
    ResponseEntity<AccountResponse> register(@Valid @RequestBody RegisterRequest request) {
        Customer customer = accountService.register(request);
        return ResponseEntity.status(HttpStatus.CREATED)
                .header("Location", "/api/accounts/" + customer.getId())
                .body(AccountResponse.from(customer));
    }

    @Operation(summary = "Log in", description = "Exchanges e-mail and password for a signed 1-hour JWT. The token carries a role claim: ORGANIZER when the account e-mail is configured in tickets.auth.organizer-emails, CUSTOMER otherwise; the list is evaluated at login only, so a change applies from the next login. After 5 consecutive failed attempts the account is locked for 5 minutes; a locked account keeps returning the same generic 401 with a Retry-After header and the password is not checked.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Authenticated: signed token returned"),
            @ApiResponse(responseCode = "401",
                    description = "Invalid credentials, or the account is temporarily locked after repeated failures",
                    headers = @Header(name = "Retry-After",
                            description = "Whole seconds until the lockout expires; present only while the account is locked",
                            schema = @Schema(type = "integer", example = "300")))
    })
    @PostMapping("/login")
    TokenResponse login(@Valid @RequestBody LoginRequest request) {
        Customer customer = accountService.login(request);
        return new TokenResponse(jwtService.issue(customer, authProperties.roleFor(customer.getEmail())),
                jwtService.expiresInSeconds(), customer.getDisplayName());
    }

    @Operation(summary = "Get own profile", description = "Returns the e-mail and display name of the authenticated customer; the gateway forwards the identity as the X-Customer-Id header.")
    @GetMapping("/me")
    ProfileResponse profile(@RequestHeader(value = CUSTOMER_ID_HEADER, required = false) String customerId) {
        return ProfileResponse.from(accountService.profile(parseCustomerId(customerId)));
    }

    @Operation(summary = "Change own display name", description = "Updates only the display name of the authenticated customer; the gateway forwards the identity as the X-Customer-Id header.")
    @PatchMapping("/me")
    ProfileResponse updateDisplayName(@RequestHeader(value = CUSTOMER_ID_HEADER, required = false) String customerId,
                                      @Valid @RequestBody UpdateDisplayNameRequest request) {
        Customer customer = accountService.updateDisplayName(parseCustomerId(customerId), request.displayName());
        return ProfileResponse.from(customer);
    }

    @Operation(summary = "Change own password", description = "Verifies the current password against the stored hash before replacing it; returns 204 and never echoes either password. The gateway forwards the identity as the X-Customer-Id header.")
    @PutMapping("/me/password")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void changePassword(@RequestHeader(value = CUSTOMER_ID_HEADER, required = false) String customerId,
                        @Valid @RequestBody ChangePasswordRequest request) {
        accountService.changePassword(parseCustomerId(customerId), request.currentPassword(), request.newPassword());
    }

    /**
     * The gateway authenticates the caller and forwards the numeric account id; a missing or
     * non-numeric header means the request did not come through an authenticated call, answered
     * with the same 401 shape as a login failure.
     */
    private static Long parseCustomerId(String headerValue) {
        if (headerValue == null || headerValue.isBlank()) {
            throw new InvalidCredentialsException();
        }
        try {
            return Long.valueOf(headerValue.trim());
        } catch (NumberFormatException ex) {
            throw new InvalidCredentialsException();
        }
    }

    /**
     * Logout (req 2.4): tokens are stateless JWTs (assumption 2), so this is a documented no-op —
     * logout means the client discards the token; the endpoint exists so the frontend has a
     * uniform call shape.
     */
    @Operation(summary = "Log out", description = "Stateless no-op returning 204: logout is client-side token disposal; the server keeps no session to invalidate.")
    @PostMapping("/logout")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void logout() {
    }
}
