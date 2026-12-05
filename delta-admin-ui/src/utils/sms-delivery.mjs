const events = {
  "ORDER_PAID": "新订单",
  "NEW_ORDER": "新订单",
  "ORDER_ASSIGNED": "已指派打手",
  "ORDER_ACCEPTED": "打手已接单",
  "ORDER_STARTED": "已开始服务",
  "ORDER_COMPLETED": "服务已完成",
  "ORDER_CONFIRMED": "订单已确认",
  "ORDER_CANCELLED": "订单已取消",
  "ORDER_REFUNDED": "订单已退款",
  "REFUND_REQUESTED": "退款申请已提交",
  "REFUND_CS_REVIEWING": "退款客服核验中",
  "REFUND_CS_REVIEWED": "退款已初审",
  "REFUND_ADMIN_APPROVED": "退款已批准",
  "REFUND_ADMIN_REJECTED": "退款已驳回",
  "REFUND_PROCESSING": "退款处理中",
  "REFUND_SUCCEEDED": "退款成功",
  "REFUND_FAILED": "退款失败",
  "WITHDRAW_APPLY": "提现申请待处理",
  "WITHDRAW_COMPLETED": "提现已完成",
  "WITHDRAW_REJECTED": "提现已驳回",
  "NEW_COMPLAINT": "新投诉待处理",
  "COMPLAINT_APPEALED": "投诉申诉待处理",
  "COMPLAINT_REFUND_PENDING": "投诉退款待审批",
  "COMPLAINT_RESOLVED": "投诉已处理",
  "PLAYER_APPLICATION_SUBMITTED": "新入驻申请待审核",
  "PLAYER_APPROVED": "入驻审核通过",
  "PLAYER_REJECTED": "入驻审核驳回",
  "MATERIAL_SUBMITTED": "主页素材待审核",
  "MATERIAL_REVIEWED": "素材审核完成",
  "PLAYER_FROZEN": "打手已冻结",
  "PLAYER_UNFROZEN": "打手已解冻"
}
const reasons = {
  SMS_TEMPLATE_NOT_CONFIGURED: '业务模板未配置或未启用',
  SMS_TEMPLATE_INVALID: '模板参数不符合要求',
  SMS_GATEWAY_DISABLED: '短信网关未启用',
  SMS_GATEWAY_NOT_CONFIGURED: '未配置本实例的短信网关',
  SMS_PHONE_MISSING: '接收人未绑定手机号',
  SMS_REQUEST_KEY_INVALID: '发送请求标识无效',
  SMS_DAILY_LIMIT: '已达到每日发送上限',
  SMS_MONTHLY_LIMIT: '已达到每月发送上限',
  SMS_TEMPLATE_VERSION_INVALID: '授权中心模板版本配置无效',
  SMS_ACCOUNT_DISABLED: '短信账户已停用',
  SMS_PHONE_INVALID: '手机号格式不正确',
  SMS_INSUFFICIENT_BALANCE: '可用余额不足，请充值后再发送',
  SMS_INSUFFICIENT_PACKAGE: '可用套餐额度不足',
  SMS_CLIENT_VERSION_REQUIRED: '缺少客户端版本',
  SMS_CLIENT_VERSION_INVALID: '客户端版本格式错误',
  SMS_PACKAGE_EMPTY: '短信套餐额度已用完',
  SMS_LOW_BALANCE: '短信账户余额不足',
  SMS_PROVIDER_REJECTED: '短信供应商明确拒绝受理',
  SMS_DELIVERY_FAILED: '运营商回执：投递失败',
  SMS_SEND_FAILED: '未记录可核实的渠道结果，不自动重发',
  SMS_DELIVERY_UNKNOWN: '发送结果未确认，不自动重发',
  SMS_EXPIRED: '已超过通知有效期',
  SMS_CLIENT_VERSION_TOO_LOW: '当前客户端版本不满足模板要求'
}
export function eventName(key) { return events[key] || key || '—' }
export function failureReason(key) { return reasons[key] || key || '—' }
export function statusCounts(rows) {
  const count = { sent: 0, pending: 0, unknown: 0, failed: 0 }
  for (const { status } of rows) {
    if (status === 'SENT') count.sent++
    else if (['PENDING', 'RETRY', 'SENDING'].includes(status)) count.pending++
    else if (status === 'DELIVERY_UNKNOWN') count.unknown++
    else if (['FAILED', 'EXPIRED', 'REJECTED'].includes(status)) count.failed++
  }
  return count
}

export const receiptStates = {
  RESERVED: '已预占，尚未确认受理', ACCEPTED: '已受理，未确认送达',
  DELIVERED: '回执已送达', FAILED: '发送或回执失败', UNKNOWN: '结果未知'
}
export const smsScenes = {
  LOGIN: '登录验证码', RESET: '重置密码验证码', BIND_OLD: '旧手机号验证', BIND_NEW: '新手机号验证',
  WECHAT_BIND: '微信绑定验证', NEW_ORDER: '新订单', ORDER_STATUS: '订单进度',
  REFUND_STATUS: '退款与提现', COMPLAINT_STATUS: '投诉处理', STAFF_REVIEW: '人员与素材审核', GENERAL: '其他短信'
}

export function mayRetrySms(row) {
  const event = String(row.event_type || '')
  return ['RETRY', 'FAILED'].includes(row.status)
    && !['SMS_SEND_FAILED', 'SMS_DELIVERY_UNKNOWN'].includes(row.last_error)
    && !/^(REFUND_|ORDER_REFUND)/.test(event)
    && !['ORDER_CANCEL_REFUND', 'COMPLAINT_REFUND_PENDING'].includes(event)
}
