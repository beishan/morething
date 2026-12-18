import { cp, mkdir } from 'node:fs/promises'

const dest = new URL('../public/ocr/', import.meta.url)
const deps = new URL('../node_modules/', import.meta.url)
await mkdir(dest, { recursive: true })
async function copy(path, name = path.split('/').at(-1)) {
  await cp(new URL(path, deps), new URL(name, dest))
}
await copy('tesseract.js/dist/worker.min.js')
await copy('tesseract.js/dist/worker.min.js.LICENSE.txt')
await copy('tesseract.js/LICENSE.md', 'LICENSE.md')
await copy('tesseract.js-core/LICENSE', 'LICENSE-core')
for (const arch of ['', '-simd', '-relaxedsimd']) {
  await copy('tesseract.js-core/tesseract-core' + arch + '-lstm.wasm.js')
}
for (const lang of ['eng', 'chi_sim']) {
  await copy('@tesseract.js-data/' + lang + '/4.0.0_best_int/' + lang + '.traineddata.gz')
  await copy('@tesseract.js-data/' + lang + '/package.json', lang + '-notice.json')
}
