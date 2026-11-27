<script setup lang="ts">
import {computed,onBeforeUnmount,ref,shallowRef,watch} from 'vue'
import {ElAlert,ElOption,ElSelect} from 'element-plus'
import type {ResourceLabel} from '../../api/resources'
import {resourceActions} from '../../application/resources'
import {errorMessage} from '../../api/workstation'
const props=defineProps<{modelValue?:string|null;kind:string;label:string;disabled?:boolean;requiredTag?:string}>()
const emit=defineEmits<{'update:modelValue':[value:string|null]}>()
const value=computed({get:()=>props.modelValue??undefined,set:(id:string|undefined)=>emit('update:modelValue',id||null)})
const loading=ref(false),error=ref(''),options=shallowRef<ResourceLabel[]>([]),selected=shallowRef<ResourceLabel>()
const choices=computed(()=>[...(selected.value&&!options.value.some(r=>r.reference.id===selected.value?.reference.id)?[selected.value]:[]),...options.value])
let searchRequest=0,labelRequest=0
async function search(query=''){
  const token=++searchRequest;loading.value=true;error.value=''
  try{const page=await resourceActions.search(query,props.kind);if(token===searchRequest)options.value=page.items.filter(row=>!props.requiredTag||row.tags.includes(props.requiredTag))}
  catch(failure){if(token===searchRequest)error.value=errorMessage(failure)}finally{if(token===searchRequest)loading.value=false}
}
watch(()=>[props.kind,props.modelValue],async()=>{
  const token=++labelRequest;selected.value=undefined
  if(!props.modelValue)return
  try{const result=await resourceActions.labels([{kind:props.kind,id:props.modelValue}]);if(token===labelRequest)selected.value=result[0]??{reference:{kind:props.kind,id:props.modelValue},title:'关联资料当前不可读取',detail:'',tags:[],version:0}}
  catch(failure){if(token===labelRequest)error.value=errorMessage(failure)}
},{immediate:true})
onBeforeUnmount(()=>{searchRequest++;labelRequest++})
</script>
<template><div class="resource-lookup"><ElSelect v-model="value" :aria-label="label" :disabled="disabled" clearable filterable remote :remote-method="search" :loading="loading" :placeholder="'搜索并选择'+label" @visible-change="$event&&search()" popper-class="admin-theme admin-select-menu"><ElOption class="resource-lookup-option" v-for="option in choices" :key="option.reference.id" :value="option.reference.id" :label="option.title"><span>{{option.title}}</span><small v-if="option.detail">{{option.detail}}</small></ElOption></ElSelect><ElAlert v-if="error" :title="error" type="error" :closable="false" /></div></template>
<style scoped>.resource-lookup,.resource-lookup .el-select{width:100%;min-width:0}.resource-lookup :deep(.el-alert){margin-top:6px}.el-select-dropdown__item small{display:block;color:var(--muted);font-size:11px}:global(.resource-lookup-option){height:auto;min-height:34px;padding-block:7px;line-height:1.4}</style>
