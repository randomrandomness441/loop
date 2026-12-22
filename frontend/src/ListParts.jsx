// Shown in place of a list that is loading, failed or empty.
export function ListStatus({ list, emptyText }) {
  if (list.loading) return <p role="status">Loading...</p>
  if (list.error) {
    return (
      <div className="message error" role="alert">
        <p>{list.error}</p>
        <button onClick={() => list.reload()}>Try again</button>
      </div>
    )
  }
  if (list.items.length === 0) return <p>{emptyText}</p>
  return null
}

export function Pager({ page, hasNext, disabled, onChange }) {
  if (page === 0 && !hasNext) return null
  return (
    <nav className="pager" aria-label="Pages">
      <button disabled={disabled || page === 0} onClick={() => onChange(page - 1)}>
        Previous
      </button>
      <span>Page {page + 1}</span>
      <button disabled={disabled || !hasNext} onClick={() => onChange(page + 1)}>
        Next
      </button>
    </nav>
  )
}
