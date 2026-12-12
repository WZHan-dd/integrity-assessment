import assert from 'node:assert/strict'
import test from 'node:test'
import {actions} from '../src/activity'
import {checkSurvey} from '../src/check'
import {choices, pathFor, question, upgrade,type Survey,type Rule,type Activity} from '../src/model'
import {renderMessage,simulateRecipients} from '../src/messages'
import {identify,parseText} from '../src/question-import'
import type {Database} from '../src/mock'

function survey(){
  const first={...question('单选题'),title:'首题',options:['显示','跳过','结束']}
  const follow={...question('单行文本'),title:'追问'}
  const last={...question('判断题'),title:'末题'}
  const s:Survey=upgrade({id:'test',name:'测试问卷',description:'',version:1,questions:[first,follow,last]})
  const [a,b,c]=s.questions
  const conditions=(index:number)=>[{questionId:a.id,optionId:choices(a)[index].id,operator:'选择了' as const}]
  s.rules=[
    {id:'display',action:'显示',anchor:'',target:b.id,relation:'且',conditions:conditions(0)},
    {id:'jump',action:'跳转',anchor:a.id,target:c.id,relation:'且',conditions:conditions(1)},
    {id:'end',action:'结束',anchor:a.id,target:'',relation:'且',conditions:conditions(2)}
  ]
  return {s,a,b,c}
}
test('路径按稳定选项 ID 执行，重命名选项后显示、跳转和结束仍成立',()=>{
  const {s,a,b,c}=survey()
  const ids=choices(a).map(o=>o.id)
  a.options[0]='更名后的选项'
  assert.deepEqual(pathFor(s,{[a.id]:ids[0]}).questions.map(q=>q.id),[a.id,b.id,c.id])
  assert.deepEqual(pathFor(s,{[a.id]:ids[1],[b.id]:'旧答案'}).questions.map(q=>q.id),[a.id,c.id])
  assert.equal(pathFor(s,{[a.id]:ids[2]}).ended,true)
})
test('发现非法引用、后退跳转、结束冲突与不可达题',()=>{
  const {s,a,b}=survey()
  const rules=s.rules!
  assert.equal(checkSurvey(s).filter(i=>i.level==='错误').length,0)
  const conflict:Rule={...rules[1],id:'conflict',action:'结束',target:''}
  rules.push(conflict)
  assert(checkSurvey(s).some(i=>i.message.includes('重叠')))
  rules.pop()
  rules[1].target=a.id
  assert(checkSurvey(s).some(i=>i.message.includes('循环')))
  rules[1].target=s.questions[2].id
  rules[0].conditions[0].operator='未选择'
  assert(checkSurvey(s).some(i=>i.question===b.id&&i.message.includes('无法到达')))
  s.questions.shift()
  assert(checkSurvey(s).some(i=>i.rule==='display'&&i.message.includes('删除')))
})
test('标准导入保留原题意并显式报告无法识别的规则',()=>{
  const rows=parseText('判断题｜是否需要追问？｜｜是\n多行文本｜请补充原委｜｜是｜显示:1=是\n未识别的原文')
  const result=identify(rows)
  assert.deepEqual(result.questions.map(q=>q.title),['是否需要追问？','请补充原委','未识别的原文'])
  assert.equal(result.rules.length,1)
  assert.ok(result.errors[2])
})
const activity={id:'a',name:'合作测评',description:'合作情况',end:'2099-01-01T12:00',start:'2000-01-01T00:00',published:false,archived:false,people:[],surveyId:'test',channels:['短信','邮件']} satisfies Activity
const database=()=>({deliveries:[],redeemed:[],responses:[]} as unknown as Database)
test('撤回、删除、结束和归档由状态及活动事实决定',()=>{
  const db=database()
  assert(actions(activity,db).remove)
  const published={...activity,published:true}
  assert(actions(published,db).retract)
  db.responses.push({id:'r',activityId:'a',answers:{}})
  assert(!actions(published,db).retract)
  assert(!actions(activity,db).remove)
  assert(actions(published,db).end)
  assert(actions({...published,ended:true},db).archive)
  const archived=actions({...published,archived:true},db)
  assert(archived.restore)
  assert(!archived.send&&!archived.remove&&!archived.retract)
})
test('模板替换只生成活动公共链接，失败记录按地址与暂时错误区分',()=>{
  const text=renderMessage('{活动名称}/{调查说明}/{截止时间}/{公共问卷链接}',activity,'http://127.0.0.1')
  assert.equal(text,'合作测评/合作情况/2099-01-01 12:00/http://127.0.0.1/s/a')
  const rows=simulateRecipients([{name:'甲',phone:'19900000001',email:'',group:''},{name:'乙',phone:'19900000002',email:'a@example.test',group:''}],'邮件')
  assert.deepEqual(rows.map(r=>r.state),['地址无效','可重试'])
})

import {recognizeMaterial,validateRecognition,localRecognition} from '../src/recognition'
import {activityGuide} from '../src/activity-guide'

test('常见问卷原文识别评分、限选、追问，并保存无法归类的行',()=>{
  const raw='反腐倡廉调查\n根据合作经历回答。\n1、是否遇到问题？（单选、必填）\nA. 没有 B. 有\n若第1题选B，显示第2题。\n2、请说明（问答、必填）\n3、请评分（0–10分，选填）\n4、沟通方式（多选，最多选2项，选填）\nA. 邮件 B. 电话 C. 其他\n额外说明原文'
  const result=recognizeMaterial(raw)
  assert.equal(result.title,'反腐倡廉调查')
  assert.equal(result.questions.length,4)
  assert.equal(choices(result.questions[2]).length,11)
  assert.equal(result.questions[3].maxChoices,2)
  assert.equal(result.rules.length,1)
  assert.ok(result.issues.some(i=>i.original==='额外说明原文'))
  assert.ok(result.evidence[3].text.includes('额外说明原文'))
  assert.equal(validateRecognition(result).checks.filter(i=>i.level==='错误').length,0)
})
test('结构化校验拒绝重复题目 ID 和非法提供者返回',async()=>{
  const value=await localRecognition.recognize({text:'为业务伙伴构建调查',kind:'request'})
  const {result}=validateRecognition(value)
  assert.equal(result.mode,'合成示例')
  assert.throws(()=>validateRecognition({...result,questions:[result.questions[0],result.questions[0]]}),/字段无效/)
  assert.throws(()=>validateRecognition({questions:[]}),/结构不完整/)
})
test('活动指引按真实发布条件更新，试答保持可选',()=>{
  const {s}=survey()
  const a={...activity,people:[{name:'测试',phone:'19900000001',email:'',group:''}]}
  assert.equal(activityGuide(a,s,[],0).recommendation.key,'publish')
  assert.equal(activityGuide(a,{...s,version:2},[],0).recommendation.key,'publish')
  const invalid={...s,name:''}
  const blocked=activityGuide(a,invalid,[],0)
  assert.equal(blocked.recommendation.key,'publish')
  assert.match(blocked.recommendation.description,/缺少问卷标题/)
  assert.ok(!blocked.tasks.some(task=>task.key==='trial'))
  assert.match(activityGuide({...a,publishProblem:'系统暂不能接收正式答卷。'},s,[],0).recommendation.description,/暂不能接收正式答卷/)
  assert.equal(activityGuide({...a,published:true},s,[],0).recommendation.key,'send')
})
