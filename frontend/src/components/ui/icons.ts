/**
 * The one icon set of the shared UI kit (issue #271, req 1.4 of #260): hand-drawn inline SVG
 * paths on a 24x24 grid, 1.7 stroke, round caps - no emoji, no icon font, no external request.
 * Every component that shows an icon goes through `BaseIcon` and a name from {@link UiIconName},
 * so the whole app keeps one visual language.
 */
export const ICON_PATHS = {
  check: ['M5 13l4 4L19 7'],
  'chevron-down': ['M6 9l6 6 6-6'],
  'chevron-right': ['M9 6l6 6-6 6'],
  close: ['M6 6l12 12', 'M18 6 6 18'],
  danger: ['M8.2 3h7.6L21 8.2v7.6L15.8 21H8.2L3 15.8V8.2L8.2 3z', 'M9.5 9.5l5 5', 'M14.5 9.5l-5 5'],
  eye: [
    'M2.5 12c2-4.2 5.5-6.2 9.5-6.2s7.5 2 9.5 6.2c-2 4.2-5.5 6.2-9.5 6.2S4.5 16.2 2.5 12z',
    'M12 9.4a2.6 2.6 0 1 0 0 5.2 2.6 2.6 0 0 0 0-5.2z',
  ],
  'eye-off': [
    'M4 4l16 16',
    'M9.6 6.1A9.7 9.7 0 0 1 12 5.8c4 0 7.5 2 9.5 6.2-.5 1-1.1 2-1.9 2.8',
    'M6.7 7.9C4.2 9.2 3 11 2.5 12c2 4.2 5.5 6.2 9.5 6.2 1.2 0 2.3-.2 3.3-.6',
    'M10 10a2.6 2.6 0 0 0 3.6 3.6',
  ],
  info: ['M12 3a9 9 0 1 1 0 18 9 9 0 0 1 0-18z', 'M12 11v5', 'M12 8h.01'],
  inbox: [
    'M4 13v5a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2v-5',
    'M4 13l2.5-7A1 1 0 0 1 7.4 5h9.2a1 1 0 0 1 1 1L20 13',
    'M4 13h5l1.5 3h3L15 13h5',
  ],
  spinner: ['M12 3a9 9 0 1 0 9 9'],
  search: ['M11 4a7 7 0 1 1 0 14 7 7 0 0 1 0-14z', 'M16.5 16.5 20 20'],
  ticket: [
    'M4 8a2 2 0 0 1 2-2h12a2 2 0 0 1 2 2v1a2 2 0 0 0 0 4v2a2 2 0 0 1-2 2H6a2 2 0 0 1-2-2v-2a2 2 0 0 0 0-4V8z',
    'M14 7v2.5',
    'M14 11v2.5',
    'M14 15v2.5',
  ],
  user: ['M12 4a3.5 3.5 0 1 1 0 7 3.5 3.5 0 0 1 0-7z', 'M5 20a7 7 0 0 1 14 0'],
  warning: ['M12 4 3 19h18L12 4z', 'M12 10v4', 'M12 17h.01'],
} as const

export type UiIconName = keyof typeof ICON_PATHS
