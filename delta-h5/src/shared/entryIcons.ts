import drawings from 'virtual:delta/store-icon-parts'

export const iconDrawing = (name:string) => Object.hasOwn(drawings,name) ? drawings[name] : undefined
