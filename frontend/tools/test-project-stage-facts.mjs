import assert from 'node:assert/strict'
import {test} from 'node:test'
import {stageFacts,stagePercent} from '../src/application/project-stage-facts.ts'

test('legacy and editable stages only show a known stage percentage',()=>{
  for(const [state,progressPercent,want] of [
    ['DONE',undefined,100],['TODO',undefined,0],['SKIPPED',null,null],
    ['IN_PROGRESS',null,null],['BLOCKED',undefined,null],['BLOCKED',0,0],
    ['IN_PROGRESS',65,65],['IN_PROGRESS',100,null],['IN_PROGRESS',22.3,null],
  ]) assert.equal(stagePercent({state,progressPercent}),want)
})
test('stage requirements reflect current facts, and past events retain the original stage and original evidence',()=>{
  const event=(stageId,version,materialIds=[])=>({stageId,version,materialIds,at:'2026-12-0'+version+'T00:00:00Z'})
  const requirement={id:'missing',stageId:'s1',kind:'DELIVERABLE',materialRequired:true,materialIds:[],history:[event('s1',1)]}
  const moved={...requirement,id:'moved',stageId:'s2',materialIds:['new-file'],history:[event('s1',2,['old-file']),event('s2',3,['new-file'])]}
  const optional={...requirement,id:'optional',materialRequired:false,history:[]}
  const completed={...requirement,id:'attached',materialIds:['original'],history:[]}
  const task={...requirement,id:'task',kind:'TASK',history:[]}
  const {missing,current,timeline}=stageFacts([requirement,moved,optional,completed,task],'s1')
  assert.deepEqual(missing.map(row=>row.id),['missing'])
  assert.deepEqual(current.map(row=>row.id),['missing','optional','attached','task'])
  assert.deepEqual(timeline.map(row=>[row.itemId,row.event.materialIds]),[['moved',['old-file']],['missing',[]]])
})

test('returned deliverables remain visible for correction even with an archived draft',()=>{
  const item={id:'survey',stageId:'design',kind:'DELIVERABLE',materialRequired:true,materialIds:['survey-draft'],history:[]}
  assert.equal(stageFacts([{...item,status:'RETURNED'}],'design').missing.length,1)
  assert.equal(stageFacts([{...item,status:'ACCEPTED'}],'design').missing.length,0)
})
