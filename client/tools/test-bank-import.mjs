import assert from 'node:assert/strict'
import { after, test } from 'node:test'
import { fileURLToPath } from 'node:url'
import { createServer } from 'vite'

const server = await createServer({root:fileURLToPath(new URL('../',import.meta.url)),configFile:false,logLevel:'error',
  server:{middlewareMode:true,hmr:false}, optimizeDeps:{noDiscovery:true}})
after(() => server.close())
const {readBankFile, inferColumns, inferHeader, projectBankRows} = await server.ssrLoadModule('/src/application/bank-import.ts')
const {bankImportTotals,decimalAmount} = await server.ssrLoadModule('/src/application/finance.ts')

async function project(csv, split) {
  const file = new File(['\uFEFF'+csv.join('\r\n')],'银行流水.csv',{type:'text/csv'})
  const book = await readBankFile(file), rows = book.readSheet('CSV'), header = inferHeader(rows)
  return projectBankRows(rows.slice(header+1),inferColumns(rows[header]),split)
}
test('分列 CSV 保留前导零、十进制精度、原行号及经办人选定的退款类别',async () => {
  const result = await project(['银行明细','','记账日期,银行流水号,交易对方,币种,收入金额,支出金额,备注',
    '2026/11/26,0000000000000000001,甲方,CNY,"88,259,496,234,518.57",,收款',
    '2026/11/27,0000000000000000002,乙方,人民币,0.00,12.30,退款'],{income:'RECEIPT',expense:'CUSTOMER_REFUND'})
  assert.deepEqual(result.issues,[])
  assert.deepEqual(result.rows.map(row=>[row.rowNumber,row.bookedOn,row.reference,row.amount,row.direction,row.currency]),[
    [4,'2026-11-26','0000000000000000001','88259496234518.57','RECEIPT','CNY'],
    [5,'2026-11-27','0000000000000000002','12.30','CUSTOMER_REFUND','CNY']])
})
test('分列 CSV 拒绝双非零、双零、负数、超精度及方向相反的行',async () => {
  const cases=['1.00,2.00,收款','0,,付款','0,-10,付款','0,0.001,付款','5.00,,付款',',3.00,退款']
  const report=await project(['记账日期,流水号,对方户名,币种,收入金额,支出金额,收付方向',
    ...cases.map((value,i)=>'2026-11-26,ref'+i+',甲方,CNY,'+value)],{income:'',expense:''})
  assert.deepEqual(report.rows,[])
  assert.deepEqual(report.issues.map(i=>i.line),[2,3,4,5,6,7])
})
test('双列与明确方向共存时逐行区分两种退款；借贷列不自动映射',async () => {
  const result=await project(['记账日期,交易流水号,对方户名,币种,收入金额,支出金额,收付方向',
    '20261126,001,商户,CNY,0,3,客户退款','20261126,002,商户,CNY,4,0,供应商退款'],{income:'',expense:''})
  assert.deepEqual(result.rows.map(i=>i.direction),['CUSTOMER_REFUND','SUPPLIER_REFUND'])
  const columns=inferColumns({line:1,cells:[{text:'借方金额'},{text:'贷方金额'},{text:'币种'},{text:'交易金额'},{text:'金额'}]})
  assert.equal(columns.income,undefined);assert.equal(columns.expense,undefined);assert.equal(columns.amount,undefined)
})
test('单金额表保留未知方向供服务器逐行拒绝，不默认币种或猜退款',async () => {
  const result=await project(['记账日期,银行流水号,交易对方,币种,金额,收付方向','2026-11-26,0003,乙方,,33.00,退款'])
  assert.deepEqual(result.rows.map(i=>[i.reference,i.currency,i.direction]),[['0003','','退款']])
})
test('按币种和入账状态精确合计金额，忽略重复和无效行',() => {
  const row=(status,direction,amount,currency='CNY')=>({status,input:{direction,amount,currency}})
  const totals=bankImportTotals([row('NEW','RECEIPT','88259496234518.57'),row('NEW','SUPPLIER_REFUND','0.03'),
    row('NEW','PAYMENT','300.01'),row('NEW','CUSTOMER_REFUND','99.99'),row('DUPLICATE','RECEIPT','100'),
    row('INVALID','PAYMENT','999'),row('CONFLICT','RECEIPT','50'),row('IMPORTED','PAYMENT','2.01','USD')])
  assert.deepEqual(totals.map(s=>[s.status,s.currency,decimalAmount(s.incoming),decimalAmount(s.outgoing)]),[
    ['NEW','CNY','88259496234518.60','400.00'],['IMPORTED','USD','0.00','2.01']])
})
