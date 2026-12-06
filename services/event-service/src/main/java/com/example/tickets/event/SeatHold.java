package com.example.tickets.event;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;
import org.springframework.data.domain.Persistable;

import java.time.LocalDateTime;

/**
 * A seat hold issued by this service. The generated {@link #holdReference} is written into
 * {@code seats.hold_reference} while the seats are HELD and is the handle booking-service calls
 * release / sell with; the row itself outlives the release so a hold can still be recognised
 * (404 vs. idempotent no-op) after its seats were freed.
 */
@Entity
@Table(name = "seat_holds", indexes = @Index(name = "ix_seat_holds_event_id", columnList = "event_id"))
public class SeatHold implements Persistable<String> {

    @Id
    @Column(name = "hold_reference", nullable = false, length = 64)
    private String holdReference;

    @Column(name = "event_id", nullable = false)
    private Long eventId;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    /**
     * The identifier is assigned by this service, so Spring Data cannot tell a new hold from a
     * loaded one by its id; holds are only ever inserted, never saved again after loading.
     */
    @Transient
    private boolean isNew = true;

    public SeatHold() {
    }

    public SeatHold(String holdReference, Long eventId, LocalDateTime createdAt) {
        this.holdReference = holdReference;
        this.eventId = eventId;
        this.createdAt = createdAt;
    }

    @Override
    public String getId() {
        return holdReference;
    }

    @Override
    public boolean isNew() {
        return isNew;
    }

    public String getHoldReference() {
        return holdReference;
    }

    public void setHoldReference(String holdReference) {
        this.holdReference = holdReference;
    }

    public Long getEventId() {
        return eventId;
    }

    public void setEventId(Long eventId) {
        this.eventId = eventId;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(LocalDateTime createdAt) {
        this.createdAt = createdAt;
    }

    @Override
    public String toString() {
        return "SeatHold{" +
                "holdReference='" + holdReference + '\'' +
                ", eventId=" + eventId +
                ", createdAt=" + createdAt +
                '}';
    }
}
