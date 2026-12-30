package com.example.tickets.booking;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.LocalDateTime;

/**
 * One ticket of a confirmed reservation (#220, req 2). booking-service owns tickets; the row is
 * written by the payment flow after the booking flips to CONFIRMED and identified to the outside
 * world only by its unguessable {@code code} (req 2.2) — never by personal data. The seat label is
 * nullable because count-based reservations (assumption 5) have no seats. {@code guestName} is the
 * holder's display name captured at issuance; check-in columns stay null until an organizer scans
 * the ticket (see {@link TicketStatus}).
 */
@Entity
@Table(name = "tickets")
public class Ticket {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "code", length = 64, nullable = false, unique = true)
    private String code;

    @Column(name = "booking_id", nullable = false)
    private Long bookingId;

    @Column(name = "event_id", nullable = false)
    private Long eventId;

    @Column(name = "seat_label")
    private String seatLabel;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", length = 20, nullable = false)
    private TicketStatus status;

    @Column(name = "issued_at", nullable = false)
    private LocalDateTime issuedAt;

    @Column(name = "checked_in_at")
    private LocalDateTime checkedInAt;

    @Column(name = "checked_in_by")
    private Long checkedInBy;

    @Column(name = "guest_name", nullable = false)
    private String guestName;

    public Ticket() {
    }

    public Ticket(Long id, String code, Long bookingId, Long eventId, String seatLabel,
                  TicketStatus status, LocalDateTime issuedAt, LocalDateTime checkedInAt,
                  Long checkedInBy, String guestName) {
        this.id = id;
        this.code = code;
        this.bookingId = bookingId;
        this.eventId = eventId;
        this.seatLabel = seatLabel;
        this.status = status;
        this.issuedAt = issuedAt;
        this.checkedInAt = checkedInAt;
        this.checkedInBy = checkedInBy;
        this.guestName = guestName;
    }

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public String getCode() {
        return code;
    }

    public void setCode(String code) {
        this.code = code;
    }

    public Long getBookingId() {
        return bookingId;
    }

    public void setBookingId(Long bookingId) {
        this.bookingId = bookingId;
    }

    public Long getEventId() {
        return eventId;
    }

    public void setEventId(Long eventId) {
        this.eventId = eventId;
    }

    public String getSeatLabel() {
        return seatLabel;
    }

    public void setSeatLabel(String seatLabel) {
        this.seatLabel = seatLabel;
    }

    public TicketStatus getStatus() {
        return status;
    }

    public void setStatus(TicketStatus status) {
        this.status = status;
    }

    public LocalDateTime getIssuedAt() {
        return issuedAt;
    }

    public void setIssuedAt(LocalDateTime issuedAt) {
        this.issuedAt = issuedAt;
    }

    public LocalDateTime getCheckedInAt() {
        return checkedInAt;
    }

    public void setCheckedInAt(LocalDateTime checkedInAt) {
        this.checkedInAt = checkedInAt;
    }

    public Long getCheckedInBy() {
        return checkedInBy;
    }

    public void setCheckedInBy(Long checkedInBy) {
        this.checkedInBy = checkedInBy;
    }

    public String getGuestName() {
        return guestName;
    }

    public void setGuestName(String guestName) {
        this.guestName = guestName;
    }

    @Override
    public String toString() {
        return "Ticket{" +
                "id=" + id +
                ", bookingId=" + bookingId +
                ", eventId=" + eventId +
                ", seatLabel='" + seatLabel + '\'' +
                ", status=" + status +
                ", issuedAt=" + issuedAt +
                ", checkedInAt=" + checkedInAt +
                ", checkedInBy=" + checkedInBy +
                ", guestName='" + guestName + '\'' +
                '}';
    }
}
