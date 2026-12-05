package com.example.tickets.account;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;

/**
 * Login payload. The password is validated only, never echoed: toString is overridden so an
 * accidental log statement cannot leak it.
 */
public record LoginRequest(@Email @NotBlank String email, @NotBlank String password) {

    @Override
    public String toString() {
        return "LoginRequest[email=" + email + ", password='[masked]']";
    }
}
