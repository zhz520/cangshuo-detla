import test from 'node:test'
import assert from 'node:assert/strict'
import {readFile} from 'node:fs/promises'

test('admin player review shows the submitted application before approving', async () => {
  const source = await readFile(new URL('../src/views/player/PlayerList.vue', import.meta.url), 'utf8')
  for (const label of ['真实姓名', '游戏ID/段位', '擅长服务', '技能标签', '证明截图']) {
    assert.ok(source.includes(label), '详情弹窗缺少：' + label)
  }
  assert.ok(source.includes(':preview-src-list="proofImages"'))
  assert.ok(source.includes('const proofImages = computed'))
  assert.ok(source.includes('const skillTagsText = computed'))
  assert.ok(source.includes('detailData.serviceTypes'))
  assert.ok(source.includes('detailData.gameLevel'))
})

test('approving an application opens a confirmation dialog with applicant details and optional level', async () => {
  const source = await readFile(new URL('../src/views/player/PlayerList.vue', import.meta.url), 'utf8')
  const dialog = await readFile(new URL('../src/views/player/PlayerReviewDialog.vue', import.meta.url), 'utf8')
  for (const command of ['approve', 'reject']) assert.ok(source.includes(`command="${command}"`))
  assert.ok(source.includes("row.status !== 'PENDING'"))
  assert.ok(source.includes('adminPlayerApprove(row.id, levelId ?? undefined)'))
  assert.ok(source.includes('adminPlayerReject(row.id, reason)'))
  assert.ok(source.includes('csPlayerAudit(row.id,'))
  for (const label of ['真实姓名', '手机号', '游戏ID/段位', '擅长服务', '分配等级', '确认通过', '驳回原因']) {
    assert.ok(dialog.includes(label), '审核弹窗缺少：' + label)
  }
})
