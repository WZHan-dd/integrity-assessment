<script setup lang="ts">
import {onMounted,onUnmounted,ref} from 'vue'
import {ElMessageBox} from 'element-plus'
import {callApi} from './questionnaire-api'
import type {Activity} from './model'

const props=defineProps<{activity:Activity}>()
const emit=defineEmits<{clear:[]}>()
const created=ref<Activity>()
const delay=ref(0),minutes=ref(480)
const base=()=>'/admin-api/integrity/activities/'+encodeURIComponent(props.activity.id)+'/synthetic-results/'
const messages=ref<{phone:string;text:string}[]>([]), error=ref(''), busy=ref(false)
let timer:number|undefined
async function refresh(){
  if(!props.activity.syntheticLab)return
  try{messages.value=await callApi(base()+'inbox');error.value=''}
  catch(e){error.value=(e as Error).message}
}
onMounted(()=>{void refresh();timer=window.setInterval(refresh,2500)})
onUnmounted(()=>clearInterval(timer))
async function create(){
  if(busy.value)return
  busy.value=true;error.value=''
  try{created.value=await callApi<Activity>(base()+'run','POST',{delay:delay.value,minutes:minutes.value})}
  catch(e){error.value=(e as Error).message}
  finally{busy.value=false}
}
async function clear(){
  try{await ElMessageBox.confirm('清除合成答卷、验证码和资格，并关闭测试链接？','清理测试数据',{type:'warning',confirmButtonText:'清理',cancelButtonText:'取消'})}
  catch{return}
  try{await callApi(base()+'fixture','DELETE');emit('clear')}
  catch(e){error.value=(e as Error).message}
}
</script>
<template>
  <section class="panel spaced">
    <h2>全流程测试</h2>
    <p v-if="!activity.syntheticLab" class="muted spaced">用当前已保存问卷生成独立测试活动及 500 人合成名单。测试使用 Mock 通道，原活动配置保持不变。</p>
    <div v-if="!activity.syntheticLab" class="inline spaced"><label>开始延迟（秒） <el-input-number v-model="delay" :min="0" :max="180"/></label><label>持续时间（分钟） <el-input-number v-model="minutes" :min="1" :max="480"/></label></div>
    <el-button v-if="!activity.syntheticLab" class="spaced" :loading="busy" type="primary" @click="create">生成全流程测试活动</el-button>
    <el-button v-if="created" class="spaced" type="success" tag="a" :href="'/?activity='+created.id" target="_blank" rel="noopener">打开测试工作中心</el-button>
    <template v-else>
      <p class="muted spaced">使用 19960000001、19960000002 或 19960000003 获取验证码。收件箱仅显示当前测试活动尚有效的验证码。</p>
      <div class="inline spaced"><el-button type="primary" tag="a" :href="'/s/'+activity.slug" target="_blank" rel="noopener">打开测试问卷</el-button><el-button @click="refresh">刷新 Mock 短信收件箱</el-button><el-button type="danger" plain @click="clear">清理测试数据</el-button></div>
      <h3 class="spaced">Mock 短信收件箱</h3>
      <el-table :data="messages" empty-text="请在测试问卷中先获取验证码"><el-table-column prop="phone" label="合成手机号" width="175"/><el-table-column prop="text" label="收到的验证码短信"/></el-table>
    </template>
    <el-alert v-if="error" class="spaced" :title="error" type="error" :closable="false"/>
  </section>
</template>
