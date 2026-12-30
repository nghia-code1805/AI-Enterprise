/** Báo giá so với một ngày: chưa tới ngày báo giá, còn hiệu lực, hay đã hết. Không ghi ngày hết hiệu lực là còn mãi. */
export function validityOn(
  { docDate, validUntil }: { docDate: string; validUntil: string | null },
  day: string,
): 'EARLY' | 'VALID' | 'EXPIRED' {
  if (day < docDate) {
    return 'EARLY';
  }
  return validUntil !== null && day > validUntil ? 'EXPIRED' : 'VALID';
}
