import type { AxiosRequestConfig } from 'axios'

/** Admin interceptors resolve the API envelope, not an AxiosResponse or its data alone. */
interface Envelope<T> { code: number; data?: T; msg?: string }
type Options = AxiosRequestConfig & { silent?: boolean; loading?: boolean; dedupe?: boolean }
type Read = <T = unknown>(url: string, options?: Options) => Promise<Envelope<T>>
type Write = <T = unknown>(url: string, data?: unknown, options?: Options) => Promise<Envelope<T>>
interface Request {
  <T = unknown>(options: Options): Promise<Envelope<T>>
  request: Request
  get: Read; head: Read; delete: Read; options: Read
  post: Write; put: Write; patch: Write
}
declare const request: Request
export default request
