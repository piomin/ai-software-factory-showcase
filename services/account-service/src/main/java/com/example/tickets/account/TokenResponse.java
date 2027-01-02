package com.example.tickets.account;

/**
 * Successful login result (issue #113): the signed JWT, its lifetime in seconds (so the frontend
 * can schedule its disposal) and the display name for the UI. Carries no password or hash.
 */
public record TokenResponse(String token, long expiresInSeconds, String displayName) {
}
