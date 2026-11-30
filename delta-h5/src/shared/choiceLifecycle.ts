// Router shell must be able to dismiss a picker without downloading selection UI on the homepage.
let active: (() => void) | undefined
export const setChoiceCloser = (close?: () => void) => { active = close }
export const closeChoice = () => active?.()
