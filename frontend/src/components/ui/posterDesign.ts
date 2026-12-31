/**
 * Deterministic poster art for `EventPoster` (issue #280, req 3.1-3.3 of #260).
 *
 * A poster is pure function of `eventId` + `name` + `size`: an FNV-1a hash picks the composition
 * and the colour set, and a seeded generator lays out the shapes, so the same event always gets
 * the same poster in every browser and nothing is ever downloaded (3.1). Ids that differ by one
 * character hash to unrelated values, which is what keeps neighbours in a list apart (3.2) - and
 * because the shapes are seeded from the same hash, two events sharing a composition *and* a
 * colour set still look different.
 *
 * The colour values live here, next to the code that hashes them, instead of in a component's
 * `<style>` block: they are generated artwork content, not app chrome, and keeping them as data is
 * what makes the composition testable (see the contrast assertions in `EventPoster.test.ts`). They
 * reuse the hues of `styles/tokens.css` so posters read as part of the same design.
 */

export type PosterSize = 'hero' | 'card' | 'thumbnail'

export type PosterVariant =
  | 'rings'
  | 'arcs'
  | 'stripes'
  | 'dots'
  | 'peaks'
  | 'orbit'
  | 'tiles'
  | 'waves'

export interface PosterPalette {
  readonly name: string
  readonly background: string
  readonly ink: string
  readonly accent: string
  readonly highlight: string
  readonly text: string
}

/** One generated brush stroke; everything is a `<path>` so the template stays trivial. */
export interface PosterShape {
  readonly d: string
  readonly fill: string
  readonly stroke: string
  readonly strokeWidth: number
  readonly opacity: number
}

export interface PosterGeometry {
  readonly width: number
  readonly height: number
  readonly pad: number
  readonly textSize: number
  readonly lineHeight: number
  readonly maxLines: number
}

export interface PosterDesign {
  readonly variant: PosterVariant
  readonly palette: PosterPalette
  readonly geometry: PosterGeometry
  readonly shapes: readonly PosterShape[]
  readonly nameLines: readonly string[]
  readonly textX: number
  readonly firstBaseline: number
  readonly viewBox: string
}

export const POSTER_VARIANTS: readonly PosterVariant[] = [
  'rings',
  'arcs',
  'stripes',
  'dots',
  'peaks',
  'orbit',
  'tiles',
  'waves',
]

export const POSTER_PALETTES: readonly PosterPalette[] = [
  {
    name: 'paper',
    background: '#F3EFE4',
    ink: '#1B2D31',
    accent: '#FFB238',
    highlight: '#5FD39A',
    text: '#0B1416',
  },
  {
    name: 'midnight',
    background: '#0B1416',
    ink: '#6B888C',
    accent: '#FFB238',
    highlight: '#F3EFE4',
    text: '#F3EFE4',
  },
  {
    name: 'teal',
    background: '#12343A',
    ink: '#A3B3B3',
    accent: '#FFB238',
    highlight: '#5FD39A',
    text: '#F3EFE4',
  },
  {
    name: 'amber',
    background: '#FFB238',
    ink: '#1B2D31',
    accent: '#12343A',
    highlight: '#F3EFE4',
    text: '#0B1416',
  },
  {
    name: 'ember',
    background: '#3A1220',
    ink: '#A3B3B3',
    accent: '#FF8A80',
    highlight: '#FFB238',
    text: '#F3EFE4',
  },
  {
    name: 'moss',
    background: '#1E2B14',
    ink: '#A3B3B3',
    accent: '#FFB238',
    highlight: '#5FD39A',
    text: '#F3EFE4',
  },
  {
    name: 'indigo',
    background: '#16213E',
    ink: '#6B888C',
    accent: '#FF8A80',
    highlight: '#FFB238',
    text: '#F3EFE4',
  },
  {
    name: 'wine',
    background: '#2A0F1C',
    ink: '#A3B3B3',
    accent: '#5FD39A',
    highlight: '#FFB238',
    text: '#F3EFE4',
  },
]

