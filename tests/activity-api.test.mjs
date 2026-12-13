import {readFile} from 'node:fs/promises'
import {randomUUID} from 'node:crypto'
import {test} from 'node:test'
import assert from 'node:assert/strict'

const env=Object.fromEntries((await readFile(new URL('../.local/runtime.env',import.meta.url),'utf8')).trim().split('\n').map(line=>line.split(/=(.*)/s,2)))
const root='/admin-api/integrity'
const path='/activities'
const base=process.env.INTEGRITY_TEST_BASE??'http://127.0.0.1:4181'
async function call(method,url,body,as='writer'){
  const headers={'Content-Type':'application/json'}
  if(as!=='public')headers.Authorization='Bearer '+env['INTEGRITY_LOCAL_'+as.toUpperCase()]
  const response=await fetch(base+url,{method,headers,body:body===undefined?undefined:JSON.stringify(body),signal:AbortSignal.timeout(30000)})
  return {status:response.status,...await response.json()}
}
const q={name:'API 合成快照题',description:'',questions:[{id:'q',title:'快照前题干',type:'判断题',required:true,options:[],rows:[]}],rules:[]}
const date=(minutes)=>{
  const moment=new Date(Date.now()+(8*60+minutes)*60000)
  return moment.toISOString().slice(0,16)
}
const draft=(survey,name='API 合成业务活动')=>({name,description:'合成数据',surveyId:survey.id,surveyVersion:survey.version,start:date(-30),end:date(500),otpMinutes:5,channels:['短信','邮件']})
const person=(i,email='synthetic@example.test')=>({name:'合成名单'+i,phone:'1995'+String(i).padStart(7,'0'),email,group:'合成'})
const pause=ms=>new Promise(resolve=>setTimeout(resolve,ms))

