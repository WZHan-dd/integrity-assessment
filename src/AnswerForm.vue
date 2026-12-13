<script setup lang="ts">
import {computed,nextTick,reactive,ref,useId,watch} from 'vue'
import {answerLabels,choices,pathFor,questionNumbers,upgrade,type Answer,type Question,type Survey} from './model'
const props=defineProps<{survey:Survey; preview?:boolean; busy?:boolean; stableIds?:boolean; serverIssue?:{field:string;message:string}}>()
const emit=defineEmits<{submit:[Record<string,Answer>]}>()
const definition=computed(()=>upgrade(props.survey))
const numbers=computed(()=>questionNumbers(definition.value.questions))
const answers=reactive<Record<string,Answer>>({})
const path=computed(()=>pathFor(definition.value,answers))
const invalid=ref(''),error=ref(''), root=ref<HTMLFormElement>()
const prefix=useId()
const fieldId=(id:string)=>prefix+'-'+id
async function locate(id:string,message:string){
  invalid.value=id;error.value=message
  await nextTick()
  const target=document.getElementById(fieldId(id))
  target?.scrollIntoView({block:'center'})
  target?.focus({preventScroll:true})
}
watch(()=>props.serverIssue,issue=>{
  if(issue&&path.value.questions.some(q=>q.id===issue.field))void locate(issue.field,issue.message)
})
const matrix=(id:string)=>(answers[id] as Record<string,string>)??{}
watch(path,({questions})=>{
  const ids=new Set(questions.map(q=>q.id))
  for(const id of Object.keys(answers))if(!ids.has(id))delete answers[id]
  if(invalid.value&&!ids.has(invalid.value)){invalid.value='';error.value=''}
},{flush:'sync'})
function update(q:Question,value:Answer){
  if(q.type==='多选题'&&Array.isArray(value)){
    const previous=(answers[q.id] as string[])??[]
    const added=value.find(id=>!previous.includes(id))
    if(added&&q.exclusiveOptions?.includes(added))value=[added]
    else if(added)value=value.filter(id=>!q.exclusiveOptions?.includes(id))
  }
  if(invalid.value===q.id){invalid.value='';error.value=''}
  answers[q.id]=value
}
async function submit(){
  if(props.busy)return
  const visible=path.value.questions
  const missing=visible.find(q=>{
    if(!q.required||q.type==='说明文字')return false
    const value=answers[q.id]
    if(q.type==='矩阵单选题')return q.rows.some(row=>!matrix(q.id)[row])
    return value===undefined||value===''||(typeof value==='string'&&!value.trim())||(Array.isArray(value)&&!value.length)
  })
  if(missing){
    await locate(missing.id,'请填写：'+missing.title)
    return
  }
  emit('submit',Object.fromEntries(visible.filter(q=>answers[q.id]!==undefined&&answers[q.id]!==''&&!(Array.isArray(answers[q.id])&&!(answers[q.id] as string[]).length)&&q.type!=='说明文字').map(q=>[q.id,props.stableIds?answers[q.id]:answerLabels(q,answers[q.id])])))
}
</script>
<template>
<form ref="root" class="answer-form continuous-form" @submit.prevent="submit">
  <h2>{{survey.name}}</h2><p v-if="survey.description" class="muted">{{survey.description}}</p>
  <section v-for="q in path.questions" :id="fieldId(q.id)" :key="q.id" tabindex="-1" class="question-answer" :class="{'answer-error':invalid===q.id}">
    <strong>{{q.type==='说明文字'?'':numbers.get(q.id)+'. '}}{{q.title}} <span v-if="q.required" class="required">*</span></strong>
    <template v-if="q.type==='矩阵单选题'">
      <div v-for="row in q.rows" :key="row" class="matrix"><span>{{row}}</span><el-radio-group :model-value="matrix(q.id)[row]" @update:model-value="(v:unknown)=>update(q,{...matrix(q.id),[row]:String(v)})"><el-radio v-for="option in q.options" :key="option" :value="option">{{option}}</el-radio></el-radio-group></div>
    </template>
    <el-radio-group v-else-if="q.type==='单选题'||q.type==='判断题'||q.type==='评分题'" :aria-label="q.title" :model-value="answers[q.id]" :class="q.type==='评分题'?'score-options':'answer-options'" @update:model-value="(v:unknown)=>update(q,String(v))"><el-radio v-for="o in choices(q)" :key="o.id" :value="o.id">{{o.label}}</el-radio></el-radio-group>
    <template v-else-if="q.type==='多选题'">
      <small v-if="q.maxChoices||q.exclusiveOptions?.length" class="muted">{{q.maxChoices?'最多选 '+q.maxChoices+' 项。':''}}{{q.exclusiveOptions?.length?'标记为互斥的选项单独选择。':''}}</small>
      <el-checkbox-group :aria-label="q.title" :model-value="(answers[q.id] as string[])??[]" :max="q.exclusiveOptions?.length?undefined:q.maxChoices" class="answer-options" @update:model-value="(v:unknown[])=>{const values=v.map(String);if(values.length<=(q.maxChoices??q.options.length)||values.some(id=>q.exclusiveOptions?.includes(id)))update(q,values)}"><el-checkbox v-for="o in choices(q)" :key="o.id" :value="o.id">{{o.label}}{{q.exclusiveOptions?.includes(o.id)?'（互斥）':''}}</el-checkbox></el-checkbox-group>
    </template>
    <el-select v-else-if="q.type==='下拉选择题'" :model-value="answers[q.id]" placeholder="请选择" @update:model-value="(v:unknown)=>update(q,String(v))"><el-option v-for="o in choices(q)" :key="o.id" :label="o.label" :value="o.id"/></el-select>
    <el-input v-else-if="q.type!=='说明文字'" :model-value="String(answers[q.id]??'')" :aria-label="q.title" :type="q.type==='多行文本'?'textarea':q.type==='数字题'?'number':'text'" :autosize="q.type==='多行文本'" maxlength="1000" placeholder="请输入" @update:model-value="(v:string)=>update(q,v)"/>
    <p v-if="invalid===q.id" class="required" role="alert">{{error}}</p>
  </section>
  <p v-if="path.ended" class="muted spaced">根据当前答案，本次问卷填写到此结束。</p>
  <div class="answer-nav spaced"><el-button class="full" type="primary" native-type="submit" :loading="busy">{{preview?'完成试答':'提交答卷'}}</el-button></div>
</form>
</template>
