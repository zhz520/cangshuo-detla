import drawings from 'virtual:delta/store-icon-parts'

export const iconDrawing = (name:string) => Object.hasOwn(drawings,name) ? drawings[name] : undefined

// Selected artwork has a heavier stroke, but plays the same choreography.
export const iconGlyph = (name:string) => name.replace(/-active$/, '')
