package com.example.tickets.account;

/**
 * Raised while an account is locked (issue #116). It subclasses {@link InvalidCredentialsException}
 * so the response body stays byte-identical to the generic invalid-credentials 401 (req 2.3): no
 * caller can tell a locked account from a wrong password, only the {@code Retry-After} header added
 * by the handler differs. Carries the whole seconds still to wait so the handler never needs the
 * clock.
 */
public class AccountLockedException extends InvalidCredentialsException {

    private final long retryAfterSeconds;

    public AccountLockedException(long retryAfterSeconds) {
        super();
        this.retryAfterSeconds = retryAfterSeconds;
    }

    public long getRetryAfterSeconds() {
        return retryAfterSeconds;
    }
}
