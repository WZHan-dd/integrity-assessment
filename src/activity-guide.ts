import {checkSurvey} from './check'
import {status,phonePattern,type Activity,type Delivery,type Survey} from './model'

export const trialKey=(s:Survey)=>s.id+':'+s.version
export function activityGuide(a:Activity,s:Survey|undefined,deliveries:Delivery[],recovered:number){
  const errors=s?checkSurvey(s).filter(i=>i.level==='错误'):[], state=status(a)
  const sent=a.hasFormalBatch??deliveries.some(d=>d.kind==='正式邀请（模拟）'||d.kind==='正式邀请')
  const ended=state==='已结束'||state==='已归档'
  const tasks=[
    {key:'basic',label:'基本信息',done:!!a.name.trim()&&!!a.start&&!!a.end&&a.start<a.end&&a.channels.length>0,description:'填写活动名称、作答时间和邀请方式。',action:'完善活动信息'},
    {key:'survey',label:'设置问卷',done:!!s,description:'选择已有问卷，或从材料识别一份新草稿。',action:'选择或创建问卷'},
    {key:'people',label:'调研对象',done:a.people.some(p=>phonePattern.test(p.phone)),description:a.people.length?`已加入 ${a.people.length} 位调研对象。`:'导入本次活动白名单。',action:'导入调研对象'},
    {key:'publish',label:'发布问卷',done:a.published,description:a.published?'活动已发布。':a.publishProblem||(errors.length?errors[0].message:'发布时自动检查调查安排。'),action:'前往发布设置'},
    {key:'send',label:'发送邀请',done:sent,description:sent?'已创建邀请批次。':a.allowed?.formalInvite?'选择调研对象并确认短信内容。':'答卷接收开放后可发送正式邀请。',action:a.allowed?.formalInvite?'发送邀请':'查看短信发送'},
    {key:'results',label:'回收与分析',done:recovered>0,description:recovered?`已收到 ${recovered} 份匿名测试答卷。`:'目前还没有提交的答卷。',action:'查看回收结果'},
    {key:'archive',label:'结束与归档',done:a.archived,description:ended?'归档后可查阅活动和结果。':'测评完成后可结束活动，再归档。',action:ended?'归档活动':'查看活动概览'}
  ]
  const failed=deliveries.reduce((n,d)=>n+(d.retryable??0),0)
  const [basic,survey,people,publish,send,results,archive]=tasks
  const recommendation=a.archived?results:ended?archive:a.published
    ?(failed?{...send,action:'处理失败记录',key:'retry',description:`有 ${failed} 条暂时失败的发送记录。`}:!sent?send:!results.done?results:archive)
    :[basic,survey,people,publish].find(task=>!task.done)??publish
  return {tasks,recommendation}
}
