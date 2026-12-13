<script setup lang="ts">
import {computed,h,ref,watch} from 'vue'
import {ElMessage,ElMessageBox} from 'element-plus'
import {emailPattern,phonePattern,uid,type Activity,type Delivery} from './model'
import {activityApi,type SendRequest,type SendPreview} from './activity-api'
import {renderMessage,smsLength,templatePresets,type Channel,type Template} from './messages'
const smsCanary=import.meta.env.DEV&&import.meta.env.VITE_SMS_CANARY==='true'
const canaryInviteEnabled=import.meta.env.VITE_SMS_CANARY_INVITE_ENABLED==='true'
const props=defineProps<{activity:Activity;templates:Template[];formalInvite:boolean;initialPhones?:string[]}>()
const emit=defineEmits<{close:[];deliver:[Delivery[]]}>()
const selected=ref<Channel[]>(props.activity.channels.filter((c):c is Channel=>c==='短信'))
const availableChannels=props.activity.channels.filter((c):c is Channel=>c==='短信')
const scope=ref(props.initialPhones?.length?'指定':'全部'), query=ref(''), group=ref(''), recipients=ref<string[]>([...(props.initialPhones??[])]), test=ref<Record<Channel,string>>({短信:'',邮件:''})
const defaults:Record<Channel,string>={短信:'您好，请参与「{活动名称}」：{公共问卷链接}',邮件:'诚邀您填写「{活动名称}」。请在 {截止时间} 前完成：{公共问卷链接}'}
const templatesForSend=computed(()=>[...props.templates,...templatePresets])
const chooseDefault=(c:Channel)=>templatesForSend.value.find(t=>t.channel===c&&t.purpose==='邀请')
const templateIds=ref<Record<Channel,string>>({短信:chooseDefault('短信')?.id??'',邮件:chooseDefault('邮件')?.id??''})
const bodies=ref<Record<Channel,string>>({短信:chooseDefault('短信')?.body??defaults.短信,邮件:chooseDefault('邮件')?.body??defaults.邮件})
const missing=computed(()=>people.value.filter(p=>selected.value.some(c=>c==='短信'?!phonePattern.test(p.phone):!emailPattern.test(p.email))))
const counts=computed(()=>({
  短信:new Set(people.value.filter(p=>phonePattern.test(p.phone)).map(p=>p.phone)).size,
  邮件:new Set(people.value.filter(p=>emailPattern.test(p.email)).map(p=>p.email)).size
}))
const total=computed(()=>selected.value.reduce((sum,c)=>sum+counts.value[c],0))
const reachable=computed(()=>people.value.filter(p=>selected.value.some(c=>c==='短信'?phonePattern.test(p.phone):emailPattern.test(p.email))).length)

const people=computed(()=>scope.value==='全部'?props.activity.people:props.activity.people.filter(p=>recipients.value.includes(p.phone)))
const groups=computed(()=>props.activity.groups??[...new Set(props.activity.people.map(p=>p.group).filter(Boolean))].sort())
const filtered=computed(()=>props.activity.people.filter(p=>(!group.value||(group.value==='__ungrouped__'?!p.group:p.group===group.value))
  &&[p.name,p.phone,p.email,p.group].some(v=>v.toLowerCase().includes(query.value.trim().toLowerCase()))))
