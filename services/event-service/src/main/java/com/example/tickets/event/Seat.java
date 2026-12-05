package com.example.tickets.event;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

@Entity
@Table(name = "seats",
        uniqueConstraints = @UniqueConstraint(name = "uk_seats_event_sector_row_number",
                columnNames = {"event_id", "sector_id", "row_label", "number"}),
        indexes = {
                @Index(name = "ix_seats_event_status", columnList = "event_id, status"),
                @Index(name = "ix_seats_sector_id", columnList = "sector_id")
        })
public class Seat {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "event_id", nullable = false)
    private Long eventId;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "sector_id", nullable = false)
    private Sector sector;

    @Column(name = "row_label", nullable = false)
    private String rowLabel;

    @Column(name = "number", nullable = false)
    private int number;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "status", nullable = false, length = 16)
    private SeatStatus status = SeatStatus.FREE;

    @Column(name = "hold_reference", length = 64)
    private String holdReference;

    public Seat() {
    }

    public Seat(Long eventId, Sector sector, String rowLabel, int number) {
        this(null, eventId, sector, rowLabel, number, SeatStatus.FREE, null);
    }

    public Seat(Long id, Long eventId, Sector sector, String rowLabel, int number, SeatStatus status, String holdReference) {
        this.id = id;
        this.eventId = eventId;
        this.sector = sector;
        this.rowLabel = rowLabel;
        this.number = number;
        this.status = status;
        this.holdReference = holdReference;
    }

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public Long getEventId() {
        return eventId;
    }

    public void setEventId(Long eventId) {
        this.eventId = eventId;
    }

    public Sector getSector() {
        return sector;
    }

    public void setSector(Sector sector) {
        this.sector = sector;
    }

    public Long getSectorId() {
        return sector == null ? null : sector.getId();
    }

    public String getSectorName() {
        return sector == null ? null : sector.getName();
    }

    public String getRowLabel() {
        return rowLabel;
    }

    public void setRowLabel(String rowLabel) {
        this.rowLabel = rowLabel;
    }

    public int getNumber() {
        return number;
    }

    public void setNumber(int number) {
        this.number = number;
    }

    public SeatStatus getStatus() {
        return status;
    }

    public void setStatus(SeatStatus status) {
        this.status = status;
    }

    public String getHoldReference() {
        return holdReference;
    }

    public void setHoldReference(String holdReference) {
        this.holdReference = holdReference;
    }

    @Override
    public String toString() {
        return "Seat{" +
                "id=" + id +
                ", eventId=" + eventId +
                ", sectorId=" + getSectorId() +
                ", rowLabel='" + rowLabel + '\'' +
                ", number=" + number +
                ", status=" + status +
                ", holdReference='" + holdReference + '\'' +
                '}';
    }
}
