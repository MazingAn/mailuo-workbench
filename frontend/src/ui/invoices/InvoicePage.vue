<script setup lang="ts">
import FormSections from '../primitives/FormSections.vue'
import {computed,onBeforeUnmount,ref,shallowRef,watch} from 'vue'
import {ReceiptText} from 'lucide-vue-next'
import {onBeforeRouteLeave,onBeforeRouteUpdate,useRoute,useRouter} from 'vue-router'
import {ElAlert,ElButton,ElDatePicker,ElForm,ElFormItem,ElInput,ElOption,ElSelect,ElSwitch,ElTable,ElTableColumn,ElTag} from 'element-plus'
import type {InvoiceAttachment,InvoiceContext,InvoiceData,InvoiceEntry,InvoiceSource,InvoiceStatus,InvoiceView} from '../../api/invoices'
import {invoiceActions as actions,invoiceAmount,invoiceStatusLabels} from '../../application/invoices'
import {resourceKindLabels} from '../../application/resources'
import {errorMessage} from '../../api/workstation'
import {viewer} from '../../application/session'
import {canReconcile} from '../../application/finance'
import InvoiceSettlement from '../finance/InvoiceSettlement.vue'
import AdminPageToolbar from '../AdminPageToolbar.vue'
import AdminDialog from '../primitives/AdminDialog.vue'
import ResourceLookup from '../primitives/ResourceLookup.vue'
import {confirmAction} from '../primitives/confirm-action'
import '../primitives/business-records.css'

const section = ref('票面')

