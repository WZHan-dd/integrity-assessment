<script setup lang="ts">
import {computed,ref} from 'vue'
import {ElMessage,ElMessageBox} from 'element-plus'
import {uid,type Activity} from './model'
import {channels,renderMessage,smsLength,templatePresets,variables,type Template} from './messages'
const props=defineProps<{templates:Template[];sample:Activity;saveTemplate:(t:Template)=>Promise<void>}>()
const emit=defineEmits<{copy:[Template];remove:[Template]}>()
const draft=ref<Template>(), keyword=ref(''), saving=ref(false), variableTarget=ref<'body'|'subject'>('body')
const filtered=computed(()=>[...props.templates,...templatePresets].filter(t=>(t.name+t.channel+t.purpose).includes(keyword.value)))
function create(){variableTarget.value='body';draft.value={id:uid(),name:'',channel:'短信',purpose:'邀请',body:''}}
async function save(){
  if(!draft.value?.name.trim()||!draft.value.body.trim()){ElMessage.warning('请填写模板名称和内容');return}
  if(saving.value)return
  saving.value=true
  try{await props.saveTemplate(draft.value);draft.value=undefined}
  catch{ /* the parent displays the failure */ }finally{saving.value=false}
}
const rendered=computed(()=>draft.value?renderMessage(draft.value.body,props.sample):'')
const measurement=computed(()=>smsLength(rendered.value))
function open(t:Template){
  variableTarget.value='body'
  draft.value=t.preset?{...t,id:uid(),preset:false,name:t.name+'（自定义）'}:{...t}
}
function insertVariable(variable:string){
  const t=draft.value
  if(!t)return
  const field=t.channel==='邮件'?variableTarget.value:'body'
  t[field]=(t[field]??'')+'{'+variable+'}'
}
async function remove(t:Template){
  try{await ElMessageBox.confirm('删除模板「'+t.name+'」？历史批次保留发送内容。','确认删除',{confirmButtonText:'删除',cancelButtonText:'取消'})}catch{return}
  emit('remove',t)
}
</script>
<template>
<div class="page-title"><div><h1>消息模板</h1><p>维护短信、邮件邀请和通用调查提醒内容。</p></div><el-button type="primary" @click="create">新建消息模板</el-button></div>
<section class="panel"><div class="filters"><el-input v-model="keyword" placeholder="搜索模板名称、渠道或用途" clearable/></div><el-table :data="filtered"><el-table-column prop="name" label="模板名称"/><el-table-column prop="channel" label="渠道" width="90"/><el-table-column prop="purpose" label="用途" width="90"/><el-table-column label="操作" width="240"><template #default="{row}"><el-button link type="primary" @click="open(row)">{{row.preset?'使用预置模板':'编辑与预览'}}</el-button><el-button link type="primary" @click="row.preset?open(row):emit('copy',row)">复制</el-button><el-button v-if="!row.preset" link type="danger" @click="remove(row)">删除</el-button></template></el-table-column></el-table></section>
<el-dialog :model-value="!!draft" title="编辑业务消息模板" width="min(660px,95vw)" @close="draft=undefined">
  <el-form v-if="draft" label-position="top"><el-form-item label="模板名称"><el-input v-model.trim="draft.name" placeholder="请输入模板名称"/></el-form-item><div class="two-columns"><el-form-item label="渠道"><select v-model="draft.channel"><option v-for="c in channels" :key="c">{{c}}</option></select></el-form-item><el-form-item label="用途"><select v-model="draft.purpose"><option>邀请</option><option>提醒</option><option>截止提醒</option></select></el-form-item></div><el-form-item v-if="draft.channel==='邮件'" label="邮件主题"><el-input v-model="draft.subject" maxlength="250" @focus="variableTarget='subject'"/></el-form-item><el-form-item :label="draft.channel==='邮件'?'邮件正文':'短信正文'"><el-input v-model="draft.body" type="textarea" :rows="4" placeholder="请输入模板内容" @focus="variableTarget='body'"/></el-form-item><div class="inline"><el-button v-for="v in variables" :key="v" size="small" @click="insertVariable(v)">插入{{v}}</el-button></div><h3 class="spaced">替换预览</h3><div class="rule-text message-preview"><strong v-if="draft.channel==='邮件'">{{renderMessage(draft.subject||sample.name,sample)}}</strong><div>{{rendered||'填写内容后显示预览'}}</div></div><p v-if="draft.channel==='短信'" class="muted">替换后 {{measurement.characters}} 字，预计 {{measurement.segments}} 条，签名及实际分条以供应商为准。</p><p class="muted">验证码短信由平台固定配置。供应商报备、签名及技术通道由平台侧管理。</p></el-form>
  <template #footer><el-button @click="draft=undefined">取消</el-button><el-button type="primary" :loading="saving" @click="save">保存模板</el-button></template>
</el-dialog>
</template>
