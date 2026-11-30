// The renewal transport is injected to avoid recursively entering the business request interceptor.
export const refreshStaff = (send, credential) => send({
  url: '/cs/auth/refresh', method: 'post', silent: true, _renewCredential: credential
})

export async function forceOffline(id) {
  const { default: request } = await import('@/utils/request')
  return request({ url: `/system/admin/${id}/force-offline`, method: 'post' })
}
