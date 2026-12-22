import { useEffect, useEffectEvent, useState } from 'react'
import { api } from './api'

const LOADING = { items: [], hasNext: false, loading: true, error: null }

// Loads one page of a list. It loads again when the path or user changes,
// or when reload() is called. onLoaded(items) is optional and runs after each load.
export function useList(path, userId, onLoaded) {
  const [reloadCount, setReloadCount] = useState(0)
  const [waitFor, setWaitFor] = useState(null) // a promise to wait for before loading
  const [result, setResult] = useState({ request: null, list: LOADING })

  // Names the request whose answer we want to see now. An answer to any other
  // request (an old page, clinic or user) is never shown.
  const request = `${path} ${userId} ${reloadCount}`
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

  // Shows "Loading..." at once. With a promise, the request is sent when that promise is done.
  function reload(promise = null) {
    setWaitFor(promise)
    setReloadCount((count) => count + 1)
  }

  return { ...list, reload }
}
