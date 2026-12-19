export interface InventoryProfile {
  manufacturer: string
  packageType: string
  parameters: { name: string; value: string; unit: string }[]
  name: string
  model: string
  category: string
  specification: string
  storageLocation: string
  minimumQuantity: number | null
}

export interface InventoryItem extends InventoryProfile {
  id: string
  quantity: number
}

export function requestKey() {
  const bytes = crypto.getRandomValues(new Uint8Array(16))
  const hex = Array.from(bytes, byte => byte.toString(16).padStart(2, '0')).join('')
  return [hex.slice(0, 8), hex.slice(8, 12), hex.slice(12, 16), hex.slice(16, 20), hex.slice(20)].join('-')
}
