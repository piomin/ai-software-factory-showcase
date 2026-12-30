package com.example.tickets.booking;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import jakarta.validation.Valid;
import java.util.List;

@RestController
@RequestMapping("/api/bookings")
class PaymentController {

    private final PaymentService paymentService;

    PaymentController(PaymentService paymentService) {
        this.paymentService = paymentService;
    }

    @Operation(summary = "Pay for one of your own bookings",
            description = "Only the owning customer can pay; the card is simulated internally. An approved "
                    + "card confirms the booking and issues its tickets in the same transaction, so a "
                    + "declined, expired or rolled-back payment leaves no ticket behind. The display name "
                    + "of the issued tickets is taken from the identity headers injected by the gateway. An "
                    + "id owned by another customer, a legacy booking without an owner and an unknown id "
                    + "are answered with the very same 404 Problem Details (req 3.4, issue #142).")
    @ApiResponse(responseCode = "200", description = "Payment accepted (SUCCESS or DECLINED card)",
            content = @Content(schema = @Schema(implementation = PaymentResponse.class)))
    @ApiResponse(responseCode = "401", description = "Missing X-Customer-Id identity header",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "404", description = "No booking with this id is owned by the caller - "
                    + "unknown id, owned by another customer or legacy without an owner; identical body in all cases",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "409", description = "Booking already paid, confirmed or expired",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @PostMapping("/{id}/payments")
    ResponseEntity<PaymentResponse> pay(
            @Parameter(description = "Booking id")
            @PathVariable long id,
            @Parameter(description = "Id of the authenticated customer, set by the gateway", required = true)
            @RequestHeader("X-Customer-Id") Long customerId,
            @Parameter(description = "Display name of the authenticated customer, set by the gateway; "
                    + "becomes the guest name of the issued tickets")
            @RequestHeader(value = "X-Customer-Name", required = false) String customerName,
            @Valid @RequestBody PaymentRequest request) {
        return ResponseEntity.ok(paymentService.pay(id, customerId, customerName, request));
    }

    @Operation(summary = "List the payment attempts of one of your own bookings",
            description = "Only the owning customer can read the history; foreign, owner-less legacy and "
                    + "unknown ids all return the identical 404 Problem Details.")
    @ApiResponse(responseCode = "200", description = "Masked payment attempts of the caller's booking",
            content = @Content(schema = @Schema(implementation = PaymentResponse.class)))
    @ApiResponse(responseCode = "401", description = "Missing X-Customer-Id identity header",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "404", description = "No booking with this id is owned by the caller - "
            + "unknown id, owned by another customer or legacy without an owner; identical body in all cases",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @GetMapping("/{id}/payments")
    ResponseEntity<List<PaymentResponse>> history(
            @Parameter(description = "Booking id")
            @PathVariable long id,
            @Parameter(description = "Id of the authenticated customer, set by the gateway", required = true)
            @RequestHeader("X-Customer-Id") Long customerId) {
        return ResponseEntity.ok(paymentService.history(id, customerId));
    }
}
