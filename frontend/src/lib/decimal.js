/**
 * Exact decimal arithmetic for amounts the browser has to combine, such as spreading a
 * payment across invoices. Amounts become whole numbers of the smallest unit (paise, cents)
 * held as BigInt, so nothing is ever rounded by floating point. The server re-checks every
 * figure; this only helps fill in the form.
 */
const DECIMAL = /^-?\d+(\.\d+)?$/

/** "1061.99" with 2 places becomes 106199n. Returns null for text that is not a plain number. */
export function toUnits(text, places) {
  const value = String(text ?? '').trim()
  if (!DECIMAL.test(value)) return null
  const negative = value.startsWith('-')
  const [whole, fraction = ''] = value.replace('-', '').split('.')
  if (fraction.length > places && /[1-9]/.test(fraction.slice(places))) return null
  const units = BigInt(whole + fraction.slice(0, places).padEnd(places, '0'))
  return negative ? -units : units
}

/** 106199n with 2 places becomes "1061.99". */
export function fromUnits(units, places) {
  const negative = units < 0n
  const digits = (negative ? -units : units).toString().padStart(places + 1, '0')
  const text = places === 0 ? digits : `${digits.slice(0, -places)}.${digits.slice(-places)}`
  return negative ? `-${text}` : text
}

/** Decimal places of a currency's smallest unit, as the server uses them. */
export function minorUnits(currency) {
  return new Intl.NumberFormat('en', { style: 'currency', currency }).resolvedOptions().maximumFractionDigits
}

/**
 * Spreads an amount over balances in order (oldest invoice first), paying each in full until
 * the money runs out. Returns one amount per balance, as strings.
 */
export function spread(amount, balances, places) {
  let left = toUnits(amount, places) ?? 0n
  return balances.map((balance) => {
    const owed = toUnits(balance, places) ?? 0n
    const part = left < owed ? left : owed
    left -= part
    return part > 0n ? fromUnits(part, places) : ''
  })
}

export function sum(amounts, places) {
  return amounts.reduce((total, a) => total + (toUnits(a, places) ?? 0n), 0n)
}
