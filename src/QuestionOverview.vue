<script setup lang="ts">
import {computed,useId} from 'vue'
import {describe} from './check'
import {choices,choiceTypes,questionNumbers,upgrade,type Survey} from './model'

const props=defineProps<{survey:Survey}>()
const survey=computed(()=>upgrade(props.survey))
const numbers=computed(()=>questionNumbers(survey.value.questions))
const prefix=useId()
const target=(id:string)=>prefix+'-'+id
const ruleNotes=computed(()=>{
  const notes=new Map<string,string[]>()
  for(const rule of survey.value.rules??[]){
    const id=rule.action==='显示'?rule.target:rule.anchor
    const list=notes.get(id)??[]
    list.push(describe(rule,survey.value))
    notes.set(id,list)
  }
  return notes
})
function locate(event:Event){
  const input=event.target as HTMLSelectElement
  const article=document.getElementById(target(input.value))
  article?.focus({preventScroll:true})
  article?.scrollIntoView({block:'start'})
  input.value=''
}
</script>

<template>
  <div class="question-overview">
    <p v-if="survey.description" class="survey-description muted">{{survey.description}}</p>
    <div v-if="survey.questions.length" class="inline spaced">
      <span class="muted">共 {{numbers.size}} 道题</span>
      <select class="question-locator" aria-label="定位问卷题目" @change="locate">
        <option value="">定位题目</option>
        <option v-for="q in survey.questions" :key="q.id" :value="q.id">
          {{numbers.has(q.id)?'第 '+numbers.get(q.id)+' 题':'说明'}} · {{q.title||'未命名'}}
        </option>
      </select>
    </div>
    <el-empty v-else description="暂无题目" :image-size="55"/>
    <article v-for="q in survey.questions" :id="target(q.id)" :key="q.id" class="question-overview-item" tabindex="-1">
      <h3>{{numbers.has(q.id)?numbers.get(q.id)+'. ':''}}{{q.title||'未命名'}}</h3>
      <p class="muted">{{q.type}}{{numbers.has(q.id)?(q.required?' · 必答':' · 选答'):''}}</p>
      <p v-if="q.type==='矩阵单选题'&&q.rows.length">评价维度：{{q.rows.join('、')}}</p>
      <ul v-if="choiceTypes.includes(q.type)||q.type==='矩阵单选题'" class="question-overview-options">
        <li v-for="option in choices(q)" :key="option.id">{{option.label}}</li>
      </ul>
      <ul v-if="ruleNotes.has(q.id)" class="rule-text question-overview-options">
        <li v-for="(note,index) in ruleNotes.get(q.id)" :key="index">{{note}}</li>
      </ul>
    </article>
  </div>
</template>
