import { promisify } from 'node:util'
import { brotliCompress, constants, gzip } from 'node:zlib'

const gz = promisify(gzip), br = promisify(brotliCompress)

// Emit companions only for built code, never for instance-config.js or other
// mutable public files. Serving/negotiation belongs to the hosting layer.
export function precompress() {
  return {
    name: 'delta:precompress',
    apply: 'build',
    generateBundle: {
      order: 'post',
      async handler(_, bundle) {
        // Brotli allocates native memory outside the V8 heap. Bound live encoders,
        // not just libuv threads, on small build hosts.
        const assets = Object.values(bundle).filter(a => /\.(?:js|css)$/.test(a.fileName))[Symbol.iterator]()
        const compress = async () => {
          for (const asset of assets) {
            const data = asset.type === 'chunk' ? asset.code : asset.source
            const [gzipBytes, brotliBytes] = await Promise.all([
              gz(data, { level: 9 }),
              br(data, { params: { [constants.BROTLI_PARAM_QUALITY]: 9 } })
            ])
            this.emitFile({ type: 'asset', fileName: asset.fileName + '.gz', source: gzipBytes })
            this.emitFile({ type: 'asset', fileName: asset.fileName + '.br', source: brotliBytes })
          }
        }
        await Promise.all([compress(), compress()])
      }
    }
  }
}
