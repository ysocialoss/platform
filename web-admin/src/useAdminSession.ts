import { useCallback, useEffect, useState } from 'react'
import { AdminDashboardApi, ApiError } from '@ysocialoss/shared'
type Status = 'loading' | 'allowed' | 'anonymous' | 'forbidden' | 'unavailable'

export function useAdminSession() {
  const [status, setStatus] = useState<Status>('loading')
  const [revision, setRevision] = useState(0)
  const [signingOut, setSigningOut] = useState(false)
  const [error, setError] = useState('')
  const refresh = useCallback(() => {
    setStatus('loading')
    setRevision(value => value + 1)
  }, [])

  useEffect(() => {
    const controller = new AbortController()
    AdminDashboardApi.session(controller.signal)
      .then(() => { if (!controller.signal.aborted) setStatus('allowed') })
      .catch(cause => {
        if (controller.signal.aborted) return
        const status = cause instanceof ApiError ? cause.status : 0
        setStatus(status === 401 ? 'anonymous' : status === 403 ? 'forbidden' : 'unavailable')
      })
    return () => controller.abort()
  }, [revision])

  async function signOut() {
    setSigningOut(true)
    setError('')
    try {
      const response = await fetch('/auth/admin/logout', { method: 'POST', credentials: 'same-origin' })
      if (!response.ok) throw new Error('Sign-out failed.')
      window.history.replaceState(null, '', '/')
      refresh()
    } catch {
      setError('Could not sign out. Please try again.')
    } finally {
      setSigningOut(false)
    }
  }

  return { status, refresh, signOut, signingOut, error }
}
