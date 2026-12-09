import { cp, mkdir } from 'node:fs/promises'

const assets = new URL('../public/pdf-assets/', import.meta.url)
const packageRoot = new URL('../node_modules/pdfjs-dist/', import.meta.url)
await mkdir(assets, { recursive: true })
for (const directory of ['cmaps', 'standard_fonts', 'wasm', 'iccs']) {
  await cp(new URL(directory, packageRoot), new URL(directory, assets), { recursive: true })
}
await cp(new URL('LICENSE', packageRoot), new URL('LICENSE', assets))