export const POSTER_GEOMETRY: Record<PosterSize, PosterGeometry> = {
  hero: { width: 320, height: 128, pad: 16, textSize: 20, lineHeight: 24, maxLines: 2 },
  card: { width: 320, height: 200, pad: 18, textSize: 18, lineHeight: 22, maxLines: 3 },
  thumbnail: { width: 128, height: 128, pad: 10, textSize: 0, lineHeight: 0, maxLines: 0 },
}

type Random = () => number

function hash(value: string): number {
  let h = 0x811c9dc5
  for (let index = 0; index < value.length; index += 1) {
    h ^= value.charCodeAt(index)
    h = Math.imul(h, 0x01000193) >>> 0
  }
  return h >>> 0
}

function seeded(seed: number): Random {
  let state = seed >>> 0
  return () => {
    state = (state + 0x6d2b79f5) >>> 0
    let t = Math.imul(state ^ (state >>> 15), 1 | state)
    t = (t + Math.imul(t ^ (t >>> 7), 61 | t)) ^ t
    return ((t ^ (t >>> 14)) >>> 0) / 4294967296
  }
}

function round(value: number): number {
  return Math.round(value * 10) / 10
}

function channel(value: number): number {
  const c = value / 255
  return c <= 0.03928 ? c / 12.92 : Math.pow((c + 0.055) / 1.055, 2.4)
}

/** WCAG relative luminance of a `#rrggbb` colour; used to keep poster text readable. */
export function relativeLuminance(hex: string): number {
  const digits = hex.replace('#', '')
  const r = channel(Number.parseInt(digits.slice(0, 2), 16))
  const g = channel(Number.parseInt(digits.slice(2, 4), 16))
  const b = channel(Number.parseInt(digits.slice(4, 6), 16))
  return 0.2126 * r + 0.7152 * g + 0.0722 * b
}

/** WCAG 2 contrast ratio between two `#rrggbb` colours (1..21). */
export function contrastRatio(a: string, b: string): number {
  const first = relativeLuminance(a)
  const second = relativeLuminance(b)
  const lighter = Math.max(first, second)
  const darker = Math.min(first, second)
  return (lighter + 0.05) / (darker + 0.05)
}

function circle(cx: number, cy: number, radius: number): string {
  const startX = round(cx - radius)
  const diameter = round(radius * 2)
  return `M ${startX} ${round(cy)} a ${round(radius)} ${round(radius)} 0 1 0 ${diameter} 0 a ${round(radius)} ${round(radius)} 0 1 0 ${round(-diameter)} 0`
}

function shape(d: string, palette: PosterPalette, kind: 'ink' | 'accent' | 'highlight', filled: boolean, strokeWidth: number, opacity: number): PosterShape {
  const color = palette[kind]
  return {
    d,
    fill: filled ? color : 'none',
    stroke: filled ? 'none' : color,
    strokeWidth,
    opacity,
  }
}

function pick<T>(items: readonly T[], random: Random): T {
  return items[Math.floor(random() * items.length) % items.length] ?? items[0]!
}

function between(random: Random, min: number, max: number): number {
  return min + random() * (max - min)
}

function rings(palette: PosterPalette, geometry: PosterGeometry, random: Random): PosterShape[] {
  const { width, height } = geometry
  const cx = round(between(random, width * 0.25, width * 0.75))
  const cy = round(between(random, height * 0.25, height * 0.75))
  const kinds: readonly ('ink' | 'accent' | 'highlight')[] = ['accent', 'highlight', 'ink']
  const count = Math.round(between(random, 4, 6))
  const shapes: PosterShape[] = []
  for (let index = 0; index < count; index += 1) {
    const radius = between(random, 6, 12) + index * between(random, 12, 20)
    shapes.push(
      shape(
        circle(cx, cy, round(radius)),
        palette,
        kinds[index % kinds.length]!,
        index === count - 1,
        round(between(random, 2, 8)),
        round(between(random, 0.4, 0.95)),
      ),
    )
  }
  return shapes
}

