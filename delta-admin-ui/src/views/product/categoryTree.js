// The public tree omits disabled rows; the editor must be able to reopen them.
export function categoryTree(rows) {
  const roots = new Map(rows.filter(row => !Number(row.parentId)).map(row => [String(row.id), { ...row }]))
  for (const child of rows) {
    const parent = roots.get(String(child.parentId))
    if (parent) (parent.children ??= []).push(child)
  }
  return [...roots.values()]
}
