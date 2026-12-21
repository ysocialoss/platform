import { Button, FormGroup, HTMLSelect, InputGroup } from '@blueprintjs/core'
import { useEffect, useState, type FormEvent } from 'react'

type Persona = { name: string; description: string; role: string }

export function StagingSignIn({ onSignedIn }: { onSignedIn: () => void }) {
  const [personas, setPersonas] = useState<Persona[]>([])
  const [persona, setPersona] = useState('')
  const [password, setPassword] = useState('')
  const [error, setError] = useState('')
  const [busy, setBusy] = useState(false)

  useEffect(() => {
    const controller = new AbortController()
    fetch('/auth/staging/personas', { credentials: 'same-origin', signal: controller.signal })
      .then(response => (response.ok ? response.json() : null))
      .then((body: { personas: Persona[] } | null) => {
        const staff = body?.personas.filter(item => item.role !== 'user') ?? []
        setPersonas(staff)
        setPersona(staff[0]?.name ?? '')
      })
      .catch(() => {})
    return () => controller.abort()
  }, [])

  async function submit(event: FormEvent) {
    event.preventDefault()
    setBusy(true)
    setError('')
    try {
      const response = await fetch('/auth/staging/login', {
        method: 'POST',
        credentials: 'same-origin',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ persona, password, client: 'admin' }),
      })
      if (!response.ok) throw new Error()
      onSignedIn()
    } catch {
      setError('Wrong persona or password.')
    } finally {
      setBusy(false)
    }
  }

  if (!personas.length) return null
  return <form onSubmit={submit} className="admin-staging-sign-in">
    <FormGroup label="Staging persona" labelFor="staging-persona">
      <HTMLSelect id="staging-persona" value={persona} onChange={event => setPersona(event.target.value)} fill
        options={personas.map(item => ({ value: item.name, label: `@${item.name} - ${item.description}` }))} />
    </FormGroup>
    <FormGroup label="Persona password" labelFor="staging-password">
      <InputGroup id="staging-password" type="password" value={password} onChange={event => setPassword(event.target.value)} />
    </FormGroup>
    {error && <p role="alert">{error}</p>}
    <Button type="submit" loading={busy} disabled={!password}>Sign in as @{persona}</Button>
  </form>
}
