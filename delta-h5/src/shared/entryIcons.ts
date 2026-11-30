// Only chrome and common actions are document-local. All feature symbols still
// resolve through the immutable full sprite; both use the same UiIcon and paths.
export const isEntryIcon = (id: string) =>
  /^(?:tab-|header-|category-)/.test(id) || ['ui-age','ui-close','ui-next','ui-arrow','ui-play','ui-pause'].includes(id)
