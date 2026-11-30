// 只读真实目录、词包及项目权限；口令只由本次进程环境提供，不写入结果。
import {readFile,writeFile} from 'node:fs/promises'
const config=await readFile('E:/mailuo-workbench/backend/src/main/resources/application.properties','utf8')
const property=name=>config.split(/\r?\n/).find(line=>line.startsWith(name+'='))?.slice(name.length+1).trim()
const base='http://127.0.0.1:8080',tokens=[]
async function request(path,token,body){const response=await fetch(base+path,{method:body===undefined?'GET':'POST',headers:{'Content-Type':'application/json',...(token?{Authorization:'Bearer '+token}:{})},...(body===undefined?{}:{body:JSON.stringify(body)}),signal:AbortSignal.timeout(20000)});if(!response.ok)throw Error(path+': HTTP '+response.status);return response.status===204?null:response.json()}
async function login(username,password){const session=await request('/api/v1/auth/login',null,{username,password});tokens.push(session.accessToken);return session.accessToken}
const result={at:new Date().toISOString(),evidenceStage:'当前实现的只读接口快照，不是修复前基线',readOnly:true,formalBusinessWrites:false}
try{
 const admin=await login(property('mailuo.admin.username'),property('mailuo.admin.password'))
 const directory=await request('/api/v1/admin/directory',admin)
 const person=directory.people.find(p=>p.displayName==='王臣')??directory.people.find(p=>p.displayName==='王晨')
 if(!person?.username)throw Error('没有找到目标员工的现有账号')
 result.employee={id:person.id,name:person.displayName,username:person.username}
 const employee=await login(person.username,process.env.MAILUO_QA_INITIAL_PASSWORD)
 const me=await request('/api/v1/me',employee),batch=await request('/api/v1/speech/lexicon/sync',employee,{cursor:null})
 result.permissions=me.permissions;result.lexicon={count:batch.upserts.length,kinds:batch.upserts.reduce((rows,t)=>(rows[t.kind]=(rows[t.kind]||0)+1,rows),{}),targetEmployee:batch.upserts.filter(t=>t.text===person.displayName).map(t=>({id:t.id,text:t.text,kind:t.kind})),customers:batch.upserts.filter(t=>t.kind==='CUSTOMER_PERSON').map(t=>({id:t.id,text:t.text,kind:t.kind}))}
 result.projects=await request('/api/v1/projects',employee)
 result.projectContext=await request('/api/v1/projects/context',employee)
 result.roles=(await request('/api/v1/admin/access/roles',admin)).map(r=>({id:r.id,name:r.name,permissions:r.permissions}))
 await writeFile(new URL('../people-identity-'+(process.env.MAILUO_QA_PHASE||'current')+'-results.json',import.meta.url),JSON.stringify(result,null,2))
 console.log(JSON.stringify({employee:result.employee.name,terms:result.lexicon.count,kinds:result.lexicon.kinds,targetPresent:result.lexicon.targetEmployee.length>0,projects:result.projects.items.length,projectOrganizations:result.projectContext.organizations.length}))
}finally{for(const token of tokens)await request('/api/v1/auth/logout',token,{}).catch(()=>{})}
