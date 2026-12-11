<script setup lang="ts">
import {computed,ref,onMounted,onUnmounted} from 'vue'
import {ElMessage,ElMessageBox} from 'element-plus'
import {House,List,Document,User,ChatDotRound,ArrowRight,Plus} from '@element-plus/icons-vue'
import Editor from './Editor.vue'
import CheckList from './CheckList.vue'
import Whitelist from './Whitelist.vue'
import MessageBatch from './MessageBatch.vue'
import TemplateLibrary from './TemplateLibrary.vue'
import {checkSurvey,type Issue} from './check'
import {actions} from './activity'
import {activityGuide,trialKey} from './activity-guide'
import type {Template} from './messages'
import External from './External.vue'
import AnswerForm from './AnswerForm.vue'
import ImportDialog from './ImportDialog.vue'
import {clone,status,uid,question,phonePattern,emailPattern,type Activity,type Survey,type Contact,type Response,type Delivery} from './model'
import {read,write,createActivity} from './mock'
import {workbook} from './files'
import {QuestionnaireError,questionnaireApi} from './questionnaire-api'

const localDemo=import.meta.env.DEV
const external=localDemo&&location.pathname.startsWith('/s/')
const surveys=ref<Survey[]>([]), surveyLoading=ref(false), surveyError=ref(''), savingSurvey=ref(false), savingActivity=ref(false)
const serverIssue=ref<{field:string;message:string}>()
const db=ref(read())
const refresh=()=>{db.value=read()}
onMounted(()=>{window.addEventListener('storage',refresh);if(!external)void loadSurveys()})
onUnmounted(()=>window.removeEventListener('storage',refresh))
const pages=[{label:'工作台',icon:House},{label:'测评活动',icon:List},{label:'问卷库',icon:Document},{label:'联系人库',icon:User},{label:'消息模板',icon:ChatDotRound}]
const page=ref(localDemo?'工作台':'问卷库'), search=ref(''), filter=ref(''), detailId=ref(''), tab=ref('活动概览')
const draft=ref<Activity>(), step=ref(0), error=ref(''), editing=ref<Survey>(), returnToWizard=ref(false)
const previewMode=ref<'mobile'|'desktop'>('mobile'), editorIssue=ref<Issue>(), initialImport=ref(false), initialRequest=ref(false), publishIssues=ref<Issue[]>(), batch=ref(false), record=ref<Delivery>()
const preview=ref<Survey>(), trialDone=ref(false), importTarget=ref<'public'|'wizard'|'detail'|''>('')
const pick=ref(false), selectedPeople=ref<Contact[]>([])
const contact=ref<Contact>(), originalPhone=ref('')
const versionList=ref<Survey[]>(), responseDetail=ref<Response>(), selectedGroup=ref('')

