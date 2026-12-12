<script setup lang="ts">
import {onMounted,onUnmounted,ref} from 'vue'
import {ElMessageBox} from 'element-plus'
import {callApi} from './questionnaire-api'
import type {Activity} from './model'

const props=defineProps<{activity:Activity}>()
const emit=defineEmits<{clear:[]}>()
const base=()=>'/admin-api/integrity/activities/'+encodeURIComponent(props.activity.id)+'/synthetic-results/'
const messages=ref<{phone:string;text:string}[]>([]), error=ref('')
let timer:number|undefined
async function refresh(){
  if(!props.activity.syntheticLab)return
  try{messages.value=await callApi(base()+'inbox');error.value=''}
  catch(e){error.value=(e as Error).message}
}
onMounted(()=>{void refresh();timer=window.setInterval(refresh,2500)})
onUnmounted(()=>clearInterval(timer))
async function clear(){
  try{await ElMessageBox.confirm('清除合成答卷、验证码和资格，并关闭测试链接？','清理测试数据',{type:'warning',confirmButtonText:'清理',cancelButtonText:'取消'})}
  catch{return}
  try{await callApi(base()+'fixture','DELETE');emit('clear')}
  catch(e){error.value=(e as Error).message}
}
</script>
<template>
  <section class="panel spaced">

      <p class="muted spaced">先在问卷中获取验证码，再查看本活动的模拟短信。</p>
      <div class="inline spaced"><el-button type="primary" tag="a" :href="'/s/'+activity.slug" target="_blank" rel="noopener">打开测试问卷</el-button><el-button @click="refresh">刷新短信</el-button><el-button type="danger" plain @click="clear">清理测试数据</el-button></div>
      <h3 class="spaced">模拟短信</h3>
      <el-table :data="messages" empty-text="请在测试问卷中先获取验证码"><el-table-column prop="phone" label="合成手机号" width="175"/><el-table-column prop="text" label="收到的验证码短信"/></el-table>
    <el-alert v-if="error" class="spaced" :title="error" type="error" :closable="false"/>
  </section>
</template>
