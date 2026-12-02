<script setup lang="ts">
import {computed, onMounted, onBeforeUnmount, ref, shallowRef} from 'vue'
import {useRoute} from 'vue-router'
import {ElButton} from 'element-plus'
import {FilePlus2, X} from 'lucide-vue-next'
import type {ProjectContext, ProjectTemplate, ProjectView} from '../../api/projects'
import {errorMessage,WorkstationError} from '../../api/workstation'
import {projectActions,projectFileIssue} from '../../application/projects'
import {blankIntake,prepareProject,readProjectSource,readIntake,writeIntake,type IntakeDraft} from '../../application/project-intake'
import {viewer} from '../../application/session'
import ProjectDictation from './ProjectDictation.vue'

const props = defineProps<{templates:ProjectTemplate[];context:ProjectContext}>()
const emit = defineEmits<{saved:[view:ProjectView,receipt:string]}>()
const route=useRoute()
const departments = computed(()=>props.context.organizations.filter(org=>org.canManage && org.canArchiveIntake))
const draft = shallowRef<IntakeDraft>()
const error = ref(''), status = ref(''), savedLocally = ref(false), working = ref(false), recording = ref(false)
const busy = computed(()=>working.value || recording.value)
const selected = computed(()=>props.templates.find(t=>t.id===draft.value?.template))
const employee = viewer.value?.employeeId
let scope = '', alive = true, revision = 0, pending:Promise<void> = Promise.resolve()
function checkActor() {
  if (!alive || !employee || viewer.value?.employeeId !== employee) throw new Error('登录会话已切换')
}
onBeforeUnmount(()=>{alive=false})
onMounted(async()=>{
  try {
    const identity = await projectActions.intakeScope()
    checkActor()
    if (!identity[0] || identity[1] !== employee) throw new Error('无法核对录入所属账号')
    scope = JSON.stringify(identity)
    const restored = await readIntake(scope)
    checkActor()
    draft.value = restored || blankIntake(departments.value.find(o=>o.id===route.query.org)?.id || departments.value[0]?.id || '')
    revision = draft.value.revision
    savedLocally.value = !!restored
  } catch(e) {error.value=errorMessage(e)}
})
function persist(next:IntakeDraft) {
  draft.value=next
  savedLocally.value=false
  pending = pending.catch(()=>{}).then(async()=>{
    await writeIntake(scope,{...next,revision})
    revision++
    if (alive && draft.value===next) savedLocally.value=true
  })
  return pending
}
function update(patch:Partial<IntakeDraft>) {
  if (!draft.value || draft.value.plan || working.value) return
  error.value=''
  void persist({...draft.value,...patch}).catch(e=>{error.value=errorMessage(e)})
}
function filesSelected(event:Event) {
  const input=event.target as HTMLInputElement
  const files=Array.from(input.files || [])
  input.value=''
  if (!draft.value || !files.length) return
  for (const file of files) {
    const issue=projectFileIssue(file)
    if (issue || file.name.length>240 || !/\.(pdf|docx|txt|md|csv|json|log|xlsx|png|jpg|jpeg)$/i.test(file.name)) {
      error.value=file.name+' · '+(issue || '文件名或格式不支持'); return
    }
  }
  update({files:[...draft.value.files,...files.map(file=>({key:crypto.randomUUID(),file}))]})
}
async function submit() {
  let d=draft.value
  const template=selected.value
  if (!d || !template || busy.value || !employee || !departments.value.some(o=>o.id===d!.organization)) return
  working.value=true; error.value=''
  try {
    await pending.catch(()=>persist(d!))
    checkActor()
    if (!d.plan) {
      const warnings=new Set<string>(), sources=[d.note]
      for (const {file} of d.files) {
        status.value='正在读取 '+file.name
        try {
          const preview=await readProjectSource(file)
          sources.push(preview.text)
          if (preview.truncated) warnings.add(file.name+'仅提取到正文节选，完整原件已随项目保留')
        } catch {
          warnings.add(file.name+'未能提取正文，已按原件归档')
        }
        checkActor()
      }
      status.value='正在整理项目字段'
      const plan=await prepareProject(d,template,employee,sources,warnings)
      checkActor()
      d={...d,plan,warnings:[...warnings]}
      await persist(d)
    }
    checkActor()
    status.value='正在保存项目档案'
    let view:ProjectView
    try {
      view=d.projectSaved ? await projectActions.get(d.id) : await projectActions.save(d.id,d.plan!)
    } catch(e) {
      if (!d.projectSaved && e instanceof WorkstationError && (e.status===400 || e.status===403)) {
        d={...d,plan:undefined}
        await persist(d)
      }
      throw e
    }
    checkActor()
    if (!d.projectSaved) {d={...d,projectSaved:true};await persist(d)}
    const attachments=[...d.files]
    if (d.note.trim()) attachments.push({key:d.noteKey,file:new File([d.note],'建档说明.txt',{type:'text/plain;charset=utf-8'})})
    for (const {key,file} of attachments) {
      if (d.archived.includes(key)) continue
      checkActor()
      status.value='正在归档 '+file.name
      await projectActions.uploadMaterial(d.id,file,{title:file.name,section:template.knowledgeSections[0].code,
        summary:'项目建档来源 · '+file.name,tags:['建档资料'],requestId:key})
      checkActor()
      d={...d,archived:[...d.archived,key]}
      await persist(d)
    }
    await writeIntake(scope,{...d,revision},true)
    working.value=false
    emit('saved',view,['项目已建立，'+attachments.length+' 份资料已存入项目知识库。',...d.warnings].join(' '))
  } catch(e) {
    error.value=(d?.projectSaved?'项目档案已保存，资料尚待归档。':'')+errorMessage(e)
  } finally {working.value=false;status.value=''}
}
async function leave() {
  if (busy.value) return false
  try {await pending;return true} catch(e) {error.value=errorMessage(e);return false}
}
defineExpose({leave,busy})
</script>
<template>
  <section class="intake" aria-label="从资料建立项目">
    <div class="project-intake-scroll">
    <p v-if="error" role="alert">{{error}}</p>
    <fieldset v-if="draft" :disabled="working || !!draft.plan">
        <label class="file-picker"><FilePlus2/>添加建档资料
          <input type="file" multiple aria-label="添加建档资料" accept=".pdf,.docx,.txt,.md,.csv,.log,.json,.xlsx,.jpg,.jpeg,.png" @change="filesSelected"/>
        </label>
        <ul v-if="draft.files.length" aria-label="待归档资料"><li v-for="item in draft.files" :key="item.key">
          {{item.file.name}} <button type="button" :aria-label="'移除 '+item.file.name" @click="update({files:draft.files.filter(f=>f.key!==item.key)})"><X/></button>
        </li></ul>
        <label>项目说明<textarea maxlength="60000" :value="draft.note" rows="2" placeholder="可直接说明要解决的问题、交付内容和验收要求" @input="update({note:($event.target as HTMLTextAreaElement).value})"/></label>
        <ProjectDictation :context-key="draft.id" :context="draft.note" :disabled="working || !!draft.plan"
          @text="update({note:[draft.note,$event].filter(Boolean).join('\n')})" @busy="recording=$event"/>
        <details class="intake-defaults" :open="!departments.some(o=>o.id===draft!.organization) || !selected">
          <summary>建档设置 <span>{{ departments.find(o=>o.id===draft!.organization)?.name || '选择归属部门' }} · {{ selected?.name || '选择项目模板' }}</span></summary>
        <div class="intake-selects">
          <label>归属部门<select aria-label="归属部门" :value="draft.organization" @change="update({organization:($event.target as HTMLSelectElement).value})">
            <option v-for="org in departments" :key="org.id" :value="org.id">{{org.name}}</option>
          </select></label>
          <label>项目模板<select aria-label="项目模板" :value="draft.template" @change="update({template:($event.target as HTMLSelectElement).value})">
            <option v-for="t in templates" :key="t.id" :value="t.id">{{t.name}}</option>
          </select></label>
        </div>
        </details>
      </fieldset>
      <p v-else-if="!error" role="status">正在读取建档草稿…</p>
    </div>
      <footer v-if="draft">
        <span role="status">{{status || (savedLocally?'录入已保存在本机，可退出后继续':'')}}</span>
        <ElButton type="primary" :loading="working" :disabled="busy || !departments.some(o=>o.id===draft!.organization) || (!draft.files.length && !draft.note.trim())"
          @click="submit">{{draft.plan?'继续完成建档':'提取并建立项目'}}</ElButton>
      </footer>
  </section>
