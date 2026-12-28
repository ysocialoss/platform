import { useEffect, useState } from 'react'
import { Alert, Button, Callout, Card, Classes, H1 } from '@blueprintjs/core'
import { AdminAccessError, AdminRoleRequiredError, adminRequest, setSignupsOpen, signupSettings } from './adminApi'
import type { SignupSettings } from './adminApi'
import { LoadingStatus } from './LoadingState'

export default function FeatureSignups({ onAccessLost }: { onAccessLost: () => void }) {
  const [data, setData] = useState<SignupSettings | null>(null)
  const [error, setError] = useState('')
  const [confirming, setConfirming] = useState(false)
  const [saving, setSaving] = useState(false)
  const [revision, setRevision] = useState(0)

  useEffect(() => {
    const controller = new AbortController()
    adminRequest('/api/admin/features/signups', controller.signal)
      .then(result => { if (!controller.signal.aborted) setData(signupSettings.parse(result)) })
      .catch(cause => {
        if (controller.signal.aborted) return
        if (cause instanceof AdminAccessError) onAccessLost()
        else setError(cause instanceof Error ? cause.message : 'Could not load the signup setting.')
      })
    return () => controller.abort()
  }, [revision, onAccessLost])

  async function save(open: boolean) {
    setSaving(true)
    setError('')
    try {
      setData(await setSignupsOpen(open))
    } catch (cause) {
      if (cause instanceof AdminAccessError) onAccessLost()
      else if (cause instanceof AdminRoleRequiredError) setError('Only admins can pause signups.')
      else setError(cause instanceof Error ? cause.message : 'Could not save the signup setting.')
    } finally {
      setConfirming(false)
      setSaving(false)
    }
  }

  return <section className="overview" aria-labelledby="feature-signups-heading">
    <header className="overview-heading">
      <H1 id="feature-signups-heading">Signups</H1>
    </header>
    {error && <Callout intent="danger" role="alert">{error} {!data && <Button onClick={() => { setError(''); setRevision(next => next + 1) }}>Retry</Button>}</Callout>}
    {!data && !error && <LoadingStatus label="Loading signup setting…" />}
    {data && <Card>
      <Callout intent={data.open ? 'success' : 'warning'} icon={data.open ? 'tick' : 'pause'} role="status">
        {data.open ? 'Signups are open. New people can use ysocial right away.' : 'Signups are paused. Nobody can create a new account.'}
      </Callout>
      <p className={Classes.TEXT_MUTED}>
        Pausing also applies to people who come through a referral link. Existing members can still sign in.
      </p>
      {!data.canEdit && <Callout intent="primary" icon="lock">Only admins can pause signups.</Callout>}
      <div className="admin-heading-actions">
        {data.open
          ? <Button intent="danger" icon="pause" disabled={!data.canEdit || saving} onClick={() => setConfirming(true)}>Pause signups</Button>
          : <Button intent="primary" icon="play" loading={saving} disabled={!data.canEdit || saving} onClick={() => void save(true)}>Open signups</Button>}
      </div>
    </Card>}
    {confirming && <Alert isOpen intent="danger" icon="pause" loading={saving} cancelButtonText="Cancel" confirmButtonText="Pause signups"
      onCancel={() => setConfirming(false)} onConfirm={() => void save(false)}>
      <p>Stop everyone from creating new accounts until an admin opens signups again?</p>
    </Alert>}
  </section>
}
