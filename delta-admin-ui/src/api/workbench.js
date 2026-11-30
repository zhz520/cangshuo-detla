import request from '@/utils/request'

export const getWorkbenchSummary = () => request.get('/workbench/summary', { silent: true, loading: false })
