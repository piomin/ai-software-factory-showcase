import { describe, expect, it } from 'vitest'
import { mount } from '@vue/test-utils'

import DataTable from './DataTable.vue'

const COLUMNS = [
  { key: 'name', header: 'Event' },
  { key: 'date', header: 'Date' },
  { key: 'price', header: 'Price', align: 'end' as const },
]

const ROWS = [
  { name: 'Jazz Evening', date: 'Sun, 15 June 2025', price: '129,99 zł' },
  { name: 'Rock Night', date: 'Fri, 20 June 2025', price: '89,00 zł' },
]

function mountTable(props: Record<string, unknown> = {}, slots: Record<string, string> = {}) {
  return mount(DataTable, {
    props: { columns: COLUMNS, rows: ROWS, ...props } as never,
    slots,
  })
}

describe('DataTable', () => {
  it('renders a real table with one header per column', () => {
    const wrapper = mountTable()

    expect(wrapper.find('table').exists()).toBe(true)
    const headers = wrapper.findAll('thead th').map((th) => th.text())
    expect(headers).toEqual(['Event', 'Date', 'Price'])
    expect(wrapper.findAll('tbody tr')).toHaveLength(2)
    expect(wrapper.findAll('tbody tr')[0].findAll('td').map((td) => td.text())).toEqual([
      'Jazz Evening',
      'Sun, 15 June 2025',
      '129,99 zł',
    ])
  })

  it('labels every cell with its column header for the stacked small-screen layout', () => {
    const wrapper = mountTable()

    const labels = wrapper.findAll('tbody td').map((td) => td.attributes('data-label'))
    expect(labels).toEqual(['Event', 'Date', 'Price', 'Event', 'Date', 'Price'])
  })

  it('aligns numeric columns and renders the caption', () => {
    const wrapper = mountTable({ caption: 'Upcoming events' })

    expect(wrapper.get('caption').text()).toBe('Upcoming events')
    expect(wrapper.findAll('thead th')[2].classes()).toContain('data-table-cell--end')
    expect(wrapper.findAll('tbody td')[2].classes()).toContain('data-table-cell--end')
  })

  it('lets a cell-<key> slot replace the rendered value', () => {
    const wrapper = mountTable({}, { 'cell-name': '<strong class="event-link">{{ row.name }}</strong>' })

    expect(wrapper.findAll('.event-link')).toHaveLength(2)
    expect(wrapper.findAll('.event-link')[0].text()).toBe('Jazz Evening')
  })

  it('renders missing values as blanks instead of null text', () => {
    const wrapper = mountTable({ rows: [{ name: 'Only name', date: null, price: undefined }] })

    const cells = wrapper.findAll('tbody tr')[0].findAll('td').map((td) => td.text())
    expect(cells).toEqual(['Only name', '', ''])
  })

  it('negative: with no rows it shows the empty slot and no data cells', () => {
    const wrapper = mountTable({ rows: [] }, { empty: 'No tickets yet.' })

    expect(wrapper.findAll('tbody .data-table-row')).toHaveLength(0)
    expect(wrapper.get('.data-table-empty').text()).toBe('No tickets yet.')
    expect(wrapper.get('.data-table-empty td').attributes('colspan')).toBe('3')
  })

  it('negative: without a caption prop the caption node is not rendered', () => {
    const wrapper = mountTable({ caption: undefined })

    expect(wrapper.find('caption').exists()).toBe(false)
  })
})
