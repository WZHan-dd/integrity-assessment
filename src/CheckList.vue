<script setup lang="ts">
import type {Issue} from './check'
import type {Survey} from './model'
defineProps<{issues:Issue[];survey:Survey}>()
const emit=defineEmits<{fix:[Issue]}>()
</script>
<template>
<div class="check-list">
  <el-alert v-if="!issues.length" title="检查通过，可以预览或发布。" type="success" :closable="false"/>
  <div v-for="(issue,i) in issues" :key="i" class="check-item">
    <div><el-tag :type="issue.level==='错误'?'danger':'info'">{{issue.level==='错误'?'必须修复':'优化建议'}}</el-tag>
    <strong>{{issue.question&&survey.questions.some(q=>q.id===issue.question)?'第 '+(survey.questions.findIndex(q=>q.id===issue.question)+1)+' 题 · ':''}}{{issue.message}}</strong>
    <p class="muted">{{issue.fix}}</p></div>
    <el-button link type="primary" @click="emit('fix',issue)">{{issue.level==='错误'?'立即修复':'查看建议'}}</el-button>
  </div>
</div>
</template>