test('activity workflow, frozen versions, roster isolation, outbound idempotency, retry and history', {timeout:60000},async()=>{
  const survey=(await call('POST',root+'/questionnaires',q)).data
  assert.ok(survey.id)
  const created=await call('POST',root+path,draft(survey))
  assert.equal(created.status,200)
  const a=created.data, u=root+path+'/'+a.id
  const another=(await call('POST',root+path,draft(survey,'API 隔离活动'))).data
  const other=root+path+'/'+another.id
  assert.equal((await call('POST',u+'/commands/archive')).status,409)
  assert.equal((await call('GET',u,undefined,'public')).status,401)
  assert.equal((await call('GET',u,undefined,'reader')).data.people.length,0)
  assert.equal((await call('POST',u+'/commands/end',undefined,'reader')).status,403)
  assert.equal((await call('GET',u+'/roster/export',undefined,'reader')).status,403)
  assert.equal((await call('POST',u+'/publish',{...draft(survey),revision:a.revision})).data.field,'activity-people')
  const rows=[
    ...Array.from({length:497},(_,i)=>({line:i+2,person:person(i,i===0?'':'fixture'+i+'@example.test')})),
    {line:499,person:person(0)},
    {line:500,person:{...person(498),phone:'invalid'}},
    {line:501,person:{...person(499),email:'invalid'}}
  ]
  const preview=await call('POST',u+'/roster/preview',{replace:false,rows})
  assert.equal(preview.status,200)
  assert.equal(preview.data.filter(row=>row.error).length,3)
  const stored=await call('POST',u+'/roster/import',{replace:false,rows})
  assert.equal(stored.data.peopleCount,497)
  assert.equal((await call('GET',other)).data.peopleCount,0)
  assert.equal((await call('GET',u+'/roster/export')).data.length,497)
  assert.equal((await call('POST',u+'/roster/import',{replace:false,rows:[rows[0]]})).status,422)

  const p=await call('POST',u+'/publish',{...draft(survey),revision:stored.data.revision})
  assert.equal(p.status,200,p.msg)
  assert.equal(p.data.snapshot.questions[0].title,'快照前题干')
  assert.equal(p.data.publication,1)
  assert.equal((await call('POST',u+'/roster/import',{replace:true,rows:[rows[0]]})).status,409)
  const publicUrl='/public-api/integrity/activities/'+a.slug
  const published=await call('GET',publicUrl,undefined,'public')
  assert.equal(published.data.submissionsEnabled,false)
  assert.deepEqual(Object.keys(published.data).sort(),['end','name','start','status','submissionsEnabled'])
  assert.equal((await call('POST',publicUrl,{},'public')).status,401)
  const revised=await call('PUT',root+'/questionnaires/'+survey.id,{...q,version:1,questions:[{...q.questions[0],title:'库中修订'}]})
  assert.equal(revised.status,200)
  assert.equal((await call('GET',u)).data.snapshot.questions[0].title,'快照前题干')
  assert.equal((await call('DELETE',root+'/questionnaires/'+survey.id+'?version=2')).status,200)
  assert.equal((await call('GET',u)).data.snapshot.questions[0].title,'快照前题干')

  const template=(await call('POST',root+'/message-templates',{name:'API 调查提醒',purpose:'提醒',channel:'短信',body:'{活动名称} {公共问卷链接}'})).data
  assert.ok(template.id)
  const templateCopy=(await call('POST',root+'/message-templates/'+template.id+'/copy')).data
  assert.notEqual(templateCopy.id,template.id)
  assert.equal((await call('PUT',root+'/message-templates/'+templateCopy.id,{...templateCopy,body:'{截止时间} {公共问卷链接}'})).data.revision,2)
  assert.equal((await call('DELETE',root+'/message-templates/'+templateCopy.id+'?revision=2')).status,200)
  const messages=u+'/messages'
  const send={requestId:randomUUID(),channels:['短信','邮件'],scope:'ALL',bodies:{短信:template.body,邮件:'请参与 {公共问卷链接}'},testOnly:false}
  const estimate=await call('POST',messages+'/preview',send)
  assert.deepEqual(estimate.data.channels.map(c=>[c.eligible,c.skipped]),[[497,0],[496,1]])
  const link='http://127.0.0.1:4173/s/'+a.slug
  const tracking=await call('POST',messages,{...send,requestId:randomUUID(),bodies:{短信:link+'?phone=19950000000',邮件:send.bodies.邮件}})
  assert.equal(tracking.status,422)
  const selected=await call('POST',messages+'/preview',{...send,scope:'SELECTED',phones:[person(1).phone]})
  assert.deepEqual(selected.data.channels.map(c=>c.eligible),[1,1])
  const trial=await call('POST',messages,{...send,requestId:randomUUID(),testOnly:true,test:{短信:'19950000888',邮件:'test@example.test'}})
  assert.equal(trial.status,200)
  assert.ok(trial.data.every(b=>b.kind===(b.transport==='MOCK'?'模拟试发':'模板试发')))
  const [first,replayed]=await Promise.all([call('POST',messages,send),call('POST',messages,send)])
  assert.equal(first.status,200);assert.equal(replayed.status,200)
  assert.deepEqual(first.data.map(x=>x.id),replayed.data.map(x=>x.id))
  assert.equal((await call('POST',messages,{...send,bodies:{...send.bodies,短信:'不同内容 {公共问卷链接}'}})).status,409)
  assert.equal((await call('POST',u+'/commands/retract')).status,409)
  let batches=[]
  for(let i=0;i<18;i++){
    batches=(await call('GET',messages)).data
    if(batches.some(b=>b.retryable))break
    await pause(350)
  }
  const target=batches.find(b=>b.kind==='正式邀请（模拟）'&&b.retryable)
  assert.ok(target,'模拟回执应产生可重试失败')
  const retry={requestId:randomUUID()}
  const retried=await call('POST',messages+'/'+target.id+'/retry',retry)
  assert.equal(retried.status,200)
  assert.equal((await call('POST',messages+'/'+target.id+'/retry',retry)).data[0].id,retried.data[0].id)
  assert.equal((await call('GET',other+'/messages/'+target.id)).status,404)
  assert.equal((await call('GET',messages,undefined,'reader')).status,403)
  assert.equal((await call('POST',u+'/commands/end')).data.status,'已结束')
  assert.equal((await call('POST',u+'/commands/archive')).data.status,'已归档')
  assert.equal((await call('GET',root+path+'?status='+encodeURIComponent('已归档')+'&search='+encodeURIComponent(a.name))).data.some(x=>x.id===a.id),true)
  const copy=(await call('POST',u+'/commands/copy')).data
  assert.equal(copy.surveyVersion,1);assert.equal(copy.peopleCount,0);assert.equal(copy.status,'草稿')
  assert.deepEqual((await call('GET',root+path+'/'+copy.id+'/messages')).data,[])
  assert.equal((await call('POST',u+'/commands/restore')).data.status,'已结束')
  assert.equal((await call('POST',u+'/commands/remove')).status,409)

  const unnotice=(await call('PUT',other,{...draft(survey,'API 隔离活动'),surveyId:'',surveyVersion:null,revision:another.revision})).data
  assert.equal((await call('POST',other+'/commands/remove')).status,200)
  assert.ok(unnotice.id)
})

