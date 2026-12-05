<template>
  <svg class="verified-player-badge" viewBox="0 0 24 24" width="16" height="16"
       role="img" aria-label="认证打手" focusable="false">
    <path fill="currentColor" d="M10.97 1.24Q12 0.5 13.03 1.24L14.65 2.39Q15.67 3.13 16.92 3.34L18.88 3.66Q20.13 3.87 20.34 5.12L20.66 7.08Q20.87 8.33 21.61 9.35L22.76 10.97Q23.5 12 22.76 13.03L21.61 14.65Q20.87 15.67 20.66 16.92L20.34 18.88Q20.13 20.13 18.88 20.34L16.92 20.66Q15.67 20.87 14.65 21.61L13.03 22.76Q12 23.5 10.97 22.76L9.35 21.61Q8.33 20.87 7.08 20.66L5.12 20.34Q3.87 20.13 3.66 18.88L3.34 16.92Q3.13 15.67 2.39 14.65L1.24 13.03Q0.5 12 1.24 10.97L2.39 9.35Q3.13 8.33 3.34 7.08L3.66 5.12Q3.87 3.87 5.12 3.66L7.08 3.34Q8.33 3.13 9.35 2.39L10.97 1.24Z"/>
    <path d="m7.7 12 2.8 2.8 5.8-6" fill="none" stroke="#fff" stroke-width="2.4" stroke-linecap="round" stroke-linejoin="round"/>
  </svg>
</template>

<style scoped>
.verified-player-badge { display:inline-block; inline-size:1em; block-size:1em; min-inline-size:14px; min-block-size:14px; max-inline-size:20px; max-block-size:20px; margin-inline-start:.2em; vertical-align:-.1em; flex:none; color:#1671cb; }
@media (forced-colors: active) {
  .verified-player-badge { color:CanvasText; forced-color-adjust:none; }
  .verified-player-badge path + path { stroke:Canvas; }
}
</style>
