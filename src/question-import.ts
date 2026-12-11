import {question,types,choices,type Question,type Rule} from './model'
export const header=['题型','题干','选项（|分隔）','必填','逻辑说明','矩阵行（|分隔）']
export const example=[header,['单选题','是否需要补充说明？','需要|不需要','是','',''],['多行文本','请填写补充说明','','是','显示:1=需要','']]
export interface ImportRow { line:number; type:string; title:string; options:string; required:string; logic:string; rows:string }
export function parseText(text:string):ImportRow[]{
  return text.split(/\r?\n/).map((line,i)=>({line,i})).filter(({line})=>line.trim()).flatMap(({line,i})=>{
    const columns=line.split(line.includes('\t')?'\t':'｜')
    if(columns[0]===header[0])return []
    const [type,title,options='',required='',logic='',rows='']=columns
    return [{line:i+1,type:title===undefined?'':type.trim(),title:title??line,options,required,logic,rows}]
  })
}
export async function readQuestions(file:File){
  if(file.size>5*1024*1024)throw Error('文件须小于 5 MB')
  if(file.name.toLowerCase().endsWith('.docx')){
    const {default:Zip}=await import('jszip')
    const zip=await Zip.loadAsync(await file.arrayBuffer())
    const xml=await zip.file('word/document.xml')?.async('string')
    if(!xml)throw Error('找不到 Word 正文，请使用 .docx 文件')
    const doc=new DOMParser().parseFromString(xml,'application/xml')
    const nodes=Array.from(doc.getElementsByTagNameNS('*','p'))
    return parseText(nodes.map(p=>Array.from(p.getElementsByTagName('*')).map(n=>n.localName==='t'?n.textContent:n.localName==='tab'?'\t':n.localName==='br'?'\n':'').join('')).join('\n'))
  }
  if(!file.name.toLowerCase().endsWith('.xlsx'))throw Error('请选择 .docx 或 .xlsx 文件')
  const {default:Excel}=await import('exceljs')
  const book=new Excel.Workbook()
  await book.xlsx.load(await file.arrayBuffer())
  const sheet=book.worksheets[0]
  if(!sheet||sheet.getRow(1).getCell(1).text.trim()!=='题型')throw Error('请使用题目 Excel 模板')
  const rows:ImportRow[]=[]
  sheet.eachRow((row,line)=>{if(line>1){const [type,title,options,required,logic,rowsText]=header.map((_,i)=>row.getCell(i+1).text);rows.push({line,type,title,options,required,logic,rows:rowsText})}})
  return rows
}
export function identify(rows:ImportRow[]){
  const questions:Question[]=rows.map(r=>{
    const type=types.includes(r.type as Question['type'])?r.type as Question['type']:'单行文本'
    const q=question(type)
    q.title=r.title.trim()
    q.options=r.options.split('|').map(t=>t.trim()).filter(Boolean)
    q.rows=r.rows.split('|').map(t=>t.trim()).filter(Boolean)
    q.required=r.required.trim()==='是'&&type!=='说明文字'
    return q
  })
  const rules:Rule[]=[]
  const errors=rows.map((r,i)=>{
    if(!types.includes(r.type as Question['type']))return '请选择合法题型'
    if(!r.title.trim())return '请填写题干'
    if(!['','是','否'].includes(r.required.trim()))return '必填值只能为是或否'
    const q=questions[i]
    if(['单选题','多选题','下拉选择题','矩阵单选题'].includes(q.type)&&(q.options.length<2||new Set(q.options).size!==q.options.length))return '至少填写两个不同选项'
    if(q.type==='矩阵单选题'&&(!q.rows.length||new Set(q.rows).size!==q.rows.length))return '请填写不重复的矩阵行'
    if(!r.logic.trim())return ''
    const match=r.logic.trim().match(/^(显示|跳转|结束)[:：](\d+)=(.+?)(?:->(\d+))?$/)
    if(!match)return '规则格式不明确，请修正或在导入后用逻辑面板配置'
    const [,action,n,label,target]=match
    const source=questions[Number(n)-1]
    const option=source&&choices(source).find(o=>o.label===label.trim())
    if(!option||(action==='显示'?Number(n)>i:Number(n)>i+1)|| (action==='跳转'&&(!target||Number(target)<=i+1||!questions[Number(target)-1])))return '来源选项或目标题号不存在，或顺序无效'
    rules.push({id:q.id+'-import',action:action as Rule['action'],anchor:action==='显示'?'':q.id,target:action==='显示'?q.id:action==='跳转'?questions[Number(target)-1].id:'',relation:'且',conditions:[{questionId:source.id,optionId:option.id,operator:'选择了'}]})
    return ''
  })
  return {questions,rules,errors}
}
