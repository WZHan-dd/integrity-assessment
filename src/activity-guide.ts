import {checkSurvey} from './check'
import {status,phonePattern,type Activity,type Delivery,type Survey} from './model'

export const trialKey=(s:Survey)=>s.id+':'+s.version
export function activityGuide(a:Activity,s:Survey|undefined,deliveries:Delivery[],recovered:number){
  const errors=s?checkSurvey(s).filter(i=>i.level==='错误'):[], state=status(a)
  const sent=a.hasFormalBatch??deliveries.some(d=>d.kind==='正式邀请（模拟）'||d.kind==='正式邀请')
  const ended=state==='已结束'||state==='已归档'
  const tasks=[
    {key:'basic',label:'基本信息',done:!!a.name.trim()&&Date.parse(a.start)<Date.parse(a.end)&&a.channels.length>0,description:'填写活动名称、作答时间和邀请方式。',action:'完善活动信息'},
    {key:'survey',label:'设置问卷',done:!!s,description:'选择已有问卷，或从材料识别一份新草稿。',action:'选择或创建问卷'},
    {key:'people',label:'调查对象',done:a.people.some(p=>phonePattern.test(p.phone)),description:a.people.length?`已加入 ${a.people.length} 位调查对象。`:'导入本次活动白名单。',action:'导入调查对象'},
    {key:'trial',label:'发布前检查',done:!!s&&!errors.length&&(a.publishProblem!==undefined?!a.publishProblem:a.trialKey===trialKey(s)),description:a.publishProblem|| (errors.length?`有 ${errors.length} 项必须修复的问题。首项：${errors[0].message}`:a.published?'检查活动问卷快照，可补做试答。':a.publishProblem!==undefined?'服务端发布检查已通过，可试答确认。':'对当前问卷版本完成一次试答。'),action:errors.length?'查看并修复问题':'检查并试答'},
    {key:'publish',label:'发布问卷',done:a.published,description:a.published?'问卷及名单快照已冻结。':'确认作答安排并冻结快照。',action:'前往发布设置'},
    {key:'send',label:'发送邀请',done:sent,description:sent?'已创建正式模拟邀请批次。':'群发前可编辑内容、预览并试发。',action:'准备群发'},
    {key:'results',label:'回收与分析',done:recovered>0,description:recovered?`已收到 ${recovered} 份匿名答卷。`:'目前还没有提交的答卷。',action:'查看回收结果'},
    {key:'archive',label:'结束与归档',done:a.archived,description:ended?'归档后可查阅活动快照和结果。':'测评完成后可结束活动，再归档。',action:ended?'归档活动':'查看活动概览'}
  ]
  const failed=deliveries.reduce((n,d)=>n+(d.retryable??0),0)
  const recommendation=a.archived?tasks[6]:ended?tasks[7]:a.published?(failed?{...tasks[5],action:'处理失败记录',key:'retry',description:`有 ${failed} 条暂时失败的发送记录。`}:!sent?tasks[5]:!tasks[6].done?tasks[6]:tasks[7]):tasks.slice(0,5).find(t=>!t.done)??tasks[4]
  return {tasks,recommendation}
}
