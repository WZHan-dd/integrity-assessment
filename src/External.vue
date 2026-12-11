<script setup lang="ts">
import {computed,watch,onMounted,onUnmounted,ref,nextTick} from 'vue'
import AnswerForm from './AnswerForm.vue'
import {read,submitMock,recordMockOtp,markVerified} from './mock'
import {status,phonePattern,uid,type Answer} from './model'
const id=location.pathname.split('/')[2]
const getActivity=()=>read().activities.find(a=>a.id===id)
const activity=ref(getActivity()), now=ref(Date.now())
const state=computed(()=>{void now.value;return activity.value?status(activity.value):'链接无效'})
const phone=ref(''), otp=ref(''), error=ref(''), submitError=ref(''), step=ref<'verify'|'answer'|'success'>('verify')
const expires=ref(0), resendAt=ref(0), demoCode=ref(''), busy=ref(false), attempts=ref(0), showTest=ref(false)
const fault=ref('正常'), uncertain=ref(false)
watch(submitError,async message=>{if(message){await nextTick();document.querySelector('.submit-feedback')?.scrollIntoView({block:'nearest'})}})
const resendIn=computed(()=>Math.max(0,Math.ceil((resendAt.value-now.value)/1000)))
const duration=computed(()=>Math.max(1,Math.ceil((activity.value?.snapshot?.questions.length??0)*0.4)))
const attempt=uid()
const receipts=()=>read().receipts.some(r=>r.key===attempt&&r.activityId===id)
const wait=(ms=400)=>new Promise(resolve=>setTimeout(resolve,ms))
function refresh(){activity.value=getActivity();now.value=Date.now()}
let timer:number
onMounted(()=>{timer=window.setInterval(()=>now.value=Date.now(),1000);window.addEventListener('storage',refresh)})
onUnmounted(()=>{clearInterval(timer);window.removeEventListener('storage',refresh)})
function generalMessage(){
  refresh()
  return state.value==='进行中'?'当前无法获取作答资格。请核对受邀时使用的手机号，或联系调查发起方。':state.value==='未开始'?'调查尚未开始，请在开放后重试。':'调查已经截止或暂不可用。'
}
function resetCode(){otp.value='';demoCode.value='';expires.value=0;attempts.value=0;error.value=''}
async function send(){
  if(busy.value)return
  error.value=''
  if(!phonePattern.test(phone.value)){error.value='请输入 11 位有效手机号。';return}
  if(resendIn.value){error.value='获取过于频繁，请在倒计时结束后重试。';return}
  busy.value=true
  await wait()
  try{
    if(fault.value==='验证码发送失败'){fault.value='正常';error.value='验证码暂未发出，请稍后再试。';return}
    recordMockOtp(id,phone.value)
    demoCode.value='246810'
    expires.value=Date.now()+(activity.value?.otpMinutes??read().settings.minutes)*60000
    resendAt.value=Date.now()+30_000
    now.value=Date.now()
    otp.value='';attempts.value=0
    await nextTick()
    document.querySelector<HTMLInputElement>('[autocomplete="one-time-code"]')?.focus()
  }catch{error.value=generalMessage()}
  finally{busy.value=false}
}
async function verify(){
  if(busy.value)return
  error.value=''
  if(!demoCode.value){await send();return}
  if(Date.now()>=expires.value){error.value='验证码已过期，请重新获取。';return}
  if(otp.value!==demoCode.value){
    attempts.value++
    if(attempts.value>=5){expires.value=0;error.value='验证次数已达上限，请重新获取验证码。'}
    else error.value='验证码错误，请核对短信中的 6 位数字。'
    return
  }
  try{markVerified(id,phone.value);step.value='answer';window.scrollTo(0,0)}
  catch{error.value=generalMessage()}
}
async function submit(answers:Record<string,Answer>){
  if(busy.value)return
  busy.value=true;submitError.value=''
  try{
    await wait()
    if(uncertain.value&&receipts()){step.value='success';window.scrollTo(0,0);return}
    if(fault.value==='网络请求失败'){fault.value='正常';submitError.value='网络连接失败，当前答案已保留。检查网络后点击「提交答卷」重试。';return}
    submitMock(id,phone.value,answers,attempt)
    if(fault.value==='提交超时'){
      fault.value='正常';uncertain.value=true
      submitError.value='暂未收到提交确认。请点击「确认提交状态」，系统会核对本次提交。';return
    }
    step.value='success';window.scrollTo(0,0)
  }catch{submitError.value='作答资格已失效或活动已结束。若需要帮助，请联系调查发起方。'}
  finally{busy.value=false}
}
async function reconcile(){
  if(busy.value)return
  busy.value=true
  await wait()
  if(receipts()){step.value='success';window.scrollTo(0,0)}
  else{uncertain.value=false;submitError.value='未查到提交记录，可重新提交当前答案。'}
  busy.value=false
}
</script>
<template>
<main class="external">
  <header class="external-brand"><span class="brand-mark">廉</span> 廉洁测评</header>
  <article class="panel external-panel">
    <template v-if="step==='success'"><div class="success-mark">✓</div><h1>答卷提交成功</h1><p>感谢您参与本次廉洁测评。</p></template>
    <template v-else-if="state!=='进行中'&&step==='verify'"><h1>{{activity?.name??'问卷链接'}}</h1><el-alert :title="state==='未开始'?'调查尚未开始，请在开放后重试。':state==='草稿'?'活动尚未发布。':state==='链接无效'?'链接无效，请联系调查发起方。':'调查已截止，感谢您的关注。'" type="warning" :closable="false"/><p v-if="activity" class="muted spaced">开放时间 {{activity.start.replace('T',' ')}} · 截止 {{activity.end.replace('T',' ')}}</p></template>
    <template v-else-if="step==='verify'">
      <h1>{{activity?.name}}</h1>
      <p class="muted">{{activity?.description||activity?.snapshot?.description||'本调查用于了解合作过程中的廉洁情况。'}}</p>
      <p v-if="activity" class="external-facts"><span>约 {{duration}} 分钟</span><span>截止 {{activity.end.replace('T',' ')}}</span></p>
      <p class="muted">手机号用于验证作答资格，结果页以匿名答卷展示。请避免在答案中填写可识别身份的信息。</p>
      <el-form label-position="top" @submit.prevent="verify">
        <el-form-item label="手机号"><el-input v-model.trim="phone" inputmode="tel" autocomplete="tel" placeholder="请输入手机号" :disabled="busy" @input="resetCode"/></el-form-item>
        <el-form-item label="短信验证码"><div class="otp-row"><el-input v-model="otp" inputmode="numeric" autocomplete="one-time-code" maxlength="6" placeholder="请输入6位验证码" :disabled="!demoCode||busy"/><el-button :disabled="!!resendIn||busy" @click="send">{{resendIn?resendIn+' 秒后重发':demoCode?'重新获取':'获取验证码'}}</el-button></div></el-form-item>
        <el-alert v-if="error" :title="error" type="error" :closable="false"/>
        <p v-if="demoCode" class="muted spaced">演示验证码：{{demoCode}}</p>
        <el-button class="full" type="primary" native-type="submit" :disabled="!demoCode" :loading="busy">验证并开始作答</el-button>
      </el-form>
    </template>
    <template v-else-if="activity?.snapshot">
      <div :inert="uncertain"><AnswerForm :survey="activity.snapshot" :busy="busy||uncertain" @submit="submit"/></div>
      <el-alert v-if="submitError" :title="submitError" type="warning" :closable="false" class="submit-feedback spaced"/>
      <el-button v-if="uncertain" type="primary" class="full" :loading="busy" @click="reconcile">确认提交状态</el-button>
    </template>
  </article>
  <details v-if="step!=='success'" class="external-test" @toggle="(event:Event)=>showTest=(event.target as HTMLDetailsElement).open">
    <summary>本地演示选项</summary>
    <div v-if="showTest" class="inline spaced"><select v-model="fault" aria-label="模拟异常"><option>正常</option><option>验证码发送失败</option><option>网络请求失败</option><option>提交超时</option></select><el-button v-if="step==='verify'" size="small" @click="resendAt=0;expires=0">模拟验证码过期</el-button></div>
  </details>
</main>
</template>
