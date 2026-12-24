<script setup lang="ts">
import {computed,ref,onMounted,onUnmounted,watch} from 'vue'
import {ElMessage,ElMessageBox} from 'element-plus'
import {House,List,Document,User,ArrowRight,Plus} from '@element-plus/icons-vue'
import Editor from './Editor.vue'
import CheckList from './CheckList.vue'
import Whitelist from './Whitelist.vue'
import MessageBatch from './MessageBatch.vue'
import TemplateLibrary from './TemplateLibrary.vue'
import QuestionOverview from './QuestionOverview.vue'
import {checkSurvey,type Issue} from './check'
import {activityGuide,trialKey} from './activity-guide'
import type {Template} from './messages'
import PublicActivity from './PublicActivity.vue'
import AnswerForm from './AnswerForm.vue'
import SyntheticResults from './SyntheticResults.vue'
import TestRun from './TestRun.vue'
import ImportDialog from './ImportDialog.vue'
import {clone,status,uid,question,type Activity,type Survey,type Contact,type ActivityPermissions,type Delivery} from './model'
import {createActivity} from './mock'
import {activityApi,type GroupChange,type ImportRow,type RosterInputMode,type Operation} from './activity-api'
import {workbook} from './files'
import {callApi,QuestionnaireError,questionnaireApi} from './questionnaire-api'

defineProps<{operatorName?:string}>()
defineEmits<{operatorPassword:[];operatorLogout:[]}>()

const localDemo=import.meta.env.DEV
const syntheticLab=localDemo&&import.meta.env.VITE_SYNTHETIC_BALLOTS==='true'
const showFixtureControls=syntheticLab&&(import.meta.env.VITE_SHOW_TEST_TOOLS==='true'||new URLSearchParams(location.search).get('panel')==='sms')
const external=location.pathname.startsWith('/s/')
const surveys=ref<Survey[]>([]), surveyLoading=ref(false), surveyError=ref(''), savingSurvey=ref(false), savingActivity=ref(false)
const serverIssue=ref<{field:string;message:string}>()
let updateTimer:number|undefined, statusTimer:number|undefined
onMounted(()=>{
  if(external)return
  void loadSurveys();void loadActivities();void loadTemplates()
  window.addEventListener('beforeunload',warnUnsaved)
  const id=new URLSearchParams(location.search).get('draft')
  if(id)void resumeDraft(id)
  else{
    const activityId=new URLSearchParams(location.search).get('activity')
    const requestedPanel=new URLSearchParams(location.search).get('panel')
    if(activityId)void activityApi.get(activityId).then(a=>showDetail(a,new URLSearchParams(location.search).get('panel')==='results'?'测评结果':'活动概览').then(()=>{if(a.syntheticLab&&requestedPanel==='sms')showTestTools.value=true})).catch(e=>ElMessage.error(e.message))
  }
  statusTimer=window.setInterval(()=>void refreshActivityStatus(),5000)
  updateTimer=window.setInterval(()=>{
    if(detailId.value&&tab.value==='消息发送'&&deliveries.value.some(d=>d.status==='模拟处理中'||(d.pending??0)>0))void loadBatches(detailId.value,true)
  },1200)
})
onUnmounted(()=>{clearInterval(updateTimer);clearInterval(statusTimer);window.removeEventListener('beforeunload',warnUnsaved)})
const showTestTools=ref(false)
const pages=[{label:'工作台',icon:House},{label:'测评活动',icon:List},{label:'问卷库',icon:Document}]
const page=ref('工作台'), search=ref(''), filter=ref(''), detailId=ref(''), tab=ref('活动概览')
const draft=ref<Activity>(), step=ref(0), error=ref(''), editing=ref<Survey>(), returnToWizard=ref(false)
const previewMode=ref<'mobile'|'desktop'>('mobile'), editorIssue=ref<Issue>(), initialImport=ref(false), initialRequest=ref(false), publishIssues=ref<Issue[]>(), batch=ref(false), record=ref<Delivery>()
const preview=ref<Survey>(), trialDone=ref(false), importTarget=ref<'wizard'|'detail'|''>('')
const versionList=ref<Survey[]>()

