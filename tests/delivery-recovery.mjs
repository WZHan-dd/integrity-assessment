import assert from 'node:assert/strict'
import {createHmac,randomUUID} from 'node:crypto'
import {execFileSync} from 'node:child_process'
import {readFileSync,writeFileSync} from 'node:fs'
const base='http://127.0.0.1:4185'
const root='/admin-api/integrity'
const phone='19960000001'
const sql=(query)=>execFileSync(process.env.INTEGRITY_TEST_MYSQL,[
  '--defaults-file='+process.env.INTEGRITY_TEST_CNF, '-Nse', query, process.env.INTEGRITY_TEST_DB
],{encoding:'utf8'}).trim()
async function call(method,path,body,authenticated=true){
  const response=await fetch(base+path,{method, headers:{
    'Content-Type':'application/json',...(authenticated?{Authorization:'Bearer '+process.env.INTEGRITY_LOCAL_WRITER}:{})
  },body:body===undefined?undefined:JSON.stringify(body),signal:AbortSignal.timeout(4000)})
  return {status:response.status,...await response.json()}
}
const pause=ms=>new Promise(resolve=>setTimeout(resolve,ms))
async function until(check){
  for(let i=0;i<35;i++){
    const result=await check()
    if(result)return result
    await pause(250)
  }
  throw Error('Delivery fixture did not reach the expected state')
}
const date=minutes=>new Date(Date.now()+(480+minutes)*60000).toISOString().slice(0,16)
const saved=process.env.INTEGRITY_TEST_RECORD
if(process.argv[2]==='before'){
  const q=(await call('POST',root+'/questionnaires',{name:'发送恢复测试题',description:'',
    questions:[{id:'q',title:'如何评价',type:'单行文本',required:true,options:[],rows:[]}],rules:[]})).data
  const a=(await call('POST',root+'/activities/publish',{name:'发送恢复测试活动',description:'',surveyId:q.id,surveyVersion:q.version,
    start:date(-15),end:date(600),otpMinutes:5,channels:['短信','邮件'],
    people:[{name:'合成名单',phone,email:'probe@example.invalid',group:''},{name:'合成名单二',phone:'19960000002',email:'probe2@example.invalid',group:''}]})).data
  assert.ok(a?.id)
  const otp='/public-api/integrity/activities/'+a.slug+'/otp'
  const noMember=await call('POST',otp+'/request',{phone:'19960009999'},false)
  const issued=await call('POST',otp+'/request',{phone},false)
  assert.equal(issued.status,200)
  assert.equal(noMember.status,issued.status)
  assert.deepEqual(Object.keys(noMember.data),Object.keys(issued.data))
  assert.equal(issued.data.retryAfterSeconds,60)
  assert.equal(sql("SELECT COUNT(*) FROM activity_verification_challenge"),'1')
  const challenge=issued.data.challengeId
  assert.match(challenge,/^[0-9a-f-]{36}$/)
  await until(()=>sql("SELECT state FROM activity_verification_challenge")==='ACTIVE')
  // The transport fixture exposes no plaintext code. Substitute a synthetic HMAC in the isolated schema.
  const digest=createHmac('sha256',Buffer.from(process.env.INTEGRITY_OTP_KEY,'hex'))
    .update('OTP\n'+challenge+'\n123456').digest('hex')
  sql("UPDATE activity_verification_challenge SET code_digest='"+digest+"' WHERE challenge_id='"+challenge+"'")
  assert.equal((await call('POST',otp+'/verify',{challengeId:challenge,code:'000000'},false)).data.verified,false)
  const throttled=await call('POST',otp+'/request',{phone},false)
  assert.notEqual(throttled.data.challengeId,challenge)
  assert.equal(sql("SELECT send_count FROM activity_verification_challenge"),'1')
  assert.equal((await call('POST',otp+'/verify',{challengeId:challenge,code:'123456'},false)).data.verified,true)
  assert.equal((await call('POST',otp+'/verify',{challengeId:challenge,code:'123456'},false)).data.verified,false)
  assert.equal(sql("SELECT COUNT(*) FROM activity_verification_challenge WHERE code_digest IS NULL AND state='VERIFIED'"),'1')
  console.log('OTP 合成测试：名单隔离、冷却、错误验证码及一次性核验通过；未签发作答资格')

  const path=root+'/activities/'+a.id+'/messages'
  const payload={requestId:randomUUID(),channels:['短信','邮件'],scope:'ALL',testOnly:false,
    bodies:{短信:'测试 {公共问卷链接}',邮件:'测试 {公共问卷链接}'}}
  const [send,duplicate]=await Promise.all([call('POST',path,payload),call('POST',path,payload)])
  assert.equal(send.status,200); assert.deepEqual(send.data.map(b=>b.id),duplicate.data.map(b=>b.id))
  const batches=await until(async()=>{
    const records=(await call('GET',path)).data
    return records?.every(b=>b.failed===1&&b.completed===1)?records:null
  })
  assert.equal(batches.length,2)
  const first=batches.find(b=>b.channel==='短信')
  const retry=await call('POST',path+'/'+first.id+'/retry',{requestId:randomUUID()})
  assert.equal(retry.status,200)
  await until(async()=> (await call('GET',path)).data?.some(b=>b.id===retry.data[0].id&&b.completed===1))
  writeFileSync(saved,JSON.stringify({path,batch:retry.data[0].id,a:a.id}))
  console.log('队列：并行去重、双通道部分失败、已确认失败重试通过')
}else{
  const {path,batch}=JSON.parse(readFileSync(saved,'utf8'))
  const detail=await until(async()=>{
    const found=(await call('GET',path+'/'+batch)).data
    return found?.unknown===1?found:null
  })
  assert.equal(detail.records[0].reason,'WORKER_LEASE_EXPIRED')
  assert.equal((await call('POST',path+'/'+batch+'/retry',{requestId:randomUUID()})).status,409)
  const batches=(await call('GET',path)).data
  assert.equal(batches.length,3)
  assert.equal(sql("SELECT COUNT(*) FROM activity_message_task"),'5')
  console.log('重启恢复：过期发送租约变为结果未知，重试被拒绝，任务数保持为 5')
}
