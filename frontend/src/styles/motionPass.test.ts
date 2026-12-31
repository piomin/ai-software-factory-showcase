import { describe, expect, it } from 'vitest'

import {
  animates,
  declarationsBeyondInteractionCap,
  declarationsWithDelay,
  declarationsWithLiteralDuration,
  declarationsWithoutToken,
  hasInstantChangeFallback,
  hardCodedColors,
  literalLayoutUnits,
  reducedMotionBlocks,
  setReducedMotion,
  stylesOf,
  unreferencedKeyframes,
  REDUCED_MOTION_ATTRIBUTE,
  REDUCED_MOTION_VALUE,
} from './reducedMotion'
import tokensCss from './tokens.css?raw'

/**
 * The motion pass over the whole front end (issue #313, section 12 of #260): every animation and
 * transition of every screen and component is read out of the shipped files, the way
 * `components/ui/tokenDiscipline.test.ts` reads the kit. This is the "no screen kept its old
 * hard-coded styles" check of the definition of done, written so it stays checked: the rules live in
 * `reducedMotion.ts`, and the fixtures at the bottom of the file prove the audit bites.
 */
const sources = import.meta.glob('../**/*.vue', {
  query: '?raw',
  import: 'default',
  eager: true,
}) as Record<string, string>

const files = Object.keys(sources).sort()

/** `offenders(rule)` lists the files whose styles break `rule`, with the offending declaration. */
function offenders(rule: (css: string) => string[]): string[] {
  return files.flatMap((path) => rule(stylesOf(sources[path])).map((detail) => `${path}: ${detail}`))
}

describe('motion pass over every screen and component', () => {
  it('audits the shell, the screens and the kit', () => {
    expect(files.filter((path) => path.endsWith('App.vue'))).toHaveLength(1)
    expect(files.filter((path) => path.includes('/views/'))).toHaveLength(12)
    expect(files.length).toBeGreaterThanOrEqual(35)
  })

  it('takes every transition duration from a motion token (12.1)', () => {
    expect(offenders((css) => declarationsWithoutToken(css, 'transition'))).toEqual([])
  })

  it('takes every animation duration from a motion token (12.1)', () => {
    expect(offenders((css) => declarationsWithoutToken(css, 'animation'))).toEqual([])
  })

  it('writes no literal duration into any motion declaration (12.1)', () => {
    expect(offenders((css) => declarationsWithLiteralDuration(css, 'transition'))).toEqual([])
    expect(offenders((css) => declarationsWithLiteralDuration(css, 'animation'))).toEqual([])
  })

  it('keeps every interaction within the 300ms cap and reserves 1.5s for the payment success (12.1)', () => {
    expect(offenders((css) => declarationsBeyondInteractionCap(css, 'transition'))).toEqual([])
    expect(offenders((css) => declarationsBeyondInteractionCap(css, 'animation'))).toEqual([])
  })

  it('delays nothing: no animation or transition waits before it starts (12.2)', () => {
    expect(offenders(declarationsWithDelay)).toEqual([])
  })

  it('leaves no screen or component with a hard-coded color (definition of done)', () => {
    expect(offenders(hardCodedColors)).toEqual([])
  })

  it('leaves no screen or component with hand-typed spacing or radii (definition of done)', () => {
    expect(offenders(literalLayoutUnits)).toEqual([])
  })

  it('answers every animation with an immediate change under reduced motion (12.3)', () => {
    const missing = files.filter((path) => {
      const css = stylesOf(sources[path])
      return animates(css) && !hasInstantChangeFallback(css)
    })
    expect(missing).toEqual([])
  })

  it('ships no keyframes that nothing animates', () => {
    expect(offenders(unreferencedKeyframes)).toEqual([])
  })

  it('carries the animation of the four moments the issue names', () => {
    const animated = (path: string): string => {
      const key = files.find((candidate) => candidate.endsWith(path))
      expect(key, path).toBeDefined()
      return stylesOf(sources[key as string])
    }

    // Opening an event: the shell transitions the incoming screen, the detail poster settles.
    expect(animated('App.vue')).toContain('.route-change-enter-active')
    expect(animated('views/EventDetailView.vue')).toContain('@keyframes event-hero-in')
    // Seat selection: the seat on the map and its line in the summary.
    expect(animated('components/SeatMap.vue')).toContain('@keyframes seat-selected')
    expect(animated('components/BookingSummary.vue')).toContain('@keyframes selected-seat-in')
    // Payment success: one 1.5s token, no more.
    const payment = animated('views/BookingDetails.vue')
    expect(payment).toContain('@keyframes paid-stamp-pressed')
    // Check-in result: admitted settles, a refusal nudges.
    const checkIn = animated('views/CheckInView.vue')
    expect(checkIn).toContain('@keyframes outcome-admitted')
    expect(checkIn).toContain('@keyframes outcome-refused')
  })
})

