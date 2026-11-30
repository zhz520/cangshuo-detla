// Offline release gate. Sidecars served at the same URL must decode to the
// exact JS/CSS bytes included in the release tree, not a previous build.
import { readdir, readFile } from 'node:fs/promises'
import path from 'node:path'
import { pathToFileURL } from 'node:url'
import { brotliDecompressSync, gunzipSync } from 'node:zlib'

const formats = [['gz', gunzipSync], ['br', brotliDecompressSync]]
const codeAsset = /^assets\/.+\.(js|css)$/

async function inventory(root, rel = '', names = new Set()) {
  for (const entry of await readdir(path.join(root, rel), { withFileTypes: true })) {
    const name = rel ? rel + '/' + entry.name : entry.name
    if (entry.isDirectory()) await inventory(root, name, names)
    else if (entry.isFile()) names.add(name)
    else throw new Error('Unexpected non-regular entry: ' + name)
  }
  return names
}

export async function checkPrecompressed(root) {
  const names = await inventory(root)
  if (!names.has('index.html')) throw new Error('Missing index.html')
  for (const name of names) {
    if (/\.(gz|br)$/.test(name)) {
      const original = name.slice(0, -3)
      if (!codeAsset.test(original) || !names.has(original)) throw new Error('Unexpected or orphaned sidecar: ' + name)
    }
  }
  const totals = { files: 0, rawBytes: 0, gzBytes: 0, brBytes: 0 }
  for (const name of [...names].filter(n => codeAsset.test(n)).sort()) {
    const source = await readFile(path.join(root, name))
    totals.files++
    totals.rawBytes += source.length
    for (const [format, decode] of formats) {
      const sidecar = name + '.' + format
      if (!names.has(sidecar)) throw new Error('Missing ' + sidecar)
      const body = await readFile(path.join(root, sidecar))
      let decoded
      try { decoded = decode(body, { maxOutputLength: Math.max(1, source.length) }) }
      catch { throw new Error('Invalid compressed data: ' + sidecar) }
      if (!source.equals(decoded)) throw new Error('Stale sidecar: ' + sidecar)
      totals[format + 'Bytes'] += body.length
    }
  }
  if (!totals.files) throw new Error('No built JS/CSS assets')
  return totals
}

if (process.argv[1] && import.meta.url === pathToFileURL(path.resolve(process.argv[1])).href) {
  if (process.argv.length !== 3) throw new Error('Usage: node check_precompressed.mjs <built admin dist>')
  console.log(JSON.stringify(await checkPrecompressed(process.argv[2])))
}
