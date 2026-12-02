<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { architecturePackages, checkedAssignment, emptySimulation, emptyInterface, generatePackages, readSimulation, simulate, writePackages, writeSimulation,
  type DesignAssignment, type DesignPackage, type InterfaceDesign, type SimulationModel, type SimulationResult } from '../../application/design-workflow'

const props = defineProps<{ body: string; editable: boolean; actionsTarget?:HTMLElement; mode: 'architect' | 'developer' }>()
const emit = defineEmits<{ updateBody: [newMarkdown: string] }>()
const part=ref(0)
const stages=computed(()=>props.mode==='architect'
  ? [{name:'模型边界',keys:['source','states','actors']},{name:'流转与用例',keys:['rules','cases']}]
  : [{name:'需求与领域',keys:['source','domain','flow']},{name:'接口契约',keys:['endpoint','input','output','exception']},{name:'验收样例',keys:['sampleInput','sampleOutput']}])
watch(()=>props.mode,()=>{part.value=0})
const model = ref(emptySimulation()), design = ref(emptyInterface())
const results = ref<SimulationResult[]>([]), packages = ref<DesignPackage[]>([])
const architectureItems = ref<DesignPackage[]>([]), architecturePreview = ref(''), architectureBasis = ref('')
const assignment = ref<DesignAssignment>(), savedAssignment = ref<DesignAssignment>()
const error = ref(''), status = ref(''), damaged = ref(false)
const passed = computed(() => results.value.filter(item => item.passed).length)
const modelFields = [
  { key:'source', label:'需求依据', hint:'复制当前设计正文中与流程有关的一段原文。', rows:2 },
  { key:'states', label:'状态', hint:'每行一个状态名称。', rows:3 },
  { key:'actors', label:'边界参与方', hint:'每行一个角色或服务名称，包括需要验证越权拒绝的参与方。', rows:3 },
  { key:'rules', label:'状态转换', hint:'每行四栏，用 | 分隔：当前状态 | 执行方 | 事件 | 下一状态或拒绝。', rows:4 },
  { key:'cases', label:'验证用例', hint:'每行：名称 | 初态 | 执行方:事件 > 执行方:事件 | 期望状态或拒绝。', rows:4 },
] as const satisfies readonly {key:keyof SimulationModel;label:string;hint:string;rows:number}[]
const designFields = [
  {key:'source',label:'需求依据',hint:'复制当前设计正文中的需求或接口约定。'},
  {key:'domain',label:'业务领域',hint:''}, {key:'flow',label:'业务流程',hint:''},
  {key:'endpoint',label:'接口名称或路径',hint:''}, {key:'input',label:'接口输入',hint:'列出字段及其约束。'},
  {key:'output',label:'接口输出',hint:'写明成功响应的字段或状态。'},
  {key:'exception',label:'异常条件与应答',hint:'写明触发条件及接口应如何回应。'},
  {key:'sampleInput',label:'验收样例输入',hint:'填写一组可复现的输入。'}, {key:'sampleOutput',label:'验收样例期望',hint:'填写该输入应产生的具体结果。'},
] as const satisfies readonly {key:keyof InterfaceDesign;label:string;hint:string}[]

function clearFeedback() { error.value=''; status.value='' }
function run(action: () => void) {
  clearFeedback()
  try { action() } catch (failure) { error.value = failure instanceof Error ? failure.message : '请核对输入' }
}
let loadingModel = false
watch(model, () => { if (!loadingModel) { results.value = []; architectureItems.value=[]; clearFeedback() } }, {deep:true,flush:'sync'})
watch(design, () => { packages.value = []; clearFeedback() }, {deep:true,flush:'sync'})
let savedModel: string | undefined
const savedArchitecture = ref(emptySimulation()), savedDesign = ref(emptyInterface())
const generatedPreview = ref('')
const developerChanges = computed(() => JSON.stringify(design.value) !== JSON.stringify(savedDesign.value)
  || JSON.stringify(assignment.value) !== JSON.stringify(savedAssignment.value)
  || packages.value.length > 0 && JSON.stringify(packages.value) !== generatedPreview.value)
const hasChanges = computed(() => JSON.stringify(model.value) !== JSON.stringify(savedArchitecture.value) || developerChanges.value
  || architectureItems.value.length > 0 && JSON.stringify(architectureItems.value) !== architecturePreview.value)
