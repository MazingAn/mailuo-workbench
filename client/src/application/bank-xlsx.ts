import { unzipSync } from 'fflate'
import type { BankWorkbook, SourceCell, SourceRow } from './bank-import'

function child(element: Element | undefined, name: string) {
  return element && Array.from(element.children).find(node => node.localName === name)
}
function children(element: Element | undefined, name: string) {
  return element ? Array.from(element.children).filter(node => node.localName === name) : []
}
function richText(node: Element | undefined) {
  if (!node) return ''
  return Array.from(node.children).map(part => part.localName === 't' ? part.textContent
    : part.localName === 'r' ? child(part,'t')?.textContent : '').join('')
}
function columnIndex(address: string) {
  const letters = /^([A-Z]+)[1-9]\d*$/.exec(address)?.[1]
  if (!letters) throw new Error('工作表中含无效单元格地址')
  let value = 0
  for (const char of letters) value = value*26 + char.charCodeAt(0)-64
  return value-1
}
function serialDate(raw: string, from1904: boolean) {
  if (!/^\d{1,7}(\.\d+)?$/.test(raw)) throw new Error('Excel 日期值无效')
  const days = Number(raw.split('.')[0])
  if (!from1904 && days === 60) throw new Error('Excel 中的 1900-02-29 不是有效日期')
  const epoch = from1904 ? Date.UTC(1904,0,1) : Date.UTC(1899,11,days < 60 ? 31 : 30)
  const result = new Date(epoch + days * 86_400_000).toISOString().slice(0,10)
  if (!/^\d{4}-\d{2}-\d{2}$/.test(result)) throw new Error('Excel 日期值超出范围')
  return result
}
function resolvePart(part: string, target: string) {
  const url = new URL(target, 'https://workbook.invalid/' + part)
  if (url.origin !== 'https://workbook.invalid') throw new Error('工作表链接指向文件外部')
  return decodeURIComponent(url.pathname.slice(1))
}
export function openBankWorkbook(bytes: ArrayBuffer): BankWorkbook {
  let size = 0
  const zip = unzipSync(new Uint8Array(bytes), {filter:entry => {
    if (!/\.(xml|rels)$/i.test(entry.name) || /(^|\/)(drawings|charts|theme|pivotCache|externalLinks)\//.test(entry.name)) return false
    size += entry.originalSize
    if (size > 32*1024*1024) throw new Error('工作簿内的表格数据超过 32 MB，请导出需要入账的工作表')
    return true
  }})
  function xml(part: string) {
    const data = zip[part]
    if (!data) throw new Error('Excel 工作簿缺少表格数据')
    const encoding = data[0]===255 && data[1]===254 ? 'utf-16le' : data[0]===254 && data[1]===255 ? 'utf-16be' : 'utf-8'
    const doc = new DOMParser().parseFromString(new TextDecoder(encoding,{fatal:true}).decode(data),'application/xml')
    if (doc.doctype || doc.getElementsByTagName('parsererror').length) throw new Error('Excel 文件中的 XML 格式无效')
    return doc.documentElement
  }
  function relationships(part: string, rels: string) {
    return children(xml(rels),'Relationship').filter(node => node.getAttribute('TargetMode') !== 'External')
      .map(node => ({id:node.getAttribute('Id'),kind:node.getAttribute('Type')?.split('/').pop(),
        path:resolvePart(part,node.getAttribute('Target') ?? '')}))
  }
  const book = relationships('','_rels/.rels').find(item=>item.kind==='officeDocument')?.path
  if (!book) throw new Error('请选择有效的 .xlsx 工作簿')
  const root = xml(book), slash = book.lastIndexOf('/')
  const rels = relationships(book,book.slice(0,slash+1)+'_rels/'+book.slice(slash+1)+'.rels')
  const sheets = new Map<string,string>()
  for (const sheet of children(child(root,'sheets'),'sheet')) {
    if (['hidden','veryHidden'].includes(sheet.getAttribute('state') ?? '')) continue
    const id = Array.from(sheet.attributes).find(a=>a.localName==='id')?.value
    const part = rels.find(item=>item.id===id && item.kind==='worksheet')?.path
    const name = sheet.getAttribute('name')
    if (part && name) sheets.set(name,part)
  }
  if (!sheets.size) throw new Error('工作簿没有可见的数据工作表')
  const strings = rels.find(item=>item.kind==='sharedStrings')?.path
  const texts = strings ? children(xml(strings),'si').map(richText) : []
  const styles = rels.find(item=>item.kind==='styles')?.path
  const style = styles ? xml(styles) : undefined
  const formats = new Map(children(child(style,'numFmts'),'numFmt').map(f=>[Number(f.getAttribute('numFmtId')),f.getAttribute('formatCode') ?? '']))
  const stylesByCell = children(child(style,'cellXfs'),'xf').map(x=>Number(x.getAttribute('numFmtId')))
  const from1904 = ['1','true'].includes(child(root,'workbookPr')?.getAttribute('date1904') ?? '')
  function cell(node: Element): SourceCell | undefined {
    if (child(node,'f')) return {text:'',issue:'此列含公式，请从银行凭证导出实际值'}
    const type = node.getAttribute('t'), raw = child(node,'v')?.textContent ?? ''
    if (type === 'e' || type === 'b') return {text:raw,issue:'Excel 单元格为错误值或逻辑值'}
    if (type === 'inlineStr') return {text:richText(child(node,'is'))}
    if (type === 's') {
      const value = /^\d+$/.test(raw) ? texts[Number(raw)] : undefined
      return value === undefined ? {text:'',issue:'Excel 文本索引无效'} : {text:value}
    }
    if (type === 'd') return {text:/^\d{4}-\d\d-\d\d(?:T\d\d:\d\d:\d\d(?:\.\d+)?Z?)?$/.test(raw) ? raw.slice(0,10) : raw}
    if (type === 'str') return {text:raw}
    if (!raw) return undefined
    if (type && type !== 'n') return {text:raw,issue:'Excel 单元格类型不可识别'}
    const formatId = stylesByCell[Number(node.getAttribute('s') ?? 0)] ?? 0
    const format = formats.get(formatId) ?? (formatId===0?'General':formatId===1?'0':formatId===49?'@':'#'+formatId)
    const pattern = format.replace(/"[^"]*"|\\.|\[[^\]]*\]/g,'')
    if ((formatId>=14 && formatId<=17) || formatId===22 || (formatId>=27 && formatId<=36) ||
        (formatId>=50 && formatId<=58) || /y+/i.test(pattern) && /[md]/i.test(pattern) || /d+/i.test(pattern) && /m+/i.test(pattern)) {
      try { return {text:serialDate(raw,from1904),numberFormat:format} }
      catch (failure) {return {text:raw,issue:failure instanceof Error?failure.message:'Excel 日期值无效'}}
    }
    return {text:raw,numberFormat:format}
  }
  return {sheets:[...sheets.keys()],readSheet(name) {
    const part = sheets.get(name)
    if (!part) throw new Error('请选择要导入的工作表')
    const rows: SourceRow[] = []
    let previousLine = 0
    for (const row of children(child(xml(part),'sheetData'),'row')) {
      const line = Number(row.getAttribute('r') ?? previousLine + 1), cells: SourceRow['cells'] = []
      if (!Number.isSafeInteger(line) || line <= previousLine || line > 1048576) throw new Error('工作表行号无效或重复')
      previousLine = line
      let lastColumn = -1
      for (const node of children(row,'c')) {
        const address = node.getAttribute('r'), col = address ? columnIndex(address) : lastColumn+1
        lastColumn = col
        const data = cell(node)
        if (!data || (!data.text.trim() && !data.issue)) continue
        if (col >= 256) throw new Error('请将需要导入的列放在工作表前 256 列')
        cells[col] = data
      }
      if (cells.length) rows.push({line,cells})
    }
    return rows
  }}
}
