import assert from 'node:assert/strict'
import { test } from 'node:test'
import { projectMilestone } from '../src/application/project-milestone.ts'

const plan = (...states) => ({
  nextStepId: states.findIndex(s => !['DONE','SKIPPED'].includes(s)).toString(),
  plan: {steps:states.map((state,index) => ({id:String(index),title:'阶段'+(index+1),state}))},
})
test('a future or unfinished stage does not replace work actually in progress', () => {
  const result = projectMilestone(plan('TODO','BLOCKED','IN_PROGRESS','DONE'))
  assert.equal(result.defaultId,'1')
  assert.equal(result.text,'阶段2（第 2 / 4 阶段）、阶段3（第 3 / 4 阶段）')
  assert.equal(result.label,'当前阶段')
})
test('an unstarted plan shows the next stage and honours the actual number of stages', () => {
  assert.deepEqual(projectMilestone(plan('SKIPPED','TODO')), {text:'阶段2（第 2 / 2 阶段）',label:'下一阶段',defaultId:'1'})
})
test('closed and empty plans have no fictitious current stage', () => {
  assert.equal(projectMilestone(plan('DONE','SKIPPED')).text,'全部阶段已结束')
  assert.equal(projectMilestone(plan()).text,'尚未制定阶段')
  assert.equal(projectMilestone(plan()).defaultId,undefined)
})