function addFiltered(){recipients.value=[...new Set([...recipients.value,...filtered.value.map(p=>p.phone)])]}
function removeFiltered(){
  const remove=new Set(filtered.value.map(p=>p.phone))
  recipients.value=recipients.value.filter(p=>!remove.has(p))
}
const subject=ref(chooseDefault('邮件')?.subject??'')
function selectTemplate(c:Channel,e:Event){
  const id=(e.target as HTMLSelectElement).value
  const template=templatesForSend.value.find(t=>t.id===id)
  templateIds.value[c]=id;bodies.value[c]=template?.body??defaults[c]
  if(c==='邮件')subject.value=template?.subject??''
}
const pending=ref(false), serverPreview=ref<SendPreview>()
watch([selected,scope,recipients,bodies,subject],()=>{serverPreview.value=undefined},{deep:true})
let retryRequest:SendRequest|undefined
const makeRequest=(testOnly:boolean):SendRequest=>({
  requestId:uid(),channels:[...selected.value],scope:scope.value==='全部'?'ALL':'SELECTED',
  phones:[...recipients.value],bodies:{...bodies.value},test:{...test.value},subject:subject.value,testOnly
})
async function previewOnServer(){
  if(pending.value)return
  pending.value=true
  try{serverPreview.value=await activityApi.previewSend(props.activity.id,makeRequest(false))}
  catch(e){serverPreview.value=undefined;ElMessage.error((e as Error).message)}
  finally{pending.value=false}
}
async function send(testOnly:boolean){
  if(pending.value||(testOnly?smsCanary&&!canaryInviteEnabled:!props.formalInvite))return
  if(!selected.value.length||selected.value.some(c=>!bodies.value[c].trim())){ElMessage.warning('请选择渠道并填写消息内容');return}
  pending.value=true
  try{
    const fresh=makeRequest(testOnly)
    const fingerprint=(p:SendRequest)=>JSON.stringify({...p,requestId:''})
    const request=retryRequest&&fingerprint(retryRequest)===fingerprint(fresh)?retryRequest:fresh
    if(!testOnly){
      serverPreview.value=await activityApi.previewSend(props.activity.id,request)
      const count=serverPreview.value.channels.reduce((sum,c)=>sum+c.eligible,0)
      if(!count){ElMessage.warning('所选渠道没有有效接收地址');return}
      const mock=serverPreview.value.channels.every(c=>c.transport==='MOCK')
      const preview=serverPreview.value
      const description=h('div',[
        h('p','确认后立即提交任务。预计触达 '+preview.peopleCount+' 人，提交 '+count+' 条消息。'),
        ...preview.channels.map(c=>h('div',{class:'rule-text message-preview'},[
          h('strong',c.channel+' · '+c.eligible+' 条'),
          c.channel==='邮件'&&preview.subject?h('p','主题：'+preview.subject):null,
          h('p',c.content),
        ])),
      ])
      try{await ElMessageBox.confirm(description,mock?'确认正式群发（模拟）':'确认真实群发',
        {confirmButtonText:mock?'确认模拟群发':'确认真实发送',cancelButtonText:'返回检查'})}catch{return}
    }
    if(testOnly&&!(import.meta.env.DEV&&import.meta.env.VITE_SYNTHETIC_BALLOTS==='true')){
      const summary=request.channels.map(channel=>channel+'：'+request.test[channel].replace(/(\d{3})\d{4}(\d{4})/,'$1****$2')).join('，')
      try{await ElMessageBox.confirm('请核对试发地址。'+summary,'确认试发消息',{confirmButtonText:'确认试发',cancelButtonText:'取消'})}
      catch{return}
    }
    retryRequest=request
    const deliveries=await activityApi.send(props.activity.id,request)
    retryRequest=undefined
    emit('deliver',deliveries)
    if(!testOnly)emit('close')
  }catch(e){ElMessage.error((e as Error).message)}
  finally{pending.value=false}
}
</script>
<template>
<section class="panel spaced batch-compose"><div class="section-title"><h3>{{formalInvite?'准备发送邀请':'试发短信'}}</h3><el-button link @click="emit('close')">收起</el-button></div>
  <p v-if="formalInvite" class="muted">{{activity.name}} · 截止 {{activity.end.replace('T',' ')}}。预计触达 {{reachable}} 人、发送 {{total}} 条。</p>
  <el-form label-position="top" class="spaced" :inert="pending">
    <el-form-item v-if="formalInvite" label="发送渠道"><el-checkbox-group v-model="selected"><el-checkbox v-for="c in availableChannels" :key="c" :value="c">{{c}}</el-checkbox></el-checkbox-group></el-form-item>
    <el-form-item v-if="formalInvite" label="发送对象"><el-radio-group v-model="scope"><el-radio value="全部">全部调查对象</el-radio><el-radio value="指定">指定对象</el-radio></el-radio-group></el-form-item>
    <template v-if="scope==='指定'">
      <div class="inline">
        <el-input v-model="query" placeholder="搜索合作方、姓名、手机或邮箱"/>
        <select v-model="group" aria-label="按名单分组筛选"><option value="">全部分组</option><option value="__ungrouped__">未分组</option><option v-for="g in groups" :key="g">{{g}}</option></select>
        <el-button @click="addFiltered">选择筛选结果（{{filtered.length}}）</el-button>
        <el-button @click="removeFiltered">取消选中筛选结果</el-button>
        <el-button link @click="recipients=[]">清空选择</el-button>
        <span>已选 {{recipients.length}} 人</span>
      </div>
      <el-checkbox-group v-model="recipients" class="recipient-picker"><el-checkbox v-for="p in filtered" :key="p.phone" :value="p.phone">{{p.name}} · {{p.phone}} {{p.group}}</el-checkbox></el-checkbox-group>
    </template>
    <details v-if="formalInvite&&missing.length" class="spaced"><summary>缺少所选渠道联系方式（{{missing.length}} 人）</summary>
      <ul class="recipient-picker"><li v-for="p in missing" :key="p.phone">{{p.name}} · {{p.phone}} · {{selected.includes('邮件')&&!emailPattern.test(p.email)?'邮箱缺失或无效':'手机号无效'}}</li></ul>
    </details>
    <section v-for="c in selected" :key="c" class="panel spaced">
      <h3>{{c}}<template v-if="formalInvite"> · 预计 {{counts[c]}} 条</template> <span v-if="formalInvite&&people.length-counts[c]" class="required">（{{people.length-counts[c]}} 人{{c==='短信'?'手机号无效':'邮箱缺失或格式无效'}}）</span></h3>
      <el-form-item label="选择业务消息模板"><select :aria-label="c+'模板'" :value="templateIds[c]" @change="selectTemplate(c,$event)"><option value="">使用默认内容 / 自行编辑</option><option v-for="t in templatesForSend.filter(t=>t.channel===c)" :key="t.id" :value="t.id">{{t.name}}</option></select></el-form-item>
      <el-form-item v-if="c==='邮件'" label="邮件主题"><el-input v-model="subject" maxlength="250" :placeholder="activity.name"/></el-form-item><el-form-item label="本次消息内容"><el-input v-model="bodies[c]" type="textarea" :rows="2"/></el-form-item>
      <div class="rule-text message-preview"><strong v-if="c==='邮件'">{{renderMessage(subject||activity.name,activity)}}</strong><div>{{renderMessage(bodies[c],activity)}}</div></div>
      <p v-if="c==='短信'" class="muted">替换后 {{smsLength(renderMessage(bodies[c],activity)).characters}} 字，预计 {{smsLength(renderMessage(bodies[c],activity)).segments}} 条</p>
      <el-form-item :label="'试发手机号'" class="spaced"><el-input v-model.trim="test[c]" :placeholder="'试发手机号'"/></el-form-item>
    </section>
  </el-form>
  <p v-if="smsCanary&&!canaryInviteEnabled&&!formalInvite" class="muted">尚未授权本次邀请试发。</p>
  <div v-if="serverPreview" class="spaced" aria-label="发送预览"><h3>发送预览 · {{serverPreview.peopleCount}} 人</h3><div v-for="c in serverPreview.channels" :key="c.channel" class="rule-text"><strong>{{c.channel}} · {{c.eligible}} 条可发送，{{c.skipped}} 条跳过（{{c.transport==='MOCK'?'模拟':c.transport==='OFF'?'关闭':c.transport}}）</strong><p v-if="c.channel==='邮件'&&serverPreview.subject">{{serverPreview.subject}}</p><p>{{c.content}}</p></div></div><div class="wizard-footer"><el-button @click="emit('close')">取消</el-button><el-button v-if="formalInvite" :loading="pending" @click="previewOnServer">发送预览</el-button><el-button :disabled="pending||(smsCanary&&!canaryInviteEnabled)" @click="send(true)">试发短信</el-button><el-button v-if="formalInvite" type="primary" :disabled="!total||pending" @click="send(false)">确认发送邀请</el-button></div>
</section>
</template>
