package com.example.tickets.booking;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.headers.Header;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import org.springframework.http.HttpStatus;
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

    @GetMapping("/{id}")
    ResponseEntity<BookingResponse> getBooking(@PathVariable long id) {
        return bookingRepository.findById(id)
                .map(booking -> ResponseEntity.ok(BookingResponse.from(booking)))
                .orElseThrow(() -> new BookingNotFoundException(id));
    }

    @PostMapping("/{id}/cancel")
    ResponseEntity<BookingResponse> cancelBooking(@PathVariable long id) {
        return ResponseEntity.ok(BookingResponse.from(bookingService.cancel(id)));
    }
}
