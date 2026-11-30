export function imageUpload(file: File): FormData {
  if (!['image/jpeg','image/png','image/webp'].includes(file.type) || !file.size || file.size > 8*1024*1024)
    throw new Error('请选择不超过 8MB 的 JPG、PNG 或 WebP 图片')
  const data=new FormData()
  // Do not send the user's original filename, which may contain identifying data.
  data.append('file',file,'image.'+({ 'image/jpeg':'jpg','image/png':'png','image/webp':'webp' } as Record<string,string>)[file.type])
  return data
}
