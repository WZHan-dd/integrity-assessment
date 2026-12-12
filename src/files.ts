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
export const headings=['姓名','手机号','邮箱','分组','合作单位']
export async function parse(file:File, existing:Contact[]) {
  if(file.size>5*1024*1024) throw Error('文件须小于 5 MB')
  const {default: ExcelJS}=await import('exceljs')
  const book=new ExcelJS.Workbook()
  await book.xlsx.load(await file.arrayBuffer())
  const sheet=book.worksheets[0]
  if(!sheet)throw Error('没有可读取的工作表')
  const aliases=[
    ['姓名','名字','联系人','联系人姓名','名称','name'],
    ['手机号','手机号码','手机','联系电话','联系方式','电话','移动电话','mobile','phone','phonenumber'],
    ['邮箱','电子邮箱','电子邮件','邮件','邮箱地址','email','e-mail'],
    ['分组','部门','单位','所属分组','名单分类','分类','标签','group'],
    ['合作方','合作单位','company','organization']
  ]
  const columns=aliases.map(names=>{
    let match=0
    sheet.getRow(1).eachCell((cell,index)=>{
      const normalized=cell.text.normalize('NFKC').trim().toLowerCase().replace(/\s|[*＊]/g,'')
      if(!match&&names.includes(normalized))match=index
    })
    return match
  })
  if(!columns[0]||!columns[1])throw Error('未识别到姓名或手机号列，邮箱和分组可留空')
  if(sheet.rowCount>5001) throw Error('每次最多导入 5000 行')
  const seen=new Set(existing.map(p=>p.phone))
  const rows:{line:number; person:Contact; error:string}[]=[]
  sheet.eachRow((row,line)=>{
    if(line===1) return
    const [name,phone,email,group,company]=columns.map(column=>column?row.getCell(column).text.trim():'')
    const error=!name?'缺少姓名':!phonePattern.test(phone)?'手机号格式错误':email&&!emailPattern.test(email)?'邮箱格式错误':seen.has(phone)?'手机号重复':''
    if(!error) seen.add(phone)
    rows.push({line,person:{name,phone,email,group,company},error})
  })
  return rows
}