test('unnotified publication can retract and replace its draft roster without losing available versions', async()=>{
  const survey=(await call('POST',root+'/questionnaires',{...q,name:'API 撤回与覆盖题'})).data
  const initial={...draft(survey,'API 撤回活动'),people:[person(11)]}
  const published=await call('POST',root+path+'/publish',initial)
  assert.equal(published.status,200)
  const u=root+path+'/'+published.data.id
  const retracted=await call('POST',u+'/commands/retract')
  assert.equal(retracted.data.status,'草稿')
  assert.equal((await call('GET','/public-api/integrity/activities/'+published.data.slug,undefined,'public')).status,404)
  const rows=[{line:2,person:person(12)}]
  assert.equal((await call('POST',u+'/roster/import',{replace:true,revision:1,rows})).status,409)
  const replaced=await call('POST',u+'/roster/import',{replace:true,revision:retracted.data.revision,rows})
  assert.equal(replaced.data.peopleCount,1)
  assert.equal(replaced.data.people[0].phone,person(12).phone)
  const again=await call('POST',u+'/publish',{...initial,revision:replaced.data.revision,people:undefined})
  assert.equal(again.data.publication,2)
  const audit=(await call('GET',u+'/operations')).data
  assert.ok(audit.some(a=>a.action==='RETRACT')&&audit.some(a=>a.action==='IMPORT_REPLACE'))
  assert.ok(audit.every(a=>!a.summary.includes(person(12).phone)))
})

test('publication rejects unreachable questions produced by mutually exclusive display rules',async()=>{
  const survey=(await call('POST',root+'/questionnaires',{
    name:'API 不可达发布测试',description:'',
    questions:[
      {id:'gate',title:'入口',type:'判断题',required:true,options:[],rows:[],optionIds:['yes','no']},
      {id:'follow',title:'不可达',type:'单行文本',required:true,options:[],rows:[]}
    ],
    rules:['yes','no'].map(optionId=>({id:optionId,action:'显示',anchor:'',target:'follow',relation:'且',
      conditions:[{questionId:'gate',optionId,operator:'选择了'}]}))
  })).data
  const result=await call('POST',root+path+'/publish',{...draft(survey,'API 不可达发布活动'),people:[person(1)]})
  assert.equal(result.status,422)
  assert.equal(result.data.field,'questions.1.logic')
})

