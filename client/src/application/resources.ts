import { resourceApi } from '../api/resources'
import { withSession } from './session'
export const resourceKindLabels:Record<string,string>={BUSINESS_EVIDENCE:'业务资料依据',WORKPLACE_DIRECTORY:'工作通讯录',CONTRACT_REGISTER_QUERY:'合同台账查询',CONTRACT_PROJECT_OPERATION:'合同项目办理回执',EMPLOYEE:'员工',INVOICE:'发票',PROJECT:'项目',CONTRACT:'合同',PROJECT_CONTRACT_AMOUNT:'合同金额依据',DOCUMENT:'项目资料',CUSTOMER:'客户',TASK:'待办',SOP:'业务流程'}
export const resourceKey=(reference:{kind:string;id:string})=>reference.kind+':'+reference.id
export const resourceActions={
  search:(...args:Parameters<typeof resourceApi.search>)=>withSession(()=>resourceApi.search(...args)),
  labels:(...args:Parameters<typeof resourceApi.labels>)=>withSession(()=>resourceApi.labels(...args)),
  resolve:(...args:Parameters<typeof resourceApi.resolve>)=>withSession(()=>resourceApi.resolve(...args)),
  share:(...args:Parameters<typeof resourceApi.share>)=>withSession(()=>resourceApi.share(...args)),
  discussion:(...args:Parameters<typeof resourceApi.discussion>)=>withSession(()=>resourceApi.discussion(...args)),
}
