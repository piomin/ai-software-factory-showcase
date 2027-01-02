/**
 * Display-only grouping of a card number while the user types (req 7.3 of #260, issue #297).
 * The payment payload keeps the plain digits: the screen stores {@link cardDigits} as the value
 * of truth and only renders {@link groupCardNumber}, so the formatter can never leak a space into
 * the request body.
 */

/** Everything the user typed that a card number can consist of: the digits, order preserved. */
export function cardDigits(typed: string): string {
  return typed.replace(/\D/gu, '')
}

/**
 * Groups digits into blocks of four separated by single spaces ("4242 4242 4242 1111"). A last
 * partial group stays partial so the number being typed is always complete on screen, and more
 * than 16 digits still group in fours - rejecting odd lengths is the service's job, not this
 * formatter's. Empty input renders as empty output.
 */
export function groupCardNumber(digits: string): string {
  return cardDigits(digits).replace(/(.{4})(?=.)/gu, '$1 ')
}