const BEZIER_KAPPA = 0.5523

function arcs(palette: PosterPalette, geometry: PosterGeometry, random: Random): PosterShape[] {
  const { width, height } = geometry
  const corners: readonly { readonly x: number; readonly y: number; readonly sx: number; readonly sy: number }[] = [
    { x: 0, y: 0, sx: 1, sy: 1 },
    { x: width, y: 0, sx: -1, sy: 1 },
    { x: width, y: height, sx: -1, sy: -1 },
    { x: 0, y: height, sx: 1, sy: -1 },
  ]
  const corner = corners[Math.floor(random() * corners.length)]!
  const kinds: readonly ('ink' | 'accent' | 'highlight')[] = ['accent', 'ink', 'highlight']
  const shapes: PosterShape[] = []
  let radius = between(random, 20, 40)
  for (let index = 0; index < 6; index += 1) {
    const k = round(radius * BEZIER_KAPPA)
    const d =
      `M ${round(corner.x)} ${round(corner.y + corner.sy * radius)}` +
      ` C ${round(corner.x + corner.sx * k)} ${round(corner.y + corner.sy * radius)}` +
      ` ${round(corner.x + corner.sx * radius)} ${round(corner.y + corner.sy * k)}` +
      ` ${round(corner.x + corner.sx * radius)} ${round(corner.y)}`
    shapes.push(
      shape(
        d,
        palette,
        kinds[index % kinds.length]!,
        false,
        round(between(random, 3, 9)),
        round(between(random, 0.35, 0.9)),
      ),
    )
    radius += between(random, 18, 30)
  }
  return shapes
}

function stripes(palette: PosterPalette, geometry: PosterGeometry, random: Random): PosterShape[] {
  const { width, height } = geometry
  const step = between(random, 12, 26)
  const slant = between(random, 0.6, 1.4)
  const kinds: readonly ('ink' | 'accent' | 'highlight')[] = ['ink', 'accent', 'highlight']
  const shapes: PosterShape[] = []
  let index = 0
  for (let start = -height; start < width; start += step) {
    shapes.push(
      shape(
        `M ${round(start)} ${height} L ${round(start + height * slant)} 0`,
        palette,
        kinds[index % kinds.length]!,
        false,
        round(between(random, 2, 7)),
        round(between(random, 0.3, 0.85)),
      ),
    )
    index += 1
  }
  return shapes
}

function dots(palette: PosterPalette, geometry: PosterGeometry, random: Random): PosterShape[] {
  const { width, height } = geometry
  const density = Math.sqrt((width * height) / 96)
  const gap = Math.max(between(random, 18, 28), density)
  const base = between(random, 1.6, 4)
  const kinds: readonly ('ink' | 'accent' | 'highlight')[] = ['accent', 'ink', 'highlight']
  const shapes: PosterShape[] = []
  let index = 0
  for (let y = gap / 2; y < height; y += gap) {
    for (let x = gap / 2; x < width; x += gap) {
      shapes.push(
        shape(
          circle(round(x), round(y), round(base * (0.6 + ((index % 3) * 0.35)))),
          palette,
          kinds[index % kinds.length]!,
          true,
          0,
          round(between(random, 0.45, 0.95)),
        ),
      )
      index += 1
    }
  }
  return shapes
}

function peaks(palette: PosterPalette, geometry: PosterGeometry, random: Random): PosterShape[] {
  const { width, height } = geometry
  const kinds: readonly ('ink' | 'accent' | 'highlight')[] = ['ink', 'accent', 'highlight']
  const shapes: PosterShape[] = []
  for (let layer = 0; layer < 3; layer += 1) {
    const baseY = height * (0.55 + layer * 0.16)
    const steps = Math.round(between(random, 3, 6))
    const span = width / steps
    let d = `M 0 ${height}`
    for (let step = 0; step <= steps; step += 1) {
      const x = round(step * span)
      const y = round(step % 2 === 0 ? baseY : baseY - between(random, 12, 30) - layer * 4)
      d += ` L ${x} ${y}`
    }
    d += ` L ${width} ${height} Z`
    shapes.push(
      shape(d, palette, kinds[layer % kinds.length]!, true, 0, round(between(random, 0.25, 0.6))),
    )
  }
  return shapes
}

