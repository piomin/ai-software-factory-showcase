package com.example.tickets.booking;

import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Req 2.2 (#220): a ticket code must be an unguessable random token that carries no personal
 * data, because holders show it at the gate and it appears in QR codes.
 */
class TicketCodeGeneratorTest {

    @Test
    void generate_isRandomTokenOfFixedLengthAndBase64UrlAlphabet() {
        TicketCodeGenerator generator = new TicketCodeGenerator();

        String code = generator.generate();

        assertThat(code).hasSize(TicketCodeGenerator.CODE_LENGTH)
                .matches("^[A-Za-z0-9_-]+$");
    }

    @Test
    void generate_manyCodesAreAllDistinct() {
        TicketCodeGenerator generator = new TicketCodeGenerator();

        Set<String> codes = new HashSet<>();
        for (int i = 0; i < 10_000; i++) {
            codes.add(generator.generate());
        }

        assertThat(codes).hasSize(10_000);
    }

    /**
     * Negative case: the generator takes no input at all, so no personal data of a holder
     * (name fragments, e-mail local part) can ever end up inside a code.
     */
    @Test
    void generate_containsNoPersonalDataOfTheHolder() {
        TicketCodeGenerator generator = new TicketCodeGenerator();

        for (int i = 0; i < 100; i++) {
            String code = generator.generate();
            assertThat(code)
                    .doesNotContain("AdaLovelace", "ada.lovelace", "lovelace", "example.com",
                            "ada@example");
        }
    }
}
