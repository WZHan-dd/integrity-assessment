<script setup lang="ts">
import {computed,nextTick,ref,watch} from 'vue'
import {clone,question,types,uid,choices,questionNumbers,upgrade,type Question,type Survey} from './model'
import {checkSurvey,type Issue} from './check'
import {QuestionnaireError,questionnaireApi} from './questionnaire-api'
import CheckList from './CheckList.vue'
import LogicPanel from './LogicPanel.vue'
import QuestionImport from './QuestionImport.vue'
const props=defineProps<{survey:Survey; initialIssue?:Issue; initialImport?:boolean; initialRequest?:boolean;serverIssue?:{field:string;message:string};saving?:boolean}>()
const emit=defineEmits<{save:[Survey];preview:[Survey, 'mobile'|'desktop'];back:[];dirty:[boolean]}>()
const draft=ref(upgrade(props.survey))
const sourceOpen=ref(false)
const selected=ref(0), checking=ref(false), logic=ref(false), importing=ref(!!props.initialImport)
const focus=ref(''), focusedRule=ref('')
const savedStamp=ref(JSON.stringify(draft.value))
watch(()=>props.survey,value=>{
  const previous=draft.value.questions[selected.value]?.id
  draft.value=upgrade(value)
  savedStamp.value=JSON.stringify(draft.value)
  selected.value=Math.max(0,draft.value.questions.findIndex(q=>q.id===previous))
})
watch(()=>JSON.stringify(draft.value)!==savedStamp.value,dirty=>emit('dirty',dirty))
const numbers=computed(()=>questionNumbers(draft.value.questions))
const current=computed(()=>draft.value.questions[selected.value])
const issues=computed(()=>checkSurvey(draft.value))
function locateQuestion(event:Event){
  const input=event.target as HTMLSelectElement
  const index=draft.value.questions.findIndex(q=>q.id===input.value)
  if(index<0)return
  selected.value=index
  const tile=document.getElementById('editor-question-'+input.value)
  tile?.focus({preventScroll:true})
  tile?.scrollIntoView({block:'center'})
  input.value=''
}
function add(type:Question['type']){draft.value.questions.push(question(type));selected.value=draft.value.questions.length-1;focus.value='title';void scroll('title')}
function move(offset:number){
  const target=selected.value+offset
  if(target<0||target>=draft.value.questions.length)return
  const [item]=draft.value.questions.splice(selected.value,1)
  draft.value.questions.splice(target,0,item);selected.value=target
}
function copy(){
  if(!current.value)return
  draft.value.questions.splice(selected.value+1,0,{...clone(current.value),id:uid(),optionIds:choices(current.value).map(()=>uid())})
  selected.value++
}
function remove(){draft.value.questions.splice(selected.value,1);selected.value=Math.max(0,Math.min(selected.value,draft.value.questions.length-1))}
const hasOptions=(q:Question)=>['单选题','多选题','下拉选择题','矩阵单选题'].includes(q.type)
function changeType(q:Question,type:Question['type']){
  q.focusOptions=[]
  q.type=type
  q.optionIds=choices(q).map(()=>uid())
  if(type==='说明文字')q.required=false
}
function addOption(q:Question){q.optionIds=choices(q).map(o=>o.id);q.options.push('');q.optionIds.push(uid())}
function markFocus(q:Question,i:number,on:boolean){
  const id=choices(q)[i].id
  q.focusOptions=on?[...new Set([...(q.focusOptions??[]),id])]:(q.focusOptions??[]).filter(value=>value!==id)
}
function removeOption(q:Question,i:number){markFocus(q,i,false);q.optionIds=choices(q).map(o=>o.id);q.optionIds.splice(i,1);q.options.splice(i,1)}
async function scroll(field:string){
  await nextTick()
  const target=document.querySelector<HTMLElement>('[data-field="'+field+'"]')
  target?.scrollIntoView({block:'nearest'})
  target?.querySelector<HTMLElement>('input,select,textarea')?.focus({preventScroll:true})
}
async function fix(issue:Issue){
  checking.value=false
  focus.value=issue.field
  const i=draft.value.questions.findIndex(q=>q.id===issue.question)
  if(i>=0)selected.value=i
  if(issue.field==='logic'){
    focusedRule.value=issue.rule??''
    logic.value=true
    await nextTick()
    setTimeout(()=>document.getElementById('rule-'+focusedRule.value)?.scrollIntoView({block:'nearest'}),250)
  }else void scroll(issue.field)
}
function asIssue(issue:{field:string;message:string}):Issue{
  const [kind,index,field]=issue.field.split('.')
  const aliases:Record<string,string>={optionIds:'options',maxChoices:'options',exclusiveOptions:'options',scoreMin:'score',scoreMax:'score'}
  const base={level:'错误' as const,message:issue.message,fix:'修正后重新检查'}
  if(kind==='questions')return {...base,question:draft.value.questions[Number(index)]?.id,field:aliases[field]||field||'title'}
  if(kind==='rules')return {...base,rule:draft.value.rules?.[Number(index)]?.id,field:'logic'}
  return {...base,field:kind||'name'}
}
watch(()=>props.serverIssue,issue=>{if(issue?.field)void fix(asIssue(issue))})
const checkedIssue=ref<Issue>(), verifying=ref(false)
const displayedIssues=computed(()=>checkedIssue.value?[checkedIssue.value,...issues.value]:issues.value)
async function check(){
  checking.value=true;checkedIssue.value=undefined
  if(issues.value.some(issue=>issue.level==='错误'))return
  verifying.value=true
  try{await questionnaireApi.validate(draft.value)}
  catch(e){const problem=e as QuestionnaireError;checkedIssue.value=asIssue({field:problem.field,message:problem.message})}
  finally{verifying.value=false}
}
if(props.initialIssue)void fix(props.initialIssue)
function preview(mode:'mobile'|'desktop'){
  if(issues.value.some(i=>i.level==='错误')){checkedIssue.value=undefined;checking.value=true;return}
  emit('preview',clone(draft.value),mode)
}
</script>
<template>
<section :inert="saving">
  <div class="page-title"><div><h1>问卷编辑器</h1><p>设置题目与作答逻辑，然后在移动端试答。</p></div><div class="inline"><el-button @click="emit('back')">返回</el-button><el-button :loading="verifying" @click="check">问卷检查</el-button><el-button @click="preview('desktop')">电脑端预览</el-button><el-button @click="preview('mobile')">移动端预览</el-button><el-button type="primary" :loading="saving" @click="emit('save',clone(draft))">保存问卷</el-button></div></div>
  <el-alert v-if="serverIssue" :title="serverIssue.message" type="error" :closable="false" class="spaced"/>
  <div class="inline editor-tools"><el-button @click="importing=true">从材料识别</el-button><el-button v-if="draft.sourceMaterial" @click="sourceOpen=true">查看原始材料</el-button><el-button @click="logic=true">整卷逻辑（{{draft.rules?.length??0}}）</el-button><span class="muted">可保存草稿，预览与发布前会检查完整性。</span></div>
  <div class="editor-grid">
    <section class="panel type-palette" data-field="add" :class="{'issue-focus':focus==='add'}"><h3>添加题型</h3><button v-for="type in types" :key="type" @click="add(type)"><span>＋</span>{{type}}</button></section>
    <section class="panel">
      <el-form label-position="top"><el-form-item label="问卷名称" data-field="name" :class="{'issue-focus':focus==='name'}"><el-input v-model="draft.name" placeholder="请输入问卷名称"/></el-form-item><el-form-item label="问卷说明"><el-input v-model="draft.description" type="textarea"/></el-form-item></el-form>
      <div class="section-title"><h3>问卷内容</h3><select v-if="draft.questions.length" class="question-locator" aria-label="定位编辑题目" @change="locateQuestion"><option value="">定位题目</option><option v-for="q in draft.questions" :key="q.id" :value="q.id">{{numbers.has(q.id)?'第 '+numbers.get(q.id)+' 题':'说明'}} · {{q.title||'未命名'}}</option></select></div>
      <el-empty v-if="!draft.questions.length" description="从左侧添加题目" :image-size="55"/>
      <button v-for="(q,i) in draft.questions" :id="'editor-question-'+q.id" :key="q.id" class="question-tile" :class="{selected:i===selected}" @click="selected=i"><span class="question-num">{{numbers.get(q.id)??'说明'}}</span><span><strong>{{q.title||'未命名题目'}}</strong><small>{{q.type}} · {{q.required?'必答':'选答'}}{{draft.rules?.some(r=>r.target===q.id||r.anchor===q.id)?' · 含逻辑':''}}</small></span></button>
    </section>
    <section class="panel">
      <h3>{{current&&numbers.has(current.id)?'第 '+numbers.get(current.id)+' 题属性':'题目属性'}}</h3>
      <template v-if="current">
        <el-form label-position="top">
          <el-form-item label="题型" data-field="type" :class="{'issue-focus':focus==='type'}"><select :value="current.type" aria-label="修改题型" @change="changeType(current,($event.target as HTMLSelectElement).value as Question['type'])"><option v-for="type in types" :key="type">{{type}}</option></select></el-form-item><el-form-item label="题目内容" data-field="title" :class="{'issue-focus':focus==='title'}"><el-input v-model="current.title" placeholder="请输入题目内容"/></el-form-item>
          <el-form-item v-if="current.type!=='说明文字'" label="必填" data-field="required" :class="{'issue-focus':focus==='required'}"><el-switch v-model="current.required"/></el-form-item>
          <div v-if="current.type==='评分题'" data-field="score" :class="{'issue-focus':focus==='score'}" class="two-columns">
            <el-form-item label="最低分"><el-input-number :model-value="current.scoreMin??1" :controls="false" @change="(v:number|undefined)=>current&&(current.scoreMin=v,current.optionIds=undefined)"/></el-form-item>
            <el-form-item label="最高分"><el-input-number :model-value="current.scoreMax??5" :controls="false" @change="(v:number|undefined)=>current&&(current.scoreMax=v,current.optionIds=undefined)"/></el-form-item>
          </div>
          <template v-if="hasOptions(current)">
            <div class="field-label" data-field="options" :class="{'issue-focus':focus==='options'}">选项</div>
            <div v-for="(_,i) in current.options" :key="i" class="inline option-row"><el-input v-model="current.options[i]" :aria-label="'选项 '+(i+1)"/><el-checkbox v-if="['单选题','多选题','下拉选择题'].includes(current.type)" :model-value="current.focusOptions?.includes(choices(current)[i].id)" @change="(v:unknown)=>markFocus(current,i,!!v)">重点关注</el-checkbox><el-button @click="removeOption(current,i)" aria-label="删除选项">−</el-button></div>
            <el-button link type="primary" @click="addOption(current)">添加选项</el-button>
            <template v-if="current.type==='多选题'">
              <el-form-item label="最多选择（留空表示不限）"><el-input-number v-model="current.maxChoices" :min="1" :max="current.options.length" :controls="false"/></el-form-item>
              <el-form-item label="互斥选项"><el-select v-model="current.exclusiveOptions" multiple clearable placeholder="与其他选项互斥"><el-option v-for="option in choices(current)" :key="option.id" :label="option.label" :value="option.id"/></el-select></el-form-item>
            </template>
          </template>
          <template v-if="current.type==='矩阵单选题'">
            <div class="field-label" data-field="rows" :class="{'issue-focus':focus==='rows'}">矩阵行</div>
            <div v-for="(_,i) in current.rows" :key="i" class="inline option-row"><el-input v-model="current.rows[i]" :aria-label="'矩阵行 '+(i+1)"/><el-button @click="current.rows.splice(i,1)" aria-label="删除矩阵行">−</el-button></div>
            <el-button link type="primary" @click="current.rows.push('')">添加矩阵行</el-button>
          </template>
        </el-form>
        <div class="editor-actions"><el-button size="small" :disabled="selected===0" @click="move(-1)">上移</el-button><el-button size="small" :disabled="selected===draft.questions.length-1" @click="move(1)">下移</el-button><el-button size="small" @click="copy">复制</el-button><el-button size="small" type="danger" plain @click="remove">删除</el-button></div>
      </template>
      <p v-else class="muted">选择一道题目后可编辑属性。</p>
    </section>
  </div>
  <el-dialog v-model="checking" title="问卷检查" width="min(720px,94vw)"><p v-if="verifying" class="muted">正在校验后端规则…</p><CheckList v-else :issues="displayedIssues" :survey="draft" @fix="fix"/></el-dialog>
  <el-dialog v-model="logic" title="整卷逻辑" width="min(920px,96vw)" @closed="focusedRule=''"><LogicPanel :survey="draft" :focused="focusedRule"/></el-dialog>
  <el-dialog v-model="sourceOpen" title="原始材料与识别记录" width="min(790px,94vw)"><h3>{{draft.sourceMaterial?.label}}</h3><pre class="recognition-source">{{draft.sourceMaterial?.text}}</pre><details><summary>识别时的待核对项</summary><pre class="recognition-source">{{draft.sourceMaterial?.note}}</pre></details></el-dialog>
  <QuestionImport v-if="importing" :initial-request="initialRequest" @close="importing=false" @apply="(questions,rules,replace,material)=>{draft.name=(replace||!draft.name)?(material.title||draft.name):draft.name;draft.description=(replace||!draft.description)?material.description:draft.description;draft.sourceMaterial=(!replace&&draft.sourceMaterial)?{...material,text:draft.sourceMaterial.text+'\n\n'+material.text,note:[draft.sourceMaterial.note,material.note].filter(Boolean).join('\n\n'),label:draft.sourceMaterial.label+' / '+material.label}:material;draft.questions=replace?questions:[...draft.questions,...questions];draft.rules=replace?rules:[...(draft.rules??[]),...rules];selected=replace?0:draft.questions.length-questions.length;importing=false}"/>
</section>
</template>
