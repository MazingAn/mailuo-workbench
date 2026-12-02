import { CalendarDays, ChartNoAxesColumn, Files, Layers, BookUser, BriefcaseBusiness, ClipboardCheck, ClipboardList, FilePenLine, FolderClosed,
  GitBranch, Headset, Landmark, ListChecks, ReceiptText, UsersRound, Workflow } from 'lucide-vue-next'
import type { WorkbenchCard } from '../../api/position-workbench'

const icons: Record<string,typeof FolderClosed> = {
  'my-meetings':CalendarDays, 'my-projects':Layers, 'my-approvals':Files, 'my-model-usage':ChartNoAxesColumn, 'my-work-records':BookUser,
  'project-intake':FolderClosed, 'bank-import':Landmark, customers:UsersRound, interviews:Headset, 'follow-ups':UsersRound, contracts:FilePenLine,
  'contract-follow-up':ListChecks, projects:FolderClosed, funds:Landmark, balances:ClipboardCheck, invoices:ReceiptText,
  'workflow-design':Workflow, 'domain-development':GitBranch, tasks:ClipboardList, directory:BookUser,
}
const actions: Record<string,string> = {
  customers:'管理客户档案', interviews:'开展客户访谈', 'follow-ups':'跟进客户', contracts:'管理合同台账',
  'contract-follow-up':'跟进合同履约', projects:'查看项目', funds:'办理资金核销', balances:'查看发票核销进度', invoices:'查看发票台账',
  'workflow-design':'设计研发流程', 'domain-development':'查看领域流程与开发任务', tasks:'查看待办', directory:'打开通讯录',
}
export const componentIcon = (id: string) => icons[id] ?? BriefcaseBusiness
export const componentAction = (card: WorkbenchCard) => actions[card.id] ?? card.label
const isTool = (card: WorkbenchCard) => card.id === 'tasks' || card.id === 'directory'
export function componentGroups(cards: WorkbenchCard[]) {
  return [
    {id:'business',label:'业务组件',cards:cards.filter(c=>!isTool(c))},
    {id:'tools',label:'常用工具',cards:cards.filter(isTool)},
  ].filter(group=>group.cards.length)
}
export function orderedSections(cards: WorkbenchCard[]) {
  const sections: {tools: boolean; cards: WorkbenchCard[]}[] = []
  for (const card of cards) {
    const tools = isTool(card)
    const previous = sections[sections.length - 1]
    if (previous?.tools === tools) previous.cards.push(card)
    else sections.push({tools,cards:[card]})
  }
  return sections
}
