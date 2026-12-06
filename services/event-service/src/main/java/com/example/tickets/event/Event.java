package com.example.tickets.event;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;

@Entity
@Table(name = "events")
public class Event {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private String name;
    private String venue;

    /**
     * Legacy day of the event. Kept in sync with {@link #startsAt} (same day) so
     * existing code paths and the seeded data keep working while organizers move
     * to the full date-time.
     */
    private LocalDate date;

    @Version
    private int version;

    private int availableTickets;

    /**
     * Tickets sold so far. Together with {@link #availableTickets} it forms the event capacity
     * (issue #158); both columns are moved together by the atomic reservation / release updates so
     * the sum never drifts.
     */
    private int soldTickets;

    @Column(precision = 10, scale = 2)
    private BigDecimal price;

    @Enumerated(EnumType.STRING)
    @Column(length = 20)
    private EventStatus status = EventStatus.DRAFT;

    private LocalDateTime startsAt;

    private Long ownerId;

    @Column(length = 120)
    private String city = "";

    @Column(length = 4000)
    private String description = "";

    @Column(length = 500)
    private String cancelReason;

    private boolean cancellationPending;

    public Event() {
    }

    public Event(Long id, String name, String venue, LocalDate date, int availableTickets) {
        this(id, name, venue, date, availableTickets, null);
    }

    public Event(Long id, String name, String venue, LocalDate date, int availableTickets, BigDecimal price) {
        this.id = id;
        this.name = name;
        this.venue = venue;
        this.date = date;
        this.availableTickets = availableTickets;
        this.price = price;
    }

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public String getVenue() {
        return venue;
    }

    public void setVenue(String venue) {
        this.venue = venue;
    }

    public LocalDate getDate() {
        return date;
    }

    public void setDate(LocalDate date) {
        this.date = date;
        if (startsAt != null && date != null) {
            this.startsAt = date.atTime(startsAt.toLocalTime());
        }
    }

    public EventStatus getStatus() {
        return status;
    }

    public void setStatus(EventStatus status) {
        this.status = status;
    }

    /**
     * Status as the public side reports it: a {@link EventStatus#PUBLISHED} event whose start has
     * already passed is finished, even though no job ever wrote the change (finished-on-read).
     */
    EventStatus reportedStatus(Clock clock) {
        if (status == EventStatus.PUBLISHED && startsAt != null && startsAt.isBefore(LocalDateTime.now(clock))) {
            return EventStatus.FINISHED;
        }
        return status;
    }

    public LocalDateTime getStartsAt() {
        return startsAt;
    }

    public void setStartsAt(LocalDateTime startsAt) {
        this.startsAt = startsAt;
        if (startsAt != null) {
            this.date = startsAt.toLocalDate();
        }
    }

    public Long getOwnerId() {
        return ownerId;
    }

    public void setOwnerId(Long ownerId) {
        this.ownerId = ownerId;
    }

    public String getCity() {
        return city;
    }

    public void setCity(String city) {
        this.city = city;
    }

    public String getDescription() {
        return description;
    }

    public void setDescription(String description) {
        this.description = description;
    }

    public String getCancelReason() {
        return cancelReason;
    }

    public void setCancelReason(String cancelReason) {
        this.cancelReason = cancelReason;
    }

    public boolean isCancellationPending() {
        return cancellationPending;
    }

    public void setCancellationPending(boolean cancellationPending) {
        this.cancellationPending = cancellationPending;
    }

    public int getVersion() {
        return version;
    }

    public void setVersion(int version) {
        this.version = version;
    }

    public int getAvailableTickets() {
        return availableTickets;
    }

    public void setAvailableTickets(int availableTickets) {
        this.availableTickets = availableTickets;
    }

    public int getSoldTickets() {
        return soldTickets;
    }

    public void setSoldTickets(int soldTickets) {
        this.soldTickets = soldTickets;
    }

    public BigDecimal getPrice() {
        return price;
    }

    public void setPrice(BigDecimal price) {
        this.price = price;
    }

    @Override
    public String toString() {
        return "Event{" +
                "id=" + id +
                ", name='" + name + '\'' +
                ", venue='" + venue + '\'' +
                ", date=" + date +
                ", version=" + version +
                ", availableTickets=" + availableTickets +
                ", soldTickets=" + soldTickets +
                ", price=" + price +
                ", status=" + status +
                ", startsAt=" + startsAt +
                ", ownerId=" + ownerId +
                ", city='" + city + '\'' +
                ", description='" + description + '\'' +
                ", cancelReason='" + cancelReason + '\'' +
                ", cancellationPending=" + cancellationPending +
                '}';
    }
}
