<script setup lang="ts">
import {onMounted,ref} from 'vue'
import {activityApi} from './activity-api'
const data=ref<Awaited<ReturnType<typeof activityApi.publicInfo>>>()
const error=ref('')
onMounted(async()=>{
  try{data.value=await activityApi.publicInfo(location.pathname.split('/')[2]??'')}
  catch{error.value='活动未公开或链接无效。请联系调查发起方。'}
})
</script>
<template>
<main class="external">
  <header class="external-brand"><span class="brand-mark">廉</span> 廉洁测评</header>
  <article class="panel external-panel">
    <template v-if="data">
      <h1>{{data.name}}</h1><el-tag>{{data.status}}</el-tag>
      <p class="muted spaced">开放时间 {{data.start.replace('T',' ')}} · 截止 {{data.end.replace('T',' ')}}（北京时间）</p>
      <el-alert class="spaced" type="info" :closable="false" title="此入口仅展示活动状态，正式作答尚未开放。"/>
    </template>
    <el-alert v-else-if="error" type="warning" :title="error" :closable="false"/>
    <p v-else class="muted">正在查询活动状态…</p>
  </article>
</main>
</template>
