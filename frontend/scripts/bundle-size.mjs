import { existsSync, readFileSync, statSync } from 'node:fs'
import { gzipSync } from 'node:zlib'
import { dirname, join, posix, resolve, sep } from 'node:path'

/**
 * Measurement logic for the first-page bundle budget (N5 of #260, issue #321): everything is a
 * pure function over a built `dist` directory so `scripts/bundle-size.test.mjs` can exercise the
 * chunk selection with fixtures, while `check-bundle-size.mjs` only wires it to thresholds,
 * console output and the build exit code.
 */

/**
 * Finds the entry chunk referenced by the built `index.html` as `<script type="module">` and
 * returns its path relative to `distDir`, or `null` when the build output is missing.
 */
export function findEntryChunk(distDir) {
  const indexPath = join(distDir, 'index.html')
  if (!existsSync(indexPath)) {
    return null
  }
  const html = readFileSync(indexPath, 'utf8')
  const match = /<script[^>]*\btype=["']module["'][^>]*\bsrc=["']([^"']+)["'][^>]*>/i.exec(html)
    ?? /<script[^>]*\bsrc=["']([^"']+)["'][^>]*\btype=["']module["'][^>]*>/i.exec(html)
  if (match === null) {
    return null
  }
  return normalizeDistPath(distDir, match[1])
}

/** Turns a site-absolute or relative URL from index.html into a dist-relative fs path. */
function normalizeDistPath(distDir, url) {
  const withoutQuery = url.split('?')[0].split('#')[0]
  const relative = withoutQuery.startsWith('/') ? withoutQuery.slice(1) : posix.normalize(withoutQuery)
  const absolute = resolve(distDir, relative)
  const relativeToDist = absolute.startsWith(resolve(distDir) + sep)
    ? absolute.slice(resolve(distDir).length + 1)
    : absolute
  return relativeToDist.split(sep).join('/')
}

/**
 * Collects the static import specifiers of a minified chunk. Rollup emits every static import at
 * the top of a chunk as `import ... from"..."`, `import"..."`, `export ... from"..."`, and the
 * lazy chunks are reached through `import("...")` calls instead. A static import never contains
 * parentheses between the `import`/`export` keyword and its quoted specifier, while the dynamic
 * form `import("./chunk.js")`, `import.meta.resolve("...")` and plain string literals do, so
 * forbidding quotes and parentheses in that gap separates the two reliably.
 */
export function extractStaticImportSpecifiers(code) {
  const specifierPattern = /\b(?:import|export)\b([^'"()]*)["']([^"']+)["']/g
  const specifiers = new Set()
  for (const match of code.matchAll(specifierPattern)) {
    const between = match[1]
    const specifier = match[2]
    const isReexport = /\bfrom\b\s*$/.test(between)
    const isBareStatic = between === '' || /^\s*$/.test(between)
    if ((isReexport || isBareStatic) && specifier.startsWith('./')) {
      specifiers.add(specifier)
    }
  }
  return [...specifiers]
}

/**
 * Breadth-first closure of every chunk the entry statically imports, transitively. Paths are
 * returned relative to `distDir`, sorted, `.js` files only; a specifier that does not resolve to
 * a file inside `dist` (css or font assets are emitted next to the chunks) is not followed.
 */
export function collectEagerChunkPaths(distDir) {
  const entry = findEntryChunk(distDir)
  if (entry === null) {
    return []
  }
  const eager = new Set([entry])
  const queue = [entry]
  while (queue.length > 0) {
    const current = queue.shift()
    const currentAbsolute = join(distDir, current)
    if (!existsSync(currentAbsolute)) {
      continue
    }
    const baseDir = dirname(currentAbsolute)
    for (const specifier of extractStaticImportSpecifiers(readFileSync(currentAbsolute, 'utf8'))) {
      const targetAbsolute = resolve(baseDir, specifier)
      if (!targetAbsolute.startsWith(resolve(distDir) + sep) || !isFile(targetAbsolute) || !targetAbsolute.endsWith('.js')) {
        continue
      }
      const targetRelative = targetAbsolute.slice(resolve(distDir).length + 1).split(sep).join('/')
      if (!eager.has(targetRelative)) {
        eager.add(targetRelative)
        queue.push(targetRelative)
      }
    }
  }
  return [...eager].sort()
}

function isFile(absolutePath) {
  return existsSync(absolutePath) && statSync(absolutePath).isFile()
}

/** Gzips a file and returns the compressed byte count (default zlib level, like a default nginx gzip). */
export function gzippedSizeBytes(absolutePath) {
  return gzipSync(readFileSync(absolutePath)).length
}

/** Per-chunk gzipped sizes plus the total for the first-page (eager) chunk closure. */
export function measureFirstPageChunks(distDir) {
  const chunks = collectEagerChunkPaths(distDir).map((path) => ({
    path,
    gzipBytes: gzippedSizeBytes(join(distDir, path)),
  }))
  const totalBytes = chunks.reduce((sum, chunk) => sum + chunk.gzipBytes, 0)
  return { chunks, totalBytes }
}

export function kib(bytes) {
  return bytes / 1024
}

/** The single budget comparison, kept pure so the negative case can be tested with any threshold. */
export function isWithinBudget(totalBytes, maxKib) {
  return kib(totalBytes) <= maxKib
}
