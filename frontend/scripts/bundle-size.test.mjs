import { mkdtempSync, mkdirSync, rmSync, writeFileSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { join } from 'node:path'
import { afterAll, beforeAll, describe, expect, it } from 'vitest'
import {
  collectEagerChunkPaths,
  extractStaticImportSpecifiers,
  findEntryChunk,
  gzippedSizeBytes,
  isWithinBudget,
  kib,
  measureFirstPageChunks,
} from './bundle-size.mjs'

function writeChunk(dirPath, name, content) {
  const full = join(dirPath, name)
  mkdirSync(join(full, '..'), { recursive: true })
  writeFileSync(full, content)
}

describe('bundle-size', () => {
  let distDir = ''

  beforeAll(() => {
    distDir = mkdtempSync(join(tmpdir(), 'bundle-size-fixture-'))
    writeChunk(distDir, 'index.html', '<!doctype html><html><head>'
      + '<link rel="modulepreload" href="/assets/vendor-1.js">'
      + '</head><body><div id="app"></div>'
      + '<script type="module" crossorigin src="/assets/index-abc123.js"></script>'
      + '</body></html>')
    writeChunk(distDir, 'assets/index-abc123.js',
      'import{v}from"./vendor-1.js";import"./side-effect.js";'
        + 'const lazy=()=>import("./lazy-view.js");console.log("import",v,lazy);')
    writeChunk(distDir, 'assets/vendor-1.js', 'export{d}from"./dep-2.js"')
    writeChunk(distDir, 'assets/dep-2.js', 'const d=1;import"./dep-2.js";export{d}')
    writeChunk(distDir, 'assets/side-effect.js', 'const s="import.meta.resolve(\\"./fake.js\\")";export{s}')
    writeChunk(distDir, 'assets/lazy-view.js', 'export const lazyView="x".repeat(4096)')
    writeChunk(distDir, 'assets/index-styles.css', ':root{--x:1}')
  })

  afterAll(() => {
    rmSync(distDir, { recursive: true, force: true })
  })

  describe('extractStaticImportSpecifiers', () => {
    it('follows static imports and re-exports but not dynamic ones', () => {
      const code = 'import{v}from"./vendor-1.js";import"./side-effect.js";'
        + 'export{d}from"./dep-2.js";const l=import("./lazy.js");'
        + 'const r=import.meta.resolve("./resolved.js");'
        + 'if(x==="import"){y("./not-a-module.js")}'
      expect(extractStaticImportSpecifiers(code).sort()).toEqual([
        './dep-2.js',
        './side-effect.js',
        './vendor-1.js',
      ])
    })

    it('ignores specifiers that are not relative chunks', () => {
      expect(extractStaticImportSpecifiers('import {x} from "some-bare-dep"')).toEqual([])
    })
  })

  describe('findEntryChunk', () => {
    it('reads the module script of the built index.html', () => {
      expect(findEntryChunk(distDir)).toBe('assets/index-abc123.js')
    })

    it('returns null when there is no build output', () => {
      expect(findEntryChunk(join(distDir, 'does-not-exist'))).toBeNull()
    })
  })

  describe('collectEagerChunkPaths', () => {
    it('counts the entry plus transitively eager chunks only', () => {
      expect(collectEagerChunkPaths(distDir)).toEqual([
        'assets/dep-2.js',
        'assets/index-abc123.js',
        'assets/side-effect.js',
        'assets/vendor-1.js',
      ])
    })
  })

  describe('measureFirstPageChunks', () => {
    it('gzips every counted chunk and totals them', () => {
      const { chunks, totalBytes } = measureFirstPageChunks(distDir)
      const expected = chunks.reduce(
        (sum, chunk) => sum + gzippedSizeBytes(join(distDir, chunk.path)),
        0,
      )
      expect(chunks.length).toBe(4)
      expect(chunks.every((chunk) => chunk.gzipBytes > 0)).toBe(true)
      expect(totalBytes).toBe(expected)
    })
  })

  describe('isWithinBudget', () => {
    it('passes when the measured total is under the threshold', () => {
      const { totalBytes } = measureFirstPageChunks(distDir)
      expect(isWithinBudget(totalBytes, 150)).toBe(true)
    })

    it('fails when the threshold is set below the measured total (negative case)', () => {
      const { totalBytes } = measureFirstPageChunks(distDir)
      const measuredKib = kib(totalBytes)
      expect(measuredKib).toBeGreaterThan(0)
      expect(isWithinBudget(totalBytes, measuredKib / 2)).toBe(false)
      expect(isWithinBudget(totalBytes, measuredKib)).toBe(true)
    })
  })
})
