package com.example.tickets.booking;

import org.springframework.stereotype.Component;

import java.security.SecureRandom;
import java.util.Base64;

/**
 * Creates the public ticket code (req 2.2, #220): 128 random bits from {@link SecureRandom},
 * rendered as an unpadded base64url token (22 chars). The code carries no personal data and no
 * sequence, so it is unguessable and safe to show to ticket holders or put in a QR code; nothing
 * else about a ticket may be derived from it.
 */
@Component
class TicketCodeGenerator {

    static final int CODE_LENGTH = 22;

    private static final Base64.Encoder ENCODER = Base64.getUrlEncoder().withoutPadding();

    private final SecureRandom secureRandom;

    TicketCodeGenerator() {
        this(new SecureRandom());
    }

    TicketCodeGenerator(SecureRandom secureRandom) {
        this.secureRandom = secureRandom;
    }

    String generate() {
        byte[] random = new byte[16];
        secureRandom.nextBytes(random);
        return ENCODER.encodeToString(random);
    }
}
