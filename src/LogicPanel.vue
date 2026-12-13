<script setup lang="ts">
import {computed} from 'vue'
import {questionNumbers,choiceTypes,choices,uid,type Rule,type Survey} from './model'
import {describe} from './check'
const props=defineProps<{survey:Survey; focused?:string}>()
const rules=props.survey.rules!
const numbers=computed(()=>questionNumbers(props.survey.questions))
const label=(id:string)=>{
  const q=props.survey.questions.find(item=>item.id===id)
  return q?(numbers.value.get(id)??'说明')+'. '+(q.title||'未命名题目'):'已删除题目'
}
const options=(id:string)=>{const q=props.survey.questions.find(q=>q.id===id);return q?choices(q):[]}
function add(action:Rule['action']){
  rules.push({id:uid(),action,anchor:'',target:'',relation:'且',conditions:[{questionId:'',optionId:'',operator:'选择了'}]})
}
</script>
<template>
<div class="logic-panel">
  <p class="muted">进入题目之前判断显示条件。答题后先判断结束，再判断跳转，否则顺序作答。多条显示规则均需满足。隐藏或跳过的题目答案会清除。</p>
  <div class="inline spaced"><el-button v-for="action in (['显示','跳转','结束'] as const)" :key="action" @click="add(action)">添加{{action}}规则</el-button></div>
  <el-empty v-if="!rules.length" description="暂无逻辑规则" :image-size="55"/>
  <section v-for="(rule,i) in rules" :id="'rule-'+rule.id" :key="rule.id" class="panel spaced" :class="{ 'issue-focus':focused===rule.id }">
    <div class="section-title"><h3>{{i+1}}. {{rule.action}}逻辑</h3><el-button link type="danger" @click="rules.splice(i,1)">删除规则</el-button></div>
    <div class="logic-grid">
      <label v-if="rule.action!=='显示'">答完哪道题<select v-model="rule.anchor" aria-label="执行节点"><option value="">请选择</option><option v-if="rule.anchor&&!survey.questions.some(q=>q.id===rule.anchor)" :value="rule.anchor">已删除题目</option><option v-for="q in survey.questions.filter(q=>q.type!=='说明文字')" :key="q.id" :value="q.id">{{label(q.id)}}</option></select></label>
      <label v-if="rule.action!=='结束'">目标题目<select v-model="rule.target" aria-label="目标题目"><option value="">请选择</option><option v-if="rule.target&&!survey.questions.some(q=>q.id===rule.target)" :value="rule.target">已删除题目</option><option v-for="q in survey.questions" :key="q.id" :value="q.id">{{label(q.id)}}</option></select></label>
      <label>条件关系<select v-model="rule.relation" aria-label="条件关系"><option value="且">且（全部满足）</option><option value="或">或（任一满足）</option></select></label>
    </div>
    <div v-for="(c,j) in rule.conditions" :key="j" class="logic-grid condition-row">
      <select v-model="c.questionId" aria-label="来源题目" @change="c.optionId=''"><option value="">请选择来源题目</option><option v-if="c.questionId&&!survey.questions.some(q=>q.id===c.questionId)" :value="c.questionId">已删除题目</option><option v-for="q in survey.questions.filter(q=>choiceTypes.includes(q.type))" :key="q.id" :value="q.id">{{label(q.id)}}</option></select>
      <select v-model="c.operator" aria-label="判断方式"><option>选择了</option><option>未选择</option></select>
      <select v-model="c.optionId" aria-label="触发选项"><option value="">请选择触发选项</option><option v-if="c.optionId&&!options(c.questionId).some(o=>o.id===c.optionId)" :value="c.optionId">已删除选项</option><option v-for="o in options(c.questionId)" :key="o.id" :value="o.id">{{o.label}}</option></select>
      <el-button link type="danger" @click="rule.conditions.splice(j,1)">移除条件</el-button>
    </div>
    <el-button link type="primary" @click="rule.conditions.push({questionId:'',optionId:'',operator:'选择了'})">添加条件</el-button>
    <p class="rule-text">{{describe(rule,survey)}}</p>
  </section>
</div>
</template>
