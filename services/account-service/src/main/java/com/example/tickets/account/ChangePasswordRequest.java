package com.example.tickets.account;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * Password change payload (issue #117). Both passwords are validated only; toString is overridden
 * so an accidental log statement cannot leak either one (N1).
 */
public record ChangePasswordRequest(@NotBlank String currentPassword,
                                    @NotBlank @Size(min = 8, message = "must be at least 8 characters") String newPassword) {

    @Override
    public String toString() {
        return "ChangePasswordRequest[currentPassword='[masked]', newPassword='[masked]']";
    }
}
