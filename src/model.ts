import type {RecipientDelivery} from './messages'
export const types = ['单选题','多选题','判断题','评分题','矩阵单选题','下拉选择题','单行文本','多行文本','说明文字','数字题'] as const
export type Answer = string | number | string[] | Record<string,string>
export interface Question { id:string; type:typeof types[number]; title:string; required:boolean; options:string[]; scoreMin?:number; scoreMax?:number; maxChoices?:number; exclusiveOptions?:string[]; focusOptions?:string[]; optionIds?:string[]; rows:string[]; source:string; equals:string; jump:string; jumpValue:string }
export interface Survey { id:string; name:string; description:string; version:number; questions:Question[]; sourceMaterial?:{text:string; label:string; note?:string}; rules?:Rule[] }
export interface Contact { name:string; phone:string; email:string; group:string; company?:string; verified?:boolean; completed?:boolean }
export interface Activity { id:string; name:string; description:string; publicTitle?:string; organizer?:string; successMessage?:string; surveyId:string; snapshot?:Survey; slug?:string; publicUrl?:string; revision?:number; surveyVersion?:number; peopleCount?:number; publishProblem?:string; publication?:number; hasFormalBatch?:boolean; status?:ActivityStatus; allowed?:ActivityPermissions; snapshotHistory?:{survey:Survey; people:Contact[]; publishedAt:string}[]; people:Contact[]; start:string; end:string; channels:string[]; published:boolean; archived:boolean; ended?:boolean; otpMinutes?:number; trialKey?:string; wizardStep?:number; startMode?:'immediate'|'scheduled'; durationHours?:number; syntheticLab?:boolean; resultsAvailable?:boolean; ballotCount?:number; groups?:string[] }
export function questionNumbers(questions:readonly Question[]):Map<string,number>{
  const numbers=new Map<string,number>()
  for(const q of questions)if(q.type!=='说明文字')numbers.set(q.id,numbers.size+1)
  return numbers
}
export type ActivityStatus='草稿'|'未开始'|'进行中'|'已结束'|'已归档'
export interface ActivityPermissions {draft:boolean;remove:boolean;retract:boolean;end:boolean;archive:boolean;restore:boolean;send:boolean;formalInvite?:boolean;copy?:boolean;rosterEdit?:boolean;rosterAppend?:boolean;export?:boolean;extend?:boolean}
export interface Response { id:string; activityId:string; answers:Record<string,Answer> }
export interface Delivery { id:string; activityId:string; channel:string; kind:string; total:number; failed:number; time:string; retryable?:number; status?:string; completed?:number; accepted?:number; pending?:number; unknown?:number; transport?:string; subject?:string; batch?:string; records?:RecipientDelivery[]; content?:string }
export function uid(){
  if(typeof crypto.randomUUID==='function')return crypto.randomUUID()
  const bytes=crypto.getRandomValues(new Uint8Array(16))
  bytes[6]=(bytes[6]&15)|64
  bytes[8]=(bytes[8]&63)|128
  const hex=Array.from(bytes,b=>b.toString(16).padStart(2,'0')).join('')
  return [hex.slice(0,8),hex.slice(8,12),hex.slice(12,16),hex.slice(16,20),hex.slice(20)].join('-')
}
export const clone = <T>(value:T):T => JSON.parse(JSON.stringify(value))
export const question = (type:Question['type']):Question => ({id:uid(),type,title:'',required:type!=='说明文字',options:['选项一','选项二'],rows:['服务规范','沟通透明'],source:'',equals:'',jump:'',jumpValue:''})
export const phonePattern = /^1[3-9]\d{9}$/
export const emailPattern = /^[^\s@]+@[^\s@]+\.[^\s@]+$/
export function status(activity:Activity):ActivityStatus {
  if(activity.status)return activity.status
  if(activity.archived) return '已归档'
  if(!activity.published) return '草稿'
  if(activity.ended) return '已结束'
  return '未开始'
}

export interface Condition { questionId:string; optionId:string; operator:'选择了'|'未选择' }
export interface Rule { id:string; action:'显示'|'跳转'|'结束'; anchor:string; target:string; relation:'且'|'或'; conditions:Condition[] }
export const choiceTypes:Question['type'][]=['单选题','多选题','判断题','评分题','下拉选择题']
export function scoreRange(q:Question){
  const min=q.scoreMin??1,max=q.scoreMax??5
  return Number.isSafeInteger(min)&&Number.isSafeInteger(max)&&max>=min&&max-min<=20?{min,max}:undefined
}
export function choices(q:Question){
  const range=scoreRange(q)
  const labels=q.type==='判断题'?['是','否']:q.type==='评分题'?(range?Array.from({length:range.max-range.min+1},(_,i)=>String(range.min+i)):[]):q.options
  return labels.map((label,i)=>({label,id:q.optionIds?.[i]??q.id+'-option-'+i}))
}
export function upgrade(s:Survey):Survey{
  const result=clone(s)
  result.questions.forEach(q=>{q.optionIds=choices(q).map(x=>x.id)})
  if(result.rules)return result
  result.rules=[]
  for(const q of result.questions){
    const from=result.questions.find(item=>item.id===q.source)
    if(q.source)result.rules.push({id:q.id+'-show',action:'显示',anchor:'',target:q.id,relation:'且',conditions:[{questionId:q.source,optionId:from?choices(from).find(o=>o.label===q.equals)?.id??'':'',operator:'选择了'}]})
    if(q.jump)result.rules.push({id:q.id+'-jump',action:'跳转',anchor:q.id,target:q.jump,relation:'且',conditions:[{questionId:q.id,optionId:choices(q).find(o=>o.label===q.jumpValue)?.id??'',operator:'选择了'}]})
  }
  return result
}
const matches=(rule:Rule, answers:Record<string,Answer>)=>{
  const checks=rule.conditions.map(c=>{
    const value=answers[c.questionId]
    if(value===undefined||value===''||(Array.isArray(value)&&!value.length))return false
    const hit=Array.isArray(value)?value.includes(c.optionId):value===c.optionId
    return c.operator==='选择了'?hit:!hit
  })
  return checks.length>0&&(rule.relation==='且'?checks.every(Boolean):checks.some(Boolean))
}
export function pathFor(survey:Survey, answers:Record<string,Answer>){
  const rules=survey.rules??upgrade(survey).rules!
  const questions:Question[]=[]
  const effective:Record<string,Answer>={}
  for(let i=0;i<survey.questions.length;i++){
    const q=survey.questions[i]
    const display=rules.filter(r=>r.action==='显示'&&r.target===q.id)
    if(display.length&&!display.every(r=>matches(r,effective)))continue
    questions.push(q)
    if(answers[q.id]!==undefined)effective[q.id]=answers[q.id]
    const actions=rules.filter(r=>r.anchor===q.id&&matches(r,effective))
    if(actions.some(r=>r.action==='结束'))return {questions,ended:true}
    const jump=actions.find(r=>r.action==='跳转')
    const next=survey.questions.findIndex(item=>item.id===jump?.target)
    if(next>i)i=next-1
  }
  return {questions,ended:false}
}
export function answerLabels(q:Question,value:Answer):Answer{
  if(!choiceTypes.includes(q.type))return value
  const label=(id:string)=>choices(q).find(o=>o.id===id)?.label??id
  return Array.isArray(value)?value.map(label):typeof value==='string'?label(value):value
}
