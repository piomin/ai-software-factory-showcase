/**
 * Reading of the motion contract for tests (issue #313, section 12 of #260).
 *
 * jsdom starts no CSS animation and never cascades a stylesheet into `getComputedStyle` (verified:
 * an `animation: none !important` rule under `prefers-reduced-motion` reads back unchanged there), so
 * none of this can be observed by mounting a component. It is the same reason
 * `components/ui/tokenDiscipline.test.ts` and `assets/print.test.ts` assert on the shipped stylesheet
 * text. The difference is that the rules used to be read once per test file - they live here now, so
 * "an instant-change fallback" means one thing everywhere it is checked.
 *
 * The contract the helpers encode:
 * - motion durations come from the tokens in `styles/tokens.css` and nowhere else (12.1);
 * - an interaction never exceeds 300 ms; only the payment success may reach 1.5 s;
 * - nothing is delayed, because a delay in front of a submit is a submit that waits (12.2);
 * - every animation is answered by an immediate change under `prefers-reduced-motion: reduce`
 *   (12.3) - the blanket rule in `tokens.css` plus a per-component fallback wherever the state the
 *   element rests in is the point (a PAID stamp that stops as a stamp, not as a bare card).
 */

/** The tokens an interaction may be timed by; all of them are at or below the 300 ms cap. */
export const INTERACTION_MOTION_TOKENS = ['--motion-fast', '--motion-base', '--motion-interaction']

/** The one token allowed to outlive an interaction: the payment success, 1.5 s (12.1). */
export const PAYMENT_MOTION_TOKEN = '--motion-payment-success'

/** Forcing hook of the blanket rule in `styles/tokens.css`: `<html data-motion="reduced">`. */
export const REDUCED_MOTION_ATTRIBUTE = 'data-motion'

/** Value of {@link REDUCED_MOTION_ATTRIBUTE} that switches every animation off. */
export const REDUCED_MOTION_VALUE = 'reduced'

const STYLE_BLOCK = /<style[^>]*>[\s\S]*?<\/style>/gu
const CSS_COMMENT = /\/\*[\s\S]*?\*\//gu
const REDUCED_MOTION_MEDIA = /@media\s*\(prefers-reduced-motion:\s*reduce\)\s*\{/u
const HEX_COLOR = /#[0-9a-fA-F]{3,8}\b/u
const RAW_COLOR_FUNCTION = /\b(?:rgb|hsl)a?\s*\(/u
const LITERAL_LAYOUT_UNIT =
  /(?:margin|padding|border-radius|box-shadow|gap|font-family)\s*:[^;]*\b\d+(?:\.\d+)?(?:px|rem|em)\b/u
const LITERAL_MOTION_TIME = /\b\d+(?:\.\d+)?(?:m?s|s)\b/u
const ZERO = /^0(?:\.0+)?(?:m?s|s)?$/u
/** A property the animation starts away from and an instant fallback has to land on. */
const FINAL_STATE = /(?:opacity\s*:\s*1\s*[;}]|transform\s*:\s*(?:none|translate[XY]?\(\s*0(?:px)?\)\s*[;}]))/u

/** Everything inside every `<style>` block of a single-file component, comments gone. */
export function stylesOf(source: string): string {
  return stripComments(source.match(STYLE_BLOCK)?.join('\n') ?? '')
}

/** Comments are prose, not declarations: `animation: none` in a sentence is not an animation. */
export function stripComments(css: string): string {
  return css.replace(CSS_COMMENT, '')
}

/**
 * Shorthand declarations of `animation`/`transition`, multi-line ones joined as written. Declarations
 * switched off by a fallback (`animation: none`) are not motion and are left out.
 */
export function timedDeclarations(css: string, property: 'animation' | 'transition'): string[] {
  const code = stripComments(css)
  const declared = code.match(new RegExp(`${property}:[^;]+;`, 'gu')) ?? []
  return declared.filter((declaration) => !/\bnone\b/u.test(declaration))
}

/** A declaration that does not take its duration from a motion token (12.1). */
export function declarationsWithoutToken(css: string, property: 'animation' | 'transition'): string[] {
  return timedDeclarations(css, property).filter((declaration) => !declaration.includes('var(--motion-'))
}

/** A declaration that hard-codes a duration next to, or instead of, a token. */
export function declarationsWithLiteralDuration(
  css: string,
  property: 'animation' | 'transition',
): string[] {
  return timedDeclarations(css, property).filter((declaration) => LITERAL_MOTION_TIME.test(declaration))
}

/**
 * An interaction timed by something longer than the 300 ms cap. `transition` may only ever use the
 * interaction tokens; `animation` may also reach for the payment-success token, which is where the
 * single deliberate exception lives. A duration that names no token at all is uncapped by definition
 * and is reported here too.
 */
