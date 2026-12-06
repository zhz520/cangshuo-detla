import { positiveId, request } from '../../integrations/http'

export interface ProductAddon {
  id: number | string
  name: string
  price: number | string
  description?: string
  sortOrder?: number
}

export async function getProductAddons(productId: string | number, signal?: AbortSignal): Promise<ProductAddon[]> {
  try {
    const rows = await request<ProductAddon[]>('/app/product/' + positiveId(productId) + '/addons', { signal })
    return Array.isArray(rows) ? rows : []
  } catch {
    return []
  }
}

export function parseAddonQuery(raw: unknown): string[] {
  if (typeof raw !== 'string' || !raw.trim()) return []
  const seen = new Set<string>()
  for (const part of raw.split(',')) {
    const trimmed = part.trim()
    if (/^[1-9]\d{0,18}$/.test(trimmed)) seen.add(trimmed)
    if (seen.size >= 20) break
  }
  return [...seen]
}
