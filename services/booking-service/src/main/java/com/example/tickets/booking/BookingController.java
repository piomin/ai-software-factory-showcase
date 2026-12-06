package com.example.tickets.booking;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.headers.Header;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import jakarta.validation.Valid;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;

@RestController
@RequestMapping("/api/bookings")
class BookingController {

    private static final Duration PAYMENT_WINDOW = Duration.ofMinutes(15);

    private final BookingRepository bookingRepository;
    private final EventServiceClient eventServiceClient;
    private final BookingService bookingService;
    private final Clock clock;

    BookingController(BookingRepository bookingRepository, EventServiceClient eventServiceClient,
                      BookingService bookingService, Clock clock) {
        this.bookingRepository = bookingRepository;
        this.eventServiceClient = eventServiceClient;
        this.bookingService = bookingService;
        this.clock = clock;
    }

    @Operation(summary = "Create a booking for the authenticated customer",
            description = "The customer id and display name are taken from the identity headers "
                    + "injected by the gateway; a request without X-Customer-Id is answered with 401.")
    @ApiResponse(responseCode = "201", description = "Reservation created, waiting for payment",
            headers = @Header(name = "Location", description = "URL of the new booking",
                    schema = @Schema(type = "string")),
            content = @Content(schema = @Schema(implementation = BookingResponse.class)))
    @PostMapping
    ResponseEntity<BookingResponse> createBooking(
            @Parameter(description = "Id of the authenticated customer, set by the gateway", required = true)
            @RequestHeader("X-Customer-Id") Long customerId,
            @Parameter(description = "Display name of the authenticated customer, set by the gateway")
            @RequestHeader(value = "X-Customer-Name", required = false) String customerName,
            @Valid @RequestBody BookingRequest request) {
        eventServiceClient.reserveTickets(request.eventId(), request.tickets());
        EventDetails event = eventServiceClient.getEvent(request.eventId());
        LocalDateTime createdAt = LocalDateTime.now(clock);
        Booking booking = new Booking(
                null,
                request.eventId(),
                customerName != null ? customerName : "Customer " + customerId,
                request.tickets(),
                Booking.Status.PENDING_PAYMENT,
                event.price().multiply(BigDecimal.valueOf(request.tickets())),
                createdAt,
                createdAt.plus(PAYMENT_WINDOW));
        booking.setCustomerId(customerId);
        booking = bookingRepository.save(booking);
        return ResponseEntity.status(HttpStatus.CREATED)
                .header("Location", "/api/bookings/" + booking.getId())
                .body(BookingResponse.from(booking));
    }

    @Operation(summary = "List the bookings of the calling customer, newest first",
            description = "Only rows explicitly owned by the caller are returned; bookings created "
                    + "before ownership existed (customer id NULL) never appear in any list (req 4.2).")
    @ApiResponse(responseCode = "200", description = "The caller's bookings, newest first",
            content = @Content(schema = @Schema(implementation = BookingResponse.class)))
    @GetMapping
    List<BookingResponse> listMyBookings(
            @Parameter(description = "Id of the authenticated customer, set by the gateway", required = true)
            @RequestHeader("X-Customer-Id") Long customerId) {
        return bookingRepository.findByCustomerIdOrderByCreatedAtDesc(customerId).stream()
                .map(BookingResponse::from)
                .toList();
    }

    @Operation(summary = "Get one of your own bookings by id",
            description = "Only the owning customer can read a booking. An id owned by another customer, "
                    + "a legacy booking without an owner and an unknown id are answered with the very "
                    + "same 404 Problem Details, so existing ids are not revealed (req 3.4, issue #142).")
    @ApiResponse(responseCode = "200", description = "The caller's booking",
            content = @Content(schema = @Schema(implementation = BookingResponse.class)))
    @ApiResponse(responseCode = "401", description = "Missing X-Customer-Id identity header",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "404", description = "No booking with this id is owned by the caller - "
            + "unknown id, owned by another customer or legacy without an owner; identical body in all cases",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @GetMapping("/{id}")
    ResponseEntity<BookingResponse> getBooking(
            @Parameter(description = "Booking id")
            @PathVariable long id,
            @Parameter(description = "Id of the authenticated customer, set by the gateway", required = true)
            @RequestHeader("X-Customer-Id") Long customerId) {
        return ResponseEntity.ok(BookingResponse.from(
                bookingService.requireOwnedBooking(id, customerId, false)));
    }

    @Operation(summary = "Cancel one of your own bookings",
            description = "Only the owning customer can cancel; the tickets are released and a paid "
                    + "booking is refunded in full. An id owned by another customer, a legacy booking "
                    + "without an owner and an unknown id all return the identical 404 Problem Details.")
    @ApiResponse(responseCode = "200", description = "The cancelled booking",
            content = @Content(schema = @Schema(implementation = BookingResponse.class)))
    @ApiResponse(responseCode = "401", description = "Missing X-Customer-Id identity header",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "404", description = "No booking with this id is owned by the caller - "
            + "unknown id, owned by another customer or legacy without an owner; identical body in all cases",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "409", description = "Booking already cancelled, expired or refunded",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @PostMapping("/{id}/cancel")
    ResponseEntity<BookingResponse> cancelBooking(
            @Parameter(description = "Booking id")
            @PathVariable long id,
            @Parameter(description = "Id of the authenticated customer, set by the gateway", required = true)
            @RequestHeader("X-Customer-Id") Long customerId) {
        return ResponseEntity.ok(BookingResponse.from(bookingService.cancel(id, customerId)));
    }
}
