<script setup lang="ts">
import {computed,ref} from 'vue'
import {ElMessage,ElMessageBox} from 'element-plus'
import {emailPattern,phonePattern,uid,type Activity,type Delivery} from './model'
import {activityApi,type SendRequest,type SendPreview} from './activity-api'
import {channels,renderMessage,type Channel,type Template} from './messages'
const props=defineProps<{activity:Activity;templates:Template[]}>()
const emit=defineEmits<{close:[];deliver:[Delivery[]]}>()
const selected=ref<Channel[]>(props.activity.channels.filter(c=>channels.includes(c as Channel)) as Channel[])
const scope=ref('全部'), query=ref(''), recipients=ref<string[]>([]), test=ref<Record<Channel,string>>({短信:'',邮件:''})
const defaults:Record<Channel,string>={短信:'您好，请参与「{活动名称}」：{公共问卷链接}',邮件:'诚邀您填写「{活动名称}」。请在 {截止时间} 前完成：{公共问卷链接}'}
const chooseDefault=(c:Channel)=>props.templates.find(t=>t.channel===c&&t.purpose==='邀请')
const templateIds=ref<Record<Channel,string>>({短信:chooseDefault('短信')?.id??'',邮件:chooseDefault('邮件')?.id??''})
const bodies=ref<Record<Channel,string>>({短信:chooseDefault('短信')?.body??defaults.短信,邮件:chooseDefault('邮件')?.body??defaults.邮件})
const counts=computed(()=>({
  短信:people.value.filter(p=>phonePattern.test(p.phone)).length,
  邮件:people.value.filter(p=>emailPattern.test(p.email)).length
}))
const total=computed(()=>selected.value.reduce((sum,c)=>sum+counts.value[c],0))
const reachable=computed(()=>people.value.filter(p=>selected.value.some(c=>c==='短信'?phonePattern.test(p.phone):emailPattern.test(p.email))).length)

const people=computed(()=>scope.value==='全部'?props.activity.people:props.activity.people.filter(p=>recipients.value.includes(p.phone)))
const filtered=computed(()=>props.activity.people.filter(p=>(p.name+p.phone+p.email).includes(query.value)))
function selectTemplate(c:Channel,e:Event){const id=(e.target as HTMLSelectElement).value;templateIds.value[c]=id;bodies.value[c]=props.templates.find(t=>t.id===id)?.body??defaults[c]}
const subject=ref('')
const pending=ref(false), serverPreview=ref<SendPreview>()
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
  if(pending.value)return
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
      try{await ElMessageBox.confirm('预计提交 '+count+' 条消息。'+(mock?'所有选中渠道均为模拟。':'本批次可能产生真实外发，请核对已批准的收件人。'),
        mock?'确认正式群发（模拟）':'确认真实群发',{confirmButtonText:mock?'确认模拟群发':'确认真实发送',cancelButtonText:'返回检查'})}catch{return}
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
<section class="panel spaced batch-compose"><div class="section-title"><h3>准备群发</h3><el-button link @click="emit('close')">收起群发</el-button></div>
  <p class="muted">{{activity.name}} · 截止 {{activity.end.replace('T',' ')}}。预计触达 {{reachable}} 人、发送 {{total}} 条。</p>
  <el-form label-position="top" class="spaced">
    <el-form-item label="发送渠道"><el-checkbox-group v-model="selected"><el-checkbox v-for="c in channels" :key="c" :value="c">{{c}}</el-checkbox></el-checkbox-group></el-form-item>
    <el-form-item label="发送对象"><el-radio-group v-model="scope"><el-radio value="全部">全部调查对象</el-radio><el-radio value="指定">指定对象</el-radio></el-radio-group></el-form-item>
    <template v-if="scope==='指定'"><el-input v-model="query" placeholder="搜索并选择调查对象"/><el-checkbox-group v-model="recipients" class="recipient-picker"><el-checkbox v-for="p in filtered" :key="p.phone" :value="p.phone">{{p.name}} · {{p.phone}}</el-checkbox></el-checkbox-group></template>
    <section v-for="c in selected" :key="c" class="panel spaced">
      <h3>{{c}} · 预计 {{counts[c]}} 条 <span v-if="people.length-counts[c]" class="required">（{{people.length-counts[c]}} 人{{c==='短信'?'手机号无效':'邮箱缺失或格式无效'}}）</span></h3>
      <el-form-item label="选择业务消息模板"><select :aria-label="c+'模板'" :value="templateIds[c]" @change="selectTemplate(c,$event)"><option value="">使用默认内容 / 自行编辑</option><option v-for="t in templates.filter(t=>t.channel===c)" :key="t.id" :value="t.id">{{t.name}}</option></select></el-form-item>
      <el-form-item v-if="c==='邮件'" label="邮件主题"><el-input v-model="subject" maxlength="250" :placeholder="activity.name"/></el-form-item><el-form-item label="本次消息内容"><el-input v-model="bodies[c]" type="textarea" :rows="2"/></el-form-item>
      <div class="rule-text message-preview">{{renderMessage(bodies[c],activity)}}</div>
      <el-form-item :label="c+'试发地址'" class="spaced"><el-input v-model.trim="test[c]" :placeholder="c+'试发地址'"/></el-form-item>
    </section>
  </el-form>
  <div v-if="serverPreview" class="spaced" aria-label="服务端预览"><h3>服务端预览</h3><div v-for="c in serverPreview.channels" :key="c.channel" class="rule-text"><strong>{{c.channel}} · {{c.eligible}} 条可发送，{{c.skipped}} 条跳过（{{c.transport==='MOCK'?'模拟':c.transport==='OFF'?'关闭':c.transport}}）</strong><p>{{c.content}}</p></div></div><div class="wizard-footer"><el-button @click="emit('close')">取消</el-button><el-button :loading="pending" @click="previewOnServer">服务端预览</el-button><el-button :disabled="pending" @click="send(true)">向测试地址试发</el-button><el-button type="primary" :disabled="!total||pending" @click="send(false)">确认群发任务</el-button></div>
</section>
</template>
