export interface CsvRow { line: number; values: string[] }

export function parseCsv(text: string): CsvRow[] {
  const rows: CsvRow[] = []
  let values: string[] = []
  let value = ''
  let rowLine = 1
  let line = 1
  let quoted = false
  let closed = false

  function finishField() {
    values.push(value.trim())
    value = ''
    closed = false
  }

  function finishRow() {
    finishField()
    if (values.some(Boolean)) rows.push({ line: rowLine, values })
    values = []
  }

  for (let index = 0; index < text.length; index++) {
    let char = text[index]
    if (char === '\r') {
      if (text[index + 1] === '\n') index++
      char = '\n'
    }
    if (quoted) {
      if (char === '"' && text[index + 1] === '"') {
        value += '"'
        index++
      } else if (char === '"') {
        quoted = false
        closed = true
      } else {
        value += char
        if (char === '\n') line++
      }
    } else if (char === ',') {
      finishField()
    } else if (char === '\n') {
      finishRow()
      rowLine = ++line
    } else if (char === '"' && !closed && !value) {
      quoted = true
    } else if (char === '"' || closed && !/\s/.test(char)) {
      throw new Error('第 ' + line + ' 行的 CSV 引号格式有误')
    } else if (!closed) {
      value += char
    }
  }
  if (quoted) throw new Error('第 ' + rowLine + ' 行存在未闭合的引号')
  finishRow()
  return rows
}


export async function readCsvText(file: File) {
  const bytes = await file.arrayBuffer()
  try { return new TextDecoder('utf-8', { fatal: true }).decode(bytes) }
  catch { return new TextDecoder('gb18030', { fatal: true }).decode(bytes) }
}
