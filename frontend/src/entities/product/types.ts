export interface Variant { id: number; sku: string; color: string; price: number; available: number }
export interface Product { id: number; name: string; category: string; type: string; tone: string; label: string; images?: string[]; imageFocus?:Record<string,number>; imageUrl?: string | null; attributeValues?: Record<string,string>; attributes: Record<string,string>; variants: Variant[] }
