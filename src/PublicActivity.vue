<script setup lang="ts">
import {onMounted,onUnmounted,ref,computed} from 'vue'
import {activityApi} from './activity-api'
import {callApi,QuestionnaireError} from './questionnaire-api'
import AnswerForm from './AnswerForm.vue'
import type {Answer,Survey} from './model'
const localFixture=import.meta.env.DEV
const successCaption=import.meta.env.DEV?'感谢参与。本次仅为合成数据测试。':''
const fixtureNotice=import.meta.env.DEV?'隔离测试问卷 · 请勿填写真实人员或业务信息':''
const fixtureVerificationNotice=import.meta.env.DEV?'测试问卷，请使用测试手机号。':''
const slug=location.pathname.split('/')[2]??''
const ballotRoute='/public-api/integrity/activities/'+encodeURIComponent(slug)+'/ballot'
const data=ref<Awaited<ReturnType<typeof activityApi.publicInfo>>>()
const error=ref(''), notice=ref(''), phone=ref(''), code=ref(''), challenge=ref(''), busy=ref(false), verified=ref(false)
const countdown=ref(0)
const serverIssue=ref<{field:string;message:string}>()
const closed=ref(false)
const synthetic=ref(false), ticket=ref(''), survey=ref<Survey>(), submitted=ref(false)
const syntheticRoute=import.meta.env.DEV?'/public-api/integrity/activities/'+encodeURIComponent(slug)+'/synthetic/':''
let timer:number|undefined
const valid= computed(()=>/^1[3-9]\d{9}$/.test(phone.value))
let statusTimer:number|undefined
async function refreshStatus(){
  try{
    data.value=await activityApi.publicInfo(slug)
    if(import.meta.env.DEV)
      synthetic.value=data.value.verificationEnabled===true&&(await callApi<{available:boolean}>(syntheticRoute+'status').catch(()=>null))?.available===true
  }catch(e){
    if(e instanceof QuestionnaireError&&e.status===404){closed.value=true;data.value=undefined;synthetic.value=false}
    if(!data.value)error.value='活动未公开或链接无效。请联系调查发起方。'
  }
}
async function restoreBallot(){
  const session=await callApi<{completed:boolean;survey?:Survey}>(ballotRoute)
  submitted.value=session.completed
  survey.value=session.survey?{...session.survey,name:data.value?.name||session.survey.name,description:data.value?.description??session.survey.description}:undefined
}
onMounted(()=>{
  void refreshStatus().then(async()=>{
    if(data.value&&!synthetic.value){
      try{await restoreBallot()}catch{/* New visitors authenticate on the same page. */}
    }
  })
  statusTimer=window.setInterval(()=>{if(!submitted.value)void refreshStatus()},4000)
})
onUnmounted(()=>{clearInterval(timer);clearInterval(statusTimer)})
async function requestCode(){
  if(busy.value||countdown.value>0)return
  if(!valid.value){error.value='请输入正确的 11 位手机号';return}
  busy.value=true;error.value='';notice.value=''
  try{
    const result=await activityApi.requestVerification(slug,phone.value)
    challenge.value=result.challengeId;code.value=''
    countdown.value=result.retryAfterSeconds
    notice.value='请求已提交。请查看手机短信，未收到请稍后重试。'
    if(import.meta.env.DEV&&synthetic.value){
      notice.value='正在发送验证码…'
      for(let attempt=0;attempt<12;attempt++){
        const status=await callApi<{state:string}>(syntheticRoute+'otp-state?challenge='+encodeURIComponent(challenge.value))
        if(status.state==='ACTIVE'){notice.value='验证码已发送，请在模拟短信中查看。';break}
        if(status.state!=='PENDING'){notice.value='';error.value='发送验证码失败，请稍后重新获取。';break}
        await new Promise(resolve=>setTimeout(resolve,300))
      }
      if(notice.value==='正在发送验证码…')notice.value='尚未确认发送，请稍后查看模拟短信。'
    }
    clearInterval(timer)
    timer=window.setInterval(()=>{if(--countdown.value<=0)clearInterval(timer)},1000)
  }catch(e){error.value=(e as Error).message}
  finally{busy.value=false}
}
async function verify(){
  if(!challenge.value||busy.value||!/^[0-9]{6}$/.test(code.value))return
  busy.value=true;error.value='';notice.value=''
  try{
    if(import.meta.env.DEV&&synthetic.value){
      const result=await callApi<{ticket:string;survey:Survey}>(syntheticRoute+'qualify','POST',{challengeId:challenge.value,code:code.value})
      ticket.value=result.ticket;survey.value=result.survey;phone.value='';code.value='';challenge.value=''
      return
    }
    const result=await activityApi.verifyCode(slug,challenge.value,code.value)
    if(result.verified&&data.value?.submissionsEnabled){
      await restoreBallot()
      phone.value='';code.value='';challenge.value=''
    }else verified.value=result.verified
    if(!result.verified)error.value='验证未通过。请核对验证码，或在冷却后重新获取。'
  }catch(e){error.value=(e as Error).message}
  finally{busy.value=false}
}
async function submit(answers:Record<string,Answer>){
  if(busy.value||!survey.value)return
  busy.value=true;error.value='';serverIssue.value=undefined
  try{
    if(import.meta.env.DEV&&synthetic.value)await callApi(syntheticRoute+'submit','POST',{ticket:ticket.value,answers})
    else await callApi(ballotRoute,'POST',{answers})
    ticket.value='';survey.value=undefined;submitted.value=true
  }catch(e){
    if(e instanceof QuestionnaireError&&e.field&&survey.value?.questions.some(q=>q.id===e.field))
      serverIssue.value={field:e.field,message:e.message}
    else if(!synthetic.value&&e instanceof QuestionnaireError&&e.field==='session'){
      survey.value=undefined
      error.value=e.message
    }else error.value=(e as Error).message+(e instanceof QuestionnaireError&&e.status===0?'。连接恢复后可留在此页重试。':'')
  }
  finally{busy.value=false}
}
</script>
<template>
<main class="external">

  <article class="panel external-panel">
    <el-result v-if="submitted" icon="success" title="提交成功" :sub-title="synthetic?successCaption:data?.successMessage||'感谢参与本次调研。'"/>
    <template v-else-if="survey">
      <el-alert v-if="synthetic" :title="fixtureNotice" type="warning" :closable="false"/>
      <el-alert v-if="error" :title="error" type="error" role="alert" :closable="false"/>
      <el-alert v-if="closed||data?.status==='已结束'||data?.status==='已归档'" title="活动已结束，系统停止接收答卷。" type="warning" :closable="false"/>
      <p v-if="!synthetic&&data?.organizer" class="muted">{{data.organizer}}</p>
      <p v-if="!synthetic" class="muted">请勿在答案中填写姓名、手机号或可识别身份的信息。</p>
      <AnswerForm :survey="survey" stable-ids :busy="busy" :server-issue="serverIssue" @submit="submit"/>
    </template>
    <template v-else-if="data">
      <h1>{{data.name}}</h1><p v-if="data.organizer" class="muted">{{data.organizer}}</p><p v-if="data.description" class="survey-description">{{data.description}}</p>
      <p class="muted spaced">截止时间 {{data.end.replace('T',' ')}}（北京时间）</p>
      <el-alert v-if="verified" title="手机号验证通过。本活动暂未开放答卷填写。" type="success" :closable="false"/>
      <template v-else-if="data.verificationEnabled">
        <el-alert class="spaced" type="info" :closable="false" :title="localFixture&&synthetic ? fixtureVerificationNotice : '请使用收到邀请时登记的手机号。'"/>
        <el-form label-position="top" class="spaced" @submit.prevent="verify">
          <el-form-item :label="localFixture&&synthetic?'测试手机号':'手机号'"><el-input v-model.trim="phone" inputmode="tel" maxlength="11" :disabled="busy" @input="challenge='';code=''"/></el-form-item>
          <el-form-item label="短信验证码"><div class="otp-row"><el-input v-model.trim="code" inputmode="numeric" autocomplete="one-time-code" maxlength="6" :disabled="!challenge"/><el-button :disabled="busy||countdown>0" @click="requestCode">{{countdown?countdown+' 秒后重试':'获取验证码'}}</el-button></div></el-form-item>
          <el-alert v-if="notice" :title="notice" type="info" :closable="false"/>
          <el-alert v-if="error" :title="error" type="error" :closable="false"/>
          <el-button type="primary" class="full" native-type="submit" :loading="busy" :disabled="!challenge||code.length!==6">核验验证码</el-button>
        </el-form>
      </template>
      <el-alert v-else class="spaced" type="info" :closable="false" :title="data.status==='未开始'?'调查尚未开始，请于开放时间返回。':data.status==='已结束'||data.status==='已归档'?'调查已结束，停止接收答卷。':'调查暂未开放作答，请联系调查发起方。'"/>
    </template>
    <el-alert v-else-if="error" type="warning" :title="error" :closable="false"/>
    <p v-else class="muted">正在查询活动状态…</p>
  </article>
</main>
</template>
