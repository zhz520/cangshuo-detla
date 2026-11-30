/** Presentation only. Checkout validates and reconciles its own authoritative quote. */
export function displayPrice(value:unknown) {
  const match=/^(\d+)(?:\.(\d{1,2}))?$/.exec(String(value??''))
  return match ? match[1]+'.'+(match[2]??'').padEnd(2,'0') : ''
}