describe('the blanket reduced-motion fallback (styles/tokens.css)', () => {
  it('switches every animation and transition off for anyone who asks for reduced motion', () => {
    const blocks = reducedMotionBlocks(tokensCss)
    expect(blocks).toHaveLength(1)
    const block = blocks[0]
    expect(block).toMatch(/\*,\s*\*::before,\s*\*::after\s*\{/u)
    expect(block).toContain('animation: none !important;')
    expect(block).toContain('transition: none !important;')
    expect(block).toContain('scroll-behavior: auto !important;')
  })

  it('offers the same switch as an attribute, so the instant-change path can be forced', () => {
    expect(tokensCss).toContain(`[${REDUCED_MOTION_ATTRIBUTE}='${REDUCED_MOTION_VALUE}']`)
    expect(tokensCss).toContain(`[${REDUCED_MOTION_ATTRIBUTE}='${REDUCED_MOTION_VALUE}'] *`)
  })

  it('is the only sheet that defines motion values', () => {
    expect(tokensCss).toContain('--motion-fast: 120ms;')
    expect(tokensCss).toContain('--motion-base: 200ms;')
    expect(tokensCss).toContain('--motion-interaction: 300ms;')
    expect(tokensCss).toContain('--motion-payment-success: 1.5s;')
  })
})

describe('the forcing hook in the DOM', () => {
  it('puts data-motion on the root and takes it off again', () => {
    const host = document.createElement('div')
    document.body.append(host)

    expect(setReducedMotion(true, host).getAttribute(REDUCED_MOTION_ATTRIBUTE)).toBe(
      REDUCED_MOTION_VALUE,
    )
    setReducedMotion(false, host)
    expect(host.hasAttribute(REDUCED_MOTION_ATTRIBUTE)).toBe(false)
  })
})

/**
 * Negative cases: an SFC that breaks every rule, so a passing audit above means the rules were really
 * evaluated. `stylesOf` also has to ignore prose - `animation: none` inside a comment is not motion.
 */
describe('the audit itself', () => {
  const offendersSfc = `
    <template><div class="bad" /></template>
    <style scoped>
    /* A comment that mentions animation: none and color: #123456 must not count. */
    .bad {
      animation: spin 4s linear 1s;
      transition: color 350ms;
      color: #ff0000;
      padding: 6px;
    }

    @keyframes spin {
      to {
        transform: rotate(360deg);
      }
    }
    </style>
  `

  it('names the duration that is not a token', () => {
    expect(declarationsWithoutToken(stylesOf(offendersSfc), 'animation')).toHaveLength(1)
    expect(declarationsWithoutToken(stylesOf(offendersSfc), 'transition')).toHaveLength(1)
  })

  it('names the literal durations and the interaction that runs 50ms too long', () => {
    expect(declarationsWithLiteralDuration(stylesOf(offendersSfc), 'animation')).toHaveLength(1)
    expect(declarationsBeyondInteractionCap(stylesOf(offendersSfc), 'transition')).toHaveLength(1)
  })

  it('names the delay in front of the animation', () => {
    expect(declarationsWithDelay(stylesOf(offendersSfc))).not.toEqual([])
  })

  it('names the hard-coded color and the hand-typed padding', () => {
    expect(hardCodedColors(stylesOf(offendersSfc))).toEqual(['color: #ff0000;'])
    expect(literalLayoutUnits(stylesOf(offendersSfc))).toEqual(['padding: 6px;'])
  })

  it('names the keyframe nothing animates only when nothing animates it', () => {
    // Used by the timed `animation` above, so the sheet is clean on this rule alone...
    expect(unreferencedKeyframes(stylesOf(offendersSfc))).toEqual([])
    // ...and is caught as soon as the animation that used it is gone.
    expect(unreferencedKeyframes('@keyframes spin { to { opacity: 1 } }')).toEqual(['spin'])
  })

  it('refuses an animated sheet without a fallback, and accepts an instant one', () => {
    expect(animates(stylesOf(offendersSfc))).toBe(true)
    expect(hasInstantChangeFallback(stylesOf(offendersSfc))).toBe(false)

    const switchedOff = '.bad { animation: spin var(--motion-fast); } @media (prefers-reduced-motion: reduce) { .bad { animation: none; } } @keyframes spin { to { opacity: 1 } }'
    expect(hasInstantChangeFallback(switchedOff)).toBe(true)

    const finalState =
      '.page { opacity: 1; transition: opacity var(--motion-base); } @media (prefers-reduced-motion: reduce) { .page { opacity: 1; } }'
    expect(hasInstantChangeFallback(finalState)).toBe(true)
  })

  it('rejects a reduced-motion block that only restyles, or that keeps a timed animation', () => {
    expect(
      hasInstantChangeFallback(
        '.a { animation: spin var(--motion-fast) } @media (prefers-reduced-motion: reduce) { .a { color: var(--color-accent); } } @keyframes spin { to { opacity: 1 } }',
      ),
    ).toBe(false)
    expect(
      hasInstantChangeFallback(
        '.a { animation: spin var(--motion-fast) } @media (prefers-reduced-motion: reduce) { .a { animation: spin var(--motion-fast); } } @keyframes spin { to { opacity: 1 } }',
      ),
    ).toBe(false)
  })
})
