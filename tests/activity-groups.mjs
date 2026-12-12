import assert from 'node:assert/strict'
const origin=process.env.INTEGRITY_TEST_WEB_ORIGIN??'http://127.0.0.1:4212'
const root='/admin-api/integrity/activities'
async function call(path,method='GET',body,status=200){
  const response=await fetch(origin+path,{method,headers:{'Content-Type':'application/json'},body:body===undefined?undefined:JSON.stringify(body)})
  assert.equal(response.status,status,await response.clone().text())
  return (await response.json()).data
}
const source=(await call(root)).find(a=>a.surveyId&&!a.syntheticLab)
assert.ok(source)
const person={name:'分组回归对象',phone:'19961555001',email:'group@example.invalid',group:'导入组'}
const now=offset=>new Date(Date.now()+8*3600000+offset).toISOString().slice(0,-1)
const draft={name:'分组管理回归活动',surveyId:source.surveyId,surveyVersion:source.surveyVersion,
  start:now(-60000),end:now(3600000),channels:['短信','邮件'],people:[person]}
let a=await call(root,'POST',draft)
const route=root+'/'+a.id
const change=(data,status=200)=>call(route+'/groups','PUT',{revision:a.revision,...data},status)
assert.deepEqual(a.groups,['导入组'])
a=await change({action:'create',name:'空组'})
assert.deepEqual((await call(route)).groups,a.groups)
await change({action:'rename',previous:'空组',name:'导入组'},422)
a=await change({action:'rename',previous:'空组',name:'待发送组'})
a=await change({action:'move',name:'待发送组',phones:[person.phone]})
assert.equal(a.people[0].group,'待发送组')
a=await change({action:'delete',previous:'待发送组'})
assert.equal(a.peopleCount,1)
assert.equal(a.people[0].group,'')
a=await call(route+'/publish','POST',{...draft,people:undefined,revision:a.revision})
await change({action:'create',name:'发布后禁改'},409)
assert.equal(a.snapshot.questions.length>0,true)
console.log('分组存储、读回、创建、重名限制、重命名、分配、删除后保留名单、发布后锁定均通过')
