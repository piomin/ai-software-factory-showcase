package com.example.tickets.account;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * Registration payload (req 1.1-1.3). The password is validated only, never echoed: toString is
 * overridden so an accidental log statement cannot leak it.
 */
public record RegisterRequest(@Email @NotBlank String email,
                              @NotBlank String displayName,
                              @NotBlank @Size(min = 8, message = "must be at least 8 characters") String password) {

    @Override
    public String toString() {
        return "RegisterRequest[email=" + email + ", displayName=" + displayName + ", password='[masked]']";
    }
}
