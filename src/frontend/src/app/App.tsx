import WorkspaceShell from '../features/spaces/WorkspaceShell'
import { deferredFeature } from '../shared/ui/deferredFeature'
import './App.css'

const BusinessWorkspace = deferredFeature(() => import('./BusinessWorkspace'), '正在打开组织工作台…', props => props.header)

export default function App() {
  return <WorkspaceShell>{(account, header, entry) => <BusinessWorkspace currentAccount={account} header={header} entry={entry} />}</WorkspaceShell>
}
