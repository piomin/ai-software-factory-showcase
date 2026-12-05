package com.example.tickets.account;

import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/accounts")
class AccountController {

    private final AccountService accountService;

    AccountController(AccountService accountService) {
        this.accountService = accountService;
    }

    @PostMapping("/register")
    ResponseEntity<AccountResponse> register(@Valid @RequestBody RegisterRequest request) {
        Customer customer = accountService.register(request);
        return ResponseEntity.status(HttpStatus.CREATED)
                .header("Location", "/api/accounts/" + customer.getId())
                .body(AccountResponse.from(customer));
    }
}
