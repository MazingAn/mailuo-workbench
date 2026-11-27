import { createApp, h, ref, nextTick } from 'vue'
import { ElConfigProvider } from 'element-plus'
import { interfaceLocale } from '/src/ui/locale.ts'
import EmployeeImportDialog from '/src/ui/employees/EmployeeImportDialog.vue'
import ContractOriginalPreview from '/src/ui/contract-intake/ContractOriginalPreview.vue'
import { restoreSession } from '/src/application/session.ts'
import '/src/ui/theme.css'
import '/src/ui/admin-theme.css'
const org={ id:'sales', displayName:'商务部', actions:['organization.edit'] }
let calls=[], saved=0, ocrReads=0, imported=0
window.__TAURI_INTERNALS__={invoke:async(name,args)=>{
  if(name==='current_session')return {employeeId:'qa',displayName:'隔离检查',permissions:['directory.manage'],globalPermissions:['directory.manage']}
  if(name==='import_employee_profiles'){
    calls.push(structuredClone(args))
    return args.rows.map(row=>{
      if(row.profile.workEmail==='invalid') return {...row,status:'ERROR',message:'请填写有效的工作邮箱'}
      if(args.commit && row.id==='ML-002')return {...row,status:'ERROR',message:'无权在该部门建立此员工档案'}
      if(args.commit)saved++
      return {...row,status:args.commit?'IMPORTED':'READY',message:args.commit?'已建档':'可导入'}
    })
  }
  if(name==='prepare_contract_pdf')return Number(await(await fetch('/__pdf_length')).text())
  if(name==='read_contract_pdf_range')return(await fetch(`/__pdf_range?begin=${args.begin}&end=${args.end}`)).arrayBuffer()
  if(name==='read_contract_ocr_page'){
    ocrReads++
    if(args.retryId!=='00000000-0000-0000-0000-000000000145'||args.page!==7)throw Error('原文定位请求不正确')
    return {page:7,width:2400,height:3200,regions:[{text:'验收合格后六年质保到期',confidence:.99,polygons:[[[.12,.4],[.8,.4],[.8,.44],[.12,.44]]]}]}
  }
  throw Error('Unexpected command '+name)
}}
const showImport=ref(true)
const app=createApp({setup(){return()=>h(ElConfigProvider,{locale:interfaceLocale},()=>showImport.value
  ?h(EmployeeImportDialog,{departments:[org],allowUnassigned:false,onClose:()=>{showImport.value=false},onImported:()=>imported++})
  :h(ContractOriginalPreview,{draftId:'00000000-0000-0000-0000-000000000399',page:7,quote:'验收合格后六年质保到期',extractionId:'00000000-0000-0000-0000-000000000145',overlay:false,style:'height:100vh;width:650px'}))}})
function require(value,message){if(!value)throw Error(message)}
async function waitFor(check,message){for(let i=0;i<220;i++){await nextTick();if(check())return;await new Promise(r=>setTimeout(r,35))}throw Error(message)}
;(async()=>{
  await restoreSession();app.mount('#test')
  const csv=['员工编号,姓名,归属部门,入职日期,工作邮箱',...Array.from({length:101},(_,i)=>`ML-${String(i+1).padStart(3,'0')},员工${i+1},商务部,2026.1,${i===100?'invalid':'employee'+i+'@example.com'}`),'BAD-ORG,无权部门,财务部,2026,','DUP,重复一,商务部,2026,','DUP,重复二,商务部,2026,'].join('\r\n')
  const transfer=new DataTransfer();transfer.items.add(new File(['\uFEFF'+csv],'员工批量.csv',{type:'text/csv'}))
  await waitFor(()=>document.querySelector('input[type=file]'),'导入文件入口未显示')
  const input=document.querySelector('input[type=file]');input.files=transfer.files;input.dispatchEvent(new Event('change',{bubbles:true}))
  await waitFor(()=>document.body.textContent.includes('确认导入 100 行')&&!document.querySelector('.el-button.is-loading'),'批量预检未完成')
  require(calls.length===2&&calls[0].rows.length===100&&calls[1].rows.length===1,'未按100行分批预检')
  require(saved===0,'预检产生了写入')
  require(calls[0].rows[0].profile.hireDate==='2026-01-01','没有复用日期预处理器')
  require(calls[0].rows[0].profile.homeOrganizationId==='sales','部门名称未转换为编号')
  require(!JSON.stringify(calls).includes('BAD-ORG'),'本地无权部门校验被绕过')
  const button=[...document.querySelectorAll('button')].find(b=>b.textContent.includes('确认导入 100 行'));button.click()
  await waitFor(()=>document.body.textContent.includes('99 行已建档')&&!document.querySelector('.el-button.is-loading'),'导入结果未显示')
  require(calls.length===3&&calls[2].commit&&calls[2].rows.length===100,'提交包含未通过预检的行')
  require(saved===99&&imported===1,'成功结果未刷新列表或越权行被提交')
  require(document.querySelectorAll('.el-table tbody tr').length===20,'导入表格未分页')
  showImport.value=false;await nextTick()
  await waitFor(()=>document.querySelector('.contract-original-highlight'),'扫描原文没有坐标高亮')
  require(ocrReads===1,'重复或缺少扫描页坐标请求')
  const box=document.querySelector('.contract-original-highlight'),canvas=document.querySelector('canvas')
  require(Math.abs(parseFloat(box.style.left)/parseFloat(canvas.style.width)-.12)<.001,'扫描坐标未跟随页面宽度')
  require(getComputedStyle(box).clipPath.startsWith('polygon('),'没有使用真实文字多边形')
  require(document.body.textContent.includes('对应原文已高亮'),'定位结果不是中文')
  document.body.dataset.result='passed'
})().catch(error=>document.body.dataset.result=error.message)