</template>
<style scoped>
.intake {flex:1;display:flex;flex-direction:column;min-height:0;width:100%;color:var(--text)}
.project-intake-scroll {flex:1;min-height:0;overflow:auto;padding-block:var(--space-4);scrollbar-gutter:stable}
.project-intake-scroll > * {max-width:760px}
.intake p {color:var(--muted);font-size:14px;line-height:1.6}
.intake [role=alert] {color:var(--el-color-danger)}
fieldset {border:0;padding:0;margin:0;min-width:0;display:grid;gap:12px}
.intake-selects {display:flex;flex-wrap:wrap;gap:12px}.intake-selects label {flex:1 1 170px}
label {display:grid;gap:6px;font-size:14px}
select,textarea {box-sizing:border-box;width:100%;background:var(--surface);border:1px solid var(--line);border-radius:6px;padding:8px;color:inherit;font:inherit}
.file-picker {position:relative;display:flex;align-items:center;justify-content:center;gap:8px;border:1px dashed var(--brand);border-radius:7px;min-height:54px;color:var(--brand)}
.file-picker input {position:absolute;inset:0;opacity:0;width:100%;cursor:pointer}
.file-picker:focus-within {outline:2px solid var(--brand)}ul {padding:0;margin:0;list-style:none}li {display:flex;align-items:center;gap:8px;overflow-wrap:anywhere}li button {border:0;background:transparent;color:inherit;cursor:pointer}li svg {width:14px}
footer {flex:none;display:flex;flex-wrap:wrap;justify-content:space-between;align-items:center;gap:6px 10px;border-top:1px solid var(--line);background:var(--surface,#fff);padding-block:8px}footer span {font-size:13px;color:var(--muted)}
.intake-defaults{border-top:1px solid var(--line);padding-top:10px}
.intake-defaults summary{cursor:pointer;font-size:13px;font-weight:600}
.intake-defaults summary span{font-weight:400;color:var(--muted);margin-inline-start:8px}
.intake-defaults[open] .intake-selects{margin-top:10px}
.file-picker svg{width:20px;height:20px}.intake ul{display:grid;gap:4px}
.intake li{padding:3px 7px;border-inline-start:2px solid var(--line)}.intake li button{margin-left:auto;flex:none}
@media (max-height:520px){.project-intake-scroll{padding-block:6px}.intake fieldset{gap:6px}.file-picker{min-height:38px}.intake-defaults{padding-top:5px}.intake textarea{padding-block:4px}.intake footer{padding-block:5px}}
</style>
