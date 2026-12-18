// Development only. Use the Vite server on localhost with public manufacturer files.
import { readDatasheet } from '../src/readDatasheet.ts'

export async function capture(files, save) {
  for (const file of files) {
    const chip = file.name.toLowerCase().match(/ina219|tmp102|ne555/)?.[0]
    if (!chip) throw new Error('Expected a TI document named after the chip')
    for (const [prefix, language] of [['', 'eng'], ['ocr-', 'eng'], ['both-', 'eng+chi_sim']]) {
      const result = await readDatasheet(file, new AbortController().signal, console.log,
        { mode: prefix ? 'force' : 'off', language, from: 3, to: 5 })
      if (prefix && result.scanned.length !== 3) throw new Error('Missing OCR pages')
      await save(prefix + chip + '.json', JSON.stringify(result))
    }
  }
}

export async function chooseSamples() {
  const files = await window.showOpenFilePicker({ multiple: true, types: [
    { description: 'Public TI samples', accept: { 'application/pdf': ['.pdf'] } },
  ] })
  const directory = await window.showDirectoryPicker({ mode: 'readwrite' })
  await capture(await Promise.all(files.map(handle => handle.getFile())), async (name, json) => {
    const handle = await directory.getFileHandle(name, { create: true })
    const writer = await handle.createWritable()
    await writer.write(json)
    await writer.close()
  })
}
