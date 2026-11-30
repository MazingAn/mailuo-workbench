import assert from 'node:assert/strict'
import { referencePaymentAmount } from '../../../src/ui/contract-intake/contract-presentation.ts'
import { locatePdfEvidence, locateOcrEvidence } from '../../../src/ui/contract-intake/pdf-evidence.ts'

assert.equal(referencePaymentAmount('1925000', '65'), '1,251,250')
assert.equal(referencePaymentAmount('1925000', '5'), '96,250')
assert.equal(referencePaymentAmount('0.1', '5'), '0.01')
assert.equal(referencePaymentAmount('123.4567', '12.5'), '15.43')
assert.equal(referencePaymentAmount('100', undefined), undefined)
assert.equal(referencePaymentAmount('100', '999'), undefined)
const runs = [
  { str: '合同总金额为人民币', width: 100, height: 10, transform: [10, 0, 0, 10, 20, 100] },
  { str: '壹佰贰拾捌万元整', width: 100, height: 10, transform: [10, 0, 0, 10, 20, 80] },
]
assert.equal(locatePdfEvidence(runs, '合同总金额为人民币壹佰贰拾捌万元整', value => value).length, 2)
assert.equal(locatePdfEvidence(runs, '验收', value => value).length, 0)
assert.equal(locatePdfEvidence([], '合同总金额为人民币壹佰贰拾捌万元整', value => value).length, 0)
assert.equal(locatePdfEvidence(runs, '不存在的其他合同原文条款', value => value).length, 0)
console.log('通过：金额显示精度及原文匹配的 10 项检查。')

const ocr = { page: 7, width: 3600, height: 4800, regions: [
  { text: '验收合格后六年', confidence: .97, polygons: [[[.1,.2],[.8,.21],[.8,.25],[.1,.24]]] },
  { text: '质保到期', confidence: .99, polygons: [[[.1,.3],[.4,.3],[.4,.35],[.1,.35]]] },
] }
const boxes = locateOcrEvidence(ocr, '验收合格后六年质保到期', 600, 800)
assert.equal(boxes.length, 2)
assert.equal(boxes[0].left, 60)
assert.equal(boxes[0].top, 160)
assert.equal(boxes[0].width, 420)
assert.match(boxes[0].clipPath, /^polygon/)
assert.equal(locateOcrEvidence(ocr, '未出现的付款条件', 600, 800).length, 0)
assert.equal(locateOcrEvidence({ ...ocr, regions: [...ocr.regions, ...ocr.regions] }, '验收合格后六年', 600, 800).length, 0)
assert.equal(locateOcrEvidence({ ...ocr, regions: [{ ...ocr.regions[0], polygons: [[[NaN,0],[1,0],[1,1],[0,1]]] }] }, '验收合格后六年', 600, 800).length, 0)
assert.equal(locateOcrEvidence(ocr, '验收合格后六年', 300, 400)[0].top, 80)
console.log('通过：扫描页多行坐标、缩放、倾斜多边形、不匹配及重复原文检查。')
