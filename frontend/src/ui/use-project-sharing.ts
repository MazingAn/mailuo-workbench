import { ref,shallowRef } from 'vue'
import type { ResourceRef } from '../api/resources'
import { resourceActions } from '../application/resources'
import { errorMessage } from '../api/workstation'
import { onBeforeRouteLeave,onBeforeRouteUpdate } from 'vue-router'
import { confirmAction } from './primitives/confirm-action'
export function useProjectSharing(){
  const warning=ref(''),sharing=ref(false),pending=shallowRef<{projectId:string;id:string;question:string;answer:string;references:ResourceRef[]}>()
  let generation=0
  async function mayLeave(){if(!pending.value)return true;if(sharing.value)return false;try{await confirmAction('消息已经保存在当前对话，但项目共享还没有完成。离开会放弃本轮共享，可先留下重试。','项目共享尚未完成',{confirmButtonText:'离开',cancelButtonText:'留下重试'});return true}catch{return false}}
  onBeforeRouteLeave(mayLeave);onBeforeRouteUpdate(mayLeave)
  function reset(){generation++;warning.value='';pending.value=undefined;sharing.value=false}
  async function retry(){if(!pending.value||sharing.value)return;const request=generation;sharing.value=true;warning.value='';try{const {projectId,...input}=pending.value;await resourceActions.share(projectId,input);if(request===generation)pending.value=undefined}catch(failure){if(request===generation)warning.value='消息已保存，项目共享未完成：'+errorMessage(failure)}finally{if(request===generation)sharing.value=false}}
  async function share(projectId:string,question:string,answer:string,references:ResourceRef[]){
    if(!projectId)return
    if(pending.value){warning.value='上一轮项目共享尚未完成，请先重试；本轮消息已保留在当前对话。';return}
    pending.value={projectId,id:crypto.randomUUID(),question:question.slice(0,16000),answer:answer.slice(0,16000),references};await retry()
  }
  return {warning,sharing,pending,share,retry,reset}
}