const route=useRoute(),router=useRouter()
const context=shallowRef<InvoiceContext>(),view=shallowRef<InvoiceView>(),rows=ref<InvoiceEntry[]>([]),sources=ref<InvoiceSource[]>([])
const loading=ref(false),busy=ref(false),error=ref(''),notice=ref(''),query=ref(''),status=ref<InvoiceStatus>(),offset=ref(0),hasMore=ref(false)
const organization=ref(''),snapshot=ref(''),fileInput=ref<HTMLInputElement>(),voiding=ref(false),voidReason=ref('')
const empty=():InvoiceData=>({direction:'SALES',credit:false,invoiceNumber:null,invoiceCode:null,issuedOn:null,seller:null,buyer:null,netAmount:null,taxAmount:null,grossAmount:null,currency:'CNY',notes:null,links:{customerId:null,contractId:null,projectId:null}})
const data=ref<InvoiceData>(empty()),newId=ref(crypto.randomUUID())
const routeId=computed(()=>typeof route.params.id==='string'?route.params.id:'')
const isNew=computed(()=>routeId.value==='new'),isList=computed(()=>!routeId.value)
const editable=computed(()=>isNew.value?!!context.value?.organizations.some(o=>o.canManage):view.value?.canManage===true)
const title=computed(()=>isList.value?'发票台账':isNew.value?'登记发票':view.value?.invoice.data.invoiceNumber?'发票 '+view.value.invoice.data.invoiceNumber:'发票详情')
const serialized=()=>JSON.stringify([organization.value,data.value])
const hasChanges=computed(()=>!isList.value&&editable.value&&serialized()!==snapshot.value)
const canConfirm=computed(()=>editable.value&&!!context.value?.organizations.find(o=>o.id===organization.value)?.canConfirm)
const sourceName=(kind:string)=>sources.value.find(s=>s.kind===kind)?.title??'未关联'
const filterId=(name:string)=>typeof route.query[name]==='string'?route.query[name] as string:undefined
let sequence=0,linkSequence=0
function apply(result:InvoiceView){view.value=result;data.value=structuredClone(result.invoice.data);organization.value=result.invoice.organizationId;sources.value=result.sources;snapshot.value=serialized()}
async function load(){
  const token=++sequence;linkSequence++;loading.value=true;error.value='';view.value=undefined;sources.value=[];rows.value=[]
  try{
    const ctx=await actions.context();if(token!==sequence)return;context.value=ctx
    if(isList.value){const page=await actions.list({query:query.value,status:status.value,offset:offset.value,customerId:filterId('customer'),contractId:filterId('contract'),projectId:filterId('project')});if(token===sequence){rows.value=page.items;hasMore.value=page.hasMore}}
    else if(isNew.value){newId.value=crypto.randomUUID();data.value=empty();data.value.links={customerId:filterId('customer')??null,contractId:filterId('contract')??null,projectId:filterId('project')??null};organization.value=ctx.organizations.find(o=>o.canManage)?.id??'';snapshot.value=serialized();if(Object.values(data.value.links).some(Boolean))await previewLinks()}
    else{const result=await actions.get(routeId.value);if(token===sequence)apply(result)}
  }catch(failure){if(token===sequence)error.value=errorMessage(failure)}finally{if(token===sequence)loading.value=false}
}
watch(()=>route.fullPath,()=>{offset.value=0;notice.value='';section.value='票面';void load()},{immediate:true})
async function previewLinks(){
  const token=++linkSequence,current=sequence;error.value=''
  try{const result=await actions.preview(data.value.links);if(token!==linkSequence||current!==sequence)return;sources.value=result
    if(!data.value.links.customerId){const customer=result.find(s=>s.customerId)?.customerId;if(customer){data.value.links.customerId=customer;await previewLinks()}}
    const customer=result.find(s=>s.kind==='CUSTOMER');if(customer){if(data.value.direction==='SALES'&&!data.value.buyer)data.value.buyer=customer.title;if(data.value.direction==='PURCHASE'&&!data.value.seller)data.value.seller=customer.title}
  }catch(failure){if(token===linkSequence&&current===sequence)error.value=errorMessage(failure)}
}
async function mayLeave(){if(busy.value)return false;if(!hasChanges.value)return true;try{await confirmAction('发票资料尚未保存，确定放弃本次修改吗？','放弃未保存的修改');return true}catch{return false}}
onBeforeRouteLeave(mayLeave);onBeforeRouteUpdate(mayLeave);onBeforeUnmount(()=>{sequence++;linkSequence++})
async function save(confirm=false){
  if(busy.value||!organization.value)return
  if(confirm)try{await confirmAction('确认票面金额、客户、合同及项目关联后登记。登记后保留原资料，不能直接覆盖。','确认登记发票')}catch{return}
  busy.value=true;error.value='';const token=sequence,id=isNew.value?newId.value:routeId.value
  try{const result=await actions.save(id,{version:view.value?.invoice.version??0,organizationId:organization.value,data:data.value,confirm});if(token!==sequence)return;apply(result);const message=confirm?'发票已确认登记。':'发票草稿已保存。';busy.value=false;if(isNew.value)await router.replace({name:'invoice-detail',params:{id}});notice.value=message}
  catch(failure){if(token===sequence)error.value=errorMessage(failure)}finally{if(token===sequence)busy.value=false}
}
async function upload(event:Event){
  const input=event.target as HTMLInputElement,file=input.files?.[0];if(!file||!view.value)return
  if(!file.size||file.size>20*1024*1024){error.value='请选择1字节至20MB的发票原件或财务附件';input.value='';return}
  busy.value=true;error.value='';const token=sequence
  try{const result=await actions.upload(view.value.invoice.id,view.value.invoice.version,file);if(token===sequence){apply(result);notice.value='原件已保存，可随时核对。'}}catch(failure){if(token===sequence)error.value=errorMessage(failure)}finally{if(token===sequence)busy.value=false;input.value=''}
}
async function download(attachment:InvoiceAttachment){if(!view.value)return;busy.value=true;error.value='';try{const bytes=await actions.download(view.value.invoice.id,attachment.id),url=URL.createObjectURL(new Blob([bytes]));const link=document.createElement('a');link.href=url;link.download=attachment.filename;link.click();setTimeout(()=>URL.revokeObjectURL(url),1000)}catch(failure){error.value=errorMessage(failure)}finally{busy.value=false}}
async function voidInvoice(){if(!view.value||!voidReason.value.trim()||busy.value)return;busy.value=true;error.value='';try{apply(await actions.void(view.value.invoice.id,{version:view.value.invoice.version,reason:voidReason.value}));voiding.value=false;notice.value='发票已作废，原票及附件保留。'}catch(failure){error.value=errorMessage(failure)}finally{busy.value=false}}
function search(){offset.value=0;void load()}
</script>

