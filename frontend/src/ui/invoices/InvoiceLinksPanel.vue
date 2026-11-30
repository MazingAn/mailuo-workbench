<script setup lang="ts">
import {computed,onBeforeUnmount,ref,watch} from 'vue'
import {useRouter} from 'vue-router'
import {ElAlert,ElButton,ElTag} from 'element-plus'
import type {InvoiceEntry} from '../../api/invoices'
import {invoiceActions,invoiceAmount,invoiceStatusLabels,canReadInvoices,canManageInvoices} from '../../application/invoices'
import {viewer} from '../../application/session'
import {errorMessage} from '../../api/workstation'
const props=defineProps<{customerId?:string;contractId?:string;projectId?:string}>(),router=useRouter()
const readable=computed(()=>!!viewer.value&&canReadInvoices(viewer.value)),writable=computed(()=>!!viewer.value&&canManageInvoices(viewer.value))
const rows=ref<InvoiceEntry[]>([]),loading=ref(false),error=ref(''),hasMore=ref(false)
const query=computed(()=>({...(props.customerId?{customer:props.customerId}:{}),...(props.contractId?{contract:props.contractId}:{}),...(props.projectId?{project:props.projectId}:{})}))
let sequence=0
async function load(){const token=++sequence;rows.value=[];hasMore.value=false;if(!readable.value){loading.value=false;return}loading.value=true;error.value='';try{const page=await invoiceActions.list({customerId:props.customerId,contractId:props.contractId,projectId:props.projectId});if(token===sequence){rows.value=page.items;hasMore.value=page.hasMore}}catch(failure){if(token===sequence)error.value=errorMessage(failure)}finally{if(token===sequence)loading.value=false}}
watch(()=>[readable.value,props.customerId,props.contractId,props.projectId],()=>void load(),{immediate:true});onBeforeUnmount(()=>sequence++)
</script>
<template><section v-if="readable" class="invoice-links" aria-label="关联发票与财务资料"><header><h3>发票与财务资料</h3><div><ElButton :disabled="loading" @click="load">刷新</ElButton><ElButton v-if="writable" @click="router.push({name:'invoice-detail',params:{id:'new'},query})">登记关联发票</ElButton></div></header><ElAlert v-if="error" :title="error" type="error" :closable="false" show-icon /><p v-if="loading" role="status">正在读取关联发票…</p><p v-else-if="!rows.length">尚无当前可访问的关联发票。</p><article v-for="invoice in rows" :key="invoice.id"><div><ElButton link type="primary" @click="router.push({name:'invoice-detail',params:{id:invoice.id}})">{{invoice.data.invoiceNumber||'未编号发票'}}</ElButton><small>{{invoice.data.direction==='SALES'?'销售':'采购'}} · {{invoice.data.issuedOn||'日期待补充'}}</small></div><strong>{{invoiceAmount(invoice.data.grossAmount)}} {{invoice.data.currency}}</strong><ElTag effect="plain">{{invoiceStatusLabels[invoice.status]}}</ElTag></article><ElButton v-if="rows.length||hasMore" link @click="router.push({name:'invoices',query})">查看该业务的全部发票</ElButton><small>开票登记与实际收付款分别记录。</small></section></template>
<style scoped>.invoice-links{display:grid;gap:12px;border-top:1px solid var(--line);padding-top:18px}.invoice-links header,.invoice-links header>div,.invoice-links article{display:flex;justify-content:space-between;align-items:center;gap:10px;flex-wrap:wrap}.invoice-links h3{margin:0;font-size:15px}.invoice-links article{border:1px solid var(--line);border-radius:8px;padding:12px}.invoice-links article>div{flex:1;min-width:150px}.invoice-links article small,.invoice-links>small,.invoice-links>p{display:block;color:var(--muted);font-size:12px}.invoice-links strong{font-size:13px}</style>
