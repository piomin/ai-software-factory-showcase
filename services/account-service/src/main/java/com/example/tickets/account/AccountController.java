package com.example.tickets.account;

import io.swagger.v3.oas.annotations.Operation;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/accounts")
class AccountController {

    private final AccountService accountService;
    private final JwtService jwtService;

    AccountController(AccountService accountService, JwtService jwtService) {
        this.accountService = accountService;
        this.jwtService = jwtService;
    }

    @PostMapping("/register")
    ResponseEntity<AccountResponse> register(@Valid @RequestBody RegisterRequest request) {
        Customer customer = accountService.register(request);
        return ResponseEntity.status(HttpStatus.CREATED)
                .header("Location", "/api/accounts/" + customer.getId())
                .body(AccountResponse.from(customer));
    }

    @PostMapping("/login")
    TokenResponse login(@Valid @RequestBody LoginRequest request) {
        Customer customer = accountService.login(request);
        return new TokenResponse(jwtService.issue(customer), jwtService.expiresInSeconds(),
                customer.getDisplayName());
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
