// Keys such as thing3 belong to the account's actual WeChat template.
const labels = {
  orderNo: /订单(?:编?号|编号)/,
  productName: /(?:商品|服务|项目)(?:名称|名)/,
  orderAmount: /^订单金额$/,
  paidAmount: /^实付金额$/,
  status: /(?:状态|进度|审核结果|处理结果)/,
  refundNo: /退款(?:单号|编号)/,
  refundAmount: /退款金额/,
  complaintType: /投诉类型/,
  time: /^(?:通知时间|处理时间|更新时间|时间)$/
}

export function existingFieldsForTemplate(templateId, oldTemplateId, fields) {
  if (!oldTemplateId || templateId !== oldTemplateId) return {}
  return Object.fromEntries(fields.map(field => [field.key, field.source]))
}

export function suggestWechatFields(content, suggestions, previous = {}) {
  const rows = []
  for (const line of String(content || '').split(/\r?\n/)) {
    for (const match of line.matchAll(/([^{}]{0,50}){{([A-Za-z_]+?)[0-9]*\.DATA}}/g)) {
      const label = match[1].trim().replace(/[：:\s]+$/,'')
      const key = match[0].match(/{{([A-Za-z_]+[0-9]*)\.DATA}}/)[1]
      if (rows.some(row => row.key === key)) continue
      const type = match[2]
      const known = ({ '客户名称':'customerName', '订单项目':'productName', '订单编号':'orderNo', '实付金额':'paidAmount',
        '订单金额':'orderAmount', '退款金额':'refundAmount', '客户手机号':'customerPhone' })[label]
      const candidates = suggestions.filter(item => item.type === type && (!known || item.source === known)
        && (item.label === label || labels[item.source]?.test(label)))
      rows.push({ key, source: previous[key] || (candidates.length === 1 ? candidates[0].source : '') })
    }
  }
  return rows.slice(0,20)
}

// A hint is not a template ID. Only preselect a unique exact title match from
// the current account with entirely recognizable fields. Saving is explicit.
export function suggestWechatTemplate(catalog, scheme) {
  if (!scheme || !Array.isArray(catalog)) return null
  const normalize = value => String(value || '').normalize('NFKC').replace(/\s+/g, '').toLowerCase()
  const hints = new Set([scheme.name, ...String(scheme.templateHint || '')
    .replace(/^搜索关键词\s*[:：]\s*/, '').split(/[、,，;；]/)].map(normalize).filter(Boolean))
  if (!hints.size) return null
  const plans = scheme.fieldSuggestions || []
  const candidates = catalog.flatMap(item => {
    if (!item?.templateId || !hints.has(normalize(item.title))) return []
    const structure = exportKeywordStructure(item.content)
    if (!structure) return []
    const fields = scheme.mappingMode === 'SEMANTIC'
      ? structure.fields.map(({key,label,type}) => {
        const match = plans.filter(p => normalize(p.label) === normalize(label) && p.type === type)
        return { key, source: match.length === 1 ? match[0].source : '' }
      })
      : suggestWechatFields(item.content, plans)
    if (scheme.mappingMode === 'SEMANTIC' && fields.length !== plans.length) return []
    if (fields.length !== structure.fields.length || fields.some(row => !row.source)) return []
    return [{ templateId: item.templateId, fields }]
  })
  return candidates.length === 1 ? candidates[0] : null
}

// Readiness is derived from the current catalogue, not from a previous setup job.
export function currentWechatSetupIssue(row, setup, revision) {
  const key = row.role + ':' + row.scenario
  if (revision ? setup?.revisions?.[key] !== revision : setup?.revisions?.[key]) return null
  const issue = setup?.issues?.find(x => x.role === row.role && x.scenario === row.scenario)
  if (row.status === 'READY' && issue && [
    'MAPPED_TEMPLATE_MISSING','MAPPED_FIELDS_CHANGED','FIELD_CONFLICT','RECEIPT_NOT_IN_CATALOG',
    'REPAIR_UNVERIFIED','REPAIR_PENDING','REPAIR_CHANGED','RECOVERY_AMBIGUOUS','ADDED_TEMPLATE_NOT_VERIFIED'
  ].includes(issue.code)) return null
  return issue || null
}

// One card preference per actual account template, even when several roles share it.
export function cardDisplay(row, bindings, schemes) {
  const fields=exportKeywordStructure(row.content)?.fields || []
  const fieldKeys=new Set(fields.map(x=>x.key)), defaults=new Set()
  let unresolved=false
  for (const binding of bindings.filter(x=>x.enabled && x.templateId===row.templateId)) {
    for (const scheme of schemes.filter(s=>s.role===binding.role && s.scenario===binding.scenario && s.priorityDisplaySource)) {
      const keys=Object.entries(binding.fields || {}).filter(([key,value])=>fieldKeys.has(key) && value===scheme.priorityDisplaySource)
      if(keys.length===1) defaults.add(keys[0][0]); else unresolved=true
    }
  }
  const key=[...defaults][0]
  const inherit=unresolved?'中心字段未匹配':defaults.size>1?'多个中心方案冲突':key?fields.find(f=>f.key===key).label:'未指定'
  return {fields,inherit,stale:!!row.priorityDisplayOverride && !fieldKeys.has(row.priorityDisplayOverride)}
}

// Only the keyword, declared WeChat type and placeholder are portable; no account ID, template ID or body.
export function exportKeywordStructure(content) {
  const rows = [], keys = new Set(), labels = new Set()
  for (const line of String(content || '').split(/\r?\n/)) {
    if (!line.includes('{{') && !line.includes('}}')) continue
    const m = line.trim().match(/^([^{}:：\r\n]{1,64})\s*[:：]\s*\{\{((thing|character_string|time|amount|phone_number|car_number|const)\d*)\.DATA\}\}$/)
    if (!m) return null
    const label = m[1].trim(), normalized = label.normalize('NFKC').replace(/\s+/g,'').toLowerCase()
    if (!normalized || labels.has(normalized) || keys.has(m[2])) return null
    labels.add(normalized); keys.add(m[2]); rows.push({key:m[2],label,type:m[3]})
  }
  return rows.length && rows.length<=20 ? {schema:'wechat-template-labels-v1',fields:rows} : null
}

// Optional manual rows remain editable; they do not increase the required denominator.
export function readinessGroups(rows) {
  const required = rows.filter(row => row.required !== false)
  return {
    all: rows,
    attention: required.filter(row => row.status !== 'READY'),
    optional: rows.filter(row => row.required === false),
    readyCount: required.filter(row => row.status === 'READY').length,
    requiredCount: required.length
  }
}
