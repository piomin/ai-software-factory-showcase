import QRCode from 'qrcode'

/** White margin in modules around the symbol, the QR spec's minimum (ISO/IEC 18004). */
const QUIET_ZONE_MODULES = 4

/**
 * Renders a ticket code as a QR code in the browser (Assumption 5 of #214): the code itself is
 * the only QR source - no URL, prefix or surrounding text - so the door scanner reads exactly
 * what the booking-service issued. The boolean module matrix from `qrcode`'s pure-JS `create`
 * is drawn straight into an inline SVG string; canvas is deliberately avoided so the very same
 * path also runs in jsdom tests, and no string derived from the code ever reaches the DOM.
 *
 * The symbol is black on white with the 4-module quiet zone the QR spec demands (#260 req 8.2):
 * the viewBox and the white backing extend one margin around the module grid, so a scanner is
 * never pointed at a symbol flush against the paper edge. The payload itself is unchanged from
 * #214 - only the framing around it grew.
 *
 * @param code ticket code exactly as `fetchBookingTickets` returned it
 * @param sizePx square edge of the rendered SVG (symbol plus quiet zone) in CSS pixels
 */
export function ticketQrSvg(code: string, sizePx = 160): string {
  const qr = QRCode.create(code, { errorCorrectionLevel: 'M' })
  const size = qr.modules.size
  const quiet = QUIET_ZONE_MODULES
  const edge = size + quiet * 2
  let cells = ''
  for (let row = 0; row < size; row += 1) {
    for (let col = 0; col < size; col += 1) {
      if (qr.modules.get(row, col)) {
        cells += `M${col} ${row}h1v1h-1z`
      }
    }
  }
  return (
    `<svg xmlns="http://www.w3.org/2000/svg" class="ticket-qr-svg" role="img"` +
    ` viewBox="-${quiet} -${quiet} ${edge} ${edge}" width="${sizePx}" height="${sizePx}" shape-rendering="crispEdges">` +
    `<rect x="-${quiet}" y="-${quiet}" width="${edge}" height="${edge}" fill="#ffffff"/>` +
    `<path fill="#000000" d="${cells}"/></svg>`
  )
}
