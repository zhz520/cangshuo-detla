// njs in the stock Nginx image. HTTP 200 alone also accepts SPA fallback HTML.
// A verified, read-only release tree can intentionally supersede the baked image.
// In that mode compare against its manifest; the release verifier owns its trust.
import fs from 'fs'

const component = process.argv[process.argv.length - 2]
const imageManifest = process.argv[process.argv.length - 1]
const served = JSON.parse(process.env.DELTA_META)
const root = '/usr/share/nginx/html'
const mountedRelease = fs.existsSync('/proc/self/mountinfo') &&
    fs.readFileSync('/proc/self/mountinfo', 'utf8').split('\n').some(line => {
        const fields = line.split(' ')
        return fields[4] === root && fields[5].split(',').includes('ro')
    })
const expected = JSON.parse(fs.readFileSync(mountedRelease ? root + '/cangshuo-version.json' : imageManifest, 'utf8'))
if (!served || !expected || served.component !== component || expected.component !== component ||
    typeof served.version !== 'string' || !/^[0-9]+\.[0-9]+\.[0-9]+$/.test(served.version) ||
    typeof served.buildId !== 'string' || !/^[a-f0-9]{64}$/.test(served.buildId) ||
    served.version !== expected.version || served.buildId !== expected.buildId) {
    throw Error('component build identity mismatch')
}
