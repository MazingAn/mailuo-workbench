/** Display-only arithmetic. These values never replace the contract's payment terms. */
export function referencePaymentAmount(amount: string | null, percent?: string): string | undefined {
  if (!amount || !percent || !/^\d{1,24}(?:\.\d{1,4})?$/.test(amount) || !/^\d{1,3}(?:\.\d{1,6})?$/.test(percent)
    || Number(percent) > 100) return undefined
  const [whole, fraction = ''] = amount.split('.')
  const [rate, decimals = ''] = percent.split('.')
  const numerator = BigInt(whole + fraction) * BigInt(rate + decimals) * 100n
  const denominator = 10n ** BigInt(fraction.length + decimals.length) * 100n
  const cents = (numerator + denominator / 2n) / denominator
  const major = (cents / 100n).toString().replace(/\B(?=(\d{3})+(?!\d))/g, ',')
  const minor = (cents % 100n).toString().padStart(2, '0')
  return major + (minor === '00' ? '' : '.' + minor)
}

export const contractCurrencies = [
  { value: 'CNY', label: '人民币', symbol: '¥' }, { value: 'USD', label: '美元', symbol: '$' },
  { value: 'EUR', label: '欧元', symbol: '€' }, { value: 'GBP', label: '英镑', symbol: '£' },
  { value: 'JPY', label: '日元', symbol: '¥' }, { value: 'HKD', label: '港元', symbol: 'HK$' },
]
export const currencySymbol = (code: string | null) => contractCurrencies.find(item => item.value === code)?.symbol || code || ''

export function formatContractAmount(amount: string | null) {
  if (!amount) return null
  const [whole, fraction] = amount.split('.')
  return whole.replace(/\B(?=(\d{3})+(?!\d))/g, ',') + (fraction === undefined ? '' : '.' + fraction)
}