<template>
  <section class="invoice-page admin-theme business-record-viewport" aria-label="发票与财务资料">
    <AdminPageToolbar :title="title" title-id="invoice-title" :icon="ReceiptText"><template #actions><ElButton v-if="!isList" :disabled="busy" @click="router.push({name:'invoices'})">返回发票列表</ElButton><ElButton v-else-if="context?.organizations.some(o=>o.canManage)" type="primary" @click="router.push({name:'invoice-detail',params:{id:'new'},query:route.query})">登记发票</ElButton><ElButton :disabled="busy||hasChanges" @click="load">刷新</ElButton></template></AdminPageToolbar>
    <ElAlert v-if="error" :title="error" type="error" :closable="false" show-icon />
    <ElAlert v-if="notice" :title="notice" type="success" @close="notice=''" show-icon />
    <p v-if="loading" role="status">正在读取发票资料…</p>
    <template v-else-if="isList">
      <div class="admin-filters invoice-filters"><ElInput v-model="query" placeholder="搜索发票号码、购销方或备注" aria-label="搜索发票" clearable @keyup.enter="search" /><ElSelect v-model="status" clearable placeholder="全部状态" aria-label="发票状态" @change="search"><ElOption v-for="(label,key) in invoiceStatusLabels" :key="key" :value="key" :label="label" /></ElSelect><ElButton @click="search">查找</ElButton></div>
      <ElTable :data="rows" class="admin-table business-record-table" row-key="id"
        :empty-text="query || status ? '没有符合筛选条件的发票' : '暂无当前可访问的发票资料'">
        <ElTableColumn label="发票" class-name="record-title" min-width="210"><template #default="{row}">
          <ElButton link type="primary" @click="router.push({name:'invoice-detail',params:{id:row.id}})">{{row.data.invoiceNumber||'未编号发票'}}</ElButton>
          <small class="invoice-secondary">{{row.data.direction==='SALES'?'销售发票':'采购发票'}} · {{row.data.issuedOn||'日期待补充'}}</small>
        </template></ElTableColumn>
        <ElTableColumn label="购买方 / 销售方" class-name="invoice-parties-cell" min-width="240"><template #default="{row}">
          <span><span class="invoice-party-label">购买方 </span>{{row.data.buyer||'购买方待补充'}}</span>
          <small class="invoice-secondary"><span class="invoice-party-label">销售方 </span>{{row.data.seller||'销售方待补充'}}</small>
        </template></ElTableColumn>
        <ElTableColumn label="价税合计" class-name="record-field invoice-total-cell" width="175" align="right"><template #default="{row}">
          <strong>{{invoiceAmount(row.data.grossAmount)}}</strong><small class="invoice-secondary">{{row.data.currency}}</small>
        </template></ElTableColumn>
        <ElTableColumn label="状态" class-name="invoice-status-cell" width="110"><template #default="{row}">
          <ElTag :type="row.status==='RECORDED'?'success':row.status==='VOIDED'?'info':'warning'" effect="plain">{{invoiceStatusLabels[row.status as InvoiceStatus]}}</ElTag>
        </template></ElTableColumn>
      </ElTable>
      <footer v-if="offset>0||hasMore" class="invoice-pagination"><span>第 {{Math.floor(offset/20)+1}} 页</span><div><ElButton :disabled="offset===0" @click="offset=Math.max(0,offset-20);load()">上一页</ElButton><ElButton :disabled="!hasMore" @click="offset+=20;load()">下一页</ElButton></div></footer>
      <p v-if="!context?.organizations.length" class="invoice-secondary">当前账号尚未获得发票读取范围。管理员可在权限配置中分配发票角色及部门范围。</p>
    </template>
    <template v-else-if="isNew||view">
      <header v-if="view" class="invoice-overview"><div><span>价税合计 · {{data.currency}}</span><strong>{{invoiceAmount(data.grossAmount)}}</strong></div><div><span>资料状态</span><ElTag effect="plain">{{view?invoiceStatusLabels[view.invoice.status]:'新建待核对'}}</ElTag></div><div><span>开票日期</span><strong class="invoice-date">{{data.issuedOn||'待补充'}}</strong></div></header>
      <ElAlert v-if="view?.invoice.status==='VOIDED'" type="warning" :title="'作废原因：'+view.invoice.voidReason" :closable="false" show-icon />
      <ElAlert v-if="view?.issues.length" type="warning" :title="'待核对：'+view.issues.join('、')" :closable="false" show-icon />
      <InvoiceSettlement v-if="view?.invoice.status==='RECORDED' && viewer && canReconcile(viewer)" :invoice-id="view.invoice.id" :organization-id="view.invoice.organizationId" />
      <ElForm v-if="editable" class="admin-form" label-position="top" :disabled="busy" @submit.prevent="save(false)">
        <FormSections v-model="section" label="发票登记栏目" :sections="['票面', '购销与税额', '业务关联']" />
        <div v-if="section === '票面'" class="admin-form-grid">
          <ElFormItem label="归属部门" required><ElSelect v-model="organization" aria-label="发票归属部门" :disabled="!!view"><ElOption v-for="org in context?.organizations.filter(o=>o.canManage)||[]" :key="org.id" :value="org.id" :label="org.name" /></ElSelect></ElFormItem>
          <ElFormItem label="收支方向" required><ElSelect v-model="data.direction" aria-label="发票方向"><ElOption value="SALES" label="销售发票" /><ElOption value="PURCHASE" label="采购发票" /></ElSelect></ElFormItem>
          <ElFormItem label="发票号码"><ElInput v-model="data.invoiceNumber" aria-label="发票号码" maxlength="64" /></ElFormItem><ElFormItem label="发票代码（可选）"><ElInput v-model="data.invoiceCode" aria-label="发票代码" maxlength="32" /></ElFormItem>
          <ElFormItem label="开票日期"><ElDatePicker v-model="data.issuedOn" aria-label="开票日期" value-format="YYYY-MM-DD" /></ElFormItem><ElFormItem label="红字发票"><ElSwitch v-model="data.credit" aria-label="红字发票" /><small v-if="data.credit">红字金额填负数，税额可为0。</small></ElFormItem>
          </div>
        <div v-else-if="section === '购销与税额'" class="admin-form-grid">
          <ElFormItem label="销售方"><ElInput v-model="data.seller" aria-label="发票销售方" maxlength="200" /></ElFormItem><ElFormItem label="购买方"><ElInput v-model="data.buyer" aria-label="发票购买方" maxlength="200" /></ElFormItem>
          <ElFormItem label="不含税金额"><ElInput v-model="data.netAmount" aria-label="不含税金额" inputmode="decimal" /></ElFormItem><ElFormItem label="税额"><ElInput v-model="data.taxAmount" aria-label="发票税额" inputmode="decimal" /></ElFormItem>
          <ElFormItem label="价税合计"><ElInput v-model="data.grossAmount" aria-label="价税合计" inputmode="decimal" /></ElFormItem><ElFormItem label="币种"><ElInput v-model="data.currency" aria-label="发票币种" maxlength="3" /></ElFormItem>
        </div>
        <template v-else><div class="admin-form-grid"><ElFormItem label="客户"><ResourceLookup v-model="data.links.customerId" kind="CUSTOMER" label="发票关联客户" @update:model-value="previewLinks" /></ElFormItem><ElFormItem label="合同（可选）"><ResourceLookup v-model="data.links.contractId" kind="CONTRACT" label="发票关联合同" @update:model-value="previewLinks" /></ElFormItem><ElFormItem label="项目（可选）"><ResourceLookup v-model="data.links.projectId" kind="PROJECT" label="发票关联项目" @update:model-value="previewLinks" /></ElFormItem></div>
        <p class="invoice-secondary">同时选择合同和项目时，登记前需确认项目与该合同的关联。</p><ElFormItem label="备注与票据说明"><ElInput v-model="data.notes" aria-label="发票备注" type="textarea" :rows="3" maxlength="4000" /></ElFormItem>
        </template>
        <div class="admin-form-actions"><ElButton type="primary" native-type="submit" :loading="busy" :disabled="!organization">保存草稿</ElButton><ElButton v-if="canConfirm" :disabled="busy||!organization" @click="save(true)">确认登记</ElButton></div>
      </ElForm>
      <dl v-else class="invoice-facts"><div><dt>销售方</dt><dd>{{data.seller||'—'}}</dd></div><div><dt>购买方</dt><dd>{{data.buyer||'—'}}</dd></div><div><dt>不含税金额</dt><dd>{{invoiceAmount(data.netAmount)}}</dd></div><div><dt>税额</dt><dd>{{invoiceAmount(data.taxAmount)}}</dd></div><div><dt>关联客户</dt><dd>{{sourceName('CUSTOMER')}}</dd></div><div><dt>关联合同</dt><dd>{{sourceName('CONTRACT')}}</dd></div><div><dt>关联项目</dt><dd>{{sourceName('PROJECT')}}</dd></div><div><dt>登记时间</dt><dd>{{view?.invoice.confirmedAt?new Date(view.invoice.confirmedAt).toLocaleString('zh-CN'):'尚未确认登记'}}</dd></div><div class="invoice-wide"><dt>备注</dt><dd>{{data.notes||'—'}}</dd></div></dl>
      <section class="invoice-attachments" aria-label="发票原件与财务附件"><header><h2 class="admin-section-heading">原件与财务附件</h2><ElButton v-if="editable" :disabled="busy||!view||hasChanges" @click="fileInput?.click()">添加附件</ElButton></header><p v-if="editable&&(!view||hasChanges)" class="invoice-secondary">先保存当前草稿，再添加发票原件或财务资料。</p><p v-if="!view?.invoice.attachments.length" class="invoice-secondary">尚未添加附件。</p><article v-for="attachment in view?.invoice.attachments||[]" :key="attachment.id"><div><strong>{{attachment.filename}}</strong><small>{{(attachment.bytes/1024).toFixed(1)}} KB</small></div><ElButton :disabled="busy" @click="download(attachment)">下载核对</ElButton></article><input ref="fileInput" type="file" hidden accept=".pdf,.png,.jpg,.jpeg,.xlsx,.docx,.txt,.csv" @change="upload" /></section>
      <p class="invoice-secondary">发票登记与实际收付款分别记录，不会自动改动合同履约状态。</p>
      <ElButton v-if="view?.invoice.status==='RECORDED'&&view.canConfirm" type="danger" plain :disabled="busy" @click="voidReason='';voiding=true">作废发票</ElButton>
    </template>
    <AdminDialog v-model="voiding" title="作废发票" width="min(560px,94vw)" :show-close="!busy" :close-on-click-modal="!busy" :close-on-press-escape="!busy"><ElForm label-position="top" @submit.prevent="voidInvoice"><ElFormItem label="作废原因" required><ElInput v-model="voidReason" aria-label="发票作废原因" type="textarea" :rows="3" maxlength="1000" :disabled="busy" /></ElFormItem><p>原票金额、关联资料及附件会保留。</p><div class="admin-form-actions"><ElButton :disabled="busy" @click="voiding=false">取消</ElButton><ElButton type="danger" native-type="submit" :loading="busy" :disabled="!voidReason.trim()">确认作废</ElButton></div></ElForm></AdminDialog>
  </section>
