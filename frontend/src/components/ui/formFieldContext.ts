import type { ComputedRef, InjectionKey } from 'vue'

/**
 * The wiring a {@link FormField} offers the control it wraps. The control (TextInput, Textarea or
 * any component using the same contract) reads it with `inject` and puts `id`, `aria-describedby`,
 * `aria-invalid` and `required` on its native element, so the label/hint/error announced by the
 * field always point at the control actually rendered - no slot-prop ceremony per input type.
 */
export interface FormFieldContext {
  inputId: ComputedRef<string>
  describedBy: ComputedRef<string | null>
  invalid: ComputedRef<boolean>
  required: ComputedRef<boolean>
}

export const FORM_FIELD_KEY: InjectionKey<FormFieldContext> = Symbol('form-field-context')
