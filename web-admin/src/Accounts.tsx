import { useEffect, useState } from 'react'
import { Alert, Button, ButtonGroup, Callout, Card, Classes, H1, HTMLTable, NonIdealState, Tab, Tabs, Tag } from '@blueprintjs/core'
import { z } from 'zod'
import { AdminAccessError, adminRequest } from './adminApi'
import { LoadingRows, LoadingStatus } from './LoadingState'
import { useHistoryPage } from './useHistoryPage'
import { AccountActionDialog } from './UserActions'
import UserAvatar from './UserAvatar'

const accountList = z.object({
  accounts: z.array(z.object({
    id: z.uuid(), handle: z.string(), name: z.string(), avatarUrl: z.string().nullable(),
    joined: z.string(), newUntil: z.string().nullable(), heldAt: z.string().nullable(), holdReason: z.string().nullable(),
    invitedBy: z.string().nullable(), postCount: z.number(), followingCount: z.number(),
    alerts: z.array(z.object({ id: z.uuid(), kind: z.string(), detail: z.string(), createdAt: z.string() })),
    recentPosts: z.array(z.object({ id: z.uuid(), content: z.string(), createdAt: z.string() })),
  })),
  hasNextPage: z.boolean(),
  canManage: z.boolean(),
})
type Account = z.infer<typeof accountList>['accounts'][number]
type TabId = 'held' | 'alerts' | 'new'
type Confirmation = { account: Account; action: 'release' | 'dismiss-alerts' }

const kindLabels: Record<string, string> = {
  rate_limit: 'Too fast', daily_block: 'Daily limit', repeated_text: 'Repeated text', referral_burst: 'Many referrals',
}
const emptyTitles: Record<TabId, string> = {
  held: 'No accounts on hold', alerts: 'No open alerts', new: 'No accounts in their first 72 hours',
}