const activities=ref<Activity[]>([]), filteredActivities=ref<Activity[]>([])
const detail=ref<Activity>(), detailLoading=ref(false), templates=ref<Template[]>([]), deliveries=ref<Delivery[]>([])
const operationLog=ref<Operation[]>([]), showOperations=ref(false)
const activityError=ref(''), templateError=ref(''), showTemplates=ref(false), refreshingMessages=ref(false)
const defaultPermissions:ActivityPermissions={draft:false,remove:false,retract:false,end:false,archive:false,restore:false,send:false}
const allowed=(a:Activity)=>a.allowed??defaultPermissions
const activityRows=computed(()=>filteredActivities.value.filter(a=>(filter.value||!a.archived)))
const activeActivities=computed(()=>activities.value.filter(a=>status(a)==='进行中'))
const drafts=computed(()=>activities.value.filter(a=>status(a)==='草稿'))
const surveyOptions=computed(()=>{
  const pinned=draft.value?.snapshot
  return pinned&&!surveys.value.some(s=>s.id===pinned.id)?[pinned,...surveys.value]:surveys.value
})
const currentSurvey=computed(()=>{
  const a=draft.value
  if(!a)return
  return [...(a.snapshot?[a.snapshot]:[]),...surveyOptions.value].find(s=>s.id===a.surveyId&&s.version===a.surveyVersion)
})
const detailSurvey=computed(()=>detail.value?.snapshot)
const recovered=ref(0), deadline=ref(''), editingDeadline=ref(false), deadlineBusy=ref(false)
const guide=computed(()=>detail.value?activityGuide(detail.value,detailSurvey.value,deliveries.value,recovered.value):undefined)
async function refreshActivityStatus(){
  if(draft.value||editing.value||wizardWriting.value)return
  const a=detail.value
  if(a&&a.published){
    try{
      const current=await activityApi.get(a.id)
      if(detailId.value!==a.id)return
      detail.value=current
      if(current.resultsAvailable)recovered.value=current.ballotCount??0
      if(localDemo&&syntheticLab&&current.syntheticLab){
        const result=await callApi<{submitted:number}>('/admin-api/integrity/activities/'+a.id+'/synthetic-results')
        if(detailId.value===a.id)recovered.value=result.submitted
      }
    }catch{ /* retain the last confirmed server state during a transient failure */ }
  }else if(page.value==='测评活动'&&!detailId.value||page.value==='工作台'){
    await loadActivities()
  }
}
async function applyDeadline(){
  const a=detail.value
  if(!a||deadlineBusy.value)return
  deadlineBusy.value=true
  try{detail.value=await activityApi.extend(a,deadline.value);editingDeadline.value=false;ElMessage.success('截止时间已延长')}
  catch(e){ElMessage.error((e as Error).message)}
  finally{deadlineBusy.value=false}
}
const tabs=computed(()=>['活动概览','调查问卷','调研对象','消息发送','测评结果'])
const link=(a:Activity)=>a.publicUrl??'/s/'+a.slug
const label=(a:Activity)=>({草稿:'info',未开始:'warning',进行中:'success',已结束:'info',已归档:'info'} as const)[status(a)]
const totalPeople=(a:Activity)=>a.peopleCount??a.people.length
const time=(value:string)=>value?value.replace('T',' ').slice(0,16):'—'
let filterSequence=0
async function loadActivityList(){
  const sequence=++filterSequence
  activityError.value=''
  try{
    const rows=await activityApi.list(search.value,filter.value)
    if(sequence===filterSequence)filteredActivities.value=rows
  }catch(e){if(sequence===filterSequence)activityError.value=(e as Error).message}
}
async function loadActivities(){
  try{activities.value=await activityApi.list()}
  catch(e){activityError.value=(e as Error).message}
  if(page.value==='测评活动')await loadActivityList()
}
watch([search,filter],()=>{if(page.value==='测评活动'&&!detailId.value&&!draft.value)void loadActivityList()})
async function loadTemplates(){
  try{templates.value=await activityApi.listTemplates();templateError.value=''}
  catch(e){templateError.value=(e as Error).message}
}
async function loadBatches(id:string,quiet=false){
  try{const list=await activityApi.batches(id);if(detailId.value===id)deliveries.value=list}
  catch(e){if(!quiet&&detailId.value===id)ElMessage.error((e as Error).message)}
}
async function refreshMessages(){
  const id=detailId.value
  if(!id||refreshingMessages.value)return
  refreshingMessages.value=true
  try{
    const list=await activityApi.batches(id)
    if(detailId.value!==id)return
    deliveries.value=list
    const opened=record.value?.id
    if(opened){
      const updated=await activityApi.batch(id,opened)
      if(detailId.value===id&&record.value?.id===opened)record.value=updated
    }
    ElMessage.success('已更新发送记录')
  }catch(e){ElMessage.error((e as Error).message)}
  finally{refreshingMessages.value=false}
}
async function navigate(name:string){
  if(savingSurvey.value||wizardWriting.value)return
  if(draft.value&&!await flushDraft()){
    try{await ElMessageBox.confirm('活动还有未保存的修改。离开后可从列表恢复上次保存的内容。','保存未完成',
      {confirmButtonText:'放弃未保存修改',cancelButtonText:'继续编辑',type:'warning'})}catch{return}
  }
  if(editorDirty.value){
    try{await ElMessageBox.confirm('问卷还有未保存的修改。确定离开？','未保存的问卷')}catch{return}
  }
  go(name)
}
function go(name:string){
  setDraftUrl()
  editorDirty.value=false
  clearTimeout(draftTimer)
  if(name==='问卷库')void loadSurveys()
  showTemplates.value=false
  batch.value=false;invitationPhones.value=undefined;page.value=name;search.value='';filter.value='';detailId.value='';detail.value=undefined
  detailLoading.value=false;draft.value=undefined;editing.value=undefined;error.value=''
  if(name==='测评活动')void loadActivityList()
  if(name==='工作台')void loadActivities()
}
async function showDetail(a:Activity,section='活动概览'){
  go('测评活动');detailId.value=a.id;setDraftUrl(undefined,a.id);tab.value=section;deliveries.value=[];recovered.value=0;detailLoading.value=true
  try{
    const found=await activityApi.get(a.id)
    if(detailId.value!==a.id)return
    detail.value=found
    if(found.published&&found.allowed?.send)void loadTemplates()
    if(found.published){void loadBatches(a.id,true);if(found.syntheticLab)void refreshActivityStatus()}
  }catch(e){if(detailId.value===a.id){go('测评活动');ElMessage.error((e as Error).message)}}
  finally{if(detailId.value===a.id)detailLoading.value=false}
}
function selectSurvey(id:string){
  const a=draft.value
  if(!a)return
  const selected=surveys.value.find(s=>s.id===id)
  a.surveyId=id
  a.surveyVersion=selected?.version
  a.snapshot=selected
}
const draftStatus=ref(''), draftFailure=ref(''), wizardWriting=ref(false), editorDirty=ref(false)
let draftTimer:number|undefined
let lastSaved=''
let inFlight:Promise<boolean>|undefined
function setDraftUrl(id?:string,activityId?:string){
  const url=new URL(location.href)
  if(id)url.searchParams.set('draft',id)
  else url.searchParams.delete('draft')
  if(activityId)url.searchParams.set('activity',activityId)
  else url.searchParams.delete('activity')
  history.replaceState(null,'',url)
}
function draftFields(a:Activity){
  const {name,description,publicTitle,organizer,successMessage,surveyId,surveyVersion,start,end,otpMinutes,channels,startMode,durationHours}=a
  return {name,description,publicTitle,organizer,successMessage,surveyId,surveyVersion,start,end,otpMinutes,channels,startMode,durationHours,wizardStep:step.value}
}
const draftStamp=computed(()=>draft.value?JSON.stringify(draftFields(draft.value)):'')
function warnUnsaved(event:BeforeUnloadEvent){
  if(editorDirty.value||wizardWriting.value||draft.value&&(!draft.value.revision||draftStamp.value!==lastSaved)){
    event.preventDefault();event.returnValue=''
  }
}
watch(draftStamp,()=>{
  clearTimeout(draftTimer)
  if(!draft.value||draftStamp.value===lastSaved)return
  draftStatus.value='有修改待保存'
  draftTimer=window.setTimeout(()=>void flushDraft(),550)
})
async function flushDraft():Promise<boolean>{
  clearTimeout(draftTimer)
  if(inFlight)return inFlight
  const a=draft.value
  if(!a)return false
  inFlight=(async()=>{
    try{
      if(!a.revision||draftStamp.value!==lastSaved){draftStatus.value='正在保存…';draftFailure.value=''}
      if(!a.revision){
        const reserved=await activityApi.reserve(a)
        a.revision=reserved.revision
      }
      while(draft.value===a&&draftStamp.value!==lastSaved){
        const stamp=draftStamp.value
        const saved=await activityApi.save({...a,...draftFields(a)},false,false)
        a.revision=saved.revision
        lastSaved=stamp
      }
      draftStatus.value='已保存'
      return true
    }catch(e){
      draftStatus.value='保存失败';draftFailure.value=(e as Error).message
      return false
    }
  })()
  try{return await inFlight}finally{inFlight=undefined}
}
async function resumeDraft(id:string){
  try{
    const stored=await activityApi.get(id)
    if(!allowed(stored).draft)throw Error('该活动已发布或没有草稿编辑权限')
    await start(stored)
  }catch(e){setDraftUrl();ElMessage.error((e as Error).message)}
}
async function start(a?:Activity,surveyId=''){
  if(!a&&draft.value||wizardWriting.value||savingSurvey.value||draft.value&&!await flushDraft())return
  let source=detail.value?.id===a?.id?detail.value:undefined
  if(a&&!source){
    try{source=await activityApi.get(a.id)}
    catch(e){ElMessage.error((e as Error).message);return}
  }
  go('测评活动')
  draftFailure.value=''
  const value=source?clone(source):createActivity()
  value.otpMinutes??=5
  value.startMode??=source?'scheduled':'immediate'
  if(!source){value.durationHours=24;value.channels=['短信']}
  step.value=source?(source.wizardStep??(!source.name?0:!source.snapshot?1:!source.peopleCount?2:3)):0
  draft.value=value
  if(!source&&surveyId){selectSurvey(surveyId);step.value=1}
  lastSaved=source?draftStamp.value:''
  setDraftUrl(value.id)
  draftStatus.value=source?'已保存':'正在保存…'
  if(!source)await flushDraft()
}
function openArchive(){go('测评活动');filter.value='已归档'}
async function copyActivity(a:Activity){
  try{
    const copy=await activityApi.command(a.id,'copy')
    if(copy){await start(copy);ElMessage.success('已复制为独立草稿，请重新确认调研对象')}
  }catch(e){ElMessage.error((e as Error).message)}
}
async function lifecycle(a:Activity,action:'remove'|'retract'|'end'|'archive'|'restore'){
  const operation={remove:'删除草稿',retract:'撤回发布',end:'结束活动',archive:'归档活动',restore:'恢复至已结束'}[action]
  try{await ElMessageBox.confirm('确认对「'+a.name+'」执行'+operation+'？',operation,{type:'warning',confirmButtonText:operation,cancelButtonText:'取消'})}catch{return}
  try{
    const result=await activityApi.command(a.id,action)
    if(detailId.value===a.id)detail.value=result??undefined
    if(!result)go('测评活动')
    await loadActivities()
    ElMessage.success(action==='archive'?'已归档，可前往「测评活动 → 已归档」查看。':operation+'成功')
  }catch(e){ElMessage.error((e as Error).message)}
}
async function saveActivity(publish=false){
  if(savingActivity.value||!draft.value)return
  const a=draft.value
  savingActivity.value=true
  try{
    if(!await flushDraft())return
    const saved=await activityApi.save(a,publish,false)
    await showDetail(saved,'活动概览')
    void loadActivities()
    ElMessage.success(publish?'活动已发布，可在消息发送页单独发送邀请':'草稿已保存')
  }catch(e){displayActivityError(e as QuestionnaireError)}
  finally{savingActivity.value=false}
}
function displayActivityError(e:QuestionnaireError){
  const byField:Record<string,number>={'activity-name':0,'activity-description':0,'activity-public':0,'activity-survey':1,'activity-people':2,'activity-settings':0}
  if(e.field in byField)step.value=byField[e.field]
  else if(e.field.startsWith('questions.')||e.field.startsWith('rules.'))step.value=1
  error.value=e.message
}
async function next(){
  error.value=''
  if(!draft.value)return
  if(step.value===0&&!draft.value.name.trim()){error.value='请填写活动名称';return}
  if(step.value===0&&((draft.value.startMode==='scheduled'&&!draft.value.start)||(!draft.value.durationHours&&(!draft.value.end||(draft.value.startMode==='scheduled'&&draft.value.start>=draft.value.end))))){error.value='开始时间必须早于截止时间';return}
  if(step.value===1&&!currentSurvey.value){error.value='请选择或创建问卷';return}
  if(step.value===2&&!draft.value.people.length){error.value='请添加调研对象';return}
  step.value++
  await flushDraft()
}
function inspect(s:Survey){return checkSurvey(s)}
function fixPublish(issue:Issue){
  publishIssues.value=undefined
  if(currentSurvey.value){editSelectedSurvey();editorIssue.value=issue}
  else step.value=1
}
function editSelectedSurvey(){
  const s=currentSurvey.value
  if(!s)return
  openEditor(s,true)
}
async function checkActivity(){
  if(!draft.value)return false
  if(!await flushDraft())return false
  try{await activityApi.check(draft.value);return true}
  catch(e){displayActivityError(e as QuestionnaireError);return false}
}
async function publish(){
  if(!draft.value||savingActivity.value)return
  error.value=''
  const issues=currentSurvey.value?inspect(currentSurvey.value):[]
  if(issues.some(i=>i.level==='错误')){publishIssues.value=issues;return}
  if(!await checkActivity())return
  try{await ElMessageBox.confirm('确认按当前问卷、名单和调查时间发布吗？发布后，可在活动详情发送邀请。','确认发布',{confirmButtonText:'确认发布',cancelButtonText:'返回修改'})}catch{return}
  await saveActivity(true)
}
const readingSurvey=ref<{survey:Survey;template?:boolean}>()
function starterTemplate():Survey{
  const first={...question('判断题'),title:'合作期间是否遇到不规范行为？'}
  return {id:uid(),version:0,name:'外部合作廉洁测评模板',description:'',questions:[
    first,
    {...question('多行文本'),title:'请补充说明相关情况。',source:first.id,equals:'是'},
    {...question('评分题'),title:'您如何评价合作过程的透明度？'},
  ]}
}
function useReadTemplate(survey:Survey){
  readingSurvey.value=undefined
  openEditor(survey)
}
function openEditor(s?:Survey,fromWizard=false,mode?:'ai'|'template'|'import'){
  returnToWizard.value=fromWizard
  editorDirty.value=false
  initialImport.value=mode==='import'||mode==='ai'
  initialRequest.value=mode==='ai'
  editorIssue.value=undefined
  serverIssue.value=undefined
  editing.value=s?clone(s):{id:uid(),name:'',description:'',version:0,questions:[]}
  if(mode==='template'){
    editing.value=starterTemplate()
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
    if(returnToWizard.value&&draft.value){
      if(!await flushDraft())throw Error(draftFailure.value)
      const a=draft.value
      const updated=await activityApi.saveSurvey(a,s)
      if(!updated.snapshot)throw Error('服务未返回已保存问卷')
      a.surveyId=updated.surveyId;a.surveyVersion=updated.surveyVersion;a.snapshot=updated.snapshot;a.revision=updated.revision
      lastSaved=draftStamp.value
      upsertSurvey(updated.snapshot)
      editing.value=updated.snapshot
    }else{
      upsertSurvey(await questionnaireApi.save(s))
      editing.value=undefined
    }
    editorDirty.value=false
    ElMessage.success('问卷已保存')
  }catch(e){
    const failure=e as QuestionnaireError
    serverIssue.value={field:failure.field||'',message:failure.message}
    ElMessage.error(failure.message)
  }finally{savingSurvey.value=false}
}
async function closeEditor(){
  if(savingSurvey.value)return
  if(editorDirty.value){
    try{await ElMessageBox.confirm('问卷还有未保存的修改。确定返回？','未保存的问卷')}catch{return}
  }
  editorDirty.value=false;editing.value=undefined
}
async function duplicateSurvey(s:Survey){
  try{
    const copy=await questionnaireApi.copy(s)
    upsertSurvey(copy);openEditor(copy)
    ElMessage.success('已创建独立问卷副本')
  }catch(e){ElMessage.error((e as Error).message)}
}
async function deleteSurvey(s:Survey){
  if(activities.value.some(a=>!a.published&&a.surveyId===s.id)){ElMessage.warning('此问卷仍被活动草稿使用，请先更换该草稿的问卷');return}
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
}
async function advanceAfterTrial(){
  preview.value=undefined
  if(draft.value){if(step.value<3)step.value=3;return}
  if(detail.value&&!detail.value.published){const a=detail.value;await start(a);step.value=3}
}
async function editDetailSurvey(){
  const a=detail.value
  if(!a||!allowed(a).draft)return
  await start(a)
  if(draft.value?.id===a.id){
    step.value=1
    editSelectedSurvey()
  }
}
async function guideAction(key:string){
  const a=detail.value,s=detailSurvey.value
  if(!a)return
  if(key==='basic'||key==='survey'||key==='publish'){if(!allowed(a).draft)return;await start(a);step.value=key==='basic'?0:key==='survey'?1:3;return}
  if(key==='people'){tab.value='调研对象';return}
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
const appendedRoster=ref<{activityId:string;phones:string[]}>()
const invitationPhones=ref<string[]>()
function inviteAppended(a:Activity){
  if(appendedRoster.value?.activityId!==a.id)return
  invitationPhones.value=appendedRoster.value.phones
  tab.value='消息发送'
  batch.value=true
}
const importMode=ref<RosterInputMode>('excel')
function openRosterInput(target:'wizard'|'detail',mode:RosterInputMode){
  importMode.value=mode
  importTarget.value=target
}
async function applyImport(value:Contact[],replace=false,rows:ImportRow[]=[]){
  const target=importTarget.value
  try{
    if(target==='wizard'||target==='detail'){
      const a=target==='wizard'?draft.value:detail.value
      if(!a||wizardWriting.value)return
      wizardWriting.value=true
      if(target==='wizard'&&!await flushDraft())throw Error(draftFailure.value)
      const updated=await activityApi.importRoster(a.id,rows,replace,a.revision)
      if(target==='wizard'){a.people=updated.people;a.groups=updated.groups;a.peopleCount=updated.peopleCount;a.revision=updated.revision}
      else detail.value=updated
      const errors=updated.importRows.filter(row=>row.error)
      const duplicates=errors.filter(row=>row.error==='手机号重复').length
      const failed=errors.filter(row=>row.error!=='手机号重复')
      value=updated.importRows.filter(row=>!row.error).map(row=>row.person)
      if(errors.length){
        const reasons=[...new Set(failed.map(row=>row.error))].join('、')
        ElMessage.warning('已新增 '+value.length+' 人，重复跳过 '+duplicates+' 人，失败 '+failed.length+' 人'+(reasons?'（'+reasons+'）':''))
      }else ElMessage.success((replace?'名单已覆盖，共 ':'已新增 ')+value.length+' 人')
      if(target==='detail'&&updated.published)
        appendedRoster.value={activityId:updated.id,phones:value.map(person=>person.phone)}
      void loadActivities()
    }
    importTarget.value=''
  }catch(e){ElMessage.error((e as Error).message)}finally{wizardWriting.value=false}
}
async function changeGroup(a:Activity,change:GroupChange){
  if(wizardWriting.value)return
  const wizard=draft.value===a
  wizardWriting.value=true
  try{
    if(wizard&&!await flushDraft())throw Error(draftFailure.value)
    const updated=await activityApi.group(a,change)
    if(wizard){a.people=updated.people;a.groups=updated.groups;a.revision=updated.revision}
    else if(detailId.value===a.id)detail.value=updated
    ElMessage.success('分组已保存')
  }catch(e){ElMessage.error((e as Error).message)}
  finally{wizardWriting.value=false}
}
async function changeWhitelist(a:Activity,value:Contact[]){
  if(wizardWriting.value)return
  const wizard=draft.value===a
  wizardWriting.value=true
  try{
    if(wizard&&!await flushDraft())throw Error(draftFailure.value)
    await activityApi.roster(a,value)
    const latest=await activityApi.get(a.id)
    if(wizard){a.people=latest.people;a.groups=latest.groups;a.peopleCount=latest.peopleCount;a.revision=latest.revision}
    else if(detailId.value===a.id)detail.value=latest
    void loadActivities()
    ElMessage.success('活动名单已更新')
  }catch(e){ElMessage.error((e as Error).message)}finally{wizardWriting.value=false}
}
async function exportWhitelist(a:Activity){
  try{
    const list=await activityApi.exportRoster(a.id)
    await workbook('调研对象名单.xlsx',[['姓名','手机号','邮箱','分组','合作单位'],...list.map(p=>[p.name,p.phone,p.email,p.group,p.company??''])])
  }catch(e){ElMessage.error((e as Error).message)}
}
async function saveTemplate(t:Template){
  try{await activityApi.saveTemplate(t);await loadTemplates();ElMessage.success('模板已保存')}
  catch(e){ElMessage.error((e as Error).message);throw e}
}
async function copyTemplate(t:Template){
  try{await activityApi.copyTemplate(t);await loadTemplates();ElMessage.success('模板已复制')}
  catch(e){ElMessage.error((e as Error).message)}
}
async function removeTemplate(t:Template){
  try{await activityApi.deleteTemplate(t);await loadTemplates();ElMessage.success('模板已删除')}
  catch(e){ElMessage.error((e as Error).message)}
}
function deliver(items:Delivery[]){
  if(!detail.value)return
  deliveries.value=[...items,...deliveries.value.filter(row=>!items.some(item=>item.id===row.id))]
  detail.value.hasFormalBatch=detail.value.hasFormalBatch||items.some(i=>i.kind==='正式邀请（模拟）'||i.kind==='正式邀请')
  if(detail.value.hasFormalBatch&&detail.value.allowed)detail.value.allowed.retract=false
  void loadBatches(detail.value.id)
  ElMessage.success('发送批次已入队，请查看通道及结果')
}
const retryRequests=new Map<string,string>()
async function retry(row:Delivery){
  if(!detail.value||!allowed(detail.value).send||!row.retryable)return
  try{await ElMessageBox.confirm('重试 '+row.retryable+' 条暂时失败的记录？','确认重试',{confirmButtonText:'确认重试',cancelButtonText:'取消'})}catch{return}
  if(!detail.value)return
  const requestId=retryRequests.get(row.id)??uid()
  retryRequests.set(row.id,requestId)
  try{deliver(await activityApi.retry(detail.value.id,row.id,requestId));retryRequests.delete(row.id)}
  catch(e){ElMessage.error((e as Error).message)}
}
async function openOperationLog(){
  if(!detail.value)return
  try{operationLog.value=await activityApi.operations(detail.value.id);showOperations.value=true}
  catch(e){ElMessage.error((e as Error).message)}
}
async function openBatch(row:Delivery){
  if(!detail.value)return
  try{record.value=await activityApi.batch(detail.value.id,row.id)}
  catch(e){ElMessage.error((e as Error).message)}
}
</script>
<template>
<PublicActivity v-if="external"/>
<div v-else class="shell">
  <aside class="sidebar">
    <div class="brand"><span class="brand-mark">廉</span><div>廉洁测评<span>管理系统</span></div></div>
    <nav>
      <div class="nav-heading">业务应用</div>
      <button v-for="item in pages" :key="item.label" :class="{active:page===item.label}" @click="navigate(item.label)"><el-icon><component :is="item.icon"/></el-icon>{{item.label}}</button>
    </nav>
    <div class="sidebar-foot"><span class="status-dot"/> {{localDemo&&syntheticLab?'本地开发测试身份':'纪委办公室'}}</div>
  </aside>
  <div class="workspace">
    <header class="topbar"><div class="breadcrumb">廉洁测评 <el-icon><ArrowRight/></el-icon> {{page}} <template v-if="detail||draft||editing"><el-icon><ArrowRight/></el-icon>{{editing?'问卷编辑器':draft?'活动设置':'活动详情'}}</template></div><div class="profile"><el-tag v-if="localDemo&&syntheticLab" type="warning">测试环境</el-tag><span class="avatar">纪</span>{{operatorName||'纪委办公室'}}<el-button v-if="operatorName" link @click="$emit('operatorPassword')">修改密码</el-button><el-button v-if="operatorName" link @click="$emit('operatorLogout')">退出登录</el-button></div></header>
    <main class="content">
      <Editor v-if="editing" :survey="editing" :initial-issue="editorIssue" :initial-import="initialImport" :initial-request="initialRequest" :server-issue="serverIssue" :saving="savingSurvey" @back="closeEditor" @dirty="editorDirty=$event" @preview="showPreview" @save="saveSurvey"/>
      <template v-else-if="page==='工作台'">
        <div class="page-title"><div><h1>工作台</h1><p>查看测评进展，处理活动发布和邀请。</p></div><el-button type="primary" :icon="Plus" @click="start()">新建测评活动</el-button></div>
        <div class="overview-grid">
          <button class="panel metric" @click="go('测评活动');filter='进行中'"><span>进行中活动</span><strong>{{activeActivities.length}}</strong><small>查看活动 <el-icon><ArrowRight/></el-icon></small></button>
          <button class="panel metric" @click="go('测评活动');filter='草稿'"><span>待发布活动</span><strong>{{drafts.length}}</strong><small>查看草稿 <el-icon><ArrowRight/></el-icon></small></button>
          <button class="panel metric" @click="activeActivities[0]&&showDetail(activeActivities[0],'测评结果')"><span>正式答卷回收</span><strong>{{activities.reduce((n,a)=>n+(a.ballotCount??0),0)}}</strong><small>查看回收 <el-icon><ArrowRight/></el-icon></small></button>
        </div>
        <section class="panel spaced">
          <div class="section-title"><h2>进行中活动</h2><el-button link type="primary" @click="go('测评活动')">全部活动 <el-icon><ArrowRight/></el-icon></el-button></div>
          <el-table :data="activeActivities" empty-text="暂无进行中的活动">
            <el-table-column :formatter="(row:Activity)=>row.name||'未命名活动草稿'" prop="name" label="活动名称" min-width="250"/><el-table-column label="状态" width="100"><template #default="{row}"><el-tag type="success">进行中</el-tag></template></el-table-column>
            <el-table-column label="调研对象" min-width="170"><template #default="{row}">{{totalPeople(row)}} 人</template></el-table-column>
            <el-table-column label="截止时间（北京时间）" min-width="155"><template #default="{row}">{{time(row.end)}}</template></el-table-column>
            <el-table-column label="操作" width="90"><template #default="{row}"><el-button link type="primary" @click="showDetail(row)">查看详情</el-button></template></el-table-column>
          </el-table>
        </section>
        <div class="dashboard-bottom spaced">
          <section class="panel"><div class="section-title"><h2>待处理事项</h2></div><div v-for="a in drafts" :key="a.id" class="todo"><div><el-tag type="warning">待发布</el-tag> <strong>{{a.name||'未命名活动草稿'}}</strong></div><el-button link type="primary" @click="start(a)">继续设置</el-button></div><div v-for="a in activeActivities.filter(a=>allowed(a).formalInvite&&!a.hasFormalBatch)" :key="a.id" class="todo"><div><el-tag type="info">待发送</el-tag> <strong>{{a.name||'未命名活动草稿'}}</strong></div><el-button link type="primary" @click="showDetail(a,'消息发送')">发送邀请</el-button></div></section>
          <section class="panel"><div class="section-title"><h2>快捷操作</h2></div><button class="shortcut" @click="go('问卷库');openEditor()"><el-icon><Document/></el-icon> 新建问卷 <el-icon class="right"><ArrowRight/></el-icon></button></section>
        </div>
      </template>
      <template v-else-if="page==='测评活动'">
        <template v-if="draft">
          <div class="page-title"><div><h1>{{draft.name?'设置测评活动':'新建测评活动'}}</h1><p>选择调查问卷和对象，确认试答后发布。</p></div><el-button @click="navigate('测评活动')">返回列表</el-button></div>
          <section class="panel wizard" :inert="wizardWriting||savingActivity">
            <p role="status" class="muted">{{draftStatus}}</p><el-alert v-if="draftFailure" :title="draftFailure" type="error" :closable="false"/><el-steps :active="step" finish-status="success" simple><el-step title="基本信息"/><el-step title="设置问卷"/><el-step title="调研对象"/><el-step title="检查并发布"/></el-steps>
            <div class="wizard-body">
              <el-alert v-if="error" :title="error" type="error" :closable="false" class="spaced"/>
              <el-form v-if="step===0" label-position="top"><el-form-item label="内部活动名称" required><el-input v-model="draft.name" placeholder="请输入活动名称" maxlength="80"/></el-form-item><el-form-item label="外部问卷展示标题"><el-input v-model="draft.publicTitle" maxlength="200" placeholder="留空则使用问卷标题"/></el-form-item><el-form-item label="发起单位"><el-input v-model="draft.organizer" maxlength="160"/></el-form-item><el-form-item label="调研说明（对外展示）"><el-input v-model="draft.description" type="textarea" :rows="3" maxlength="8000" placeholder="说明本次调研的目的和范围"/></el-form-item><el-form-item label="提交成功提示"><el-input v-model="draft.successMessage" type="textarea" :rows="2" maxlength="500" placeholder="留空则显示默认感谢语"/></el-form-item><el-form-item label="开始方式"><el-radio-group v-model="draft.startMode"><el-radio value="immediate">发布后立即开始</el-radio><el-radio value="scheduled">定时开始</el-radio></el-radio-group></el-form-item><div class="two-columns"><el-form-item v-if="draft.startMode==='scheduled'" label="开始时间（北京时间）"><input v-model="draft.start" type="datetime-local" aria-label="开始时间"/></el-form-item><el-form-item label="截止方式"><el-radio-group :model-value="draft.durationHours?'duration':'date'" @change="(v:unknown)=>{if(draft)draft.durationHours=v==='duration'?24:undefined}"><el-radio value="duration">按作答时长</el-radio><el-radio value="date">指定截止时间</el-radio></el-radio-group></el-form-item><el-form-item v-if="draft.durationHours" label="作答时长（小时）"><el-input-number v-model="draft.durationHours" :min="1" :max="720"/></el-form-item><el-form-item v-else label="截止时间（北京时间）"><input v-model="draft.end" type="datetime-local" aria-label="截止时间"/></el-form-item></div></el-form>
              <template v-else-if="step===1"><h2>选择问卷</h2><p class="muted">可直接调整当前活动的问卷，发布后保留当时的内容。</p><el-select v-model="draft.surveyId" @change="selectSurvey" placeholder="选择已有问卷" aria-label="选择已有问卷"><el-option v-for="s in surveyOptions" :key="s.id" :value="s.id" :label="s.name||'未命名问卷草稿'"/></el-select><div class="inline spaced"><el-button @click="openEditor(undefined,true)">手动创建</el-button><el-button @click="openEditor(undefined,true,'import')">批量导入问卷</el-button><el-button v-if="currentSurvey" @click="showPreview(currentSurvey)">预览所选问卷</el-button><el-button v-if="currentSurvey" @click="editSelectedSurvey">调整问卷</el-button></div></template>
              <template v-else-if="step===2"><h2>本次调研对象名单</h2><p class="muted">直接导入的名单仅用于本次活动。</p><Whitelist :people="draft.people" :group-names="draft.groups" editable @group="change=>draft&&changeGroup(draft,change)" @change="value=>draft&&changeWhitelist(draft,value)" @import="mode=>openRosterInput('wizard',mode)"/></template>
              <template v-if="step===3"><h2>确认发布设置</h2><el-form label-position="top"><p>作答时间（北京时间） {{draft.startMode==='immediate'?'发布后立即开始':time(draft.start)}}，{{draft.durationHours?'开放 '+draft.durationHours+' 小时':'截止 '+time(draft.end)}} <el-button link type="primary" @click="step=0">修改时间</el-button></p><el-form-item label="邀请方式"><el-checkbox-group v-model="draft.channels"><el-checkbox value="短信">短信邀请</el-checkbox></el-checkbox-group></el-form-item></el-form><el-alert :title="'本次调研有 '+draft.people.length+' 位对象。发布后可发送邀请。'" type="info" :closable="false"/><div class="inline spaced"><el-button v-if="currentSurvey" @click="showActivityTrial(currentSurvey)">移动端预览与试答</el-button></div></template>
            </div>
            <div class="wizard-footer"><el-button :loading="savingActivity" @click="flushDraft()">{{draftFailure?'重试保存':'保存草稿'}}</el-button><div><el-button v-if="step" @click="step--;error=''">上一步</el-button><el-button v-if="step<3" type="primary" @click="next">下一步</el-button><el-button v-else type="primary" :loading="savingActivity" @click="publish">发布活动</el-button></div></div>
          </section>
        </template>
        <template v-else-if="detail">
          <el-button link type="primary" @click="detail.archived?openArchive():go('测评活动')">‹ 返回活动列表</el-button>
          <el-alert v-if="detail.archived" title="此活动已归档。历史数据可在「测评活动 → 已归档」查看。" type="info" :closable="false"><el-button link type="primary" @click="openArchive">查看已归档活动</el-button></el-alert>
          <section class="panel spaced detail-head"><div class="page-title"><div><div class="inline"><h1>{{detail.name}}</h1><el-tag :type="label(detail)">{{status(detail)}}</el-tag></div><p>{{time(detail.start)}} 至 {{time(detail.end)}}（北京时间）</p></div><div><el-button v-if="allowed(detail).draft" type="primary" @click="start(detail)">继续编辑</el-button><el-button v-if="showFixtureControls&&detail.syntheticLab" @click="showTestTools=true">模拟短信与验证码</el-button><el-button v-if="detail.published" tag="a" :href="link(detail)" target="_blank" rel="noopener">{{localDemo&&syntheticLab&&detail.syntheticLab?'访问测试问卷':'打开公共活动链接'}}</el-button><el-button v-if="allowed(detail).send" type="primary" @click="tab='消息发送'">{{allowed(detail).formalInvite?'发送邀请':'短信试发'}}</el-button></div></div><div class="progress-line"><span>调研对象 {{totalPeople(detail)}} 人 · {{localDemo&&syntheticLab&&detail.syntheticLab?'测试作答已回收 '+recovered+' 份':detail.resultsAvailable?'已回收 '+(detail.ballotCount??0)+' 份':'尚未发布'}}</span></div></section>
          <section v-if="guide" class="panel spaced activity-guide">
            <div class="section-title"><div><h2>活动工作指引</h2><p class="muted">下一步：{{guide.recommendation.description}}</p></div><el-button type="primary" plain @click="guideAction(guide.recommendation.key)">{{guide.recommendation.action}}</el-button></div>
            <details><summary>{{guide.tasks.filter(task=>task.done).length}} / {{guide.tasks.length}} 项已完成 · 查看任务进度</summary>
              <div class="guide-list"><div v-for="(task,i) in guide.tasks" :key="task.key"><el-tag size="small" :type="task.done?'success':task.key===guide.recommendation.key?'warning':'info'">{{task.done?'已完成':task.key===guide.recommendation.key?'下一步':'待完成'}}</el-tag><strong>{{i+1}}. {{task.label}}</strong><small class="muted">{{task.description}}</small></div></div>
            </details>
          </section>
          <section class="panel spaced"><el-tabs v-model="tab"><el-tab-pane v-for="name in tabs" :key="name" :label="name" :name="name"/></el-tabs>
            <div v-if="tab==='活动概览'"><div class="section-title"><h2>活动信息</h2><el-button link type="primary" @click="openOperationLog">查看操作记录</el-button></div><el-descriptions :column="2" border><el-descriptions-item label="活动名称">{{detail.name}}</el-descriptions-item><el-descriptions-item label="问卷版本">{{detailSurvey?.name??'未选择'}} {{detailSurvey?'V'+detailSurvey.version:''}}</el-descriptions-item><el-descriptions-item label="调研对象">{{totalPeople(detail)}} 人</el-descriptions-item><el-descriptions-item label="邀请渠道">{{detail.channels.includes('短信')?'短信':'—'}}</el-descriptions-item><el-descriptions-item label="活动说明">{{detail.description||'—'}}</el-descriptions-item></el-descriptions><div class="inline spaced"><el-button v-if="allowed(detail).copy" @click="copyActivity(detail)">复制活动</el-button><el-button v-if="allowed(detail).remove" type="danger" plain @click="lifecycle(detail,'remove')">删除草稿</el-button><el-button v-if="allowed(detail).retract" @click="lifecycle(detail,'retract')">撤回发布</el-button><el-button v-if="allowed(detail).extend" @click="deadline=detail.end.slice(0,16);editingDeadline=true">延长截止时间</el-button><el-button v-if="allowed(detail).end" @click="lifecycle(detail,'end')">结束活动</el-button><el-button v-if="allowed(detail).archive" @click="lifecycle(detail,'archive')">归档活动</el-button><el-button v-if="allowed(detail).restore" @click="lifecycle(detail,'restore')">恢复至已结束</el-button></div></div>
            <div v-else-if="tab==='调查问卷'"><div class="section-title"><h2>{{detailSurvey?.name??'暂无问卷'}}</h2><div class="inline"><el-button v-if="detailSurvey&&allowed(detail).draft" type="primary" @click="editDetailSurvey">编辑活动问卷</el-button><el-button v-if="detailSurvey" @click="showActivityTrial(detailSurvey)">检查与试答</el-button></div></div><p v-if="detailSurvey" class="muted">V{{detailSurvey.version}} · {{detail.published?'发布时使用的问卷':'当前草稿'}}</p><QuestionOverview v-if="detailSurvey" :key="detailSurvey.id" :survey="detailSurvey"/></div>
            <div v-else-if="tab==='调研对象'"><h2>{{detail.published?'本次调研对象':'调研对象名单'}}</h2><p class="muted spaced">{{allowed(detail).rosterAppend?'原问卷链接继续有效。截止前可追加调研对象。':detail.published?'当前名单仅供查看。':'可在当前活动内直接维护名单。'}}</p><div v-if="allowed(detail).rosterAppend" class="inline spaced"><el-button v-if="appendedRoster?.activityId===detail.id&&allowed(detail).formalInvite" @click="inviteAppended(detail)">仅向本次追加对象发送邀请</el-button></div><Whitelist :people="detail.people" :group-names="detail.groups" @group="change=>detail&&changeGroup(detail,change)" :editable="!!allowed(detail).rosterEdit" :can-append="!!allowed(detail).rosterAppend" :can-export="allowed(detail).export" :show-completion="detail.published" @export="exportWhitelist(detail)" @change="value=>detail&&changeWhitelist(detail,value)" @import="mode=>openRosterInput('detail',mode)"/></div>
            <div v-else-if="tab==='消息发送'">
              <div class="section-title"><h2>消息发送</h2><div class="inline">
                <el-button :loading="refreshingMessages" @click="refreshMessages">刷新发送结果</el-button>
                <el-button v-if="allowed(detail).send" @click="showTemplates=true;loadTemplates()">复用内容</el-button>
                <el-button v-if="allowed(detail).send" type="primary" @click="batch=true">{{allowed(detail).formalInvite?'发送邀请或提醒':'试发短信'}}</el-button>
              </div></div>
              <p class="muted">收到送达回执后才计为已送达。<span v-if="!allowed(detail).formalInvite">当前未启用批量邀请。试发仅限获准号码。</span></p>
              <MessageBatch v-if="batch&&detail" :activity="detail" :templates="templates" :formal-invite="!!allowed(detail).formalInvite" :initial-phones="invitationPhones" @close="batch=false;invitationPhones=undefined" @deliver="invitationPhones=undefined;deliver($event)"/>
              <h3 class="spaced">{{detail.syntheticLab?'隔离测试发送记录':'短信发送记录'}}</h3>
              <el-alert v-if="detail.syntheticLab" title="此活动仅用于验收。下列记录来自本机模拟通道，未发送到手机。" type="warning" :closable="false"/>
              <el-table :data="deliveries.filter(item=>item.channel==='短信')" empty-text="暂无发送记录">
                <el-table-column label="发送时间（北京时间）" min-width="185"><template #default="{row}">{{new Date(row.time).toLocaleString('zh-CN',{timeZone:'Asia/Shanghai',hour12:false})}}</template></el-table-column>
                <el-table-column prop="kind" label="消息用途" min-width="120"/>
                <el-table-column prop="total" label="发送人数" width="90"/>
                <el-table-column prop="completed" :label="detail.syntheticLab?'模拟完成':'已送达'" width="90"/>
                <el-table-column label="待确认" width="80"><template #default="{row}">{{(row.pending??0)+(row.accepted??0)+(row.unknown??0)}}</template></el-table-column>
                <el-table-column prop="failed" label="失败" width="75"/>
                <el-table-column prop="status" label="发送状态" min-width="180"/>
                <el-table-column label="操作" width="110"><template #default="{row}"><el-button link type="primary" @click="openBatch(row)">查看详情</el-button></template></el-table-column>
              </el-table>
            </div>
            <div v-else-if="tab==='测评结果'"><SyntheticResults v-if="localDemo&&syntheticLab&&detail.syntheticLab" :key="detail.id" :activity-id="detail.id" synthetic/><SyntheticResults v-else-if="detail.resultsAvailable" :key="detail.id" :activity-id="detail.id"/><el-alert v-else title="活动发布后可查看结果。" type="info" :closable="false"/></div>
          </section>
        </template>
        <p v-else-if="detailLoading" class="muted">正在读取活动详情…</p>
        <template v-else>
          <div class="page-title"><div><h1>测评活动</h1><p>管理活动发布、邀请及回收进展。</p></div><el-button type="primary" :icon="Plus" @click="start()">新建测评活动</el-button></div>
          <section class="panel">
            <div class="filters"><el-input v-model="search" placeholder="搜索活动名称" clearable/><el-select v-model="filter" placeholder="全部状态" clearable><el-option v-for="s in ['草稿','未开始','进行中','已结束','已归档']" :key="s" :label="s" :value="s"/></el-select><el-button @click="search='';filter=''">重置</el-button><el-button :type="filter==='已归档'?'primary':'default'" @click="openArchive">已归档活动</el-button></div>
            <el-alert v-if="activityError" :title="activityError" type="error" :closable="false"/><el-table :data="activityRows" empty-text="没有符合条件的活动">
              <el-table-column :formatter="(row:Activity)=>row.name||'未命名活动草稿'" prop="name" label="活动名称" min-width="220"><template #default="{row}"><el-button link type="primary" @click="showDetail(row)">{{row.name}}</el-button></template></el-table-column>
              <el-table-column label="状态" width="100"><template #default="{row}"><el-tag :type="label(row)">{{status(row)}}</el-tag></template></el-table-column>
              <el-table-column label="调研对象" width="95"><template #default="{row}">{{totalPeople(row)}}</template></el-table-column>
              <el-table-column label="截止时间" min-width="155"><template #default="{row}">{{time(row.end)}}</template></el-table-column>
              <el-table-column label="操作" min-width="235"><template #default="{row}"><el-button link type="primary" @click="showDetail(row)">详情</el-button><el-button v-if="allowed(row).draft" link type="primary" @click="start(row)">继续编辑</el-button><el-button v-if="allowed(row).copy" link type="primary" @click="copyActivity(row)">复制</el-button><el-button v-if="allowed(row).remove" link type="danger" @click="lifecycle(row,'remove')">删除草稿</el-button><el-button v-if="allowed(row).archive" link @click="lifecycle(row,'archive')">归档</el-button><el-button v-if="allowed(row).restore" link type="primary" @click="lifecycle(row,'restore')">恢复至已结束</el-button></template></el-table-column>
            </el-table><p class="table-footer">共 {{activityRows.length}} 项</p>
          </section>
        </template>
      </template>
      <template v-else-if="page==='问卷库'">
        <div class="page-title"><div><h1>问卷库</h1><p>维护可独立复用的问卷和版本。</p></div><div><el-button @click="readingSurvey={survey:starterTemplate(),template:true}">查看模板</el-button><el-button @click="openEditor(undefined,false,'template')">使用模板</el-button><el-button @click="openEditor(undefined,false,'import')">从材料识别</el-button><el-button @click="openEditor(undefined,false,'ai')">按需求起草（示例）</el-button><el-button type="primary" :icon="Plus" @click="openEditor()">新建问卷</el-button></div></div>
        <section class="panel"><div v-if="surveyError" class="inline spaced"><el-alert :title="surveyError" type="error" :closable="false"/><el-button @click="loadSurveys">重新加载</el-button></div><div class="filters"><el-input v-model="search" placeholder="搜索问卷名称" clearable/></div><el-table :data="surveys.filter(s=>s.name.includes(search))" v-loading="surveyLoading"><el-table-column prop="name" label="问卷名称" min-width="200"><template #default="{row}">{{row.name||'未命名问卷草稿'}}</template></el-table-column><el-table-column label="版本" width="75"><template #default="{row}">V{{row.version}}</template></el-table-column><el-table-column label="题目数" width="80"><template #default="{row}">{{row.questions.length}}</template></el-table-column><el-table-column label="操作" min-width="370"><template #default="{row}"><el-button link type="primary" @click="openStoredEditor(row)">编辑</el-button><el-button link type="primary" @click="duplicateSurvey(row)">复制</el-button><el-button link type="primary" @click="readingSurvey={survey:row}">查看问卷</el-button><el-button link type="primary" @click="showPreview(row)">预览</el-button><el-button link type="primary" @click="loadVersions(row)">版本</el-button><el-button link type="primary" @click="start(undefined,row.id)">发起测评</el-button><el-button link type="danger" @click="deleteSurvey(row)">删除</el-button></template></el-table-column></el-table></section>
      </template>
    </main>
  </div>
  <el-dialog v-model="editingDeadline" title="延长截止时间（北京时间）" width="min(450px,95vw)"><input v-model="deadline" type="datetime-local" aria-label="新截止时间"/><template #footer><el-button @click="editingDeadline=false">取消</el-button><el-button type="primary" :loading="deadlineBusy" @click="applyDeadline">确认延期</el-button></template></el-dialog>
  <el-dialog v-if="showFixtureControls&&detail?.syntheticLab" v-model="showTestTools" title="模拟短信与验证码" width="min(900px,96vw)"><TestRun v-if="showTestTools" :key="detail.id" :activity="detail" @clear="showTestTools=false;go('测评活动')"/></el-dialog>
  <ImportDialog v-if="importTarget" :mode="importMode" :saving="wizardWriting" :existing="importTarget==='wizard'?(draft?.people??[]):(detail?.people??[])" @close="importTarget=''" :activity-id="importTarget==='wizard'?(draft?.revision?draft.id:undefined):detail?.id" server-preview :allow-replace="importTarget!=='detail'||!detail?.published" @import="applyImport"/>
  <el-dialog :model-value="!!readingSurvey" append-to-body modal-class="survey-preview-overlay" :title="readingSurvey?.survey.name||'查看问卷'" width="min(720px,94vw)" @close="readingSurvey=undefined">
    <QuestionOverview v-if="readingSurvey" :survey="readingSurvey.survey"/>
    <template v-if="readingSurvey?.template" #footer><el-button type="primary" @click="useReadTemplate(readingSurvey.survey)">使用此模板</el-button></template>
  </el-dialog>
  <el-dialog :model-value="!!preview" append-to-body modal-class="survey-preview-overlay" :title="previewMode==='mobile'?'移动端预览与试答':'电脑端预览与试答'" :width="previewMode==='mobile'?'min(480px,94vw)':'min(840px,94vw)'" @close="preview=undefined"><el-alert v-if="trialDone" title="试答完成，本次试答未计入回收结果。" type="success" :closable="false"/><AnswerForm v-if="preview&&!trialDone" :key="preview.id" :survey="preview" preview @submit="finishTrial"/><div v-if="trialDone" class="inline spaced"><el-button @click="trialDone=false">重新试答</el-button><el-button v-if="activityTrial&&((detail&&!detail.published)||draft)" type="primary" @click="advanceAfterTrial">继续发布设置</el-button></div></el-dialog>
  <el-dialog :model-value="!!versionList" title="问卷版本" width="min(520px,94vw)" @close="versionList=undefined"><el-table :data="versionList??[]"><el-table-column prop="version" label="版本"/><el-table-column prop="name" label="问卷名称"/><el-table-column label="操作"><template #default="{row}"><el-button link type="primary" @click="versionList=undefined;readingSurvey={survey:row}">查看版本</el-button><el-button link type="primary" @click="versionList=undefined;showPreview(row)">预览版本</el-button></template></el-table-column></el-table></el-dialog>
  <el-dialog v-model="showOperations" title="最近 100 条活动操作记录" width="min(760px,96vw)"><el-table :data="operationLog"><el-table-column prop="time" label="时间"/><el-table-column prop="actor" label="操作者"/><el-table-column prop="summary" label="摘要"/></el-table></el-dialog>
  <el-drawer v-if="detail" v-model="showTemplates" title="复用邀请与提醒内容" size="min(900px, 95vw)">
    <el-alert v-if="templateError" :title="templateError" type="error" :closable="false"/>
    <TemplateLibrary :templates="templates" :sample="detail" :save-template="saveTemplate" @copy="copyTemplate" @remove="removeTemplate"/>
  </el-drawer>
  <el-dialog :model-value="!!record" title="短信发送详情" width="min(730px,96vw)" @close="record=undefined"><p class="muted">批次编号 {{record?.batch}} · 通道 {{record?.transport}}</p><el-button v-if="record?.retryable&&detail&&allowed(detail).send" @click="retry(record)">重试失败</el-button><el-button :loading="refreshingMessages" @click="refreshMessages">刷新发送结果</el-button><p class="rule-text message-preview">{{record?.subject ? record.subject+' · ' : ''}}{{record?.content}}</p><el-table :data="record?.records??[]" max-height="380"><el-table-column prop="address" label="接收地址"/><el-table-column prop="state" label="发送状态"/><el-table-column prop="guidance" label="处理提示"/><el-table-column prop="reason" label="错误码"/><el-table-column prop="providerRef" label="供应商编号"/><el-table-column prop="attemptId" label="请求编号" min-width="180"/></el-table></el-dialog>
  <el-dialog :model-value="!!publishIssues" title="发布前问卷与活动检查" width="min(720px,94vw)" @close="publishIssues=undefined"><CheckList v-if="publishIssues&&currentSurvey" :issues="publishIssues" :survey="currentSurvey" @fix="fixPublish"/></el-dialog>
</div>
</template>
