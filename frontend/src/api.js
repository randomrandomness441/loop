// All backend calls go through here so every failure becomes a readable Error.
// error.status is the HTTP status, or undefined when no usable answer arrived.
export async function api(path, { method = 'GET', body, userId } = {}) {
  const headers = {}
  if (body) headers['Content-Type'] = 'application/json'
  if (userId) headers['X-User-Id'] = userId

  let response
  let data
  try {
    response = await fetch(`/api${path}`, {
      method,
      headers,
      body: body ? JSON.stringify(body) : undefined,
      cache: 'no-store', // always fresh, and never mixed up between users
      signal: AbortSignal.timeout(15000), // give up after 15 seconds
    })
    data = await response.json()
  } catch {
    data = null // no answer, or an answer that is not JSON
  }

  if (!response?.ok || !data) {
    const error = new Error(data?.detail ?? 'Cannot reach the server')
    error.status = response?.status
    throw error
  }
  return data
}