export default function Accounts({ onAccessLost, onOpenUser }: {
  onAccessLost: () => void
  onOpenUser: (id: string) => void
}) {
  const [tab, setTab] = useState<TabId>('held')
  const [page, setPage] = useHistoryPage()
  const [revision, setRevision] = useState(0)
  const [result, setResult] = useState<z.infer<typeof accountList> | null>(null)
  const [error, setError] = useState('')
  const [notice, setNotice] = useState('')
  const [confirmation, setConfirmation] = useState<Confirmation | null>(null)
  const [saving, setSaving] = useState(false)
  const [actionError, setActionError] = useState('')
  const [banning, setBanning] = useState<Account | null>(null)

  useEffect(() => {
    const controller = new AbortController()
    adminRequest('/api/admin/accounts?' + new URLSearchParams({ tab, page: String(page) }), controller.signal)
      .then(value => {
        if (controller.signal.aborted) return
        setResult(accountList.parse(value))
        setError('')
      })
      .catch(cause => {
        if (controller.signal.aborted) return
        if (cause instanceof AdminAccessError) onAccessLost()
        else setError(cause instanceof Error ? cause.message : 'Could not load the accounts.')
      })
    return () => controller.abort()
  }, [tab, page, revision, onAccessLost])

  function load(nextPage: number) {
    setPage(nextPage)
    setResult(null)
    setError('')
    setRevision(current => current + 1)
  }

  function finish(message: string) {
    setNotice(message)
    load(result?.accounts.length === 1 && page > 1 ? page - 1 : page)
  }

  async function apply({ account, action }: Confirmation) {
    setSaving(true)
    setActionError('')
    try {
      await adminRequest(`/api/admin/accounts/${account.id}/${action}`, undefined, { method: 'POST' })
      setConfirmation(null)
      finish(action === 'release' ? `@${account.handle} released.` : `Alerts for @${account.handle} dismissed.`)
    } catch (cause) {
      if (cause instanceof AdminAccessError) onAccessLost()
      else setActionError(cause instanceof Error ? cause.message : 'Could not update this account.')
    } finally {
      setSaving(false)
    }
  }

  function ask(account: Account, action: Confirmation['action']) {
    setActionError('')
    setConfirmation({ account, action })
  }

  return <section className="overview" aria-labelledby="accounts-title">
    <header className="overview-heading">
      <H1 id="accounts-title">Accounts</H1>
      <Button icon="refresh" variant="minimal" onClick={() => load(page)}>Refresh</Button>
    </header>
    {notice && <Callout className="admin-notice" intent="success" role="status">{notice}</Callout>}
    <Card className="admin-panel">
      <div className="admin-toolbar">
        <Tabs id="accounts" selectedTabId={tab} onChange={next => { setTab(next as TabId); setNotice(''); load(1) }}>
          <Tab id="held" title="On hold" />
          <Tab id="alerts" title="Alerts" />
          <Tab id="new" title="New" />
        </Tabs>
      </div>
      {error && <Callout intent="danger" role="alert">{error} <Button onClick={() => load(page)}>Retry</Button></Callout>}
      {!error && !result && <div className="admin-list-body">
        <LoadingStatus label="Loading accounts…" /><LoadingRows rows={4} />
      </div>}
      {result && <>
        {result.accounts.length ? <div className="overview-table-scroll">
          <HTMLTable striped className="overview-table">
            <thead><tr>
              <th scope="col">Account</th><th scope="col">{tab === 'held' ? 'On hold since' : 'Joined'}</th>
              <th scope="col">Activity</th><th scope="col">Alerts</th>{result.canManage && <th scope="col">Decision</th>}
            </tr></thead>
            <tbody>{result.accounts.map(account => {
              const since = tab === 'held' && account.heldAt ? account.heldAt : account.joined
              return <tr key={account.id}>
                <td>
                  <Button variant="minimal" alignText="left" className="admin-user-link"
                    icon={<UserAvatar src={account.avatarUrl} />} onClick={() => onOpenUser(account.id)}>
                    <strong>{account.name || account.handle}</strong>
                    <span className={Classes.TEXT_MUTED}>@{account.handle}</span>
                  </Button>
                  {account.invitedBy && <div className={Classes.TEXT_MUTED}>Invited by @{account.invitedBy}</div>}
                </td>
                <td>
                  <time dateTime={since}>{new Date(since).toLocaleString()}</time>
                  {tab === 'held' && account.holdReason && <div className={Classes.TEXT_MUTED}>{account.holdReason}</div>}
                  {tab !== 'held' && account.heldAt && <div><Tag minimal intent="warning">On hold</Tag></div>}
                </td>
                <td>
                  <div>{account.postCount.toLocaleString()} posts · follows {account.followingCount.toLocaleString()}</div>
                  {account.recentPosts.map(post => <div key={post.id} className={Classes.TEXT_MUTED}>{post.content || 'Post without text'}</div>)}
                </td>
                <td>{account.alerts.map(alert => <div key={alert.id}>
                  <Tag minimal intent="warning">{kindLabels[alert.kind] ?? alert.kind}</Tag> {alert.detail}
                </div>)}</td>
                {result.canManage && <td><ButtonGroup>
                  {account.heldAt
                    ? <Button size="small" intent="success" icon="unlock" onClick={() => ask(account, 'release')}>Release</Button>
                    : account.alerts.length > 0 && <Button size="small" icon="tick" onClick={() => ask(account, 'dismiss-alerts')}>Dismiss</Button>}
                  <Button size="small" intent="danger" icon="ban-circle" onClick={() => setBanning(account)}>Ban</Button>
                </ButtonGroup></td>}
              </tr>
            })}</tbody>
          </HTMLTable>
        </div> : <NonIdealState icon="tick-circle" title={emptyTitles[tab]} />}
        {(page > 1 || result.hasNextPage) && <div className="admin-pagination">
          <span className={Classes.TEXT_MUTED}>Page {page}</span>
          <ButtonGroup>
            <Button icon="chevron-left" disabled={page === 1} onClick={() => load(page - 1)}>Previous</Button>
            <Button endIcon="chevron-right" disabled={!result.hasNextPage} onClick={() => load(page + 1)}>Next</Button>
          </ButtonGroup>
        </div>}
      </>}
    </Card>
    {confirmation && <Alert isOpen icon={confirmation.action === 'release' ? 'unlock' : 'tick'} intent="success" loading={saving}
      confirmButtonText={confirmation.action === 'release' ? 'Release account' : 'Dismiss alerts'} cancelButtonText="Cancel"
      onCancel={() => setConfirmation(null)} onConfirm={() => void apply(confirmation)}>
      <p>{confirmation.action === 'release'
        ? `Let @${confirmation.account.handle} post, follow and message again? Their open alerts are resolved.`
        : `Dismiss all open alerts for @${confirmation.account.handle}?`}</p>
      {actionError && <Callout intent="danger" role="alert">{actionError}</Callout>}
    </Alert>}
    {banning && <AccountActionDialog user={{ id: banning.id, handle: '@' + banning.handle }} action="ban"
      onClose={() => setBanning(null)} onAccessLost={onAccessLost} onSaved={() => {
        setBanning(null)
        finish(`@${banning.handle} banned.`)
      }} />}
  </section>
}