function orbit(palette: PosterPalette, geometry: PosterGeometry, random: Random): PosterShape[] {
  const { width, height } = geometry
  const cx = round(width / 2)
  const cy = round(height / 2)
  const radius = Math.min(width, height) * between(random, 0.2, 0.32)
  const shapes: PosterShape[] = [
    shape(circle(cx, cy, round(radius * between(random, 0.4, 0.65))), palette, 'accent', true, 0, round(between(random, 0.7, 1))),
    shape(circle(cx, cy, round(radius)), palette, 'highlight', false, round(between(random, 2, 5)), round(between(random, 0.5, 0.9))),
    shape(circle(cx, cy, round(radius * between(random, 1.3, 1.8))), palette, 'ink', false, round(between(random, 1, 3)), round(between(random, 0.35, 0.7))),
  ]
  const satellites = Math.round(between(random, 2, 4))
  for (let index = 0; index < satellites; index += 1) {
    const angle = random() * Math.PI * 2
    const distance = radius * between(random, 1.1, 1.7)
    shapes.push(
      shape(
        circle(round(cx + Math.cos(angle) * distance), round(cy + Math.sin(angle) * distance), round(between(random, 3, 7))),
        palette,
        pick(['accent', 'highlight'] as const, random),
        true,
        0,
        round(between(random, 0.6, 1)),
      ),
    )
  }
  return shapes
}

function tiles(palette: PosterPalette, geometry: PosterGeometry, random: Random): PosterShape[] {
  const { width, height } = geometry
  const columns = Math.round(between(random, 3, 5))
  const rows = Math.max(2, Math.round(columns * (height / width)))
  const cellW = width / columns
  const cellH = height / rows
  const inset = between(random, 2, 6)
  const kinds: readonly ('ink' | 'accent' | 'highlight')[] = ['accent', 'ink', 'highlight']
  const shapes: PosterShape[] = []
  for (let row = 0; row < rows; row += 1) {
    for (let column = 0; column < columns; column += 1) {
      if (row + column > 0 && random() < 0.3) {
        continue
      }
      const x = round(column * cellW + inset)
      const y = round(row * cellH + inset)
      const w = round(cellW - inset * 2)
      const h = round(cellH - inset * 2)
      const filled = random() < 0.6
      shapes.push(
        shape(
          `M ${x} ${y} H ${round(x + w)} V ${round(y + h)} H ${x} Z`,
          palette,
          kinds[(row + column) % kinds.length]!,
          filled,
          round(between(random, 1, 3)),
          round(between(random, 0.3, 0.9)),
        ),
      )
    }
  }
  return shapes
}

function waves(palette: PosterPalette, geometry: PosterGeometry, random: Random): PosterShape[] {
  const { width, height } = geometry
  const kinds: readonly ('ink' | 'accent' | 'highlight')[] = ['accent', 'highlight', 'ink']
  const shapes: PosterShape[] = []
  const lines = Math.round(between(random, 3, 5))
  for (let index = 0; index < lines; index += 1) {
    const y = round(height * ((index + 0.5) / lines))
    const amplitude = between(random, 6, 16)
    const segments = Math.round(between(random, 2, 4))
    const span = width / segments
    let d = `M 0 ${y}`
    for (let segment = 0; segment < segments; segment += 1) {
      const x1 = round(segment * span + span / 2)
      const x2 = round((segment + 1) * span)
      const direction = segment % 2 === 0 ? -1 : 1
      d += ` C ${x1} ${round(y + direction * amplitude * 2)} ${x1} ${round(y - direction * amplitude * 2)} ${x2} ${y}`
    }
    shapes.push(
      shape(d, palette, kinds[index % kinds.length]!, false, round(between(random, 3, 8)), round(between(random, 0.4, 0.9))),
    )
  }
  return shapes
}

