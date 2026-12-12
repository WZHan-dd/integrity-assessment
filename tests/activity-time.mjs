import assert from 'node:assert/strict'

const origin=process.env.INTEGRITY_TEST_WEB_ORIGIN??'http://127.0.0.1:4198'
const root='/admin-api/integrity/activities'
async function call(path,method='GET',data){
  const response=await fetch(origin+path,{method,headers:{'Content-Type':'application/json'},
    body:data===undefined?undefined:JSON.stringify(data),signal:AbortSignal.timeout(8000)})
  return {status:response.status,...await response.json()}
}
const good=async (...args)=>{
  const result=await call(...args)
  assert.equal(result.status,200,JSON.stringify(result))
  return result.data
}
const clock=offset=>new Date(Date.now()+8*3600000+offset).toISOString().slice(0,-1)
const wait=ms=>new Promise(resolve=>setTimeout(resolve,ms))
const q=await good('/admin-api/integrity/questionnaires','POST',{name:'北京时间边界合成问卷',description:'',
  questions:[{id:'one',type:'判断题',title:'测试题',required:true,options:[],rows:[]}],rules:[]})
const settings={name:'北京时间边界合成活动',surveyId:q.id,surveyVersion:q.version,
  start:clock(2400),end:clock(5400),channels:['短信'],people:[{name:'合成',phone:'19960000001',email:'',group:''}]}
assert.equal((await call(root+'/publish','POST',{...settings,end:settings.start})).status,422)
const activity=await good(root+'/publish','POST',settings)
const at=root+'/'+activity.id, pub='/public-api/integrity/activities/'+activity.slug
const verify=async expected=>{
  assert.equal((await good(at)).status,expected)
  assert.equal((await good(pub)).status,expected)
  assert.ok((await good(root+'?status='+encodeURIComponent(expected))).some(item=>item.id===activity.id))
}
await verify('未开始')
await wait(2700)
await verify('进行中')
await wait(3000)
await verify('已结束')
assert.equal((await call(at+'/deadline','PUT',{revision:activity.revision,end:clock(60000)})).status,409)
const next=await good(root+'/publish','POST',{...settings,start:clock(-60_000),end:clock(60_000)})
const endRoute=root+'/'+next.id
assert.equal((await call(endRoute+'/deadline','PUT',{revision:next.revision,end:next.end})).status,422)
const longer=await good(endRoute+'/deadline','PUT',{revision:next.revision,end:clock(120_000)})
assert.equal(longer.status,'进行中')
assert.equal((await call(endRoute+'/deadline','PUT',{revision:next.revision,end:clock(180_000)})).status,409)
assert.ok((await good(endRoute+'/operations')).some(op=>op.action==='EXTEND'))
assert.equal((await good(endRoute+'/commands/end','POST')).status,'已结束')
assert.equal((await good(endRoute+'/commands/archive','POST')).status,'已归档')
const immediate=await good(root+'/publish','POST',{...settings,start:undefined,end:undefined,startMode:'immediate',durationHours:24})
assert.equal(immediate.status,'进行中')
assert.equal(new Date(immediate.end+'+08:00').getTime()-new Date(immediate.start+'+08:00').getTime(),24*3600000)
assert.ok(Math.abs(Date.now()-new Date(immediate.start+'+08:00').getTime())<10000)
console.log('真实服务器时钟：非法时间、自动开放和截止、列表/详情/H5 一致、立即开始与 24 小时、延期审计、过期版本、提前结束及归档通过')
