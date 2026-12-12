import { describe, expect, it } from 'vitest'

import { fromUnits, minorUnits, spread, sum, toUnits } from './decimal.js'

describe('exact decimals', () => {
  it('converts without floating point', () => {
    expect(toUnits('1061.99', 2)).toBe(106199n)
    expect(toUnits('0.1', 2) + toUnits('0.2', 2)).toBe(30n)
    expect(fromUnits(30n, 2)).toBe('0.30')
    expect(fromUnits(5n, 2)).toBe('0.05')
    expect(fromUnits(1001n, 0)).toBe('1001')
    expect(toUnits('1.230', 2)).toBe(123n)
  })

  it('rejects text that is not a plain amount, or has more precision than the currency', () => {
    expect(toUnits('1e3', 2)).toBeNull()
    expect(toUnits('12.345', 2)).toBeNull()
    expect(toUnits('', 2)).toBeNull()
  })

  it('spreads a payment over invoices, oldest first', () => {
    expect(spread('1500', ['1000.00', '800.00', '300.00'], 2)).toEqual(['1000.00', '500.00', ''])
    expect(spread('5000', ['1000.00', '800.00'], 2)).toEqual(['1000.00', '800.00'])
    expect(sum(['0.10', '0.20', ''], 2)).toBe(30n)
  })

  it('knows each currency’s decimal places', () => {
    expect(minorUnits('INR')).toBe(2)
    expect(minorUnits('JPY')).toBe(0)
  })
})
