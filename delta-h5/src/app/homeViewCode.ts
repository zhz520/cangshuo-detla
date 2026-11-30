type Home = typeof import('../features/catalog/HomeView.vue')['default']
let loaded: Home | undefined
export const availableHome = () => loaded
let pending: Promise<Home> | undefined
// Cache executable code only. The aggregate, admission and visit state belong to
// AgeConfirmation and the original route-scoped home resource, not the outlet.
export function loadHomeView() {
  return pending ??= import('../features/catalog/HomeView.vue')
    .then(module => loaded = module.default)
    .finally(() => { pending = undefined })
}