const COMPOSITIONS: Record<PosterVariant, (palette: PosterPalette, geometry: PosterGeometry, random: Random) => PosterShape[]> = {
  rings,
  arcs,
  stripes,
  dots,
  peaks,
  orbit,
  tiles,
  waves,
}

function wrapLines(text: string, maxChars: number): string[] {
  const lines: string[] = []
  let current = ''
  for (const token of text.split(' ')) {
    if (token === '') {
      continue
    }
    if (token.length > maxChars) {
      if (current !== '') {
        lines.push(current)
        current = ''
      }
      for (let start = 0; start < token.length; start += maxChars) {
        const piece = token.slice(start, start + maxChars)
        if (start + maxChars < token.length) {
          lines.push(piece)
        } else {
          current = piece
        }
      }
      continue
    }
    if (current === '') {
      current = token
    } else if (current.length + 1 + token.length <= maxChars) {
      current = `${current} ${token}`
    } else {
      lines.push(current)
      current = token
    }
  }
  if (current !== '') {
    lines.push(current)
  }
  return lines
}

/**
 * Lays the event name out inside the poster without measuring anything in the browser: a fixed
 * character budget per line and per poster, so even a 200-character name stays inside the clipped
 * box instead of pushing the layout around (N8).
 */
export function posterNameLines(name: string, maxChars: number, maxLines: number): readonly string[] {
  const text = name.trim().replace(/\s+/gu, ' ')
  if (maxLines <= 0 || maxChars < 3 || text === '') {
    return []
  }
  const budget = maxChars * maxLines
  let usable = text
  if (text.length > budget) {
    const cut = text.slice(0, budget - 2)
    const atWord = cut.replace(/\s+\S*$/u, '')
    usable = `${atWord.length >= maxChars ? atWord : cut}…`
  }
  const lines = wrapLines(usable, maxChars)
  if (lines.length <= maxLines) {
    return lines
  }
  const kept = lines.slice(0, maxLines)
  const last = kept[maxLines - 1] ?? ''
  if (!last.endsWith('…')) {
    kept[maxLines - 1] = `${last.slice(0, maxChars - 1)}…`
  }
  return kept
}

export function posterSize(value: string | undefined): PosterSize {
  return value === 'hero' || value === 'card' || value === 'thumbnail' ? value : 'card'
}

/** Characters that fit on one name line of a given size, decided without measuring in a browser. */
export function posterMaxChars(size: PosterSize): number {
  const geometry = POSTER_GEOMETRY[size]
  return geometry.maxLines > 0 ? Math.floor((geometry.width - geometry.pad * 2) / (geometry.textSize * 0.5)) : 0
}

export function posterDesign(eventId: string, name: string, size: PosterSize): PosterDesign {
  const key = `${eventId}|${name}`
  const variantSeed = hash(`variant|${key}`)
  const paletteSeed = hash(`palette|${key}`)
  const variant = POSTER_VARIANTS[variantSeed % POSTER_VARIANTS.length]!
  const palette = POSTER_PALETTES[paletteSeed % POSTER_PALETTES.length]!
  const geometry = POSTER_GEOMETRY[size]
  const nameLines = posterNameLines(name, posterMaxChars(size), geometry.maxLines)
  return {
    variant,
    palette,
    geometry,
    shapes: COMPOSITIONS[variant](palette, geometry, seeded(variantSeed)),
    nameLines,
    textX: geometry.pad,
    firstBaseline: nameLines.length === 0
      ? 0
      : geometry.height - geometry.pad - (nameLines.length - 1) * geometry.lineHeight,
    viewBox: `0 0 ${geometry.width} ${geometry.height}`,
  }
}
