import { describe, expect, it } from 'vitest'

import { cardDigits, groupCardNumber } from './cardNumber'

describe('cardDigits', () => {
  it('keeps only digits and preserves their order', () => {
    expect(cardDigits('4242-4242 4242/1111x')).toBe('4242424242421111')
  })

  it('is the identity for plain digits', () => {
    expect(cardDigits('4242424242421111')).toBe('4242424242421111')
  })

  it('maps anything without a digit to the empty string', () => {
    expect(cardDigits('')).toBe('')
    expect(cardDigits(' -- / ')).toBe('')
  })
})

describe('groupCardNumber', () => {
  it('renders the empty value as empty', () => {
    expect(groupCardNumber('')).toBe('')
  })

  it('groups a full number into 4-4-4-4', () => {
    expect(groupCardNumber('4242424242421111')).toBe('4242 4242 4242 1111')
  })

  it.each([
    ['4', '4'],
    ['424', '424'],
    ['4242', '4242'],
    ['42424', '4242 4'],
    ['42424242', '4242 4242'],
    ['424242424242', '4242 4242 4242'],
  ])('keeps a partially typed %s readable as %s', (digits, grouped) => {
    expect(groupCardNumber(digits)).toBe(grouped)
  })

  it('groups more than sixteen digits in fours instead of truncating', () => {
    expect(groupCardNumber('42424242424242424')).toBe('4242 4242 4242 4242 4')
  })

  it('tolerates input that already carries groups or junk', () => {
    expect(groupCardNumber('4242 4242 4242 1111')).toBe('4242 4242 4242 1111')
    expect(groupCardNumber('4242-4242 4242/1111x')).toBe('4242 4242 4242 1111')
  })

  it('never emits a trailing space while typing', () => {
    for (const digits of ['4242', '42424242', '424242424242', '4242424242421111']) {
      expect(groupCardNumber(digits)).not.toMatch(/\s$/u)
    }
  })
})
