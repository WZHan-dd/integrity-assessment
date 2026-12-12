import assert from 'node:assert/strict'
import {createHmac,randomUUID} from 'node:crypto'
import {execFileSync} from 'node:child_process'
import {readFileSync,writeFileSync} from 'node:fs'
const env=process.env, base='http://127.0.0.1:'+env.INTEGRITY_API_PORT, root='/admin-api/integrity'
const sql=query=>execFileSync(env.INTEGRITY_TEST_MYSQL,['--defaults-file='+env.INTEGRITY_TEST_CNF,'-Nse',query,env.INTEGRITY_TEST_DB],{encoding:'utf8'}).trim()
async function api(method,path,body,identity=env.INTEGRITY_LOCAL_WRITER){
  const res=await fetch(base+path,{method,headers:{'Content-Type':'application/json',...(identity?{Authorization:'Bearer '+identity}:{})},
    body:body===undefined?undefined:JSON.stringify(body),signal:AbortSignal.timeout(8000)})
  return {status:res.status,...await res.json()}
}
async function good(method,path,body,identity){
  const res=await api(method,path,body,identity)
  assert.equal(res.status,200,JSON.stringify(res))
  return res.data
}
const date=m=>new Date(Date.now()+(480+m)*60000).toISOString().slice(0,16)
const wait=async fn=>{for(let i=0;i<50;i++){const found=await fn();if(found)return found;await new Promise(r=>setTimeout(r,200))}throw Error('等待测试状态超时')}
function stamp(challenge){
  assert.match(challenge,/^[0-9a-f-]{36}$/)
  const digest=createHmac('sha256',Buffer.from(env.INTEGRITY_OTP_KEY,'hex')).update('OTP\n'+challenge+'\n123456').digest('hex')
  sql("UPDATE activity_verification_challenge SET code_digest='"+digest+"' WHERE challenge_id='"+challenge+"'")
}
const paths=a=>['/public-api/integrity/activities/'+a.slug,root+'/activities/'+a.id+'/synthetic-results']
const question=(id,type,title,required,options=[],rows=[])=>({id,type,title,required,options,optionIds:options.map((_,i)=>id+i),rows})
const command=process.argv[2]
if(command==='run'){
  const q=await good('POST',root+'/questionnaires',{name:'合成匿名闭环问卷',description:'仅测试用',questions:[
    question('gate','单选题','是否继续评价',true,['继续','结束']),
    question('note','单行文本','请填写条件追问',true),
    {...question('multi','多选题','请选择改进方向',false,['沟通','透明','无']),maxChoices:2,exclusiveOptions:['multi2']},
    {...question('bool','判断题','是否及时回复',false),optionIds:['bool-option-0','bool-option-1']},
    {...question('score','评分题','综合评分',false),scoreMin:1,scoreMax:3,optionIds:['score-option-0','score-option-1','score-option-2']},
    question('matrix','矩阵单选题','分项评价',false,['好','一般'],['沟通']),
    question('text','多行文本','其他建议',false),
  ],rules:[
    {id:'s',action:'显示',anchor:'',target:'note',relation:'且',conditions:[{questionId:'gate',optionId:'gate0',operator:'选择了'}]},
    {id:'e',action:'结束',anchor:'gate',target:'',relation:'且',conditions:[{questionId:'gate',optionId:'gate1',operator:'选择了'}]},
  ]})
  const ar=root+'/activities'
  const setup={name:'合成匿名闭环活动',description:'使用虚构数据验证身份及回收',surveyId:q.id,surveyVersion:q.version,
    start:date(-15),end:date(600),otpMinutes:5,channels:['短信','邮件'],people:[]}
  const draft=await good('POST',ar,setup)
  const people=Array.from({length:20},(_,i)=>({line:i+2,person:{name:'合成对象 '+(i+1),phone:String(19960000001+i),email:'fixture'+i+'@example.invalid',group:''}}))
  const imported=await good('POST',ar+'/'+draft.id+'/roster/import',{replace:false,rows:people,revision:draft.revision})
  const a=await good('POST',ar+'/'+draft.id+'/publish',{...setup,revision:imported.revision,people:people.map(x=>x.person)})
  sql("UPDATE assessment_activity SET configuration=JSON_SET(configuration,'$.syntheticLab',true) WHERE id='"+a.id+"'")
  const [pub,result]=paths(a)
  assert.equal((await good('GET',pub,undefined,'')).submissionsEnabled,false)
  const invites=await good('POST',ar+'/'+a.id+'/messages',{requestId:randomUUID(),channels:['短信','邮件'],scope:'ALL',testOnly:false,
    bodies:{短信:'合成邀请 {公共问卷链接}',邮件:'合成邀请 {公共问卷链接}'}})
  assert.equal(invites.length,2)
  assert.ok(invites.every(b=>b.transport==='MOCK'))
  await wait(async()=> (await good('GET',ar+'/'+a.id+'/messages')).every(b=>b.pending===0))
  assert.equal((await good('GET',result)).submitted,0)
  const issue=async (phone,expired=false)=>{
    const {challengeId}=await good('POST',pub+'/otp/request',{phone},'')
    assert.match(challengeId,/^[0-9a-f-]{36}$/)
    await wait(()=>sql("SELECT state FROM activity_verification_challenge WHERE challenge_id='"+challengeId+"'")==='ACTIVE')
    stamp(challengeId)
    if(expired)sql("UPDATE activity_verification_challenge SET expires_at=CURRENT_TIMESTAMP(6) WHERE challenge_id='"+challengeId+"'")
    return challengeId
  }
  assert.equal((await api('POST',pub+'/otp/request',{phone:'19960009999'},'')).status,422)
  await new Promise(resolve=>setTimeout(resolve,600))
  const challenge=await issue('19960000001')
  assert.equal((await api('POST',pub+'/synthetic/qualify',{challengeId:challenge,code:'999999'},'')).status,422)
  await new Promise(resolve=>setTimeout(resolve,600))
  const expired=await issue('19960000003',true)
  assert.equal((await api('POST',pub+'/synthetic/qualify',{challengeId:expired,code:'123456'},'')).status,422)
  const {ticket,survey}=await good('POST',pub+'/synthetic/qualify',{challengeId:challenge,code:'123456'},'')
  assert.equal(survey.questions.length,7)
  assert.ok(!JSON.stringify(survey).includes('19960000001'))
  assert.equal((await api('POST',pub+'/synthetic/qualify',{challengeId:challenge,code:'123456'},'')).status,422)
  const submit=answers=>api('POST',pub+'/synthetic/submit',{ticket,answers},'')
  const required=await submit({gate:'gate0'})
  assert.equal(required.status,422)
  assert.equal(required.data.field,'note')
  assert.equal((await submit({gate:'gate1',note:'隐藏答案'})).status,422)
  assert.equal((await submit({gate:'gate0',note:'测试',multi:['multi0','multi2']})).status,422)
  const final={gate:'gate0',note:'测试追问',multi:['multi0','multi1'],bool:'bool-option-0',score:'score-option-2',matrix:{沟通:'好'},text:'合成建议'}
  const submissions=await Promise.all(Array.from({length:8},()=>submit(final)))
  for(const done of submissions){assert.equal(done.status,200,JSON.stringify(done));assert.equal(done.data,null)}
  assert.equal(sql('SELECT COUNT(*) FROM synthetic_ballot'),'1')
  const summary=await good('GET',result)
  assert.equal(summary.submitted,1);assert.equal(summary.initialRoster,20)
  assert.equal(summary.questions.find(x=>x.id==='score').average,3)
  assert.equal(summary.questions.find(x=>x.id==='multi').distribution.at(0).count,1)
  assert.equal(summary.questions.find(x=>x.id==='matrix').matrix.沟通[0].count,1)
  const future=await good('POST',ar+'/publish',{...setup,name:'合成未开始活动',start:date(10),people:[people[0].person]})
  const [futurePub,futureResults]=paths(future)
  assert.equal((await good('GET',futurePub,undefined,'')).status,'未开始')
  assert.equal((await good('GET',futurePub+'/synthetic/status',undefined,'')).available,false)
  assert.equal((await api('POST',futurePub+'/synthetic/submit',{ticket,answers:final},'')).status,422)
  assert.equal((await good('GET',futureResults)).submitted,0)
  await good('POST',ar+'/'+future.id+'/commands/end')
  assert.equal((await good('GET',futurePub,undefined,'')).status,'已结束')
  assert.equal((await good('GET',futurePub+'/synthetic/status',undefined,'')).available,false)

  for (const route of ['', '/details','/export']) {
    assert.equal((await api('GET',result+route,undefined,'')).status,401)
    assert.equal((await api('GET',result+route,undefined,env.INTEGRITY_LOCAL_READER)).status,403)
  }
  const exported=await good('GET',result+'/export')
  assert.ok(JSON.stringify(exported).includes('合成建议'))
  assert.ok(!JSON.stringify(exported).includes(ticket))
  assert.ok(!JSON.stringify(exported).includes(people[0].person.phone))
  writeFileSync(env.INTEGRITY_TEST_RECORD,JSON.stringify({a}))
  console.log('合成闭环：问卷、20 人名单、发布、双通道 Mock、非名单和错误/过期 OTP、隐藏及必填校验、8 路并发只入库 1 份、统计、导出、拒绝越权')
}else{
  const {a}=JSON.parse(readFileSync(env.INTEGRITY_TEST_RECORD,'utf8'))
  const [,result]=paths(a)
  if(command==='restart'){
    assert.equal((await good('GET',result)).submitted,1)
    assert.match(JSON.stringify(await good('GET',result+'/export')),/合成建议/)
    console.log('服务重启后，统计与导出仍包含合成答卷')
  }else if(command==='browser'){
    const q=await good('POST',root+'/questionnaires',{name:'廉洁测评合成验收问卷',description:'仅填写虚构内容',questions:[
      {...question('risk','单选题','有无遇到不规范行为？',true,['有','无']),focusOptions:['risk0']},
      {...question('areas','多选题','哪些环节值得关注？',true,['流程','沟通','反馈']),focusOptions:['areas0','areas1']},
      question('follow','多行文本','请补充匿名情况',false),
      question('suggest','多行文本','其他建议',false),
    ],rules:[{id:'review-display',action:'显示',anchor:'',target:'follow',relation:'且',conditions:[
      {questionId:'risk',optionId:'risk0',operator:'选择了'}
    ]}]})
    const fixture=await good('POST',root+'/activities/publish',{name:'廉洁测评合成验收活动',description:'供本地独立体验',
      surveyId:q.id,surveyVersion:q.version,startMode:'immediate',durationHours:24,channels:['短信','邮件'],
      people:Array.from({length:6},(_,i)=>({name:'合成对象 '+(i+1),phone:'1996000000'+(i+1),email:'test'+(i+1)+'@example.invalid',group:''}))})
    const origin='http://127.0.0.1:'+env.INTEGRITY_WEB_PORT
    console.log('合成验收问卷 '+origin+'/s/'+fixture.slug)
    console.log('模拟短信 '+origin+'/?activity='+fixture.id+'&panel=sms')
    console.log('测评结果 '+origin+'/?activity='+fixture.id+'&panel=results')
    console.log('管理端 http://127.0.0.1:'+env.INTEGRITY_WEB_PORT+'/')
    console.log('按常规流程发布活动，在活动详情的「测试工具」查看模拟短信。')
  }
}
