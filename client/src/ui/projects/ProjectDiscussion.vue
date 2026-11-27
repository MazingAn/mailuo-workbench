<script setup lang="ts">
import { onMounted, ref, shallowRef } from 'vue'
import { ElAlert, ElButton } from 'element-plus'
import { useRouter } from 'vue-router'
import { resourceActions } from '../../application/resources'
import type { SharedProjectNote } from '../../api/resources'
import { errorMessage } from '../../api/workstation'
import MessageMarkdown from '../../agent/MessageMarkdown.vue'
import UserMessage from '../../agent/UserMessage.vue'
const props=defineProps<{projectId:string}>(),router=useRouter()
const notes=shallowRef<SharedProjectNote[]>([]),loading=ref(false),error=ref('')
async function load(){loading.value=true;error.value='';try{notes.value=await resourceActions.discussion(props.projectId)}catch(failure){error.value=errorMessage(failure)}finally{loading.value=false}}
onMounted(load)
</script>
<template>
  <section class="project-discussion" aria-label="项目共享讨论">
    <div class="discussion-actions"><p>只有明确共享的讨论会出现在这里。项目状态以执行计划为准。</p><ElButton :loading="loading" @click="load">刷新讨论</ElButton><ElButton type="primary" @click="router.push({name:'general-chat',query:{project:projectId}})">进入项目对话</ElButton></div>
    <ElAlert v-if="error" type="error" :title="error" :closable="false" />
    <p v-if="!loading&&!notes.length">暂无当前权限下可读取的共享讨论。</p>
    <article v-for="note in notes" :key="note.id"><time>{{new Date(note.recordedAt).toLocaleString('zh-CN')}}</time><UserMessage :text="note.question" /><div class="discussion-answer"><MessageMarkdown :text="note.answer" /></div></article>
  </section>
</template>
<style scoped>.project-discussion{display:grid;gap:20px}.discussion-actions{display:flex;align-items:center;gap:12px;flex-wrap:wrap}.discussion-actions p{flex:1;min-width:220px;color:var(--muted);font-size:13px}.project-discussion article{border:1px solid var(--line);border-radius:10px;padding:18px;overflow-wrap:anywhere}.project-discussion time{font-size:12px;color:var(--muted)}.discussion-answer{margin-top:12px;border-top:1px solid var(--line);padding-top:12px}</style>
