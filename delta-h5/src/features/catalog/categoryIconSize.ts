/** CSS pixel edge length shared by the SSR snapshot and both browser views. */
export function categoryIconSize(value: unknown): number {
  return typeof value === 'number' && Number.isInteger(value)
    ? Math.max(24, Math.min(80, value)) : 56
}
