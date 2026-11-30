// Explicit QA locations. Importing this module does not read credentials or create output.
import { mkdirSync } from 'node:fs'
import { createRequire } from 'node:module'
import path from 'node:path'
import { pathToFileURL } from 'node:url'

export function qaPath(value, option) {
  if (!value?.trim()) throw new Error('Set ' + option + ' to a QA path (on D: for Windows)')
  const result = path.resolve(value)
  if (process.platform === 'win32' && !/^D:[\\/]/i.test(result)) throw new Error(option + ' must be on D:')
  return result
}

export function qaTemp() {
  const dir = qaPath(process.env.QA_TEMP || process.env.TMPDIR || process.env.TEMP || process.env.TMP, 'QA_TEMP')
  mkdirSync(dir, { recursive: true })
  for (const key of ['TEMP', 'TMP', 'TMPDIR']) process.env[key] = dir
  return dir
}

export function probeUrl(value, option) {
  if (!value) throw new Error('Set ' + option + ' to the authorized probe URL')
  let url
  try { url = new URL(value) } catch { throw new Error('Invalid ' + option) }
  const loopback = ['127.0.0.1', 'localhost', '[::1]'].includes(url.hostname)
  if (!(url.protocol === 'https:' || (loopback && url.protocol === 'http:')) ||
      url.username || url.password || url.search || url.hash) {
    throw new Error(option + ' requires HTTPS (or loopback HTTP), without credentials, query or fragment')
  }
  return url
}

// These admin fixtures use both the driver and expect from the same installation.
export async function browserTestKit() {
  const override = process.env.QA_PLAYWRIGHT_TEST_MODULE
  if (override) return import(path.isAbsolute(override) ? pathToFileURL(override).href : override)
  const require = createRequire(new URL('../../delta-h5/package.json', import.meta.url))
  return require('@playwright/test')
}
