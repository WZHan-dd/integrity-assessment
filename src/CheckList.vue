<script setup lang="ts">
import type {Issue} from './check'
import {questionNumbers,type Survey} from './model'
const props=defineProps<{issues:Issue[];survey:Survey}>()
function questionCaption(issue:Issue){
  if(issue.level==='待确认'&&issue.rule)return ''
  const question=props.survey.questions.find(q=>q.id===issue.question)
  if(!question)return ''
  const number=questionNumbers(props.survey.questions).get(question.id)
  return (number?'第 '+number+' 题':'说明文字')+'「'+(question.title||'未填写题干')+'」：'
}
const impact=(issue:Issue)=>issue.level!=='错误'
  ?'这条规则会改变哪些对象看到此题，也会影响此题的有效作答人数。'
  :({logic:'对象可能看不到应答题，或被带到错误的位置。',options:'对象可能无法选择有效答案，影响结果统计。',required:'对象可能在不应必答的题目上无法提交。'}[issue.field]??'请修正后再预览和发布。')
const emit=defineEmits<{fix:[Issue]}>()
</script>
<template>
<div class="check-list">
  <el-alert v-if="!issues.some(issue=>issue.level==='错误')" title="问卷检查通过。可继续试答或进入发布检查。" type="success" :closable="false"/>
  <div v-for="(issue,i) in issues" :key="i" class="check-item">
    <div><el-tag :type="issue.level==='错误'?'danger':'info'">{{issue.level==='错误'?'必须修复':issue.level}}</el-tag>
    <strong>{{questionCaption(issue)}}{{issue.message}}</strong>
    <p class="muted">{{impact(issue)}}</p><p>{{issue.fix}}</p></div>
    <el-button link type="primary" @click="emit('fix',issue)">{{issue.level==='错误'?'定位并修改':issue.field==='logic'?'查看并修改条件':'查看建议'}}</el-button>
  </div>
</div>
</template>
