/** CSS pixel edge length shared by the SSR snapshot and both browser views. */
export function categoryIconSize(value: unknown): number {
  return typeof value === 'number' && Number.isInteger(value)
    ? Math.max(24, Math.min(80, value)) : 56
}

// Both the public bootstrap and the category tree use these display defaults.
// Preserve NULL (the historical proportional mask) separately from an explicit 0px.
export const categoryRadiusEnabled = (value:unknown) => value !== false && value !== 0
export const categoryRadiusPixels = (value:unknown) =>
  typeof value === 'number' && Number.isInteger(value) && value >= 0 && value <= 50 ? value : null

export function categoryBorderRadius(enabled:unknown, pixels:unknown) {
  if (!categoryRadiusEnabled(enabled)) return '0px'
  const px = categoryRadiusPixels(pixels)
  return px === null ? '22%' : px + 'px'
}
