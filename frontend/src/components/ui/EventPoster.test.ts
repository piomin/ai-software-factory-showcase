import { describe, expect, it } from 'vitest'
import { mount } from '@vue/test-utils'

import EventPoster from './EventPoster.vue'
import posterSource from './EventPoster.vue?raw'
import {
  POSTER_GEOMETRY,
  POSTER_PALETTES,
  POSTER_VARIANTS,
  contrastRatio,
  posterDesign,
  posterMaxChars,
} from './posterDesign'

/** Exactly 200 characters, as the requirement's worst case (N8). */
const LONG_NAME = 'Echoes after midnight on the roof '.repeat(6).slice(0, 200)

function mountPoster(props: Record<string, unknown> = {}) {
  return mount(EventPoster, { props: { eventId: '7', name: 'Neon Hours', ...props } as never })
}

describe('EventPoster', () => {
  it('draws an identical poster for the same event id and name', () => {
    const first = mountPoster().html()
    const second = mountPoster().html()

    expect(first).toBe(second)
    expect(JSON.stringify(posterDesign('7', 'Neon Hours', 'card'))).toBe(
      JSON.stringify(posterDesign('7', 'Neon Hours', 'card')),
    )
  })

  it('changes the poster when the name changes', () => {
    expect(mountPoster({ name: 'Neon Hours' }).html()).not.toBe(
      mountPoster({ name: 'Neon Hours Late Set' }).html(),
    )
  })

  it('draws differing art for every neighbour in a list of ids', () => {
    const rendered = Array.from({ length: 12 }, (_, index) =>
      mountPoster({ eventId: String(index + 1) }).html(),
    )
    expect(new Set(rendered).size).toBe(rendered.length)

    const collidingNeighbours = Array.from({ length: 199 }, (_, index) => index).filter((index) => {
      const left = posterDesign(String(index + 1), 'Neon Hours', 'card')
      const right = posterDesign(String(index + 2), 'Neon Hours', 'card')
      return (
        left.variant === right.variant &&
        left.palette.name === right.palette.name &&
        JSON.stringify(left.shapes) === JSON.stringify(right.shapes)
      )
    })
    expect(collidingNeighbours).toEqual([])
  })

  it('offers at least six compositions and six colour sets, all of them used', () => {
    const designs = Array.from({ length: 200 }, (_, index) =>
      posterDesign(String(index + 1), 'Neon Hours', 'card'),
    )
    const variants = new Set(designs.map((design) => design.variant))
    const palettes = new Set(designs.map((design) => design.palette.name))

    expect(POSTER_VARIANTS.length).toBeGreaterThanOrEqual(6)
    expect(POSTER_PALETTES.length).toBeGreaterThanOrEqual(6)
    expect(variants.size).toBeGreaterThanOrEqual(6)
    expect(palettes.size).toBeGreaterThanOrEqual(6)
    expect([...variants].every((variant) => POSTER_VARIANTS.includes(variant))).toBe(true)
  })

  it('renders hero, card and thumbnail as three distinct boxes', () => {
    const sizes = (['hero', 'card', 'thumbnail'] as const).map((size) => {
      const wrapper = mountPoster({ size })
      return {
        size,
        box: wrapper.get('svg').attributes('viewBox'),
        classes: wrapper.get('[data-testid="event-poster"]').classes(),
        nameLines: wrapper.findAll('text').length,
      }
    })

    expect(new Set(sizes.map((entry) => entry.box)).size).toBe(3)
    for (const entry of sizes) {
      expect(entry.classes).toContain(`event-poster--${entry.size}`)
      expect(entry.box).toBe(posterDesign('7', 'Neon Hours', entry.size).viewBox)
    }
    expect(sizes[0]!.nameLines).toBeGreaterThan(0)
    expect(sizes[1]!.nameLines).toBeGreaterThan(0)
    expect(sizes[2]!.nameLines).toBe(0)
  })

  it('negative: an unknown size falls back to card instead of rendering nothing', () => {
    expect(mountPoster({ size: 'billboard' }).get('[data-testid="event-poster"]').attributes('data-size')).toBe(
      'card',
    )
    expect(mountPoster().get('[data-testid="event-poster"]').attributes('data-size')).toBe('card')
  })

  it('keeps a 200-character name inside the poster without changing its box', () => {
    expect(LONG_NAME.length).toBe(200)

    const wrapper = mountPoster({ name: LONG_NAME })
    const lines = wrapper.findAll('text').map((node) => node.text())
    const budget = posterMaxChars('card')

    expect(lines.length).toBeGreaterThan(0)
    expect(lines.length).toBeLessThanOrEqual(POSTER_GEOMETRY.card.maxLines)
    for (const line of lines) {
      expect(line.length).toBeLessThanOrEqual(budget)
    }
    expect(lines.join(' ')).not.toContain(LONG_NAME)
    expect(lines[lines.length - 1]?.endsWith('…')).toBe(true)
    expect(wrapper.get('svg').attributes('viewBox')).toBe(
      posterDesign('7', 'Neon Hours', 'card').viewBox,
    )
    expect(wrapper.get('[data-testid="event-poster"]').classes()).toContain('event-poster--card')
  })

  it('negative: a missing name, city or description still yields a full poster', () => {
    const wrapper = mountPoster({ name: '   ' })

    expect(wrapper.findAll('text')).toHaveLength(0)
    expect(wrapper.findAll('path').length).toBeGreaterThan(0)
    expect(wrapper.get('rect').attributes('fill')).toMatch(/^#/u)

    const noId = mountPoster({ eventId: '' })
    expect(noId.findAll('path').length).toBeGreaterThan(0)
  })

  it('is decoration for assistive technology and needs no asset', () => {
    const poster = mountPoster().get('[data-testid="event-poster"]')

    expect(poster.attributes('aria-hidden')).toBe('true')
    expect(poster.html()).not.toContain('<img')
    expect(poster.html()).not.toContain('<image')
    expect(posterSource).not.toMatch(/https?:/u)
    expect(posterSource).not.toMatch(/url\(/u)
    expect(posterSource).not.toMatch(/data:/u)
    expect(posterSource).not.toMatch(/<img|<image/u)
  })

  it('keeps every colour set readable over its own background', () => {
    expect(POSTER_PALETTES.length).toBeGreaterThanOrEqual(6)
    for (const palette of POSTER_PALETTES) {
      expect(contrastRatio(palette.text, palette.background), palette.name).toBeGreaterThanOrEqual(4.5)
    }
    expect(posterMaxChars('thumbnail')).toBe(0)
  })
})
