package com.example.tickets.booking;

import java.util.List;

/**
 * Answer of the organizer ticket list endpoint (#251, req 5.6): headline counters plus the per
 * ticket rows. VOID tickets are excluded from <em>all three</em> counters, so
 * {@code issued = VALID + USED} and {@code remaining = VALID} only - a voided ticket was never
 * admitted and is never "remaining" either. The row list itself does include VOID rows (with their
 * status) so the organizer roster stays complete; counters and rows therefore only agree on
 * non-voided tickets by design.
 *
 * @param issued     tickets ever issued for the event, voided ones excluded
 * @param checkedIn  tickets currently admitted (status USED)
 * @param remaining  tickets still scannable (status VALID) only
 * @param tickets    per-ticket rows without any ticket code (N5)
 */
public record OrganizerTicketListResponse(long issued, long checkedIn, long remaining,
                                          List<OrganizerTicketItemResponse> tickets) {
}