test('draft reservation, atomic questionnaire revisions, and editing forks',async()=>{
  const id=randomUUID(), url=root+path+'/'+id
  const settings={name:'合成自动保存',description:'跨会话恢复',start:date(-10),end:date(120),channels:['短信','邮件'],wizardStep:1}
  const reserve=root+path+'/drafts/'+id
  const [first,repeated]=await Promise.all([call('PUT',reserve,settings),call('PUT',reserve,settings)])
  assert.equal(first.status,200);assert.equal(repeated.status,200)
  assert.equal(first.data.id,repeated.data.id)
  assert.equal(first.data.revision,repeated.data.revision)
  assert.equal((await call('PUT',url,{...settings,revision:1},'reader')).status,403)
  let state=(await call('PUT',url,{...settings,revision:1})).data
  assert.equal(state.wizardStep,1)
  assert.equal((await call('GET',url)).data.description,settings.description)
  assert.equal((await call('PUT',url,{...settings,revision:1})).status,409)
  let definition={...q,version:0}
  for(let i=1;i<=4;i++){
    const saved=await call('PUT',url+'/draft-survey',{revision:state.revision,survey:{...definition,name:'合成问卷修订 '+i}})
    assert.equal(saved.status,200,JSON.stringify(saved))
    assert.equal(saved.data.surveyVersion,i)
    assert.equal((await call('GET',url)).data.snapshot.version,i)
    assert.equal((await call('PUT',url+'/draft-survey',{revision:state.revision,survey:definition})).status,409)
    state=saved.data;definition=state.snapshot
  }
  const shared=(await call('POST',root+path,draft(definition,'合成共享原问卷活动'))).data
  const newer=(await call('PUT',url+'/draft-survey',{revision:state.revision,survey:{...definition,name:'独立修订'}})).data
  assert.notEqual(newer.surveyId,shared.surveyId)
  assert.equal(newer.surveyVersion,1)
  assert.equal((await call('GET',root+path+'/'+shared.id)).data.snapshot.name,'合成问卷修订 4')
  assert.equal((await call('POST',url+'/publish',{...settings,name:'',revision:newer.revision,surveyId:newer.surveyId,surveyVersion:1})).data.field,'activity-name')
})

test('message template subject, deadline purpose, and audience preview',async()=>{
  const template=await call('POST',root+'/message-templates',{name:'合成截止模板',purpose:'截止提醒',channel:'邮件',
    body:'截止 {截止时间} {公共问卷链接}',subject:'{活动名称} 即将截止'})
  assert.equal(template.status,200)
  assert.equal(template.data.purpose,'截止提醒')
  const copied=await call('POST',root+'/message-templates/'+template.data.id+'/copy')
  assert.equal(copied.data.subject,template.data.subject)
  const survey=(await call('POST',root+'/questionnaires',q)).data
  const people=[person(50),{...person(51,''),group:'另一组'}]
  const a=(await call('POST',root+path+'/publish',{...draft(survey),people})).data
  const url=root+path+'/'+a.id+'/messages/preview'
  const send={requestId:randomUUID(),channels:['短信','邮件'],scope:'ALL',bodies:{短信:'{公共问卷链接}',邮件:template.data.body},subject:template.data.subject,testOnly:false}
  const all=await call('POST',url,send)
  assert.equal(all.data.peopleCount,2)
  assert.equal(all.data.subject,a.name+' 即将截止')
  const selected=await call('POST',url,{...send,scope:'SELECTED',phones:[people[1].phone]})
  assert.equal(selected.data.peopleCount,1)
  assert.deepEqual(selected.data.channels.map(c=>[c.eligible,c.skipped]),[[1,0],[0,1]])
  assert.equal((await call('POST',url,{...send,scope:'SELECTED',phones:[person(52).phone]})).status,422)
})

test('published roster append preserves the existing link and rejects duplicates and changes after ending',async()=>{
  const survey=(await call('POST',root+'/questionnaires',q)).data
  const p=await call('POST',root+path+'/publish',{...draft(survey,'API 发布后追加'),people:[person(11)]})
  assert.equal(p.status,200,p.msg)
  const u=root+path+'/'+p.data.id
  const rows=[{line:2,person:person(11)},{line:3,person:person(12)}]
  assert.equal((await call('POST',u+'/roster/preview',{replace:false,rows})).data[0].error,'手机号重复')
  assert.equal((await call('POST',u+'/roster/import',{replace:false,rows},'reader')).status,403)
  const added=await call('POST',u+'/roster/import',{replace:false,rows})
  assert.equal(added.status,200)
  assert.equal(added.data.publicUrl,p.data.publicUrl)
  assert.equal(added.data.publication,p.data.publication)
  assert.equal(added.data.peopleCount,2)
  assert.deepEqual(added.data.people.map(p=>p.phone),[person(11).phone,person(12).phone])
  assert.equal((await call('POST',u+'/commands/end')).status,200)
  assert.equal((await call('POST',u+'/roster/import',{replace:false,rows:[{line:4,person:person(13)}]})).status,409)
})
