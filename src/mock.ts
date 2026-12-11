import type {Template} from './messages'
import { clone, question, uid, status, type Activity, type Contact, type Survey, type Response, type Delivery } from './model'
const people:Contact[] = [
  {name:'林小禾',phone:'19900000001',email:'lin@example.test',group:'工程服务'},
  {name:'周小川',phone:'19900000002',email:'zhou@example.test',group:'物资供应'},
  {name:'陈小舟',phone:'19900000003',email:'',group:'工程服务'}
]
const survey:Survey={id:'integrity',name:'外部合作方廉洁测评',description:'请根据实际合作经历填写。答卷以匿名编号展示。',version:1,questions:[
  {...question('单选题'),id:'experience',title:'合作过程中是否遇到不规范行为？',options:['未遇到','遇到过']},
  {...question('多行文本'),id:'followup',title:'请描述相关情况，避免填写身份信息。',source:'experience',equals:'遇到过'},
  {...question('评分题'),id:'rating',title:'请评价合作过程的公开透明程度。'}
]}
export const dateInput=(offset:number) => {
  const date=new Date(Date.now()+offset*86400000)
  return new Date(date.getTime()-date.getTimezoneOffset()*60000).toISOString().slice(0,16)
}
export const createActivity=(surveyId=''):Activity=>({id:uid(),name:'',description:'',surveyId,people:[],start:dateInput(-1),end:dateInput(7),channels:['短信','邮件'],published:false,archived:false})
const demo={...createActivity(survey.id),id:'demo',name:'外部合作方廉洁测评示例',snapshot:clone(survey),people:clone(people),published:true}
const initial={
  contacts:people,
  activities:[demo,{...createActivity(),id:'draft',name:'供应商合作廉洁测评'},{...demo,id:'future',name:'未开始演示',start:dateInput(2)},{...demo,id:'closed',name:'已截止演示',start:dateInput(-8),end:dateInput(-2)}],
  responses:[{id:'匿名-示例01',activityId:'demo',answers:{experience:'未遇到',rating:4}}] as Response[],
  templates:[{id:'default-sms',name:'通用短信邀请',channel:'短信',purpose:'邀请',body:'您好，请参与「{活动名称}」：{公共问卷链接}'},{id:'default-email',name:'通用邮件邀请',channel:'邮件',purpose:'邀请',body:'诚邀您填写「{活动名称}」。作答入口：{公共问卷链接}'}] as Template[], verified:[] as string[], receipts:[] as {key:string;activityId:string}[], deliveries:[] as Delivery[], redeemed:[] as string[], audit:[] as {time:string; action:string}[],
  settings:{sms:'您好，请参与「{活动名称}」：{链接}',email:'诚邀您填写「{活动名称}」。作答入口：{链接}',otp:'您的作答验证码为 {验证码}。',minutes:5}
}
const key='integrity-activity-demo-v2'
export type Database=typeof initial
export function read():Database{
  if(!import.meta.env.DEV)return {...clone(initial),contacts:[],activities:[],responses:[],templates:[]}
  const data=JSON.parse(localStorage.getItem(key)??localStorage.getItem('integrity-prototype-v1')??JSON.stringify(initial))
  const {surveys: _oldSurveys,versions: _oldVersions,...activityDemo}=data
  const db:Database=activityDemo

  db.verified??=[]
  db.receipts??=[]
  db.templates??=[
    {id:'default-sms',name:'通用短信邀请',channel:'短信',purpose:'邀请',body:db.settings.sms},
    {id:'default-email',name:'通用邮件邀请',channel:'邮件',purpose:'邀请',body:db.settings.email}
  ]
  return db
}
function eligibility(db:Database,id:string,phone:string){
  const activity=db.activities.find(item=>item.id===id)
  if(!activity || status(activity)!=='进行中')throw Error('活动当前不可作答')
  if(!activity.people.some(person=>person.phone===phone))throw Error('该手机号不在活动白名单')
  const token=id+':'+phone
  if(db.redeemed.includes(token))throw Error('您已提交过本次测评')
  return token
}
export function markVerified(id:string,phone:string){
  const db=read(), token=eligibility(db,id,phone)
  if(!db.verified.includes(token)){db.verified.push(token);write(db)}
}

export const write=(db:Database)=>{if(import.meta.env.DEV)localStorage.setItem(key,JSON.stringify(db))}
export function submitMock(id:string, phone:string, answers:Response['answers'], attempt?:string) {
  const db=read()
  if(attempt&&db.receipts.some(r=>r.key===attempt&&r.activityId===id))return
  const credential=eligibility(db,id,phone)
  if(!db.verified.includes(credential))throw Error('请重新验证参与资格')
  db.redeemed.push(credential)
  db.responses.push({id:'匿名-'+uid().slice(0,8),activityId:id,answers})
  if(attempt)db.receipts.push({key:attempt,activityId:id})
  write(db)
}

export function recordMockOtp(id:string,phone:string) {
  const db=read()
  eligibility(db,id,phone)
  db.deliveries.unshift({id:uid(),activityId:id,channel:'短信',kind:'作答验证码（模拟）',total:1,failed:0,time:new Date().toLocaleString()})
  write(db)
}
