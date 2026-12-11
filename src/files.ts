import {emailPattern,phonePattern,type Contact} from './model'
export function download(name:string, data:BlobPart, type:string) {
  const url=URL.createObjectURL(new Blob([data],{type}))
  const link=document.createElement('a')
  link.href=url
  link.download=name
  link.click()
  setTimeout(()=>URL.revokeObjectURL(url),1000)
}
export async function workbook(name:string, rows:string[][]) {
  const {default: ExcelJS}=await import('exceljs')
  const book=new ExcelJS.Workbook()
  book.addWorksheet('数据').addRows(rows)
  download(name,await book.xlsx.writeBuffer() as ArrayBuffer,'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet')
}
export const headings=['姓名','手机号','邮箱','分组']
export async function parse(file:File, existing:Contact[]) {
  if(file.size>5*1024*1024) throw Error('文件须小于 5 MB')
  const {default: ExcelJS}=await import('exceljs')
  const book=new ExcelJS.Workbook()
  await book.xlsx.load(await file.arrayBuffer())
  const sheet=book.worksheets[0]
  if(!sheet || headings.some((h,i)=>sheet.getRow(1).getCell(i+1).text.trim()!==h)) throw Error('表头不匹配，请使用 Excel 模板')
  if(sheet.rowCount>5001) throw Error('每次最多导入 5000 行')
  const seen=new Set(existing.map(p=>p.phone))
  const rows:{line:number; person:Contact; error:string}[]=[]
  sheet.eachRow((row,line)=>{
    if(line===1) return
    const [name,phone,email,group]=headings.map((_,i)=>row.getCell(i+1).text.trim())
    const error=!name?'缺少姓名':!phonePattern.test(phone)?'手机号格式错误':email&&!emailPattern.test(email)?'邮箱格式错误':seen.has(phone)?'手机号重复':''
    if(!error) seen.add(phone)
    rows.push({line,person:{name,phone,email,group},error})
  })
  return rows
}
