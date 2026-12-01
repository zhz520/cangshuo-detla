<script setup lang="ts">
import { computed } from 'vue'
import { useRoute } from 'vue-router'
import { request } from '../../integrations/http'
import { usePublicResource } from '../../shared/useResource'
import { localTables as vLocalTables } from '../../shared/localTables'
import { richText } from '../../shared/richText'
import LoadFeedback from '../../shared/LoadFeedback.vue'
const route = useRoute()
const contentKey = computed(() => route.name === 'terms' ? 'user_agreement' : route.name === 'about' ? 'about_us' : 'privacy_policy')
const { data, pending, error, refresh } = usePublicResource(() => 'public:content:' + contentKey.value, key =>
  request<{ configValue?: string }>('/system/content/key/' + key.split(':').at(-1)!))
const copy = computed(() => {
  if (!data.value?.configValue) return ''
  const html = richText(data.value.configValue)
  const preview = document.createElement('template')
  preview.innerHTML = html
  // An editor can store blank paragraphs and NBSP entities. Check the
  // sanitized, decoded content, not the presence of markup or unsafe URLs.
  const hasContent = preview.content.textContent?.trim() || preview.content.querySelector('img[src], table')
  return hasContent ? html : ''
})
</script>
<template>
  <LoadFeedback :pending="pending" :error="error" :empty="!copy" @retry="refresh" />
  <article v-if="copy" class="card legal-document" :aria-label="String(route.meta.title)">
    <div class="rich-text legal-copy" v-local-tables v-html="copy"></div>
  </article>
</template>

<style scoped>
.legal-document { padding:var(--ui-space-5) var(--ui-space-4);min-width:0 }
.legal-copy { max-width:100%;line-height:1.72 }
.legal-copy :deep(:is(h2,h3):not(:first-child)) { margin-block-start:var(--ui-space-5) }
.legal-copy :deep(:is(h2,h3,p,blockquote,ul,ol) + :is(p,ul,ol,table,blockquote)) { margin-block-start:var(--ui-space-3) }
.legal-copy :deep(blockquote) { margin-inline:0;padding-inline-start:var(--ui-space-3);border-inline-start:2px solid var(--line);color:var(--muted) }
</style>
