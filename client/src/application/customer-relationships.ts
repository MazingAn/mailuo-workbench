import {customerRelationshipApi} from '../api/customer-relationships'
import {withSession} from './session'
export const customerRelationshipActions={
  graph:(...args:Parameters<typeof customerRelationshipApi.graph>)=>withSession(()=>customerRelationshipApi.graph(...args)),
  assignees:(...args:Parameters<typeof customerRelationshipApi.assignees>)=>withSession(()=>customerRelationshipApi.assignees(...args)),
  replace:(...args:Parameters<typeof customerRelationshipApi.replace>)=>withSession(()=>customerRelationshipApi.replace(...args)),
  history:(...args:Parameters<typeof customerRelationshipApi.history>)=>withSession(()=>customerRelationshipApi.history(...args)),
  interview:(id:string,itemId:string)=>withSession(()=>customerRelationshipApi.interview(id,itemId)),
  task:(itemId:string)=>withSession(()=>customerRelationshipApi.task(itemId)),
  record:(...args:Parameters<typeof customerRelationshipApi.record>)=>withSession(()=>customerRelationshipApi.record(...args)),
  confirm:(...args:Parameters<typeof customerRelationshipApi.confirm>)=>withSession(()=>customerRelationshipApi.confirm(...args)),
  links:(...args:Parameters<typeof customerRelationshipApi.links>)=>withSession(()=>customerRelationshipApi.links(...args)),
}
