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
import java.util.Map;
import java.util.stream.Collectors;

@RestController
@RequestMapping("/api/bookings")
class BookingController {

    private static final Duration PAYMENT_WINDOW = Duration.ofMinutes(15);

    private final BookingRepository bookingRepository;
    private final BookingSeatRepository bookingSeatRepository;
    private final EventServiceClient eventServiceClient;
    private final BookingService bookingService;
    private final Clock clock;

    BookingController(BookingRepository bookingRepository, BookingSeatRepository bookingSeatRepository,
                      EventServiceClient eventServiceClient, BookingService bookingService, Clock clock) {
        this.bookingRepository = bookingRepository;
        this.bookingSeatRepository = bookingSeatRepository;
        this.eventServiceClient = eventServiceClient;
        this.bookingService = bookingService;
        this.clock = clock;
    }

    @Operation(summary = "Create a booking for the authenticated customer",
            description = "The customer id and display name are taken from the identity headers "
                    + "injected by the gateway; a request without X-Customer-Id is answered with 401. "
                    + "A reservation is either for concrete seats (seats, held atomically on "
                    + "event-service) or for a plain ticket count (tickets); exactly one of the two "
                    + "is required, both or neither is answered with 400.")
    @ApiResponse(responseCode = "201", description = "Reservation created, waiting for payment",
            headers = @Header(name = "Location", description = "URL of the new booking",
                    schema = @Schema(type = "string")),
            content = @Content(schema = @Schema(implementation = BookingResponse.class)))
    @ApiResponse(responseCode = "400",
            description = "seats and tickets were both provided or both left out, or the seat list is "
                    + "empty, has more than 10 ids or contains a null seat id",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "409", description = "At least one of the requested seats is no longer "
            + "free; the Problem Details list them under unavailableSeats so the caller can show them",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @PostMapping
    ResponseEntity<BookingResponse> createBooking(
            @Parameter(description = "Id of the authenticated customer, set by the gateway", required = true)
            @RequestHeader("X-Customer-Id") Long customerId,
            @Parameter(description = "Display name of the authenticated customer, set by the gateway")
            @RequestHeader(value = "X-Customer-Name", required = false) String customerName,
            @Valid @RequestBody BookingRequest request) {
        requireSeatsXorTickets(request);

        LocalDateTime createdAt = LocalDateTime.now(clock);
        Reservation reservation = reserve(request);
        Booking booking = new Booking(
                null,
                request.eventId(),
                customerName != null ? customerName : "Customer " + customerId,
                reservation.tickets(),
                Booking.Status.PENDING_PAYMENT,
                reservation.amount(),
                createdAt,
                createdAt.plus(PAYMENT_WINDOW));
        booking.setCustomerId(customerId);
        booking = bookingRepository.save(booking);

        List<BookingSeat> bookedSeats = reservation.seats();
        if (!bookedSeats.isEmpty()) {
            Long bookingId = booking.getId();
            bookedSeats.forEach(seat -> seat.setBookingId(bookingId));
            bookingSeatRepository.saveAll(bookedSeats);
        }

        return ResponseEntity.status(HttpStatus.CREATED)
                .header("Location", "/api/bookings/" + booking.getId())
                .body(BookingResponse.from(booking, bookedSeats));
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
        List<Booking> bookings = bookingRepository.findByCustomerIdOrderByCreatedAtDesc(customerId);
        if (bookings.isEmpty()) {
            return List.of();
        }
        Map<Long, List<BookingSeat>> seatsByBooking = bookingSeatRepository
                .findByBookingIdInOrderByIdAsc(bookings.stream().map(Booking::getId).toList()).stream()
                .collect(Collectors.groupingBy(BookingSeat::getBookingId));
        return bookings.stream()
                .map(booking -> BookingResponse.from(booking,
                        seatsByBooking.getOrDefault(booking.getId(), List.of())))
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
        return ResponseEntity.ok(toResponse(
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
    @ApiResponse(responseCode = "409", description = "Booking already cancelled, expired or refunded, "
            + "or one of its tickets has already been used - nothing is refunded in that case",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @PostMapping("/{id}/cancel")
    ResponseEntity<BookingResponse> cancelBooking(
            @Parameter(description = "Booking id")
            @PathVariable long id,
            @Parameter(description = "Id of the authenticated customer, set by the gateway", required = true)
            @RequestHeader("X-Customer-Id") Long customerId) {
        return ResponseEntity.ok(toResponse(bookingService.cancel(id, customerId)));
    }

    @Operation(summary = "List the tickets of one of your own confirmed bookings",
            description = "Only the owning customer can read the tickets, codes included. An id owned "
                    + "by another customer, a legacy booking without an owner and an unknown id are "
                    + "answered with the very same 404 Problem Details as GET /api/bookings/{id}, so "
                    + "existing ids are not revealed (req 4.4). Each ticket carries the current event "
                    + "data read live from event-service, not a snapshot (assumption 6).")
    @ApiResponse(responseCode = "200", description = "The booking's tickets with the current event data",
            content = @Content(schema = @Schema(implementation = BookingTicketResponse.class)))
    @ApiResponse(responseCode = "401", description = "Missing X-Customer-Id identity header",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "404", description = "No booking with this id is owned by the caller - "
            + "unknown id, owned by another customer or legacy without an owner; identical body in all cases",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "409", description = "The caller's booking exists but is not CONFIRMED "
                    + "(pending payment, cancelled or expired), so it has no ticket list",
            content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    @GetMapping("/{id}/tickets")
    List<BookingTicketResponse> listBookingTickets(
            @Parameter(description = "Booking id")
            @PathVariable long id,
            @Parameter(description = "Id of the authenticated customer, set by the gateway", required = true)
            @RequestHeader("X-Customer-Id") Long customerId) {
        return bookingService.ticketsFor(id, customerId);
    }

    /**
     * A reservation is either seat-based or a plain ticket count, never both and never neither
     * (req 4.4, assumption 5). Checked here because Bean Validation has no constraint spanning two
     * fields; the per-field bounds (1..10 seats, 1..10 tickets) are still enforced by validation.
     */
    private static void requireSeatsXorTickets(BookingRequest request) {
        if (request.seats() == null && request.tickets() == null) {
            throw new InvalidBookingRequestException(
                    "Provide either the seats to book or the number of tickets");
        }
        if (request.seats() != null && request.tickets() != null) {
            throw new InvalidBookingRequestException(
                    "Provide either the seats to book or the number of tickets, not both");
        }
    }

    /**
     * Takes the reservation on event-service: an atomic seat hold for a seat request, the ticket
     * counter otherwise (assumption 5). Nothing is stored yet, so a rejection leaves no trace.
     */
    private Reservation reserve(BookingRequest request) {
        if (request.seats() != null) {
            SeatHoldResponse hold = eventServiceClient.holdSeats(request.eventId(), request.seats());
            List<BookingSeat> seats = hold.seats().stream()
                    .map(seat -> new BookingSeat(null, null, seat.id(), seat.sectorName(), seat.row(),
                            seat.number(), seat.price(), hold.holdId()))
                    .toList();
            return new Reservation(seats.size(), hold.totalAmount(), seats);
        }
        eventServiceClient.reserveTickets(request.eventId(), request.tickets());
        EventDetails event = eventServiceClient.getEvent(request.eventId());
        return new Reservation(request.tickets(),
                event.price().multiply(BigDecimal.valueOf(request.tickets())), List.of());
    }

    /** Booking plus its booked seats, read back for the responses that only have the booking. */
    private BookingResponse toResponse(Booking booking) {
        return BookingResponse.from(booking,
                bookingSeatRepository.findByBookingIdOrderByIdAsc(booking.getId()));
    }

    /**
     * What reserving the request on event-service produced.
     *
     * @param tickets ticket count to store: the seat count for a seat booking, the requested
     *                count for a legacy one
     * @param amount  what the customer has to pay - the hold total or price times tickets
     * @param seats   rows to store for the booking, empty for a ticket-count booking; each of them
     *                already carries the hold reference the response reports
     */
    private record Reservation(int tickets, BigDecimal amount, List<BookingSeat> seats) {
    }
}