export function declarationsBeyondInteractionCap(
  css: string,
  property: 'animation' | 'transition',
): string[] {
  const allowed =
    property === 'animation' ? [...INTERACTION_MOTION_TOKENS, PAYMENT_MOTION_TOKEN] : INTERACTION_MOTION_TOKENS
  return timedDeclarations(css, property).filter((declaration) => {
    const tokens = declaration.match(/var\(--motion-[a-z-]+\)/gu) ?? []
    return tokens.length === 0 || tokens.some((token) => !allowed.includes(token.slice(4, -1)))
  })
}

/** `animation-delay`/`transition-delay` and any shorthand delay: a step before the change (12.2). */
export function declarationsWithDelay(css: string): string[] {
  const code = stripComments(css)
  const explicit = (code.match(/(?:animation|transition)-delay:[^;]+;/gu) ?? []).filter(
    (declaration) => !ZERO.test(declaration.split(':')[1] ?? ''),
  )
  const shorthand = timedDeclarations(css, 'animation').filter((declaration) => {
    const withoutName = declaration.replace(/animation:[^a-zA-Z]*/u, '')
    return /\b\d+(?:\.\d+)?m?s\b[^(]*\b\d+(?:\.\d+)?m?s\b/u.test(withoutName)
  })
  return [...explicit, ...shorthand]
}

/** Colors that did not come from a token - the pre-redesign leftovers the pass had to clear. */
export function hardCodedColors(css: string): string[] {
  return declarations(css).filter(
    (declaration) => HEX_COLOR.test(declaration) || RAW_COLOR_FUNCTION.test(declaration),
  )
}

/** Spacing and radii typed in by hand instead of taken off the scale. */
export function literalLayoutUnits(css: string): string[] {
  return declarations(css).filter((declaration) => LITERAL_LAYOUT_UNIT.test(declaration))
}

/** One declaration per line of a rule body, so an offender can be named precisely. */
export function declarations(css: string): string[] {
  return stripComments(css)
    .split('\n')
    .map((line) => line.trim())
    .filter((line) => /^[a-z-]+\s*:[^;]+;/u.test(line))
}

/** Every `@media (prefers-reduced-motion: reduce)` block, braces matched so nesting cannot cut one short. */
export function reducedMotionBlocks(css: string): string[] {
  const code = stripComments(css)
  const blocks: string[] = []
  let from = 0
  for (;;) {
    const rest = code.slice(from)
    const match = REDUCED_MOTION_MEDIA.exec(rest)
    if (match === null) {
      return blocks
    }
    const start = from + match.index
    let depth = 0
    let end = code.length
    for (let index = start + match[0].length - 1; index < code.length; index += 1) {
      if (code[index] === '{') {
        depth += 1
      } else if (code[index] === '}') {
        depth -= 1
        if (depth === 0) {
          end = index + 1
          break
        }
      }
    }
    blocks.push(code.slice(start, end))
    from = end
  }
}

/**
 * Whether one reduced-motion block really is an immediate change: it switches motion off, or it puts
 * the element straight into the state the animation was walking it towards. A block that only restyles
 * colors, or that keeps a timed animation, is not a fallback.
 */
export function isInstantChangeFallback(block: string): boolean {
  const code = stripComments(block)
  if (/@keyframes/u.test(code) || timedDeclarations(code, 'animation').length > 0) {
    return false
  }
  if (timedDeclarations(code, 'transition').length > 0) {
    return false
  }
  return /(?:animation|transition)\s*:\s*none\b/u.test(code) || FINAL_STATE.test(code)
}

/** Whether a stylesheet answers every animation it declares with an immediate change (12.3). */
export function hasInstantChangeFallback(css: string): boolean {
  return reducedMotionBlocks(css).some(isInstantChangeFallback)
}

/** Names of every `@keyframes` defined in the sheet. */
export function keyframeNames(css: string): string[] {
  return [...stripComments(css).matchAll(/@keyframes\s+([a-zA-Z_-][\w-]*)/gu)].map((match) => match[1])
}

/** Keyframes that no animation in the same sheet uses: motion nobody sees, kept alive by a test. */
export function unreferencedKeyframes(css: string): string[] {
  const used = [...timedDeclarations(css, 'animation'), ...timedDeclarations(css, 'transition')].join(' ')
  return keyframeNames(css).filter((name) => !used.includes(name))
}

/** Whether the sheet animates at all, and so owes a reduced-motion answer. */
export function animates(css: string): boolean {
  return timedDeclarations(css, 'animation').length > 0 || keyframeNames(css).length > 0
}

/**
 * Turns the blanket fallback of `styles/tokens.css` on and off through the attribute hook, for a test
 * or a control that has to force the instant-change path on a platform whose media query it cannot
 * reach. Returns the element it switched.
 */
export function setReducedMotion(
  enabled: boolean,
  root: HTMLElement = document.documentElement,
): HTMLElement {
  if (enabled) {
    root.setAttribute(REDUCED_MOTION_ATTRIBUTE, REDUCED_MOTION_VALUE)
  } else {
    root.removeAttribute(REDUCED_MOTION_ATTRIBUTE)
  }
  return root
}
