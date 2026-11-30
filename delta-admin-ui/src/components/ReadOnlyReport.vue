<template>
  <div class="read-only-report" :style="{ maxHeight, '--report-min-width': minWidth }">
    <table :aria-label="label">
      <colgroup><col v-for="col in columns" :key="col.key" :style="{ width: col.width }"></colgroup>
      <thead><tr><th v-for="col in columns" :key="col.key" scope="col">{{ col.label }}</th></tr></thead>
      <tbody>
        <tr v-for="(row, index) in rows" :key="row[rowKey] ?? index">
          <td v-for="col in columns" :key="col.key" :data-label="col.label" :class="{ wide: col.wide }">
            <slot :name="col.key" :row="row" :index="index">{{ row[col.key] }}</slot>
          </td>
        </tr>
        <tr v-if="!rows.length"><td class="empty" :colspan="columns.length">{{ emptyText }}</td></tr>
      </tbody>
    </table>
  </div>
</template>

<script setup>
// Read-only reports, not a second data grid. Selection, sorting, editable cells
// and pagination belong to ElTable on the management screens and in the drawer.
defineProps({
  label: { type: String, required: true },
  columns: { type: Array, required: true },
  rows: { type: Array, default: () => [] },
  emptyText: { type: String, default: '暂无数据' },
  rowKey: String,
  maxHeight: String,
  minWidth: String
})
</script>

<style scoped>
.read-only-report { overflow: auto; color: var(--app-text-regular); font-size: 12px; }
table { width: 100%; min-width: var(--report-min-width, 0); table-layout: fixed; border-spacing: 0; }
th, td { padding: 6px 10px; line-height: 20px; text-align: left; border-bottom: 1px solid var(--app-border-soft); overflow-wrap: anywhere; }
th { position: sticky; top: 0; z-index: 1; background: var(--app-surface-soft); color: var(--app-text); }
tbody tr:nth-child(even), tbody tr:hover { background: var(--app-surface-soft); }
.empty { height: 60px; text-align: center; color: var(--app-text-muted); }
@media (max-width: 768px) {
  .read-only-report { max-height: none !important; }
  table, tbody { display: block; min-width: 0; }
  colgroup { display: none; }
  thead { position: absolute; width: 1px; height: 1px; overflow: hidden; clip-path: inset(50%); }
  tbody { display: grid; gap: 10px; }
  tbody tr { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 2px 14px;
    padding: 12px 14px; border: 1px solid var(--app-border); border-radius: 14px; background: var(--app-surface); }
  td { min-width: 0; padding: 6px 0; border: 0; }
  td::before { content: attr(data-label); display: block; color: var(--app-text-muted); font-size: 11px; }
  .wide, .empty { grid-column: 1 / -1; }
}
</style>
