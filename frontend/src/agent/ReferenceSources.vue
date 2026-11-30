<script setup lang="ts">
import { ref,shallowRef } from 'vue'
import { ElAlert,ElButton } from 'element-plus'
import type { ResourceRef,ResourceLabel } from '../api/resources'
import { resourceActions,resourceKindLabels,resourceKey } from '../application/resources'
import { errorMessage } from '../api/workstation'
import AdminDialog from '../ui/primitives/AdminDialog.vue'
const props=defineProps<{references?:ResourceRef[]}>()
const open=ref(false),loading=ref(false),error=ref(''),summary=ref(''),labels=shallowRef<ResourceLabel[]>([])
async function show(){open.value=true;loading.value=true;error.value='';summary.value='';try{labels.value=await resourceActions.labels(props.references||[]);if(labels.value.length!==(props.references||[]).length)error.value='部分来源当前不可访问，未显示其内容。'}catch(failure){error.value=errorMessage(failure)}finally{loading.value=false}}
async function preview(reference:ResourceRef){loading.value=true;error.value='';summary.value='';try{const bundle=await resourceActions.resolve([reference]);if(bundle.unavailable.length)error.value='来源已删除或权限发生变化。';else summary.value=bundle.resources.map(item=>item.label.title+'\n'+item.text).join('\n\n')}catch(failure){error.value=errorMessage(failure)}finally{loading.value=false}}
</script>
<template><span v-if="references?.length" class="reference-sources"><ElButton text size="small" @click="show">引用来源（{{references.length}}）</ElButton><AdminDialog v-model="open" title="本轮引用来源" width="min(760px,95vw)" modal-class="admin-theme"><p>以下摘要按当前权限重新读取，可能与本轮回复时的资料状态不同。</p><ElAlert v-if="error" :title="error" type="warning" :closable="false" /><div class="reference-labels"><ElButton v-for="label in labels" :key="resourceKey(label.reference)" :disabled="loading" @click="preview(label.reference)">{{resourceKindLabels[label.reference.kind]}} · {{label.title}}</ElButton></div><p v-if="loading" role="status">正在核对来源…</p><pre v-if="summary">{{summary}}</pre></AdminDialog></span></template>
<style scoped>.reference-sources{display:inline-flex}.reference-labels{display:flex;flex-wrap:wrap;gap:8px;margin:14px 0}.reference-labels .el-button{margin:0;max-width:100%;white-space:normal;height:auto;padding:10px}pre{white-space:pre-wrap;overflow-wrap:anywhere;line-height:1.7;font-family:inherit;font-size:13px;max-height:55vh;overflow:auto}</style>
