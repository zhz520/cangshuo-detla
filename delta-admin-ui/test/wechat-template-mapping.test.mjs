import test from 'node:test'
import assert from 'node:assert/strict'
import { readinessGroups, currentWechatSetupIssue, existingFieldsForTemplate, suggestWechatFields, suggestWechatTemplate } from '../src/views/wechat/template-mapping.js'

test('an equal variable name in another template does not inherit the previous meaning', () => {
  const fields = [{key:'thing1',source:'orderNo'}]
  const content = '商品名称：{{thing1.DATA}}'
  const suggestions = [{type:'thing',source:'productName',label:'商品名称'}]
  assert.deepEqual(suggestWechatFields(content, suggestions, existingFieldsForTemplate('old','old',fields)), fields)
  assert.deepEqual(suggestWechatFields(content, suggestions, existingFieldsForTemplate('new','old',fields)), [{key:'thing1',source:'productName'}])
})

test('maps only recognized source and actual template key; unknown fields require operator input', () => {
  const suggestions = [{type:'thing',source:'productName',label:'服务名称'},
    {type:'character_string',source:'orderNo',label:'订单编号'},{type:'thing',source:'status',label:'业务状态'}]
  assert.deepEqual(suggestWechatFields('服务名称：{{thing5.DATA}}\n订单编号：{{character_string2.DATA}}\n审核结果：{{thing6.DATA}}\n备注：{{thing9.DATA}}',
    suggestions), [{key:'thing5',source:'productName'},{key:'character_string2',source:'orderNo'},
    {key:'thing6',source:'status'},{key:'thing9',source:''}])
  assert.deepEqual(suggestWechatFields('订单编号:{{thing3.DATA}}', suggestions), [{key:'thing3',source:''}])
})

test('only preselects a unique exact title with all fields matched in the current catalog', () => {
  const scheme = { name: '新订单待处理', templateHint: '搜索关键词：新订单、订单待处理',
    fieldSuggestions: [{ type: 'character_string', source: 'orderNo', label: '订单编号' }] }
  const match = { templateId: 'owned-template', title: '订单待处理', content: '订单编号：{{character_string2.DATA}}' }
  assert.deepEqual(suggestWechatTemplate([match], scheme),
    { templateId: 'owned-template', fields: [{ key: 'character_string2', source: 'orderNo' }] })
  assert.equal(suggestWechatTemplate([], scheme), null)
  assert.equal(suggestWechatTemplate([{ ...match, title: '订单待处理提醒模板' }], scheme), null)
  assert.equal(suggestWechatTemplate([match, { ...match, templateId: 'duplicate-title' }], scheme), null)
  assert.equal(suggestWechatTemplate([{ ...match, content: match.content + '\n备注：{{thing1.DATA}}' }], scheme), null)
})

test('portable structure reads literal placeholder keys and rejects ambiguous bodies', async () => {
 const {exportKeywordStructure:read}=await import('../src/views/wechat/template-mapping.js')
 assert.deepEqual(read('商品名称：{{thing7.DATA}}\n订单金额：{{amount3.DATA}}').fields,[{label:'商品名称',key:'thing7',type:'thing'},{label:'订单金额',key:'amount3',type:'amount'}])
 assert.equal(read('商品名称：{{thing7.DATA}}\n商品名称：{{thing3.DATA}}'),null)
 assert.equal(read('金额：{{unknown7.DATA}}'),null)
})

test('same-title variants require the exact semantic keyword set and actual variable numbers', () => {
  const scheme={ name:'订单进度', mappingMode:'SEMANTIC', fieldSuggestions:[
    {label:'订单金额',type:'amount',source:'orderAmount'},
    {label:'订单编号',type:'character_string',source:'orderNo'}
  ]}
  const incomplete={templateId:'original-id',title:'订单进度',content:'订单编号：{{character_string9.DATA}}'}
  const exact={templateId:'verified-id',title:'订单进度',content:'订单编号：{{character_string7.DATA}}\n订单金额：{{amount4.DATA}}'}
  assert.equal(suggestWechatTemplate([incomplete],scheme),null)
  assert.deepEqual(suggestWechatTemplate([incomplete,exact],scheme),{templateId:'verified-id',fields:[
    {key:'character_string7',source:'orderNo'},{key:'amount4',source:'orderAmount'}
  ]})
  assert.equal(suggestWechatTemplate([exact,{...exact,templateId:'same-fields'}],scheme),null)
})

test('a current valid mapping does not show a prior receipt problem or offer repair', () => {
  const row={role:'ADMIN',scenario:'complaint_status',status:'READY'}
  const issue={role:row.role,scenario:row.scenario,code:'RECEIPT_NOT_IN_CATALOG'}
  const setup={revisions:{'ADMIN:complaint_status':'scheme:3'},issues:[issue]}
  assert.equal(currentWechatSetupIssue(row,setup,'scheme:3'),null)
  assert.deepEqual(currentWechatSetupIssue({...row,status:'CATALOG_MISSING'},setup,'scheme:3'),issue)
  assert.equal(currentWechatSetupIssue({...row,status:'CATALOG_MISSING'},setup,'scheme:4'),null)
})

test('optional manual rows stay visible without inflating readiness or the attention filter', () => {
  const core = {required:true,status:'READY'}, review = {required:false,status:'OPTIONAL'}
  const rows = [...Array(16).fill(core),review,{required:false,status:'READY'},{required:false,status:'DISABLED'}]
  const view = readinessGroups(rows)
  assert.equal(view.all.length,19)
  assert.equal(view.readyCount,16)
  assert.equal(view.requiredCount,16)
  assert.equal(view.attention.length,0)
  assert.equal(view.optional.length,3)
  const promoted = {...review,required:true,status:'TEMPLATE_MISSING'}
  assert.deepEqual(readinessGroups([...rows,promoted]).attention,[promoted])
})

test('manual editor does not suggest order totals for paid amounts or complaint type for a customer name', () => {
  const rows=suggestWechatFields('实付金额：{{amount1.DATA}}\n客户名称：{{thing2.DATA}}', [
    {type:'amount',source:'orderAmount',label:'订单金额'}, {type:'thing',source:'complaintType',label:'客户名称'}
  ])
  assert.deepEqual(rows.map(row=>row.source),['',''])
})
