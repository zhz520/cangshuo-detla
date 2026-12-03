const counts = new Intl.NumberFormat('zh-CN')
const decimals = new Intl.NumberFormat('zh-CN', { maximumFractionDigits: 2 })

export function resourceMetrics(data) {
  const metric = (label, count, unit, bytes) => {
    if (!Number.isSafeInteger(count) || count < 0 ||
        (unit !== '项' && (!Number.isSafeInteger(bytes) || bytes < 0))) {
      throw new Error('系统资源响应不完整')
    }
    return {
      label, value: counts.format(count), unit,
      size: bytes === undefined ? '' : bytes > 0 && bytes / 1048576 < 0.01
        ? '< 0.01 MB' : `${decimals.format(bytes / 1048576)} MB`
    }
  }
  return [
    metric('已启用功能模块', data?.enabledModuleCount, '项'),
    metric('数据库', data?.databaseTableCount, '张表', data?.databaseBytes),
    metric('附件', data?.attachmentCount, '个', data?.attachmentBytes),
    metric('图片', data?.imageCount, '张', data?.imageBytes)
  ]
}
