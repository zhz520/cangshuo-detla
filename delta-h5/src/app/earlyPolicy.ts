// Independent of Vue, router and route chunks. The main entry uses the same one-shot request.
import { prepareEntryPolicy } from './entryPolicy'
import { loadHomeView } from './homeViewCode'

if(!document.documentElement.hasAttribute('data-home-ssr'))prepareEntryPolicy()
// Compile the allowed root's view while policy and data are in flight. Importing
// the component has no mount/reads; only the admitted router outlet can use it.
if (location.pathname === '/' && !location.search && !location.hash)
  void loadHomeView().catch(() => {}) // the route owns retry/error feedback
