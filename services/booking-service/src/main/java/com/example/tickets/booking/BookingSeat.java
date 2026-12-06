package com.example.tickets.booking;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;

import java.math.BigDecimal;

/**
 * One seat of a seat-based reservation (req 4.4/4.5). Sector, row, number and price are a snapshot
 * of what was sold and are never re-read from event-service; {@code holdReference} is the hold the
 * seats were taken under and is what later sells or releases them. Bookings made by ticket count
 * only (assumption 5) have no rows of this kind.
 */
@Entity
@Table(name = "booking_seats",
        indexes = @Index(name = "ix_booking_seats_booking_id", columnList = "booking_id"))
public class BookingSeat {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "booking_id", nullable = false)
    private Long bookingId;

    @Column(name = "seat_id", nullable = false)
    private Long seatId;

    @Column(name = "sector_name")
    private String sectorName;

    @Column(name = "row_label")
    private String rowLabel;

    @Column(name = "number")
    private Integer number;

    @Column(name = "price", precision = 10, scale = 2)
    private BigDecimal price;

    @Column(name = "hold_reference", nullable = false, length = 64)
    private String holdReference;

    public BookingSeat() {
    }

    public BookingSeat(Long id, Long bookingId, Long seatId, String sectorName, String rowLabel,
                       Integer number, BigDecimal price, String holdReference) {
        this.id = id;
        this.bookingId = bookingId;
        this.seatId = seatId;
        this.sectorName = sectorName;
        this.rowLabel = rowLabel;
        this.number = number;
        this.price = price;
        this.holdReference = holdReference;
    }

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public Long getBookingId() {
        return bookingId;
    }

    public void setBookingId(Long bookingId) {
        this.bookingId = bookingId;
    }

    public Long getSeatId() {
        return seatId;
    }

    public void setSeatId(Long seatId) {
        this.seatId = seatId;
    }

    public String getSectorName() {
        return sectorName;
    }

    public void setSectorName(String sectorName) {
        this.sectorName = sectorName;
    }

    public String getRowLabel() {
        return rowLabel;
    }

    public void setRowLabel(String rowLabel) {
        this.rowLabel = rowLabel;
    }

    public Integer getNumber() {
        return number;
    }

    public void setNumber(Integer number) {
        this.number = number;
    }

    public BigDecimal getPrice() {
        return price;
    }

    public void setPrice(BigDecimal price) {
        this.price = price;
    }

    public String getHoldReference() {
        return holdReference;
    }

    public void setHoldReference(String holdReference) {
        this.holdReference = holdReference;
    }

    @Override
    public String toString() {
        return "BookingSeat{" +
                "id=" + id +
                ", bookingId=" + bookingId +
                ", seatId=" + seatId +
                ", sectorName='" + sectorName + '\'' +
                ", rowLabel='" + rowLabel + '\'' +
                ", number=" + number +
                ", price=" + price +
                ", holdReference='" + holdReference + '\'' +
                '}';
    }
}
