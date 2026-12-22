import { useEffect, useEffectEvent, useState } from 'react'
import { api } from './api'

const LOADING = { items: [], hasNext: false, loading: true, error: null }

// Loads one page of a list. It loads again when the path or user changes,
// when reload() is called, or when options.reload is a new object; then it first
// waits for options.reload.waitFor. onLoaded(items) runs after each load and refresh.
// With refreshMs, the list is also updated quietly in the background, so changes
// made by other users appear without a page refresh. All options are optional.
export function useList(path, userId, { onLoaded, refreshMs, reload: signal } = {}) {
  const [reloadCount, setReloadCount] = useState(0)
  const waitFor = signal?.waitFor // a promise to wait for before loading
  const [result, setResult] = useState({ request: null, list: LOADING })

  // Names the request whose answer we want to see now. An answer to any other
  // request (an old page, clinic or user) is never shown.
  const request = `${path} ${userId} ${reloadCount} ${signal?.count}`
  const list = result.request === request ? result.list : LOADING

  // Lets the effect below call the newest onLoaded without loading the list again.
  const afterLoad = useEffectEvent((items) => onLoaded?.(items))

  useEffect(() => {
    let ignore = false

    async function load() {
      await waitFor
      if (ignore) return
      let newList
      try {
        const data = await api(path, { userId })
        newList = { items: data.items, hasNext: data.hasNext, loading: false, error: null }
      } catch (error) {
        newList = { items: [], hasNext: false, loading: false, error: error.message }
      }
      if (ignore) return
      setResult({ request, list: newList })
      if (!newList.error) afterLoad(newList.items)
    }
    load()

    // React runs this when the user moves on, so a late answer is ignored.
    return () => {
      ignore = true
    }
  }, [path, userId, request, waitFor])

  // The quiet refresh: no "Loading...", and a failed refresh keeps the list as it is.
  useEffect(() => {
    if (!refreshMs || list.loading) return
    let ignore = false
    let busy = false // one request at a time, so an old answer cannot replace a newer one

    async function refresh() {
      if (busy) return
      busy = true
      try {
        const data = await api(path, { userId })
        if (!ignore) {
          setResult({ request, list: { items: data.items, hasNext: data.hasNext, loading: false, error: null } })
          afterLoad(data.items)
        }
      } catch {
        // try again next time
      }
      busy = false
    }
    const timer = setInterval(refresh, refreshMs)

    return () => {
      ignore = true
      clearInterval(timer)
    }
  }, [path, userId, request, list.loading, refreshMs])

  // Shows "Loading..." at once.
  function reload() {
    setReloadCount((count) => count + 1)
  }

  return { ...list, reload }
}
