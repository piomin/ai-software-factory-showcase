import QRCode from 'qrcode'

/**
 * Renders a ticket code as a QR code in the browser (Assumption 5 of #214): the code itself is
 * the only QR source - no URL, prefix or surrounding text - so the door scanner reads exactly
 * what the booking-service issued. The boolean module matrix from `qrcode`'s pure-JS `create`
 * is drawn straight into an inline SVG string; canvas is deliberately avoided so the very same
 * path also runs in jsdom tests, and no string derived from the code ever reaches the DOM.
 *
 * @param code ticket code exactly as `fetchBookingTickets` returned it
 * @param sizePx square edge of the rendered SVG in CSS pixels
 */
export function ticketQrSvg(code: string, sizePx = 160): string {
  const qr = QRCode.create(code, { errorCorrectionLevel: 'M' })
  const size = qr.modules.size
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
    ` viewBox="0 0 ${size} ${size}" width="${sizePx}" height="${sizePx}" shape-rendering="crispEdges">` +
    `<rect width="${size}" height="${size}" fill="#ffffff"/>` +
    `<path fill="#000000" d="${cells}"/></svg>`
  )
}
