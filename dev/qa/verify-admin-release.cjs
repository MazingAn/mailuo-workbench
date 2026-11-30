'use strict'
const fs=require('node:fs')
const path=require('node:path')
const assert=require('node:assert/strict')
const {spawnSync}=require('node:child_process')
const {randomUUID,randomBytes,createHash}=require('node:crypto')
const {setTimeout:delay}=require('node:timers/promises')
const root=path.resolve(__dirname,'../..')
const release=process.argv[2]
if(!release || !/^[a-zA-Z0-9][a-zA-Z0-9_-]*$/.test(release))throw Error('请传入待测的 staging 版本名')
const evidence=path.join(root,'acceptance','releases',release)
fs.mkdirSync(evidence,{recursive:true})
const stage=path.join(root,'runtime/workstation/staging',release)
process.argv[2]=path.join(stage,'workstation.jar')
process.env.MAILUO_UI_CLIENT=path.join(stage,'mailuo-workbench-desktop.exe')
const {withIsolatedWorkbench}=require(path.join(root,'dev/verify-sop.cjs'))
const {withLocalModel}=require('./local-model.cjs')
const {native}=require(path.join(root,'frontend/design-review/2026-11-25/checks/projects-live.cjs'))
const report={passed:false,stages:[],screens:[],modelCalls:[],views:{}}
const stageNote=s=>{report.stages.push(s);console.log(s)}
const btn=(p,name)=>p.getByRole('button',{name,exact:true})
const link=(p,name)=>p.getByRole('link',{name,exact:true})
async function shot(p,name){await p.screenshot({path:path.join(evidence,name),scale:'css'});report.screens.push(name)}
async function login(p,a){await p.locator('#username').fill(a.username);await p.locator('#password').fill(a.password);await btn(p,'登录').click();await p.locator('#workspace-navigation').waitFor()}
async function out(p){await p.locator('.mw-account').click();await p.getByText('退出登录',{exact:true}).click();await p.locator('#username').waitFor()}
async function resize(p, width, height) {
  const view = () => p.evaluate(()=>({width:innerWidth,height:innerHeight,scale:devicePixelRatio}))
  for(let i=0;i<3;i++){
    const size=await view()
    if(Math.abs(size.width-width)<=2 && Math.abs(size.height-height)<=2)return size
    const dx=Math.round((width-size.width)*size.scale), dy=Math.round((height-size.height)*size.scale)
    const changed=spawnSync('powershell.exe', ['-NoProfile','-ExecutionPolicy','Bypass','-File',path.join(__dirname,'resize.ps1'),'-Executable',process.env.MAILUO_UI_CLIENT,'-DeltaX',String(dx),'-DeltaY',String(dy)],{windowsHide:true,encoding:'utf8',timeout:16000})
    assert.equal(changed.status,0,changed.stderr)
    await delay(220)
  }
  const final=await view()
  assert.ok(Math.abs(final.width-width)<=3 && Math.abs(final.height-height)<=3,JSON.stringify({wanted:[width,height],actual:final}))
  return final
}
async function verify(wb,baseUrl){
  assert.equal(new URL(wb.base).hostname,'127.0.0.1');assert.notEqual(new URL(wb.base).port,'8080')
  const admin=await wb.login(wb.admin),suffix=randomUUID().slice(0,8),org='qa-accounting-'+suffix
  const host={username:'qa-host-'+suffix,displayName:'周成',password:randomBytes(24).toString('hex')}
  const post=(route,data,token=admin)=>wb.request(route,{token,data})
  await post('/admin/organizations',{id:org,displayName:'项目办公室'})
  await post('/admin/positions',{id:org,displayName:'经办',organizationId:org})
  await post('/admin/accounts',{...host,personId:host.username,profile:{homeOrganizationId:org}})
  await post('/admin/appointments',{personId:host.username,positionId:org,effectiveFrom:'2020-01-01T00:00:00Z'})
  host.token=await wb.login(host)
  await post('/admin/models/save',{id:org,name:'用量核对模型',baseUrl,model:'qa-contract',apiKey:'qa-only',enabled:true,version:0,inputPrice:2,outputPrice:8,currency:'CNY',maxOutput:4096})
  await wb.request('/admin/models/default',{token:admin,data:{routeId:org},method:'PUT'})

  const day=new Date().toLocaleDateString('sv-SE',{timeZone:'Asia/Shanghai'})
  report.employeeHttp=(await wb.request('/admin/models/company-usage?from='+day+'&to='+day,{token:host.token,expected:[403]})).status

  await native(wb.base,wb.scratch,async p=>{
    p.setDefaultTimeout(18000)
    try {
      await login(p,host);await link(p,'业务').click()
      assert.equal(await link(p,'用量与费用').count(),0)
      await link(p,'智能会议').click();await btn(p,'安排会议').click()
      const topic='项目交付准备会'
      await p.getByLabel('会议主题').fill(topic)
      const next=new Date();next.setDate(next.getDate()+1);while([0,6].includes(next.getDay()))next.setDate(next.getDate()+1)
      const date=next.toLocaleDateString('sv-SE')
      await p.getByLabel('最早开始').fill(date+'T09:00');await p.getByLabel('最晚结束').fill(date+'T17:00')
      await btn(p,'推荐时间与议程').click();await btn(p,'确认排期并创建会议').click({timeout:150000})
      await btn(p,'开始实时转写').waitFor()
      const note='今天先核对验收清单，周五提交签字原件。'
      await p.getByLabel('补充现场记录').fill(note);await btn(p,'保存记录').click()
      await p.locator('.meeting-transcript').getByText(note,{exact:true}).waitFor()
      await p.locator('.meeting-tags, .meeting-promises, .meeting-insights .meeting-error').first().waitFor({timeout:75000})
      report.windows=[]
      for(const [w,h] of [[1200,820],[1000,565],[780,500]]){
        await resize(p,w,h)
        const view=await p.evaluate(()=>{
          const note=document.querySelector('.meeting-note').getBoundingClientRect()
          const pane=document.querySelector('.meeting-workspace').getBoundingClientRect()
          const record=document.querySelector('.meeting-script').getBoundingClientRect()
          const speaker=document.querySelector('.meeting-note select')
          const ink=document.createElement('canvas').getContext('2d')
          ink.font=getComputedStyle(speaker).font
          const speakerWidth=speaker.getBoundingClientRect().width, requiredWidth=ink.measureText(speaker.selectedOptions[0].text).width+30
          return {width:innerWidth,height:innerHeight,speakerWidth,requiredWidth,workBottom:pane.bottom,recordBottom:record.bottom,noteBottom:note.bottom,scrollWidth:document.documentElement.scrollWidth}
        })
        report.windows.push(view)
        assert.ok(view.speakerWidth>=view.requiredWidth, JSON.stringify(view))
        assert.ok(view.noteBottom<=h && view.scrollWidth<=w+1,JSON.stringify(view))
        assert.ok(Math.abs(view.recordBottom-view.workBottom)<2 && Math.abs(view.noteBottom-view.recordBottom)<2,JSON.stringify(view))
        await shot(p,'meeting-'+w+'.png')
      }
      await btn(p,'速览与发言人').click();await p.getByRole('heading',{name:'现场重点'}).waitFor()
      await btn(p,'现场记录').click();await p.getByLabel('补充现场记录').waitFor()
      await out(p);await login(p,wb.admin);await resize(p,1200,820);await link(p,'业务').click()
      const nav=p.locator('.mw-business-nav');await nav.getByRole('link',{name:'用量与费用'}).click()
      await p.waitForURL('**/#/management/usage')
      assert.equal(await nav.locator('.is-current').count(),1)
      assert.equal(await nav.locator('.is-current').innerText(),'用量与费用')
      await p.locator('.metric-costs strong').waitFor()
      await btn(p,'工作类型').click()
      await p.getByLabel('开始日期').fill(day);await p.getByLabel('结束日期').fill(day);await btn(p,'查询').click()
      await p.getByText(day+' 至 '+day+' · 上海时间',{exact:true}).waitFor()
      const usage=await(await wb.request('/admin/models/company-usage?from='+day+'&to='+day,{token:admin})).json()
      const used=usage.rows.reduce((sum,r)=>sum+r.actualTokens,0)
      assert.ok(used>0)
      const metric=p.locator('.metrics section').filter({has:p.getByRole('heading',{name:'实际 Token'})})
      assert.equal(Number((await metric.locator('strong').innerText()).replaceAll(',','')),used)
      report.tokens=used;report.cost=await p.locator('.metric-costs').innerText()
      await shot(p,'admin-by-work.png')
      await btn(p,'管理会议额度').click();await p.getByLabel('每日会议额度').waitFor()
      await btn(p,'用量与费用').click();await p.locator('.metric-costs strong').waitFor()
      await p.evaluate(()=>{location.hash='/infrastructure/company-usage'})
      await p.waitForFunction(()=>location.hash==='#/management/usage')
      report.oldLink=true
    }catch(error){report.page=(await p.locator('body').innerText()).slice(-950);await shot(p,'diagnostic.png').catch(()=>{});throw error}
  })
}
async function main(){
  report.sha256=Object.fromEntries(Object.entries({server:process.argv[2],client:process.env.MAILUO_UI_CLIENT}).map(([key,file])=>[key,createHash('sha256').update(fs.readFileSync(file)).digest('hex')]))
  await withLocalModel(async(base,gguf)=>{report.model=path.basename(gguf);await withIsolatedWorkbench(wb=>verify(wb,base),{javaEnv:{MAILUO_SPEECH_COMMAND:'[]',MAILUO_SPEECH_TTS_COMMAND:'[]',MAILUO_SPEECH_PROOFREAD_COMMAND:'[]'}})},report.modelCalls)
  report.passed=true
}
main().catch(error=>{report.error=error.message;console.error(error);process.exitCode=1}).finally(()=>fs.writeFileSync(path.join(evidence,'result.json'),JSON.stringify(report,null,2)))