watch(() => props.body, body => {
  let stored: SimulationModel | null
  try { stored = readSimulation(body); damaged.value = false } catch (failure) {
    damaged.value = true
    error.value = failure instanceof Error ? failure.message : '无法读取已有仿真模型'
    return
  }
  const signature = JSON.stringify(stored)
  if (signature !== savedModel) {
    savedModel = signature
    savedArchitecture.value = { ...(stored ?? emptySimulation()) }
    loadingModel = true
    model.value = stored ?? emptySimulation()
    loadingModel = false
    results.value = []
    if (!stored) return
  } else if (!results.value.length) return
  try { results.value = simulate(body,model.value) } catch (failure) {
    results.value = []
    error.value = failure instanceof Error ? failure.message : '无法运行当前模型'
  }
}, {immediate:true})
watch(() => props.mode,clearFeedback)

function runCases() { run(() => { results.value = simulate(props.body,model.value) }) }
function splitArchitecture() {
  if (!props.editable || !results.value.length || passed.value !== results.value.length || architectureItems.value.length) return
  run(() => {
    architectureItems.value = architecturePackages(props.body,model.value)
    architecturePreview.value = JSON.stringify(architectureItems.value)
    architectureBasis.value = JSON.stringify(model.value)
  })
}
function saveArchitecture() {
  if (!props.editable || !architectureItems.value.length) return
  run(() => {
    const eligible = architecturePackages(props.body,model.value)
    if (architectureBasis.value !== JSON.stringify(model.value) || eligible.length !== architectureItems.value.length || eligible.some((item,i)=>
      JSON.stringify(item.boundary) !== JSON.stringify(architectureItems.value[i].boundary))) {
      throw Error('模型或正文中的交付项已变化，请先核对当前拆分')
    }
    const withModel = writeSimulation(props.body,model.value)
    const combined = writePackages(withModel,model.value.source,architectureItems.value)
    emit('updateBody',combined)
    architectureItems.value=[]; status.value='仿真和架构交付项已写入正文，保存文档后即可按设计拆解。'
  })
}
function useAssignment(task: DesignAssignment): boolean {
  clearFeedback()
  if (!props.editable) { error.value='当前设计无法编辑'; return false }
  try {
    const confirmed = checkedAssignment(task)
    if (JSON.stringify(confirmed) === JSON.stringify(assignment.value)) return true
    if (developerChanges.value || packages.value.length) throw Error('开发工具中有未写入的字段或交付项，请先保留或放弃当前拆分')
    assignment.value=confirmed
    design.value={ ...emptyInterface(),source:confirmed.sourceText,flow:confirmed.title }
    return true
  } catch (failure) {
    error.value=failure instanceof Error ? failure.message : '无法读取已确认任务'
    return false
  }
}
function saveCases() {
  if (!props.editable || !results.value.length) return
  run(() => {
    const body = writeSimulation(props.body,model.value)
    if (body === props.body) {
      loadingModel = true
      model.value = { ...savedArchitecture.value }
      loadingModel = false
    } else emit('updateBody',body)
    status.value='仿真记录已写入正文，请保存设计文档。'
  })
}
function splitWork() {
  if (!props.editable) return
  run(() => {
    packages.value = generatePackages(props.body,design.value,assignment.value)
    generatedPreview.value = JSON.stringify(packages.value)
  })
}
function saveWork() {
  if (!props.editable) return
  run(() => {
    emit('updateBody',writePackages(props.body,design.value.source,packages.value))
    savedDesign.value = { ...design.value }
    savedAssignment.value=assignment.value
    packages.value=[]; status.value='交付项已写入正文，请保存设计文档。'
  })
}
function discard() {
  model.value = { ...savedArchitecture.value }
  // Leaving a discarded document also drops the assignment previously staged into its editor.
  savedDesign.value = emptyInterface()
  savedAssignment.value = undefined
  discardDeveloper()
  architectureItems.value=[]; results.value = []; clearFeedback()
  if (savedArchitecture.value.source) runCases()
}
function discardDeveloper() {
  design.value = { ...savedDesign.value }
  assignment.value=savedAssignment.value
  packages.value = []; generatedPreview.value = ''; clearFeedback()
}
defineExpose({ hasChanges, discard, useAssignment })
</script>

