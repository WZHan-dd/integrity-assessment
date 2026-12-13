import type {Worksheet} from 'exceljs'
import {download} from './files'

export interface Bucket {option:string;count:number}
export interface Item {id:string;title:string;type:string;number:number;eligible:number;reached:number;answered:number;distribution:Bucket[];matrix:Record<string,Bucket[]>;matrixRows:string[];average:number|null;minimum:number|null;maximum:number|null;numericCount:number;parentIds:string[]}
interface Focus {questionId:string;question:string;option:string;count:number;answered:number}
export interface Summary {activityName:string;surveyTitle:string;version:number;submitted:number;initialRoster:number;start:string;end:string;questions:Item[];trend:{date:string;count:number}[];focus:Focus[];focusedBallots:number}
export interface Field {questionId:string;title:string;value:unknown;focus:string[];type:string;status:'已作答'|'未作答'|'未触发'}
export type Details=Field[][]
export type ExportKind='summary'|'details'|'all'

export const ratio=(n:number,d:number)=>d===0?null:n/d
export const rate=(n:number,d:number)=>d===0?'不适用':(100*n/d).toFixed(1)+'%'
export const isText=(q:{type:string})=>q.type==='单行文本'||q.type==='多行文本'
export const date=(value:string)=>value.replace('T',' ').slice(0,16)
export const match=(text:string, query:string)=>text.toLocaleLowerCase().includes(query.trim().toLocaleLowerCase())
export function answerText(field:Field):string{
  if(field.status!=='已作答')return field.status
  if(Array.isArray(field.value)){
    if(field.type==='矩阵单选题')return field.value.map(({row,answer})=>row+'：'+answer).join('\n')
    return field.value.join('、')
  }
  return String(field.value??'')
}
export function filterBallots(details:Details,id:string,keyword:string){
  if(!id&&!keyword.trim())return details
  return details.filter(ballot=>ballot.some(field=>(!id||field.questionId===id)&&match(answerText(field),keyword)))
}
export function primary(q:Item){
  if(!q.answered)return '暂无有效作答'
  if(q.average!==null)return '平均 '+q.average.toFixed(2)
  if(q.distribution.length){
    const highest=q.distribution.reduce((top,item)=>item.count>top.count?item:top)
    return '最多选择：'+highest.option+'（'+highest.count+' 人）'
  }
  if(isText(q))return q.answered+' 条反馈'
  if(q.matrixRows.length)return q.matrixRows.length+' 个评价维度'
  return q.answered+' 人有效作答'
}
function format(sheet:Worksheet,widths:number[],percentColumns:number[]=[],filter=true){
  sheet.views=[{state:'frozen',ySplit:1}]
  if(filter)sheet.autoFilter={from:{row:1,column:1},to:{row:1,column:widths.length}}
  for(const [index,width] of widths.entries()){
    const column=sheet.getColumn(index+1)
    column.width=width
    column.alignment={vertical:'top',wrapText:true}
  }
  for(const col of percentColumns)sheet.getColumn(col).numFmt='0.0%'
  sheet.getRow(1).eachCell(cell=>{
    cell.font={bold:true,color:{argb:'FFFFFFFF'}}
    cell.fill={type:'pattern',pattern:'solid',fgColor:{argb:'FF27517A'}}
  })
}
export async function exportWorkbook(summary:Summary,details:Details,kind:ExportKind,detailNote:string){
  const {default:Excel}=await import('exceljs')
  const book=new Excel.Workbook()
  if(kind!=='details'){
    const overview=book.addWorksheet('调研概览')
    overview.addRows([
      ['指标','数值','口径'],['活动名称',summary.activityName],['问卷',summary.surveyTitle],['发布版本',summary.version],
      ['开始（北京时间）',date(summary.start)],['截止（北京时间）',date(summary.end)],
      ['应调查人数',summary.initialRoster,'当前调研对象人数'],['已回收人数',summary.submitted,'仅统计成功提交的匿名答卷'],
      ['未作答人数',summary.initialRoster-summary.submitted,'应调查人数减已回收人数'],
      ['回收率',ratio(summary.submitted,summary.initialRoster)??'不适用','已回收人数 / 应调查人数'],
      ['选项比例','','选项人数 / 本题有效作答人数，多选合计可能超过 100%'],
      ['矩阵选项比例','','该维度选项人数 / 该维度作答人数'],
      ['追问填写率','','有效作答人数 / 按问卷逻辑实际到达人数'],
      ['答卷状态','','到达但留空为未作答，逻辑隐藏、跳过或提前结束为未触发'],
      ['答卷明细范围',detailNote],
    ])
    format(overview,[24,44,85],[],false)
    overview.getCell('B10').numFmt='0.0%'
    const stats=book.addWorksheet('题目汇总')
    stats.addRow(['题号','题目','题型','维度','选项','人数','占比 / 选择率','有效作答','未作答','未触发','触发人数','追问填写率','平均值','最小值','最大值'])
    for(const q of summary.questions){
      const add=(dimension='',option='',count:number|null=null,divisor=0)=>stats.addRow([
        q.number,q.title,q.type,dimension,option,count,count===null?null:ratio(count,divisor)??'不适用',
        q.answered,q.reached-q.answered,summary.submitted-q.reached,q.reached,q.parentIds.length?ratio(q.answered,q.reached)??'不适用':null,
        q.average,q.minimum,q.maximum,
      ])
      if(q.distribution.length)for(const option of q.distribution)add('',option.option,option.count,q.answered)
      else if(q.matrixRows.length)for(const row of q.matrixRows){
        const choices=q.matrix[row]
        const total=choices.reduce((sum,option)=>sum+option.count,0)
        for(const option of choices)add(row,option.option,option.count,total)
      }
      else add()
    }
    format(stats,[9,42,16,24,26,10,16,13,11,11,13,15,12,12,12],[7,12])
    const notes=book.addWorksheet('文本反馈')
    notes.addRow(['题号','题目','关联主问题','反馈内容'])
    for(const q of summary.questions.filter(isText)){
      const parents=summary.questions.filter(parent=>q.parentIds.includes(parent.id)).map(p=>p.number+'. '+p.title).join('；')
      for(const ballot of details){
        const field=ballot.find(f=>f.questionId===q.id&&f.status==='已作答')
        if(field)notes.addRow([q.number,q.title,parents,answerText(field)])
      }
    }
    format(notes,[9,42,42,85])
  }
  if(kind!=='summary'){
    const answers=book.addWorksheet('匿名答卷明细')
    answers.addRow(summary.questions.map(q=>q.number+'. '+q.title))
    for(const ballot of details){
      const byId=new Map(ballot.map(field=>[field.questionId,field]))
      answers.addRow(summary.questions.map(q=>{
        const field=byId.get(q.id)
        // ExcelJS string cells preserve arbitrary text, including leading formula characters.
        return field?answerText(field):'未触发'
      }))
    }
    format(answers,summary.questions.map(q=>isText(q)?56:32))
  }
  const names={summary:'统计汇总',details:'匿名答卷明细',all:'全部结果'}
  const filename=(summary.surveyTitle||'问卷').replace(/[<>:"/\\|?*\u0000-\u001f]/g,'_').slice(0,80)
  download(filename+'-'+names[kind]+'.xlsx',await book.xlsx.writeBuffer() as ArrayBuffer,
    'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet')
}
