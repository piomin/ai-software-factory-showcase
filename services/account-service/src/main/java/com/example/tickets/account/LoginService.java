package com.example.tickets.account;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Optional;

/**
 * Authenticates a configured account (req 1.1-1.3) and hands the resolved role to
 * {@link JwtTokenIssuer}. Passwords in {@code accounts.users[n].password} are either a BCrypt hash
 * (recommended) or, for local setups only, plain text compared in constant time.
 */
@Service
class LoginService {

    private static final Logger log = LoggerFactory.getLogger(LoginService.class);

    /**
     * BCrypt hash of a throwaway value. Checking an unknown e-mail against it costs the same as a
     * real BCrypt check, so response time cannot reveal whether the account exists.
     */
    private static final String UNKNOWN_ACCOUNT_HASH =
            "$2a$10$R4wBwc5uBOgLWo2WjVHv/uePrp5LJCHl8KP25yWg7QTMN8BNb1DkS";

    private final AccountsProperties accountsProperties;
    private final PasswordEncoder passwordEncoder;
    private final JwtTokenIssuer tokenIssuer;

    LoginService(AccountsProperties accountsProperties, PasswordEncoder passwordEncoder, JwtTokenIssuer tokenIssuer) {
        this.accountsProperties = accountsProperties;
        this.passwordEncoder = passwordEncoder;
        this.tokenIssuer = tokenIssuer;
    }

    LoginResponse login(LoginRequest request) {
        AccountsProperties.User user = authenticate(request);
        AccountRole role = accountsProperties.roleFor(user);
        return new LoginResponse(tokenIssuer.issue(user.email(), role), user.email(), role);
    }

    private AccountsProperties.User authenticate(LoginRequest request) {
        Optional<AccountsProperties.User> account = accountsProperties.findUser(request.email());

        if (account.isPresent() && passwordsMatch(request.password(), account.get())) {
            return account.get();
        }

        if (account.isEmpty()) {
            // Burn a BCrypt check on a throwaway hash so an unknown e-mail is not answered faster
            // than a known one with a wrong password.
            passwordEncoder.matches(request.password(), UNKNOWN_ACCOUNT_HASH);
        }

        // Never log the submitted password, and do not say which of the two values was wrong.
        log.warn("Login rejected: unknown e-mail or wrong password");
        throw new InvalidCredentialsException();
    }

    private boolean passwordsMatch(String rawPassword, AccountsProperties.User user) {
        if (!user.hasPassword()) {
            // Fail closed: an account without a configured password can never log in.
            return false;
        }
        String configured = user.password();
        if (configured.startsWith("$2")) {
            return passwordEncoder.matches(rawPassword, configured);
        }
        return MessageDigest.isEqual(rawPassword.getBytes(StandardCharsets.UTF_8),
                configured.getBytes(StandardCharsets.UTF_8));
    }
}