<template>
  <section class="workflow-lab" :aria-label="mode === 'architect' ? '流程仿真' : '开发作业拆分'">
    <nav class="lab-steps" aria-label="工具表单分组"><button v-for="(stage,i) in stages" :key="stage.name" type="button" :aria-pressed="part===i" @click="part=i">{{stage.name}}</button></nav>
    <template v-if="mode === 'architect'">
      <h3>{{stages[part]?.name}}</h3>
      <p>从设计正文摘录需求，登记状态和参与方，再用事件序列检查正常流转与边界拒绝。</p>
      <fieldset class="lab-grid" :disabled="!editable || !!architectureItems.length">
        <legend class="sr-only">流程模型与用例</legend>
        <label v-for="field in modelFields.filter(f=>stages[part]?.keys.includes(f.key))" :key="field.key" :class="{ wide: !['states','actors'].includes(field.key) }">
          <span>{{ field.label }}</span><small>{{ field.hint }}</small>
          <textarea v-model="model[field.key]" :rows="field.rows" :aria-label="field.label" />
        </label>
      </fieldset>
      <Teleport :to="actionsTarget || 'body'" :disabled="!actionsTarget"><div v-if="!architectureItems.length" class="lab-actions">
        <button type="button" @click="runCases">运行流程仿真</button>
        <button v-if="editable" type="button" :disabled="!results.length || damaged" @click="saveCases">写入仿真记录</button>
        <button v-if="editable" type="button" :disabled="!results.length || passed !== results.length || damaged || !!architectureItems.length" @click="splitArchitecture">生成架构交付项</button>
      </div></Teleport>
      <section v-if="results.length" class="lab-results" aria-label="本地仿真结果">
        <h4>本地仿真结果</h4>
        <p role="status">{{ results.length }} 个用例，{{ passed }} 个通过，{{ results.length - passed }} 个未通过。</p>
        <article v-for="result in results" :key="result.name">
          <h4>{{ result.name }} · {{ result.passed ? '通过' : '未通过' }}</h4>
          <p>期望 {{ result.expected }}，实际 {{ result.actual }}</p>
          <ol><li v-for="(step,index) in result.steps" :key="index">
            {{ step.before }} → {{ step.actor }} / {{ step.event }} → {{ step.after }}
            <span v-if="step.rejected">（拒绝，{{ step.reason }}）</span>
          </li></ol>
          <p v-if="result.notRun.length">已停止，后续事件未执行：{{ result.notRun.join(' → ') }}</p>
        </article>
      </section>
      <section v-if="architectureItems.length" class="lab-results" aria-label="可编辑架构交付项">
        <h4>架构交付项</h4><p>每项对应通过用例实际经过的执行方和事件，可调整实施步骤和验证标准。</p>
        <fieldset v-for="item in architectureItems" :key="JSON.stringify(item.boundary)" class="lab-grid" :disabled="!editable">
          <legend>{{ item.boundary?.actor }} / {{ item.boundary?.event }}</legend>
          <label class="wide">交付项名称<input v-model="item.title" maxlength="160" /></label>
          <label>实施步骤<textarea v-model="item.steps" rows="4" maxlength="3000" /></label>
          <label>验证标准<textarea v-model="item.checks" rows="4" maxlength="3000" /></label>
        </fieldset>
        <Teleport :to="actionsTarget || 'body'" :disabled="!actionsTarget"><div v-if="editable" class="lab-actions">
          <button type="button" @click="saveArchitecture">写入架构交付项</button>
          <button type="button" @click="architectureItems=[]; clearFeedback()">放弃架构拆分</button>
        </div></Teleport>
      </section>
    </template>
    <template v-else>
      <h3>{{stages[part]?.name}}</h3>
      <p>摘录需求并填写一条业务流程的接口契约。生成后可逐项编辑前端、后端及接口测试的实施步骤和验证标准。</p>
      <section v-if="assignment" class="lab-results" aria-label="已确认设计任务">
        <h4>已确认任务 · {{ assignment.title }}</h4>
        <p>确认后，生成的开发任务将列为这项任务的子任务。</p>
        <details><summary>任务原文与确认要求</summary>
          <h4>设计原文</h4><p class="source-text">{{ assignment.sourceText }}</p>
          <h4>实施指导</h4><p class="source-text">{{ assignment.guidance }}</p>
          <h4>验收标准</h4><p class="source-text">{{ assignment.criterion }}</p>
        </details>
      </section>
      <fieldset class="lab-grid" :disabled="!editable || !!packages.length">
        <legend class="sr-only">业务流程和接口契约</legend>
        <label v-for="field in designFields.filter(f=>stages[part]?.keys.includes(f.key))" :key="field.key" :class="{wide:['source','endpoint','exception'].includes(field.key)}">
          <span>{{ field.label }}</span><small v-if="field.hint">{{ field.hint }}</small>
          <textarea v-if="field.key === 'source'" v-model="design[field.key]" :readonly="!!assignment" :aria-label="field.label" rows="2" />
          <input v-else v-model="design[field.key]" :aria-label="field.label" />
        </label>
      </fieldset>
      <Teleport :to="actionsTarget || 'body'" :disabled="!actionsTarget"><div v-if="editable && !packages.length" class="lab-actions">
        <button type="button" :disabled="!!packages.length" @click="splitWork">生成作业拆分</button>
        <button v-if="developerChanges" type="button" @click="discardDeveloper">放弃开发草稿</button>
      </div></Teleport>
      <section v-if="packages.length" class="lab-results" aria-label="可编辑交付项">
        <fieldset v-for="(item,index) in packages" :key="index" class="lab-grid" :disabled="!editable">
          <legend>{{ ['前端','后端','接口测试'][index] }}</legend>
          <label class="wide">交付项名称<input v-model="item.title" :aria-label="['前端','后端','接口测试'][index]+'交付项名称'" maxlength="160" /></label>
          <label>实施步骤<textarea v-model="item.steps" :aria-label="['前端','后端','接口测试'][index]+'实施步骤'" rows="4" maxlength="3000" /></label>
          <label>验证标准<textarea v-model="item.checks" :aria-label="['前端','后端','接口测试'][index]+'验证标准'" rows="4" maxlength="3000" /></label>
        </fieldset>
        <Teleport :to="actionsTarget || 'body'" :disabled="!actionsTarget"><div v-if="editable" class="lab-actions">
          <button type="button" @click="saveWork">写入交付项</button>
          <button type="button" @click="packages=[]; clearFeedback()">放弃当前拆分</button>
        </div></Teleport>
      </section>
    </template>
    <p v-if="error" role="alert" class="lab-error">{{ error }}</p>
    <p v-if="status" role="status">{{ status }}</p>
  </section>
