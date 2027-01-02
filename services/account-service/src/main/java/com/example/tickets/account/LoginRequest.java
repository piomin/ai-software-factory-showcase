package com.example.tickets.account;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;

/**
 * Login payload (issue #113). Like {@link RegisterRequest} the password is validated only and
 * masked in toString so an accidental log statement cannot leak it (N1).
 */
public record LoginRequest(@Email @NotBlank String email,
                           @NotBlank String password) {

    @Override
    public String toString() {
        return "LoginRequest[email=" + email + ", password='[masked]']";
    }
}
