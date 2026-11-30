import { createHash } from 'node:crypto'
import { constants, readFileSync } from 'node:fs'
import { copyFile, link, readFile } from 'node:fs/promises'
import { join } from 'node:path'
import type { Plugin } from 'vite'

// Already-published immutable JPEG URLs. Never derive a *new* legacy URL if
// someone accidentally replaces an original. New artwork goes in the WebP.
const legacy = {
  beichen: '0fc230e809d8c0ec',
  xinghe: '5aa979f48cce6c39',
  yeyu: 'a8f85bdab705ba46',
  zero: '7ffe9309a8c610bf',
}
const revision = (bytes: Buffer) => createHash('sha256').update(bytes).digest('hex').slice(0, 16)

// Both names must work on a plain static host, without rewrite rules or
// symlinks. Link *within dist*, not to the source tree. Exports to filesystems
// without hard links materialize the same JPEG under both names.
async function aliasJpeg(original: string, alias: string) {
  try {
    await link(original, alias)
  } catch (error) {
    const { code } = error as NodeJS.ErrnoException
    if (code === 'EEXIST' && (await readFile(original)).equals(await readFile(alias))) return
    if (!['EPERM', 'ENOTSUP', 'EOPNOTSUPP', 'EXDEV', 'ENOSYS', 'EMLINK'].includes(code ?? '')) throw error
    await copyFile(original, alias, constants.COPYFILE_EXCL)
  }
}

export function bundledAvatars(): Plugin {
  const images = new URL('../public/static/images/', import.meta.url)
  const aliases = new Map<string, string>()
  const urls: Record<string, string> = {}
  for (const [name, hash] of Object.entries(legacy)) {
    const stem = 'demo-player-' + name
    if (revision(readFileSync(new URL(stem + '.jpg', images))) !== hash)
      throw new Error('Published avatar JPEG changed: ' + stem)
    const original = '/static/images/' + stem
    aliases.set('/assets/' + stem + '.' + hash + '.jpg', original + '.jpg')
    const webp = original + '.webp'
    urls[webp] = webp + '?v=' + revision(readFileSync(new URL(stem + '.webp', images)))
  }
  return {
    name: 'bundled-avatars',
    config: () => ({ define: { __BUNDLED_AVATARS__: JSON.stringify(urls) } }),
    configureServer(server) {
      server.middlewares.use((req, _res, next) => {
        const url = req.url ?? ''
        const path = url.split('?', 1)[0]
        const original = aliases.get(path)
        if (original) req.url = original + url.slice(path.length)
        next()
      })
    },
    async writeBundle({ dir }) {
      if (!dir) this.error('Avatar assets require a static output directory')
      for (const [alias, original] of aliases) await aliasJpeg(join(dir, original), join(dir, alias))
    },
  }
}