const copiedSurvey=ref<Survey>()
const canAccessResults=localDemo
const detail=computed(()=>db.value.activities.find(a=>a.id===detailId.value))
const responses=computed(()=>db.value.responses.filter(r=>r.activityId===detailId.value))
const activityRows=computed(()=>db.value.activities.filter(a=>a.name.includes(search.value)&& (filter.value?status(a)===filter.value:!a.archived)))
const activeActivities=computed(()=>db.value.activities.filter(a=>status(a)==='进行中'))
const drafts=computed(()=>db.value.activities.filter(a=>status(a)==='草稿'))
const contacts=computed(()=>db.value.contacts.filter(p=>[p.name,p.phone,p.email,p.group].some(s=>s.includes(search.value))&&(!selectedGroup.value||p.group===selectedGroup.value)))
const groups=computed(()=>[...new Set(db.value.contacts.map(p=>p.group).filter(Boolean))])
const surveyOptions=computed(()=>copiedSurvey.value?[copiedSurvey.value,...surveys.value]:surveys.value)
const currentSurvey=computed(()=>draft.value&&surveyOptions.value.find(q=>q.id===draft.value!.surveyId))
const detailSurvey=computed(()=>(detail.value?.published?detail.value.snapshot:undefined)??surveys.value.find(s=>s.id===detail.value?.surveyId))
const guide=computed(()=>detail.value?activityGuide(detail.value,detailSurvey.value,deliveries.value,responses.value.length):undefined)
const deliveries=computed(()=>db.value.deliveries.filter(d=>d.activityId===detailId.value))
const tabs=computed(()=>canAccessResults?['活动概览','调查问卷','调查对象','消息发送','测评结果']:['活动概览','调查问卷','调查对象','消息发送'])
const link=(id:string)=>'/s/'+id
const label=(a:Activity)=>({草稿:'info',未开始:'warning',进行中:'success',已结束:'info',已归档:'info'} as const)[status(a)]
const count=(id:string)=>db.value.responses.filter(r=>r.activityId===id).length
const rate=(a:Activity)=>a.people.length?Math.round(count(a.id)/a.people.length*100):0
const time=(value:string)=>value?value.replace('T',' ').slice(0,16):'—'
function persist(action:string){
  db.value.audit.unshift({time:new Date().toLocaleString(),action})
  write(db.value)
}
function go(name:string){if(name==='问卷库')void loadSurveys();copiedSurvey.value=undefined;batch.value=false;page.value=name;search.value='';filter.value='';detailId.value='';draft.value=undefined;editing.value=undefined;error.value=''}
function showDetail(a:Activity,section='活动概览'){go('测评活动');detailId.value=a.id;tab.value=section}
function start(a?:Activity,surveyId=''){if(!localDemo)return;go('测评活动');draft.value=a?clone(a):createActivity(surveyId);draft.value.otpMinutes??=db.value.settings.minutes;step.value=0}
function openArchive(){go('测评活动');filter.value='已归档'}
function copyActivity(a:Activity){
  const fresh=createActivity()
  const setup=a.archived?{people:[],start:fresh.start,end:fresh.end}:{}
  start({...clone(a),...setup,id:uid(),name:a.name+'（副本）',published:false,archived:false,ended:false,trialKey:undefined,snapshot:undefined,snapshotHistory:undefined})
  if(a.archived&&a.snapshot&&draft.value){
    copiedSurvey.value={...clone(a.snapshot),id:uid(),name:a.snapshot.name+'（历史版本副本）',version:0}
    draft.value.surveyId=copiedSurvey.value.id
    ElMessage.info('已带入历史问卷快照。请为新活动确认名单和作答时间。')
  }
}
const allowed=(a:Activity)=>actions(a,db.value)
async function lifecycle(a:Activity,action:'remove'|'retract'|'end'|'archive'|'restore'){
  const operation={remove:'删除草稿',retract:'撤回发布',end:'结束活动',archive:'归档活动',restore:'恢复至已结束'}[action]
  if(!actions(a,read())[action]){ElMessage.warning('活动状态已变化，请刷新后重试');return}
  try{await ElMessageBox.confirm('确认对「'+a.name+'」执行'+operation+'？',operation,{type:'warning',confirmButtonText:operation,cancelButtonText:'取消'})}catch{return}
  const latest=read()
  const current=latest.activities.find(item=>item.id===a.id)
  if(!current||!actions(current,latest)[action]){ElMessage.warning('活动状态已变化，操作未执行');return}
  db.value=latest
  if(action==='remove'){db.value.activities=db.value.activities.filter(item=>item.id!==a.id);go('测评活动')}
  else if(action==='retract')current.published=false
  else if(action==='end')current.ended=true
  else if(action==='restore'){current.archived=false;current.ended=true}
  else current.archived=true
  persist(operation+'：'+a.name)
  ElMessage.success(action==='archive'?'已归档，可前往「测评活动 → 已归档」查看。':action==='restore'?'已恢复至已结束，可前往「测评活动 → 已结束」查看。':operation+'成功')

}
async function saveActivity(publish=false){
  if(savingActivity.value)return
  const a=draft.value
  if(!a)return
  a.name=a.name.trim()
  if(!a.name){step.value=0;error.value='请填写活动名称';return}
  let chosen=currentSurvey.value
  if(copiedSurvey.value?.id===a.surveyId){
    savingActivity.value=true
    try{
      chosen=await questionnaireApi.save(copiedSurvey.value)
      a.surveyId=chosen.id
      upsertSurvey(chosen)
    }catch(e){ElMessage.error((e as Error).message);return}
    finally{savingActivity.value=false}
  }
  if(publish){
    if(!chosen||!a.people.length||!validTime(a)||!a.channels.length){error.value='请检查问卷、白名单、作答时间和邀请方式';return}
    a.snapshot=clone(chosen);a.people=clone(a.people);a.published=true;a.ended=false
    a.snapshotHistory=[...(a.snapshotHistory??[]),{survey:clone(a.snapshot),people:clone(a.people),publishedAt:new Date().toISOString()}]
  }
  const index=db.value.activities.findIndex(item=>item.id===a.id)
  if(index<0)db.value.activities.unshift(clone(a));else db.value.activities[index]=clone(a)
  persist((publish?'发布活动：':'保存活动草稿：')+a.name)
  showDetail(a,publish?'消息发送':'活动概览')
  if(publish)batch.value=true
  ElMessage.success(publish?'活动已发布，可在消息发送页单独发送邀请':'草稿已保存')
}
function validTime(a:Activity){return !!a.start&&!!a.end&&Date.parse(a.start)<Date.parse(a.end)}
function next(){
  error.value=''
  if(!draft.value)return
  if(step.value===0&&!draft.value.name.trim()){error.value='请填写活动名称';return}
  if(step.value===1&&!currentSurvey.value){error.value='请选择或创建问卷';return}
  if(step.value===2&&!draft.value.people.length){error.value='请添加调查对象';return}
  step.value++
}
function inspect(s:Survey, publish=false){
  const issues=checkSurvey(s)
  if(publish&&draft.value){
    const a=draft.value
    if(!a.name.trim())issues.push({level:'错误',field:'activity-name',message:'缺少活动名称',fix:'返回基本信息填写'})
    if(!a.people.length)issues.push({level:'错误',field:'activity-people',message:'缺少调查对象',fix:'导入或添加活动白名单'})
    if(!validTime(a)||!a.channels.length||!a.otpMinutes)issues.push({level:'错误',field:'activity-settings',message:'作答时间、邀请方式或验证码有效期不完整',fix:'在发布设置补齐配置'})
  }
  return issues
}
function fixPublish(issue:Issue){
  publishIssues.value=undefined
  if(issue.field.startsWith('activity-')){
    step.value=issue.field==='activity-name'?0:issue.field==='activity-people'?2:3
    error.value=issue.message+'。'+issue.fix
    return
  }
  if(currentSurvey.value){openEditor(currentSurvey.value,true);editorIssue.value=issue}
  else step.value=1
}
async function publish(){
  if(!draft.value||!currentSurvey.value)return
  const issues=inspect(currentSurvey.value,true)
  if(issues.some(i=>i.level==='错误')){publishIssues.value=issues;return}
  try{await ElMessageBox.confirm('发布后将冻结当前问卷版本和白名单快照。邀请需要进入消息发送页另行确认。','确认发布',{confirmButtonText:'确认发布',cancelButtonText:'返回检查'})}catch{return}
  saveActivity(true)
}
function openEditor(s?:Survey,fromWizard=false,mode?:'ai'|'template'|'import'){
  returnToWizard.value=fromWizard
  initialImport.value=mode==='import'||mode==='ai'
  initialRequest.value=mode==='ai'
  editorIssue.value=undefined
  serverIssue.value=undefined
  editing.value=s?clone(s):{id:uid(),name:'',description:'',version:0,questions:[]}
  if(mode==='template'){
    const first={...question('判断题'),title:'合作期间是否遇到不规范行为？'}
    editing.value.name='外部合作廉洁测评模板'
    editing.value.questions=[first,{...question('多行文本'),title:'请补充说明相关情况。',source:first.id,equals:'是'},{...question('评分题'),title:'您如何评价合作过程的透明度？'}]
    ElMessage.success('已载入模板')
  }
}
async function loadSurveys(){
  if(surveyLoading.value)return
  surveyLoading.value=true;surveyError.value=''
  try{surveys.value=await questionnaireApi.list()}
  catch(e){surveyError.value=(e as Error).message}
  finally{surveyLoading.value=false}
}
function upsertSurvey(s:Survey){
  const i=surveys.value.findIndex(q=>q.id===s.id)
  if(i<0)surveys.value.unshift(s);else surveys.value[i]=s
}
async function openStoredEditor(s:Survey){
  try{openEditor(await questionnaireApi.get(s.id))}
  catch(e){ElMessage.error((e as Error).message)}
}
async function loadVersions(s:Survey){
  try{versionList.value=await questionnaireApi.versions(s.id)}
  catch(e){ElMessage.error((e as Error).message)}
}
async function saveSurvey(s:Survey){
  if(savingSurvey.value)return
  serverIssue.value=undefined;savingSurvey.value=true
  try{
    const saved=await questionnaireApi.save(s)
    upsertSurvey(saved)
    if(returnToWizard.value&&draft.value)draft.value.surveyId=saved.id
    editing.value=undefined
    ElMessage.success('问卷已保存')
  }catch(e){
    const failure=e as QuestionnaireError
    serverIssue.value={field:failure.field||'',message:failure.message}
    ElMessage.error(failure.message)
  }finally{savingSurvey.value=false}
}
async function duplicateSurvey(s:Survey){
  try{
    const copy=await questionnaireApi.copy(s)
    upsertSurvey(copy);openEditor(copy)
    ElMessage.success('已创建独立问卷副本')
  }catch(e){ElMessage.error((e as Error).message)}
}
async function deleteSurvey(s:Survey){
  if(db.value.activities.some(a=>!a.published&&a.surveyId===s.id)){ElMessage.warning('此问卷仍被活动草稿使用，请先更换该草稿的问卷');return}
  try{await ElMessageBox.confirm('确定删除问卷库中的这份问卷吗？已发布活动保留其版本快照。','删除问卷',{type:'warning',confirmButtonText:'删除',cancelButtonText:'取消'})}catch{return}
  try{await questionnaireApi.delete(s);surveys.value=surveys.value.filter(q=>q.id!==s.id);ElMessage.success('已删除')}
  catch(e){ElMessage.error((e as Error).message)}
}
const activityTrial=ref(false)
function showActivityTrial(s:Survey){showPreview(s);activityTrial.value=!!preview.value}
function finishTrial(){
  trialDone.value=true
  if(!activityTrial.value||!preview.value)return
  if(draft.value)draft.value.trialKey=trialKey(preview.value)
  else if(detail.value){detail.value.trialKey=trialKey(preview.value);persist('完成活动问卷试答：'+detail.value.name)}
}
function advanceAfterTrial(){
  preview.value=undefined
  if(draft.value){if(step.value<3)step.value=3;return}
  if(detail.value&&!detail.value.published){const a=detail.value;start(a);step.value=3}
}
function guideAction(key:string){
  const a=detail.value,s=detailSurvey.value
  if(!a)return
  if(key==='basic'||key==='survey'||key==='publish'){start(a);step.value=key==='basic'?0:key==='survey'?1:3;return}
  if(key==='people'){tab.value='调查对象';importTarget.value='detail';return}
  if(key==='trial'&&s){tab.value='调查问卷';showActivityTrial(s);return}
  if(key==='send'||key==='retry'){tab.value='消息发送';if(key==='send')batch.value=true;return}
  if(key==='results'){tab.value='测评结果';return}
  if(key==='archive'&&allowed(a).archive){void lifecycle(a,'archive');return}
  tab.value='活动概览'
}
function showPreview(s:Survey, mode:'mobile'|'desktop'='mobile'){
  activityTrial.value=false
  const issues=inspect(s)
  if(issues.some(i=>i.level==='错误')){if(draft.value)publishIssues.value=issues;else {openEditor(s);editorIssue.value=issues[0]}return}
  previewMode.value=mode;trialDone.value=false;preview.value=clone(s)
}
function applyImport(value:Contact[],replace=false){
  if(importTarget.value==='wizard'&&draft.value)draft.value.people=replace?value:[...draft.value.people,...value]
  else if(importTarget.value==='detail'&&detail.value&&!detail.value.published&&!detail.value.archived){detail.value.people=replace?value:[...detail.value.people,...value];persist((replace?'覆盖':'追加')+'活动白名单 '+value.length+' 条')}
  else{db.value.contacts.push(...value);persist('导入公共联系人 '+value.length+' 条')}
  importTarget.value='';ElMessage.success('已导入 '+value.length+' 条')
}
function pickPeople(){selectedPeople.value=[];pick.value=true}
function applyPeople(){
  const target=draft.value??detail.value
  if(target&&!target.published&&!target.archived){
    const existing=new Set(target.people.map(p=>p.phone))
    target.people.push(...clone(selectedPeople.value.filter(p=>!existing.has(p.phone))))
    if(!draft.value)persist('从联系人库加入活动白名单')
  }
  pick.value=false
}
function editContact(p?:Contact){originalPhone.value=p?.phone??'';contact.value=p?clone(p):{name:'',phone:'',email:'',group:''}}
function saveContact(){
  const p=contact.value
  if(!p)return
  if(!p.name.trim()||!phonePattern.test(p.phone)||(p.email&&!emailPattern.test(p.email))){ElMessage.warning('请检查姓名、手机号和邮箱');return}
  if(db.value.contacts.some(row=>row.phone===p.phone&&row.phone!==originalPhone.value)){ElMessage.warning('手机号已存在');return}
  const index=db.value.contacts.findIndex(row=>row.phone===originalPhone.value)
  if(index<0)db.value.contacts.push(clone(p));else db.value.contacts[index]=clone(p)
  persist('维护公共联系人');contact.value=undefined;ElMessage.success('联系人已保存')
}
async function deleteContact(p:Contact){
  try{await ElMessageBox.confirm('确定删除这位公共联系人吗？活动名单快照会保留。','删除联系人',{type:'warning',confirmButtonText:'删除',cancelButtonText:'取消'})}catch{return}
  db.value.contacts=db.value.contacts.filter(row=>row.phone!==p.phone);persist('删除公共联系人')
}
function changeWhitelist(a:Activity,value:Contact[]){
  if(!allowed(a).draft)return
  a.people=value
  if(!draft.value)persist('调整活动白名单：'+a.name+'（'+value.length+' 人）')
}
function saveTemplate(t:Template){
  const i=db.value.templates.findIndex(item=>item.id===t.id)
  if(i<0)db.value.templates.unshift(t);else db.value.templates[i]=t
  persist('保存业务消息模板：'+t.name);ElMessage.success('模板已保存')
}
function deliver(items:Delivery[]){
  if(!detail.value||!allowed(detail.value).send){ElMessage.warning('活动当前无法发送');return}
  db.value.deliveries.unshift(...items);persist('创建模拟消息批次：'+detail.value.name);ElMessage.success('模拟批次已完成')
}
async function retry(row:Delivery){
  if(!detail.value||!allowed(detail.value).send||!row.retryable)return
  try{await ElMessageBox.confirm('重试 '+row.retryable+' 条暂时失败的记录？','确认重试',{confirmButtonText:'确认重试',cancelButtonText:'取消'})}catch{return}
  if(!detail.value||!allowed(detail.value).send)return
  const records=row.records?.filter(r=>r.state==='可重试').map(r=>({...r,state:'已发送' as const}))
  const n=row.retryable
  row.records?.forEach(r=>{if(r.state==='可重试')r.state='已发送'})
  row.failed-=n;row.retryable=0
  deliver([{...row,id:uid(),kind:'邀请重试',records,total:n,failed:0,time:new Date().toLocaleString()}])
}
function formatAnswer(value:Response['answers'][string]|undefined){
  if(value===undefined)return '—'
  if(Array.isArray(value))return value.join('、')
  if(typeof value==='object')return Object.entries(value).map(([key,v])=>key+'：'+v).join('；')
  return String(value)
}
function stats(id:string){
  const result=new Map<string,number>()
  for(const response of responses.value){
    const value=response.answers[id]
    if(value===undefined)continue
    const values=Array.isArray(value)?value:typeof value==='object'?Object.entries(value).map(([k,v])=>k+'：'+v):[String(value)]
    for(const item of values)result.set(item,(result.get(item)??0)+1)
  }
  return [...result.entries()]
}
function exportResults(){
  if(!canAccessResults)return
  const questions=detailSurvey.value?.questions.filter(q=>q.type!=='说明文字')??[]
  if(!responses.value.length){ElMessage.warning('暂无答卷可导出');return}
  void workbook('匿名测评结果.xlsx',[['匿名编号',...questions.map(q=>q.title)],...responses.value.map(r=>[r.id,...questions.map(q=>formatAnswer(r.answers[q.id]))])])
}
</script>
<template>
<External v-if="external"/>
<div v-else class="shell">
  <aside class="sidebar">
    <div class="brand"><span class="brand-mark">廉</span><div>廉洁测评<span>管理系统</span></div></div>
    <nav>
      <div class="nav-heading">业务应用</div>
      <button v-for="item in (localDemo?pages:pages.filter(item=>item.label==='问卷库'))" :key="item.label" :class="{active:page===item.label}" @click="go(item.label)"><el-icon><component :is="item.icon"/></el-icon>{{item.label}}</button>
    </nav>
    <div class="sidebar-foot"><span class="status-dot"/> {{localDemo?'本地开发测试身份':'纪委办公室'}}</div>
  </aside>
  <div class="workspace">
    <header class="topbar"><div class="breadcrumb">廉洁测评 <el-icon><ArrowRight/></el-icon> {{page}} <template v-if="detail||draft||editing"><el-icon><ArrowRight/></el-icon>{{editing?'问卷编辑器':draft?'活动设置':'活动详情'}}</template></div><div class="profile"><span class="avatar">纪</span>纪委办公室</div></header>
    <main class="content">
      <Editor v-if="editing" :survey="editing" :initial-issue="editorIssue" :initial-import="initialImport" :initial-request="initialRequest" :server-issue="serverIssue" :saving="savingSurvey" @back="editing=undefined" @preview="showPreview" @save="saveSurvey"/>
      <template v-else-if="page==='工作台'">
        <div class="page-title"><div><h1>工作台</h1><p>查看测评进展，处理活动发布和邀请。</p></div><el-button type="primary" :icon="Plus" @click="start()">新建测评活动</el-button></div>
        <div class="overview-grid">
          <button class="panel metric" @click="go('测评活动');filter='进行中'"><span>进行中活动</span><strong>{{activeActivities.length}}</strong><small>查看活动 <el-icon><ArrowRight/></el-icon></small></button>
          <button class="panel metric" @click="go('测评活动');filter='草稿'"><span>待发布活动</span><strong>{{drafts.length}}</strong><small>查看草稿 <el-icon><ArrowRight/></el-icon></small></button>
          <button class="panel metric" @click="activeActivities[0]&&showDetail(activeActivities[0],'测评结果')"><span>进行中活动已回收</span><strong>{{activeActivities.reduce((sum,a)=>sum+count(a.id),0)}} <em>份</em></strong><small>查看回收 <el-icon><ArrowRight/></el-icon></small></button>
        </div>
        <section class="panel spaced">
          <div class="section-title"><h2>进行中活动</h2><el-button link type="primary" @click="go('测评活动')">全部活动 <el-icon><ArrowRight/></el-icon></el-button></div>
          <el-table :data="activeActivities" empty-text="暂无进行中的活动">
            <el-table-column prop="name" label="活动名称" min-width="250"/><el-table-column label="状态" width="100"><template #default="{row}"><el-tag type="success">进行中</el-tag></template></el-table-column>
            <el-table-column label="回收进度" min-width="170"><template #default="{row}"><el-progress :percentage="rate(row)" :stroke-width="6"/><small class="muted">{{count(row.id)}} / {{row.people.length}} 份</small></template></el-table-column>
            <el-table-column label="截止时间" min-width="155"><template #default="{row}">{{time(row.end)}}</template></el-table-column>
            <el-table-column label="操作" width="90"><template #default="{row}"><el-button link type="primary" @click="showDetail(row)">查看详情</el-button></template></el-table-column>
          </el-table>
        </section>
        <div class="dashboard-bottom spaced">
          <section class="panel"><div class="section-title"><h2>待处理事项</h2></div><div v-for="a in drafts" :key="a.id" class="todo"><div><el-tag type="warning">待发布</el-tag> <strong>{{a.name}}</strong></div><el-button link type="primary" @click="start(a)">继续设置</el-button></div><div v-for="a in activeActivities.filter(a=>!db.deliveries.some(d=>d.activityId===a.id&&d.kind==='正式邀请（模拟）'))" :key="a.id" class="todo"><div><el-tag type="info">待发送</el-tag> <strong>{{a.name}}</strong></div><el-button link type="primary" @click="showDetail(a,'消息发送')">发送邀请</el-button></div></section>
          <section class="panel"><div class="section-title"><h2>快捷操作</h2></div><button class="shortcut" @click="go('问卷库');openEditor()"><el-icon><Document/></el-icon> 新建问卷 <el-icon class="right"><ArrowRight/></el-icon></button><button class="shortcut" @click="go('联系人库');importTarget='public'"><el-icon><User/></el-icon> 导入公共联系人 <el-icon class="right"><ArrowRight/></el-icon></button></section>
        </div>
      </template>
      <template v-else-if="page==='测评活动'">
        <template v-if="draft">
          <div class="page-title"><div><h1>{{draft.name?'设置测评活动':'新建测评活动'}}</h1><p>选择调查问卷和对象，确认试答后发布。</p></div><el-button @click="go('测评活动')">返回列表</el-button></div>
          <section class="panel wizard">
            <el-steps :active="step" finish-status="success" simple><el-step title="基本信息"/><el-step title="设置问卷"/><el-step title="调查对象"/><el-step title="发布设置"/></el-steps>
            <div class="wizard-body">
              <el-alert v-if="error" :title="error" type="error" :closable="false" class="spaced"/>
              <el-form v-if="step===0" label-position="top"><el-form-item label="活动名称" required><el-input v-model="draft.name" placeholder="请输入活动名称" maxlength="80"/></el-form-item><el-form-item label="活动说明"><el-input v-model="draft.description" type="textarea" :rows="4" placeholder="说明本次测评目的和范围"/></el-form-item></el-form>
              <template v-else-if="step===1"><h2>选择问卷</h2><p class="muted">发布时冻结所选问卷的当前版本。</p><el-select v-model="draft.surveyId" placeholder="选择已有问卷" aria-label="选择已有问卷"><el-option v-for="s in surveyOptions" :key="s.id" :value="s.id" :label="(s.name||'未命名问卷草稿')+' · V'+s.version"/></el-select><div class="inline spaced"><el-button @click="openEditor(undefined,true)">手动创建</el-button><el-button @click="openEditor(undefined,true,'ai')">从材料识别或按需求起草</el-button><el-button v-if="currentSurvey" @click="showPreview(currentSurvey)">预览所选问卷</el-button></div></template>
              <template v-else-if="step===2"><h2>本次活动白名单</h2><p class="muted">直接导入仅用于本次活动。发布后锁定名单快照。</p><Whitelist :people="draft.people" editable @change="value=>draft&&changeWhitelist(draft,value)" @import="importTarget='wizard'" @pick="pickPeople"/></template>
              <template v-else><h2>确认发布设置</h2><el-form label-position="top"><div class="two-columns"><el-form-item label="开始时间"><input v-model="draft.start" type="datetime-local" aria-label="开始时间"/></el-form-item><el-form-item label="截止时间"><input v-model="draft.end" type="datetime-local" aria-label="截止时间"/></el-form-item></div><el-form-item label="验证码有效期（分钟）"><el-input-number v-model="draft.otpMinutes" :min="1" :max="15"/></el-form-item><el-form-item label="邀请方式"><el-checkbox-group v-model="draft.channels"><el-checkbox value="短信">短信邀请</el-checkbox><el-checkbox value="邮件">邮件邀请</el-checkbox></el-checkbox-group></el-form-item></el-form><el-alert :title="'发布将冻结问卷 V'+currentSurvey?.version+' 和 '+draft.people.length+' 人的名单，邀请需另行发送。'" type="info" :closable="false"/><el-button v-if="currentSurvey" class="spaced" @click="showActivityTrial(currentSurvey)">移动端预览与试答</el-button></template>
            </div>
            <div class="wizard-footer"><el-button :loading="savingActivity" @click="saveActivity()">保存草稿</el-button><div><el-button v-if="step" @click="step--;error=''">上一步</el-button><el-button v-if="step<3" type="primary" @click="next">下一步</el-button><el-button v-else type="primary" @click="publish">确认发布</el-button></div></div>
          </section>
        </template>
        <template v-else-if="detail">
          <el-button link type="primary" @click="detail.archived?openArchive():go('测评活动')">‹ 返回活动列表</el-button>
          <el-alert v-if="detail.archived" title="此活动已归档。历史数据可在「测评活动 → 已归档」查看。" type="info" :closable="false"><el-button link type="primary" @click="openArchive">查看已归档活动</el-button></el-alert>
          <section class="panel spaced detail-head"><div class="page-title"><div><div class="inline"><h1>{{detail.name}}</h1><el-tag :type="label(detail)">{{status(detail)}}</el-tag></div><p>{{time(detail.start)}} 至 {{time(detail.end)}}</p></div><div><el-button v-if="!detail.published&&!detail.archived" type="primary" @click="start(detail)">继续编辑</el-button><el-button v-if="detail.published" tag="a" :href="link(detail.id)" target="_blank" rel="noopener">打开作答链接</el-button><el-button v-if="allowed(detail).send" type="primary" @click="tab='消息发送'">发送邀请</el-button></div></div><div class="progress-line"><span>回收 {{responses.length}} / {{detail.people.length}} 份</span><el-progress :percentage="rate(detail)" :stroke-width="6"/></div></section>
          <section v-if="guide" class="panel spaced activity-guide">
            <div class="section-title"><div><h2>活动工作指引</h2><p class="muted">下一步：{{guide.recommendation.description}}</p></div><el-button type="primary" plain @click="guideAction(guide.recommendation.key)">{{guide.recommendation.action}}</el-button></div>
            <details><summary>{{guide.tasks.filter(task=>task.done).length}} / {{guide.tasks.length}} 项已完成 · 查看任务进度</summary>
              <div class="guide-list"><div v-for="(task,i) in guide.tasks" :key="task.key"><el-tag size="small" :type="task.done?'success':task.key===guide.recommendation.key?'warning':'info'">{{task.done?'已完成':task.key===guide.recommendation.key?'下一步':'待完成'}}</el-tag><strong>{{i+1}}. {{task.label}}</strong><small class="muted">{{task.description}}</small></div></div>
            </details>
          </section>
          <section class="panel spaced"><el-tabs v-model="tab"><el-tab-pane v-for="name in tabs" :key="name" :label="name" :name="name"/></el-tabs>
            <div v-if="tab==='活动概览'"><h2>活动信息</h2><el-descriptions :column="2" border><el-descriptions-item label="活动名称">{{detail.name}}</el-descriptions-item><el-descriptions-item label="问卷版本">{{detailSurvey?.name??'未选择'}} {{detailSurvey?'V'+detailSurvey.version:''}}</el-descriptions-item><el-descriptions-item label="调查对象">{{detail.people.length}} 人</el-descriptions-item><el-descriptions-item label="邀请渠道">{{detail.channels.join('、')}}</el-descriptions-item><el-descriptions-item label="活动说明">{{detail.description||'—'}}</el-descriptions-item></el-descriptions><div class="inline spaced"><el-button @click="copyActivity(detail)">复制活动</el-button><el-button v-if="allowed(detail).remove" type="danger" plain @click="lifecycle(detail,'remove')">删除草稿</el-button><el-button v-if="allowed(detail).retract" @click="lifecycle(detail,'retract')">撤回发布</el-button><el-button v-if="allowed(detail).end" @click="lifecycle(detail,'end')">结束活动</el-button><el-button v-if="allowed(detail).archive" @click="lifecycle(detail,'archive')">归档活动</el-button><el-button v-if="allowed(detail).restore" @click="lifecycle(detail,'restore')">恢复至已结束</el-button></div></div>
            <div v-else-if="tab==='调查问卷'"><div class="section-title"><h2>{{detailSurvey?.name??'暂无问卷'}}</h2><el-button v-if="detailSurvey" @click="showActivityTrial(detailSurvey)">检查与试答</el-button></div><p v-if="detailSurvey" class="muted">V{{detailSurvey.version}} · {{detail.published?'已冻结版本':'当前草稿所选版本'}}</p><el-table :data="detailSurvey?.questions??[]"><el-table-column prop="title" label="题目"/><el-table-column prop="type" label="题型" width="140"/></el-table></div>
            <div v-else-if="tab==='调查对象'"><h2>{{detail.published?'已冻结白名单':'活动白名单'}}</h2><p class="muted spaced">共 {{detail.people.length}} 人。{{detail.published?'发布后的名单按快照展示。':'可在当前活动内直接维护名单。'}}</p><Whitelist :people="detail.people" :editable="allowed(detail).draft" @change="value=>detail&&changeWhitelist(detail,value)" @import="importTarget='detail'" @pick="pickPeople"/></div>
            <div v-else-if="tab==='消息发送'">
              <div class="section-title"><h2>消息发送</h2><el-button v-if="allowed(detail).send" type="primary" @click="batch=true">新建群发任务</el-button></div>
              <p class="muted">模拟通道 · 邀请发送成功 {{deliveries.filter(d=>d.kind==='正式邀请（模拟）').reduce((n,d)=>n+d.total-d.failed,0)}} 条 · 已验证资格 {{db.verified.filter(token=>token.startsWith(detailId+':')).length}} 人 · 匿名回收 {{responses.length}} 份</p>
              <MessageBatch v-if="batch&&detail" :activity="detail" :templates="db.templates" @close="batch=false" @deliver="deliver"/>
              <h3 class="spaced">批次及验证码记录</h3><el-table :data="deliveries" empty-text="暂无发送记录"><el-table-column prop="time" label="时间" min-width="150"/><el-table-column label="批次" width="100"><template #default="{row}">{{row.batch?.slice(0,8)||'—'}}</template></el-table-column><el-table-column prop="channel" label="渠道" width="75"/><el-table-column prop="kind" label="用途" min-width="130"/><el-table-column prop="total" label="总计" width="75"/><el-table-column prop="failed" label="失败" width="75"/><el-table-column label="操作" width="145"><template #default="{row}"><el-button v-if="row.records" link type="primary" @click="record=row">发送明细</el-button><el-button v-if="row.retryable&&allowed(detail).send" link type="primary" @click="retry(row)">重试失败</el-button></template></el-table-column></el-table>
            </div>
            <div v-else-if="tab==='测评结果'&&canAccessResults">
              <div class="section-title"><h2>回收与统计</h2><el-button @click="exportResults">导出匿名结果</el-button></div><p class="muted">收到 {{responses.length}} 份匿名答卷，回收率 {{rate(detail)}}%。</p>
              <div v-for="q in detailSurvey?.questions.filter(q=>q.type!=='说明文字')??[]" :key="q.id" class="stat-question"><strong>{{q.title}}</strong><span v-if="!stats(q.id).length" class="muted">暂无答案</span><span v-else-if="q.type==='单行文本'||q.type==='多行文本'" class="muted">{{responses.filter(r=>r.answers[q.id]!==undefined).length}} 条文本回答</span><div v-else v-for="[value,n] in stats(q.id)" :key="value" class="stat-line"><span>{{value}}</span><el-progress :percentage="Math.round(n/responses.length*100)" :show-text="false" :stroke-width="6"/><span>{{n}} 份</span></div></div>
              <h3 class="spaced">匿名答卷</h3><el-table :data="responses" empty-text="暂无答卷"><el-table-column prop="id" label="匿名编号"/><el-table-column label="操作" width="120"><template #default="{row}"><el-button link type="primary" @click="responseDetail=row">查看答卷</el-button></template></el-table-column></el-table>
            </div>
          </section>
        </template>
        <template v-else>
          <div class="page-title"><div><h1>测评活动</h1><p>管理活动发布、邀请及回收进展。</p></div><el-button type="primary" :icon="Plus" @click="start()">新建测评活动</el-button></div>
          <section class="panel">
            <div class="filters"><el-input v-model="search" placeholder="搜索活动名称" clearable/><el-select v-model="filter" placeholder="全部状态" clearable><el-option v-for="s in ['草稿','未开始','进行中','已结束','已归档']" :key="s" :label="s" :value="s"/></el-select><el-button @click="search='';filter=''">重置</el-button><el-button :type="filter==='已归档'?'primary':'default'" @click="openArchive">已归档活动</el-button></div>
            <el-table :data="activityRows" empty-text="没有符合条件的活动">
              <el-table-column prop="name" label="活动名称" min-width="220"><template #default="{row}"><el-button link type="primary" @click="showDetail(row)">{{row.name}}</el-button></template></el-table-column>
              <el-table-column label="状态" width="100"><template #default="{row}"><el-tag :type="label(row)">{{status(row)}}</el-tag></template></el-table-column>
              <el-table-column label="回收数" width="95"><template #default="{row}">{{count(row.id)}} / {{row.people.length}}</template></el-table-column>
              <el-table-column label="截止时间" min-width="155"><template #default="{row}">{{time(row.end)}}</template></el-table-column>
              <el-table-column label="操作" min-width="235"><template #default="{row}"><el-button link type="primary" @click="showDetail(row)">详情</el-button><el-button v-if="!row.published&&!row.archived" link type="primary" @click="start(row)">编辑</el-button><el-button link type="primary" @click="copyActivity(row)">复制</el-button><el-button v-if="allowed(row).remove" link type="danger" @click="lifecycle(row,'remove')">删除草稿</el-button><el-button v-if="allowed(row).archive" link @click="lifecycle(row,'archive')">归档</el-button><el-button v-if="allowed(row).restore" link type="primary" @click="lifecycle(row,'restore')">恢复至已结束</el-button></template></el-table-column>
            </el-table><p class="table-footer">共 {{activityRows.length}} 项</p>
          </section>
        </template>
      </template>
      <template v-else-if="page==='问卷库'">
        <div class="page-title"><div><h1>问卷库</h1><p>维护可独立复用的问卷和版本。</p></div><div><el-button @click="openEditor(undefined,false,'template')">使用模板</el-button><el-button @click="openEditor(undefined,false,'import')">从材料识别</el-button><el-button @click="openEditor(undefined,false,'ai')">按需求起草（示例）</el-button><el-button type="primary" :icon="Plus" @click="openEditor()">新建问卷</el-button></div></div>
        <section class="panel"><div v-if="surveyError" class="inline spaced"><el-alert :title="surveyError" type="error" :closable="false"/><el-button @click="loadSurveys">重新加载</el-button></div><div class="filters"><el-input v-model="search" placeholder="搜索问卷名称" clearable/></div><el-table :data="surveys.filter(s=>s.name.includes(search))" v-loading="surveyLoading"><el-table-column prop="name" label="问卷名称" min-width="200"><template #default="{row}">{{row.name||'未命名问卷草稿'}}</template></el-table-column><el-table-column label="版本" width="75"><template #default="{row}">V{{row.version}}</template></el-table-column><el-table-column label="题目数" width="80"><template #default="{row}">{{row.questions.length}}</template></el-table-column><el-table-column label="操作" min-width="370"><template #default="{row}"><el-button link type="primary" @click="openStoredEditor(row)">编辑</el-button><el-button link type="primary" @click="duplicateSurvey(row)">复制</el-button><el-button link type="primary" @click="showPreview(row)">预览</el-button><el-button link type="primary" @click="loadVersions(row)">版本</el-button><el-button v-if="localDemo" link type="primary" @click="start(undefined,row.id)">发起测评</el-button><el-button link type="danger" @click="deleteSurvey(row)">删除</el-button></template></el-table-column></el-table></section>
      </template>
      <template v-else-if="page==='联系人库'">
        <div class="page-title"><div><h1>联系人库</h1><p>维护可复用的公共联系人和分组。</p></div><div><el-button @click="importTarget='public'">批量导入</el-button><el-button type="primary" :icon="Plus" @click="editContact()">新增联系人</el-button></div></div>
        <section class="panel"><div class="filters"><el-input v-model="search" placeholder="搜索姓名、手机号或邮箱" clearable/><el-select v-model="selectedGroup" placeholder="全部分组" clearable><el-option v-for="group in groups" :key="group" :label="group" :value="group"/></el-select></div><el-table :data="contacts"><el-table-column prop="name" label="姓名"/><el-table-column prop="phone" label="手机号"/><el-table-column prop="email" label="邮箱" min-width="160"/><el-table-column prop="group" label="分组"/><el-table-column label="操作" width="150"><template #default="{row}"><el-button link type="primary" @click="editContact(row)">编辑</el-button><el-button link type="danger" @click="deleteContact(row)">删除</el-button></template></el-table-column></el-table></section>
      </template>
      <TemplateLibrary v-else-if="page==='消息模板'" :templates="db.templates" :sample="db.activities.find(a=>a.id==='demo')??createActivity()" @save="saveTemplate" @remove="id=>{db.templates=db.templates.filter(t=>t.id!==id);persist('删除业务消息模板');ElMessage.success('模板已删除')}"/>
    </main>
  </div>
  <ImportDialog v-if="importTarget" :title="importTarget==='public'?'导入公共联系人':'导入活动白名单'" :existing="importTarget==='wizard'?(draft?.people??[]):importTarget==='detail'?(detail?.people??[]):db.contacts" @close="importTarget=''" :allow-replace="importTarget!=='public'" @import="applyImport"/>
  <el-dialog v-model="pick" title="从联系人库选择" width="min(720px,94vw)"><el-table :data="db.contacts" max-height="380" @selection-change="(value: Contact[])=>selectedPeople=value"><el-table-column type="selection"/><el-table-column prop="name" label="姓名"/><el-table-column prop="phone" label="手机号"/><el-table-column prop="email" label="邮箱"/><el-table-column prop="group" label="分组"/></el-table><template #footer><el-button @click="pick=false">取消</el-button><el-button type="primary" :disabled="!selectedPeople.length" @click="applyPeople">加入本次活动</el-button></template></el-dialog>
  <el-dialog :model-value="!!preview" :title="previewMode==='mobile'?'移动端预览与试答':'电脑端预览与试答'" :width="previewMode==='mobile'?'min(480px,94vw)':'min(840px,94vw)'" @close="preview=undefined"><el-alert v-if="trialDone" title="试答完成，本次试答未计入回收结果。" type="success" :closable="false"/><AnswerForm v-if="preview&&!trialDone" :key="preview.id" :survey="preview" preview @submit="finishTrial"/><div v-if="trialDone" class="inline spaced"><el-button @click="trialDone=false">重新试答</el-button><el-button v-if="activityTrial&&((detail&&!detail.published)||draft)" type="primary" @click="advanceAfterTrial">继续发布设置</el-button></div></el-dialog>
  <el-dialog :model-value="!!contact" :title="originalPhone?'编辑联系人':'新增联系人'" width="min(480px,94vw)" @close="contact=undefined"><el-form v-if="contact" label-position="top"><el-form-item label="姓名" required><el-input v-model.trim="contact.name"/></el-form-item><el-form-item label="手机号" required><el-input v-model.trim="contact.phone"/></el-form-item><el-form-item label="邮箱"><el-input v-model.trim="contact.email"/></el-form-item><el-form-item label="分组"><el-input v-model.trim="contact.group"/></el-form-item></el-form><template #footer><el-button @click="contact=undefined">取消</el-button><el-button type="primary" @click="saveContact">保存联系人</el-button></template></el-dialog>
  <el-dialog :model-value="!!versionList" title="问卷版本" width="min(520px,94vw)" @close="versionList=undefined"><el-table :data="versionList??[]"><el-table-column prop="version" label="版本"/><el-table-column prop="name" label="问卷名称"/><el-table-column label="操作"><template #default="{row}"><el-button link type="primary" @click="versionList=undefined;showPreview(row)">预览版本</el-button></template></el-table-column></el-table></el-dialog>
  <el-dialog :model-value="!!record" title="批次发送明细" width="min(730px,96vw)" @close="record=undefined"><p class="rule-text message-preview">{{record?.content}}</p><el-table :data="record?.records??[]" max-height="380"><el-table-column prop="address" label="接收地址"/><el-table-column prop="state" label="发送状态"/></el-table></el-dialog>
  <el-dialog :model-value="!!publishIssues" title="发布前问卷与活动检查" width="min(720px,94vw)" @close="publishIssues=undefined"><CheckList v-if="publishIssues&&currentSurvey" :issues="publishIssues" :survey="currentSurvey" @fix="fixPublish"/></el-dialog>
  <el-dialog :model-value="!!responseDetail&&canAccessResults" title="匿名答卷明细" width="min(640px,94vw)" @close="responseDetail=undefined"><p>{{responseDetail?.id}}</p><el-descriptions :column="1" border><el-descriptions-item v-for="q in detailSurvey?.questions.filter(q=>q.type!=='说明文字')??[]" :key="q.id" :label="q.title">{{formatAnswer(responseDetail?.answers[q.id])}}</el-descriptions-item></el-descriptions></el-dialog>
</div>
</template>
