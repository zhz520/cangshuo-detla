declare module 'virtual:delta/store-icon-parts' {
  const icons: Record<string,{
    frame: Record<string,string>
    parts: { tag:'path'|'rect'|'circle'; attrs:Record<string,string> }[]
  }>
  export default icons
}
