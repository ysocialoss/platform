import type { ComponentType } from 'react'
import type { IconName } from '@blueprintjs/icons'
import FeatureSignups from './FeatureSignups'
import Events from './Events'

export type FeaturePage = {
  id: string
  title: string
  icon: IconName
  Page: ComponentType<{ onAccessLost: () => void; pathname: string; onNavigate: (path: string) => void }>
}

export const featurePages: FeaturePage[] = [
  { id: 'signups', title: 'Signups', icon: 'new-person', Page: FeatureSignups },
  { id: 'events', title: 'Events', icon: 'calendar', Page: Events },
]
