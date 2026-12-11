<script setup lang="ts">
import {onMounted,onUnmounted,ref,computed} from 'vue'
import {activityApi} from './activity-api'
const slug=location.pathname.split('/')[2]??''
const data=ref<Awaited<ReturnType<typeof activityApi.publicInfo>>>()
const error=ref(''), notice=ref(''), phone=ref(''), code=ref(''), challenge=ref(''), busy=ref(false), verified=ref(false)
const countdown=ref(0)
let timer:number|undefined
const valid= computed(()=>/^1[3-9]\d{9}$/.test(phone.value))
onMounted(async()=>{
  try{data.value=await activityApi.publicInfo(slug)}
  catch{error.value='活动未公开或链接无效。请联系调查发起方。'}
})
onUnmounted(()=>clearInterval(timer))
async function requestCode(){
  if(!valid.value||busy.value||countdown.value>0)return
  busy.value=true;error.value='';notice.value=''
  try{
    const result=await activityApi.requestVerification(slug,phone.value)
    challenge.value=result.challengeId;code.value=''
    countdown.value=result.retryAfterSeconds
    notice.value='如符合联调条件，验证码将发送到手机。未收到请稍后重试或联系发起方。'
    clearInterval(timer)
    timer=window.setInterval(()=>{if(--countdown.value<=0)clearInterval(timer)},1000)
  }catch(e){error.value=(e as Error).message}
  finally{busy.value=false}
}
async function verify(){
  if(!challenge.value||busy.value||!/^[0-9]{6}$/.test(code.value))return
  busy.value=true;error.value='';notice.value=''
  try{
    const result=await activityApi.verifyCode(slug,challenge.value,code.value)
    verified.value=result.verified
    if(!result.verified)error.value='验证未通过。请核对验证码，或在冷却后重新获取。'
  }catch(e){error.value=(e as Error).message}
  finally{busy.value=false}
}
</script>
<template>
<main class="external">
  <header class="external-brand"><span class="brand-mark">廉</span> 廉洁测评</header>
  <article class="panel external-panel">
    <template v-if="data">
      <h1>{{data.name}}</h1><el-tag>{{data.status}}</el-tag>
      <p class="muted spaced">开放时间 {{data.start.replace('T',' ')}} · 截止 {{data.end.replace('T',' ')}}（北京时间）</p>
      <el-alert v-if="verified" title="验证码核验成功。正式作答尚未开放，本次核验不会签发资格。" type="success" :closable="false"/>
      <template v-else-if="data.verificationEnabled">
        <el-alert class="spaced" type="info" :closable="false" title="此处仅用于已批准号码的验证码联调。正式作答尚未开放。"/>
        <el-form label-position="top" class="spaced" @submit.prevent="verify">
          <el-form-item label="测试手机号"><el-input v-model.trim="phone" inputmode="tel" maxlength="11" :disabled="busy" @input="challenge='';code=''"/></el-form-item>
          <el-form-item label="短信验证码"><div class="otp-row"><el-input v-model.trim="code" inputmode="numeric" autocomplete="one-time-code" maxlength="6" :disabled="!challenge"/><el-button :disabled="!valid||busy||countdown>0" @click="requestCode">{{countdown?countdown+' 秒后重试':'获取验证码'}}</el-button></div></el-form-item>
          <el-alert v-if="notice" :title="notice" type="info" :closable="false"/>
          <el-alert v-if="error" :title="error" type="error" :closable="false"/>
          <el-button type="primary" class="full" native-type="submit" :loading="busy" :disabled="!challenge||code.length!==6">核验验证码</el-button>
        </el-form>
      </template>
      <el-alert v-else class="spaced" type="info" :closable="false" title="此入口仅展示活动状态，正式作答尚未开放。"/>
    </template>
    <el-alert v-else-if="error" type="warning" :title="error" :closable="false"/>
    <p v-else class="muted">正在查询活动状态…</p>
  </article>
</main>
</template>
