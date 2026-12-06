package com.example.tickets.account;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * Display name change payload (issue #117). Carries no secret, so the default record toString is
 * safe here.
 */
public record UpdateDisplayNameRequest(@NotBlank @Size(max = 80) String displayName) {
}
