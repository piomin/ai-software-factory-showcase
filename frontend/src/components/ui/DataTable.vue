<script setup lang="ts">
/**
 * Presentational table of the kit (issue #271, req 1.2/1.4 of #260). On desktop it is a real
 * `<table>` - correct semantics for screen readers, sort/caption friendly, tabular figures so
 * digits align. Every cell also carries its column header in `data-label`, which the
 * `max-width: 640px` media query turns into a stacked card list: each row becomes a block and
 * each cell a "header: value" line. The same markup serves both layouts, so no data is hidden on
 * small screens.
 *
 * Content is prop- and slot-driven: `columns` describe the shape, a `cell-<key>` slot customises
 * one column (receiving `row`, `value` and `index`), everything else renders as plain text, and
 * the `empty` slot replaces the body when there is nothing to show.
 */
interface DataTableColumn {
  key: string
  header: string
  align?: 'start' | 'end'
}

interface DataTableRow {
  [column: string]: unknown
}

const props = defineProps<{
  columns: DataTableColumn[]
  rows: DataTableRow[]
  caption?: string
}>()

function alignClass(column: DataTableColumn): string | undefined {
  return column.align === 'end' ? 'data-table-cell--end' : undefined
}

function cellText(row: DataTableRow, column: DataTableColumn): string {
  const value = row[column.key]
  return value === null || value === undefined ? '' : String(value)
}
</script>

<template>
  <table class="data-table">
    <caption v-if="caption !== undefined && caption !== ''" class="data-table-caption">
      {{ caption }}
    </caption>
    <thead class="data-table-head">
      <tr>
        <th
          v-for="column in props.columns"
          :key="column.key"
          scope="col"
          :class="alignClass(column)"
        >
          {{ column.header }}
        </th>
      </tr>
    </thead>
    <tbody class="data-table-body">
      <tr v-for="(row, index) in props.rows" :key="index" class="data-table-row">
        <td
          v-for="column in props.columns"
          :key="column.key"
          class="data-table-cell"
          :class="alignClass(column)"
          :data-label="column.header"
        >
          <slot :name="`cell-${column.key}`" :row="row" :value="row[column.key]" :index="index">
            {{ cellText(row, column) }}
          </slot>
        </td>
      </tr>
      <tr v-if="props.rows.length === 0" class="data-table-empty">
        <td class="data-table-cell" :colspan="props.columns.length">
          <slot name="empty">No data</slot>
        </td>
      </tr>
    </tbody>
  </table>
</template>

<style scoped>
.data-table {
  border-collapse: collapse;
  font-variant-numeric: tabular-nums;
  width: 100%;
}

.data-table-caption {
  color: var(--color-text-muted);
  font-size: 0.875rem;
  padding-bottom: var(--space-xs);
  text-align: start;
}

.data-table-head th {
  border-bottom: 2px solid var(--color-border-control);
  color: var(--color-text-muted);
  font-family: var(--font-heading);
  font-weight: 600;
  padding: var(--space-xs) var(--space-s);
  text-align: start;
}

.data-table-row {
  border-bottom: 1px solid var(--color-surface-raised);
}

.data-table-cell {
  color: var(--color-text);
  padding: var(--space-xs) var(--space-s);
}

.data-table-cell--end {
  text-align: end;
}

@media (max-width: 640px) {
  .data-table-head {
    clip-path: inset(50%);
    height: 1px;
    overflow: hidden;
    position: absolute;
    white-space: nowrap;
    width: 1px;
  }

  .data-table-body {
    display: block;
  }

  .data-table-row {
    background-color: var(--color-surface);
    border: 1px solid var(--color-border-control);
    border-radius: var(--radius-s);
    display: block;
    margin-bottom: var(--space-xs);
    padding: var(--space-2xs) var(--space-s);
  }

  .data-table-cell {
    display: flex;
    gap: var(--space-s);
    justify-content: space-between;
    padding: var(--space-3xs) 0;
  }

  .data-table-cell::before {
    color: var(--color-text-muted);
    content: attr(data-label);
    font-weight: 600;
    text-align: start;
  }

  .data-table-cell--end {
    text-align: start;
  }
}
</style>
