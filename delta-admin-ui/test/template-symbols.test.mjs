import assert from 'node:assert/strict'
import test from 'node:test'
import { templateSymbols } from '../build-tools/template-symbols.mjs'

const check = source => templateSymbols(source, 'src/IsolatedFixture.vue')

test('Vue scope admits imported components, v-for slots, Vue Router and installed Element components', () => {
  assert.deepEqual(check(`
    <script setup>
    import Row from './Row.vue'
    const list = [{id: 1}]
    const action = n => n
    </script>
    <template><router-link to="/">返回</router-link>
      <Row v-for="entry in list" :key="entry.id" v-slot="{value}">
        <el-button @click="action(value + entry.id)" v-loading="false"/>
      </Row>
    </template>
  `), [])
})

test('missing template component, directive, event and display bindings cannot ship', () => {
  assert.deepEqual(new Set(check(`
    <template><MissingView v-lost @save="missingCallback">{{notDeclared}}</MissingView></template>
    <script setup>const present = 1</script>
  `)), new Set([
    'unregistered component: MissingView', 'unregistered directive: lost',
    'undefined template symbol: missingCallback', 'undefined template symbol: notDeclared',
  ]))
})

test('normal script option bindings resolve without permitting misspelled fields', () => {
  assert.deepEqual(check(`
    <template><button @click="increment">{{count}} {{typo}}</button></template>
    <script>export default { data(){return {count: 0}}, methods:{increment(){this.count++}} }</script>
  `), ['undefined template symbol: typo'])
})
