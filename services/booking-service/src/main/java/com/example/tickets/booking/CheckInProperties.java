package com.example.tickets.booking;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

/**
 * Length of the check-in window around an event start (#248, 5.2, assumption 4), configurable as
 * {@code booking.checkin.opens-before-start} / {@code booking.checkin.closes-after-start} in ISO-8601
 * form; the defaults open check-in 4 hours before and close it 12 hours after the event starts. The
 * durations are applied to the start in Europe/Warsaw, because that is the zone event starts are
 * stored in - the booking clock itself stays UTC.
 */
@ConfigurationProperties(prefix = "booking.checkin")
public record CheckInProperties(Duration opensBeforeStart, Duration closesAfterStart) {

    public static final Duration DEFAULT_OPENS_BEFORE_START = Duration.ofHours(4);
    public static final Duration DEFAULT_CLOSES_AFTER_START = Duration.ofHours(12);

    public CheckInProperties {
        opensBeforeStart = opensBeforeStart == null ? DEFAULT_OPENS_BEFORE_START : opensBeforeStart;
        closesAfterStart = closesAfterStart == null ? DEFAULT_CLOSES_AFTER_START : closesAfterStart;
    }
}
