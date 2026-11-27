import { speechLexiconApi, type LexiconQuery, type SpeechFeedback, type SpeechTerm } from '../api/speech-lexicon'
import { withSession,viewer } from './session'
import {watch} from 'vue'
import {WorkstationError} from '../api/workstation'

let synchronization:ReturnType<typeof speechLexiconApi.sync>|undefined,lastSync=0,generation=0
watch(()=>viewer.value?.employeeId,()=>{generation++;synchronization=undefined;lastSync=0},{flush:'sync'})
export function synchronizeSpeechLexicon(){
  if(synchronization)return synchronization
  const token=generation
  const pending=withSession(()=>speechLexiconApi.sync()).then(value=>{if(token===generation)lastSync=Date.now();return value})
  synchronization=pending
  void pending.finally(()=>{if(synchronization===pending)synchronization=undefined}).catch(()=>{})
  return pending
}
export async function warmSpeechLexicon(){if(Date.now()-lastSync>30_000)await synchronizeSpeechLexicon()}
export function isSpeechAuthorizationFailure(failure:unknown){return failure instanceof WorkstationError&&[401,403].includes(failure.status)}
export const prepareSpeechContext = (query: LexiconQuery) => withSession(() => speechLexiconApi.query(query))
export const savePersonalSpeechTerm = (term: SpeechTerm) => withSession(() => speechLexiconApi.savePersonal(term))
/** 只由用户明确采用/修改动作调用，不从ASR输出、DSH回复或TTS回放自动学习。 */
export const recordHumanSpeechFeedback = (feedback: SpeechFeedback) => withSession(() => speechLexiconApi.feedback(feedback))
export const undoHumanSpeechFeedback = (eventId: string) => withSession(() => speechLexiconApi.undo(eventId))
export const removePersonalSpeechTerm = (id: string) => withSession(() => speechLexiconApi.removePersonal(id))
export const resetPersonalSpeechLearning = () => withSession(() => speechLexiconApi.resetLearning())
