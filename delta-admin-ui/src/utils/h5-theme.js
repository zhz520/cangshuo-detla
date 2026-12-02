import { ref } from 'vue'

export const h5Themes = Object.freeze([
  { id: 'light', label: '浅色', icon: 'sun' },
  { id: 'dark', label: '深色', icon: 'moon' },
  { id: 'frost', label: '磨砂', icon: 'glass' }
])
const key = 'delta:staff-h5:theme'
const valid = id => h5Themes.some(theme => theme.id === id)
export const h5Theme = ref('light')
export function enterH5Theme() {
  let saved
  try { saved = localStorage.getItem(key) } catch { /* storage may be disabled */ }
  h5Theme.value = valid(saved) ? saved : 'light'
  document.documentElement.dataset.adminShell = 'h5'
  document.documentElement.dataset.h5Theme = h5Theme.value
}
export function setH5Theme(id) {
  if (!valid(id)) return
  h5Theme.value = id
  document.documentElement.dataset.h5Theme = id
  try { localStorage.setItem(key, id) } catch { /* keep this tab's preference */ }
}
export function leaveH5Theme() {
  delete document.documentElement.dataset.adminShell
  delete document.documentElement.dataset.h5Theme
}
