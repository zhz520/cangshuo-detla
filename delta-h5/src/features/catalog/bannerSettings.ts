// Keep the hydrated public site projection and the normal CSR bootstrap on the same wire defaults.
function choice<const T extends string>(value:unknown, allowed:readonly T[], fallback:T):T {
  return allowed.find(option=>option===value) ?? fallback
}
export function bannerSettings(site?:Record<string,unknown>) {
  const interval=site?.banner_interval_ms
  return {
    banner_image_fit:choice(site?.banner_image_fit,['cover','contain','fill','auto'],'cover'),
    banner_aspect_ratio:choice(site?.banner_aspect_ratio,['2.35/1','16/9','2/1','3/1','4/3'],'2.35/1'),
    banner_transition:choice(site?.banner_transition,['slide','fade','card'],'slide'),
    banner_autoplay:choice(site?.banner_autoplay,['true','false'],'true'),
    banner_interval_ms:typeof interval==='string' && /^[1-9]\d{3,4}$/.test(interval) && +interval>=2000 && +interval<=15000 ? interval : '4500',
    banner_loop:choice(site?.banner_loop,['true','false'],'true'),
    banner_indicators_visible:choice(site?.banner_indicators_visible,['true','false'],'true'),
  }
}
export type BannerSettings=ReturnType<typeof bannerSettings>