</template>

<style scoped>
.workflow-lab { display: grid; gap: 12px; min-width: 0; color: var(--text); }
.workflow-lab h3,.workflow-lab h4,.workflow-lab p,.workflow-lab ol { margin: 0; }
.workflow-lab h3 { font-size: 16px; }
.workflow-lab h4 { font-size: 14px; }
.workflow-lab p,.workflow-lab small { color: var(--muted); line-height: 1.5; }
.lab-grid { display: grid; grid-template-columns: repeat(2,minmax(0,1fr)); gap: 12px; border: 0; padding: 0; margin: 0; min-width: 0; }
.lab-grid .wide { grid-column: 1 / -1; }
.lab-grid label { display: flex; flex-direction: column; gap: 4px; min-width: 0; }
.lab-grid small { font-weight: 400; font-size: 12px; }
.lab-grid textarea,.lab-grid input { box-sizing: border-box; width: 100%; border: 1px solid var(--line); border-radius: 6px; padding: 7px 9px; color: inherit; background: var(--surface); font: inherit; }
.lab-grid textarea { resize: vertical; }
.lab-actions { display: flex; gap: 8px; flex-wrap: wrap; }
.lab-actions button { font: inherit; cursor: pointer; border: 1px solid var(--line); border-radius: 6px; padding: 6px 12px; background: var(--surface); color: var(--brand); }
.lab-actions button:disabled { cursor: default; opacity: .55; }
.lab-results { display: grid; gap: 10px; }
.lab-results article,.lab-results fieldset { border: 1px solid var(--line); border-radius: 6px; padding: 10px 12px; overflow-wrap: anywhere; }
.lab-results legend { font-weight: 600; }
.source-text { white-space: pre-wrap; overflow-wrap: anywhere; }
.workflow-lab .lab-error { color: var(--el-color-danger); }
.sr-only { position: absolute; width: 1px; height: 1px; overflow: hidden; clip-path: inset(50%); }
@media (max-width: 620px) { .lab-grid { grid-template-columns: minmax(0,1fr); } }
.lab-steps{display:flex;gap:6px;flex-wrap:wrap}.lab-steps button{padding:5px 10px;background:#fff;color:inherit;border:1px solid #d6e0d9;border-radius:6px;cursor:pointer}.lab-steps [aria-pressed=true]{background:#eaf2eb;border-color:#8eac97}.lab-actions{margin:0;justify-content:flex-end;flex-wrap:wrap}
</style>
