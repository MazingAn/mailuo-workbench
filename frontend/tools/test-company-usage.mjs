import assert from 'node:assert/strict'
import { after, test } from 'node:test'
import { fileURLToPath } from 'node:url'
import { createServer } from 'vite'

const server = await createServer({root:fileURLToPath(new URL('../',import.meta.url)),configFile:false,logLevel:'error',
  server:{middlewareMode:true,hmr:false}, optimizeDeps:{noDiscovery:true}})
after(()=>server.close())
const {initialUsagePeriod,periodError,summarizeUsage,costLines,workTypeLabel} =
  await server.ssrLoadModule('/src/application/company-usage-summary.ts')
const filters = {personId:'',workType:'',funding:''}
const period = {from:'2026-11-28',to:'2026-11-30'}
function row(fields={}) {
  return {day:'2026-11-30',personId:'p1',personName:'林珊',workType:'GENERAL_CHAT',funding:'PERSONAL',source:'GATEWAY',
    currency:'CNY',calls:1,inputTokens:8,outputTokens:2,actualTokens:10,heldTokens:0,configuredCost:'0.10',
    unpricedCalls:0,unreportedCalls:0,...fields}
}

test('Shanghai civil dates cross midnight and validate inclusive leap-year boundaries',()=>{
  assert.deepEqual(initialUsagePeriod(new Date('2026-12-31T15:59:59.999Z')),{from:'2026-12-25',to:'2026-12-31'})
  assert.deepEqual(initialUsagePeriod(new Date('2026-12-31T16:00:00Z')),{from:'2026-12-26',to:'2027-01-01'})
  assert.equal(periodError({from:'2024-01-01',to:'2024-12-31'}),'')
  assert.ok(periodError({from:'2024-01-01',to:'2025-01-01'}))
  for(const bad of ['2026-02-29','2026-02-30','', '2026-1-1'])assert.ok(periodError({from:bad,to:'2026-03-01'}))
  assert.ok(periodError({from:'2026-03-02',to:'2026-03-01'}))
})

test('quoted prices add exactly by original currency, independent of report source',()=>{
  const rows = [row(),row({source:'DESKTOP_RECEIPT',configuredCost:'0.200000'}),row({configuredCost:'11999999999999999.000000001'}),
    row({currency:'USD',configuredCost:'0.000000000001'}),row({currency:'JPY',configuredCost:'0'}),row({currency:'EUR',unpricedCalls:1,configuredCost:'0'}),
    row({unreportedCalls:1,inputTokens:0,outputTokens:0,actualTokens:0,heldTokens:1000,configuredCost:'0'})]
  const {total,groups} = summarizeUsage(rows,filters,'day',period)
  assert.deepEqual(costLines(total),['CNY 11999999999999999.300000001','JPY 0','USD 0.000000000001'])
  assert.equal(total.actualTokens,60); assert.equal(total.heldTokens,1000)
  assert.equal(total.unpricedCalls,1); assert.equal(total.unreportedCalls,1); assert.equal(total.people.size,1)
  assert.deepEqual(groups.map(v=>[v.key,v.stats.calls]),[['2026-11-30',7],['2026-11-29',0],['2026-11-28',0]])
})

test('grouping preserves stable employee IDs, distinct people, dates and combined filters',()=>{
  const rows=[row({personId:'a'}),row({personId:'b'}),row({personId:'b',workType:'MEETING_AGENDA',funding:'MEETING_POOL'}),
    row({personId:'a',workType:'HISTORICAL_UNCLASSIFIED',day:'2026-11-28'}),row({personId:'z',day:'2026-12-01'})]
  const byPerson=summarizeUsage(rows,filters,'personId',period)
  assert.equal(byPerson.groups.length,2);assert.equal(byPerson.total.people.size,2);assert.equal(byPerson.total.calls,4)
  const byType=summarizeUsage(rows,{personId:'b',workType:'MEETING_AGENDA',funding:'MEETING_POOL'},'workType',period)
  assert.deepEqual(byType.groups.map(v=>v.key),['MEETING_AGENDA']);assert.equal(byType.total.calls,1)
  assert.deepEqual(summarizeUsage(rows,{...filters,personId:'missing'},'day',period).groups,[])
  assert.equal(workTypeLabel('FUTURE_OPERATION'),'FUTURE_OPERATION')
})
