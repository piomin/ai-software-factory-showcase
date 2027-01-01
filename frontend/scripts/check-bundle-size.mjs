import { existsSync } from 'node:fs'
import { fileURLToPath } from 'node:url'
import { join } from 'node:path'
import { isWithinBudget, kib, measureFirstPageChunks } from './bundle-size.mjs'

// ---------------------------------------------------------------------------
// Single tuning block (issue #321): the budget threshold and the counted file
// set live only here. Counted set = the entry chunk referenced by
// dist/index.html plus every chunk it statically imports, transitively, `.js`
// files only; chunks reached through dynamic `import()` are excluded.
// ---------------------------------------------------------------------------
const MAX_FIRST_PAGE_KIB_GZIP = 150
const DIST_DIR = fileURLToPath(new URL('../dist', import.meta.url))
// ---------------------------------------------------------------------------

const maxKib = Number(process.env.MAX_BUNDLE_KB ?? MAX_FIRST_PAGE_KIB_GZIP)

if (!existsSync(join(DIST_DIR, 'index.html'))) {
  console.error(`[bundle-size] No build output in ${DIST_DIR} - run "npm run build" first.`)
  process.exit(1)
}

const { chunks, totalBytes } = measureFirstPageChunks(DIST_DIR)

for (const chunk of chunks) {
  console.log(`[bundle-size] ${kib(chunk.gzipBytes).toFixed(2).padStart(8)} kB gzipped  ${chunk.path}`)
}
const totalKib = kib(totalBytes)
console.log(
  `[bundle-size] first-page JavaScript: ${totalKib.toFixed(2)} kB gzipped across ${chunks.length} eager chunks ` +
    `(budget ${maxKib} kB)`,
)

if (!isWithinBudget(totalBytes, maxKib)) {
  console.error(
    `[bundle-size] FAIL: first-page JavaScript is ${totalKib.toFixed(2)} kB gzipped, ` +
      `over the ${maxKib} kB budget. Move shared code behind the existing dynamic imports in src/router.ts.`,
  )
  process.exit(1)
}
console.log('[bundle-size] PASS: first-page JavaScript is within budget.')
