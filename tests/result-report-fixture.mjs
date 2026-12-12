import assert from 'node:assert/strict'
import {randomUUID} from 'node:crypto'
import {execFileSync} from 'node:child_process'
import {writeFileSync} from 'node:fs'

const env=process.env
const root='http://127.0.0.1:'+env.INTEGRITY_API_PORT+'/admin-api/integrity'
const db=env.INTEGRITY_TEST_DB
assert.match(db,/^integrity_ballot_test_reports_[0-9]+$/)
const sql=statement=>execFileSync(env.INTEGRITY_TEST_MYSQL,[
  '--defaults-file='+env.INTEGRITY_TEST_CNF,'-Nse',statement,db,
],{encoding:'utf8'}).trim()
async function request(path,body){
  const res=await fetch(root+path,{method:body?'POST':'GET',headers:{Authorization:'Bearer '+env.INTEGRITY_LOCAL_WRITER,'Content-Type':'application/json'},
    body:body?JSON.stringify(body):undefined})
  const data=await res.json()
  assert.equal(res.status,200, data.msg||path)
  return data.data
}
const question=(id,type,title,options=[],rows=[])=>({id,type,title,required:false,options,rows,optionIds:options.map((_,i)=>id+i)})
const score={...question('score','评分题','综合评分'),scoreMin:1,scoreMax:5,optionIds:Array.from({length:5},(_,i)=>'score-option-'+i)}
const survey=await request('/questionnaires',{name:'本地统计验收问卷',description:'虚构满意度与服务反馈',questions:[
  question('intro','说明文字','请根据虚构场景填写'),
  {...question('main','单选题','是否希望补充说明',['希望','不需要']),required:true},
  question('follow','单行文本','补充说明'),
  question('multi','多选题','可改进的方面',['流程','沟通','时间']),
  {...question('yes','判断题','是否及时响应'),optionIds:['yes-option-0','yes-option-1']},
  score,
  question('grid','矩阵单选题','分项评价',['好','一般'],['步骤','说明']),
  question('dropdown','下拉选择题','服务渠道',['线上','线下']),
  question('text','多行文本','其他意见'),
  question('num','数字题','等待时间（分钟）'),
],rules:[{id:'show-follow',action:'显示',anchor:'',target:'follow',relation:'且',
  conditions:[{questionId:'main',optionId:'main0',operator:'选择了'}]}]})
const setup={surveyId:survey.id,surveyVersion:survey.version,startMode:'immediate',durationHours:24,channels:['短信'],
  people:Array.from({length:4},(_,i)=>({name:'虚构对象 '+(i+1),phone:String(19960000021+i),email:'',group:''}))}
const full=await request('/activities/publish',{...setup,name:'全题型统计与导出验收'})
const empty=await request('/activities/publish',{...setup,name:'零答卷统计验收'})
const rows=[
  {main:'main0',follow:'=1+1，按文本保存',multi:['multi0','multi1'],yes:'yes-option-0',score:'score-option-4',
    grid:{步骤:'好',说明:'一般'},dropdown:'dropdown0',text:'第一行 <说明> & “引号”\n'+'较长反馈内容。'.repeat(70),num:'12.5'},
  {main:'main1',multi:['multi0'],yes:'yes-option-1',score:'score-option-2',grid:{步骤:'一般'},dropdown:'dropdown1',text:'+联系窗口应清晰',num:'7.5'},
  {main:'main0',multi:['multi0','multi2']},
]
const quote=value=>"CONVERT(UNHEX('"+Buffer.from(value).toString('hex')+"') USING utf8mb4)"
for(const answers of rows){
  // Fixture only. The isolated results service revalidates these paths against the published snapshot.
  sql(`INSERT INTO synthetic_ballot(tenant_id,activity_id,publication_no,id,answers,submitted_day) VALUES
       ('local',${quote(full.id)},1,'${randomUUID()}',${quote(JSON.stringify(answers))},'2026-12-12')`)
}
const result=await request('/activities/'+full.id+'/synthetic-results/export-report')
const zero=await request('/activities/'+empty.id+'/synthetic-results')
const {summary,details}=result
assert.equal(summary.submitted,3)
assert.equal(summary.initialRoster,4)
assert.equal(summary.questions.length,9)
const questions=Object.fromEntries(summary.questions.map(q=>[q.id,q]))
assert.deepEqual([questions.follow.reached,questions.follow.answered],[2,1])
assert.deepEqual(questions.multi.distribution.map(x=>x.count),[3,1,1])
assert.equal(questions.score.average,4)
assert.deepEqual([questions.num.minimum,questions.num.average,questions.num.maximum],[7.5,10,12.5])
assert.deepEqual(details.flatMap(b=>b.filter(f=>f.questionId==='follow').map(f=>f.status)).sort(),['已作答','未作答','未触发'].sort())
assert.equal(zero.submitted,0)
assert.ok(zero.questions.every(q=>q.answered===0))
writeFileSync(env.INTEGRITY_REPORT_FIXTURE,JSON.stringify({
  fullUrl:'http://127.0.0.1:'+env.INTEGRITY_WEB_PORT+'/?activity='+full.id+'&panel=results',
  zeroUrl:'http://127.0.0.1:'+env.INTEGRITY_WEB_PORT+'/?activity='+empty.id+'&panel=results',
  summary,details,zero,
},null,2))
console.log('结果口径通过：3/4，追问 1/2，多选 3/1/1，评分均值 4，数字均值 10，零答卷 0。')