</template>
<style scoped>
.invoice-page{display:grid;gap:16px;width:100%;min-width:0;max-width:1280px;margin:auto}.invoice-secondary{display:block;font-size:12px;color:var(--muted);margin:5px 0;line-height:1.6}.invoice-filters{display:grid;grid-template-columns:minmax(200px,1fr) 180px auto;gap:12px}.invoice-overview{display:grid;grid-template-columns:2fr 1fr 1fr;gap:16px;padding:22px;border:1px solid var(--line);border-radius:12px;background:var(--surface)}.invoice-overview>div{display:flex;flex-direction:column;align-items:flex-start;gap:10px}.invoice-overview span{font-size:12px;color:var(--muted)}.invoice-overview strong{font-size:28px}.invoice-overview .invoice-date{font-size:15px}.invoice-page :deep(.el-select),.invoice-page :deep(.el-date-editor){width:100%}.invoice-page h2{margin:12px 0 16px}.invoice-facts{display:grid;grid-template-columns:repeat(2,minmax(0,1fr));gap:20px;margin:0}.invoice-facts dt{font-size:12px;color:var(--muted);margin-bottom:7px}.invoice-facts dd{margin:0;white-space:pre-wrap;overflow-wrap:anywhere}.invoice-wide{grid-column:1/-1}.invoice-attachments{border-top:1px solid var(--line);padding-top:16px}.invoice-attachments header,.invoice-attachments article,.invoice-pagination{display:flex;justify-content:space-between;align-items:center;gap:12px;flex-wrap:wrap}.invoice-attachments article{padding:12px 0}.invoice-attachments article>div{min-width:0;overflow-wrap:anywhere}.invoice-attachments small{display:block;color:var(--muted);margin-top:5px}.invoice-pagination{font-size:12px;color:var(--muted)}
@container business-records (max-width:640px){.invoice-overview{grid-template-columns:1fr 1fr;padding:16px}.invoice-overview>div:first-child{grid-column:1/-1}.invoice-filters{grid-template-columns:minmax(0,1fr) auto}.invoice-filters>.el-input{grid-column:1/-1}.invoice-facts{grid-template-columns:1fr}}
.invoice-party-label { display: none; }
.invoice-filters { align-items: center; padding-block: 4px 14px; border-bottom: 1px solid var(--line); }
.invoice-overview { grid-template-columns: minmax(0,1.4fr) repeat(2,minmax(0,1fr)); border-radius: 8px; }
.invoice-overview > div + div { padding-inline-start: 16px; border-inline-start: 1px solid var(--line); }
.invoice-overview strong, .invoice-total-cell strong { font-variant-numeric: tabular-nums; }
.invoice-overview > div:first-child strong { color: var(--brand); }
.invoice-facts { padding: 16px; border: 1px solid var(--line); border-radius: 8px; }
.invoice-page :deep(.invoice-total-cell) { --record-label: '价税合计'; }
.invoice-page .admin-form-grid { row-gap:var(--form-gap); }
@container business-records (max-width:930px) {
  .invoice-page :deep(.business-record-table .record-title) { grid-column: 1; }
  .invoice-page :deep(.invoice-status-cell) { grid-row: 1; grid-column: 2; justify-self: end; }
  .invoice-page :deep(.invoice-total-cell) { grid-row: 2; grid-column: 2; text-align: end; }
  .invoice-page :deep(.invoice-parties-cell) { grid-row: 2; grid-column: 1; }
  .invoice-party-label { display: inline; color: var(--muted); font-size: 12px; }
}
@container business-records (max-width:620px) {
  .invoice-filters { grid-template-columns: minmax(0,1fr) auto; gap: 8px; }
  .invoice-filters > .el-input { grid-column: 1 / -1; }
  .invoice-overview { gap: 12px; padding: 16px; }
  .invoice-overview { grid-template-columns: repeat(2,minmax(0,1fr)); }
  .invoice-overview > div + div { padding-inline-start: 0; border-inline-start: 0; }
  .invoice-page .admin-form-grid { column-gap: 12px; }
}
</style>
