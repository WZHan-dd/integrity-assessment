<script setup lang="ts">
import {onMounted,onUnmounted,ref} from 'vue'
import {ElMessage,ElMessageBox} from 'element-plus'
import {callApi} from './questionnaire-api'
import type {Activity} from './model'

const props=defineProps<{activity:Activity}>()
const emit=defineEmits<{clear:[]}>()
const base=()=>'/admin-api/integrity/activities/'+encodeURIComponent(props.activity.id)+'/synthetic-results/'
const messages=ref<{phone:string;text:string;receivedAt:string}[]>([]), error=ref('')
let timer:number|undefined
async function refresh(){
  if(!props.activity.syntheticLab)return
  try{messages.value=await callApi(base()+'inbox');error.value=''}
  catch(e){error.value=(e as Error).message}
}
const code=(text:string)=>text.match(/(?:^|\D)(\d{6})(?!\d)/)?.[1]??''
const time=(value:string)=>new Date(value).toLocaleString('zh-CN',{timeZone:'Asia/Shanghai',hour12:false})
async function copyCode(text:string){
  try{await navigator.clipboard.writeText(code(text));ElMessage.success('验证码已复制')}
  catch{ElMessage.warning('无法访问剪贴板，请手动复制验证码')}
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
      <el-table :data="messages" empty-text="请在测试问卷中先获取验证码"><el-table-column prop="phone" label="合成手机号" width="175"/><el-table-column prop="text" label="短信内容"/><el-table-column label="验证码" width="105"><template #default="{row}"><strong>{{code(row.text)}}</strong><el-button link @click="copyCode(row.text)">复制</el-button></template></el-table-column><el-table-column label="接收时间" width="165"><template #default="{row}">{{time(row.receivedAt)}}</template></el-table-column></el-table>
    <el-alert v-if="error" class="spaced" :title="error" type="error" :closable="false"/>
  </section>
</template>
