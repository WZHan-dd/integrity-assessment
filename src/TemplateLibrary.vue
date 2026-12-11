<script setup lang="ts">
import {computed,ref} from 'vue'
import {ElMessage,ElMessageBox} from 'element-plus'
import {uid,type Activity} from './model'
import {channels,renderMessage,variables,type Template} from './messages'
const props=defineProps<{templates:Template[];sample:Activity}>()
const emit=defineEmits<{save:[Template];remove:[string]}>()
const draft=ref<Template>(), keyword=ref('')
const filtered=computed(()=>props.templates.filter(t=>(t.name+t.channel+t.purpose).includes(keyword.value)))
function create(){draft.value={id:uid(),name:'',channel:'短信',purpose:'邀请',body:''}}
function save(){
  if(!draft.value?.name.trim()||!draft.value.body.trim()){ElMessage.warning('请填写模板名称和内容');return}
  emit('save',{...draft.value});draft.value=undefined
}
async function remove(t:Template){
  try{await ElMessageBox.confirm('删除模板「'+t.name+'」？历史批次保留发送内容。','确认删除',{confirmButtonText:'删除',cancelButtonText:'取消'})}catch{return}
  emit('remove',t.id)
}
</script>
<template>
<div class="page-title"><div><h1>消息模板</h1><p>维护短信、邮件邀请和通用调查提醒内容。</p></div><el-button type="primary" @click="create">新建消息模板</el-button></div>
<section class="panel"><div class="filters"><el-input v-model="keyword" placeholder="搜索模板名称、渠道或用途" clearable/></div><el-table :data="filtered"><el-table-column prop="name" label="模板名称"/><el-table-column prop="channel" label="渠道" width="90"/><el-table-column prop="purpose" label="用途" width="90"/><el-table-column label="操作" width="190"><template #default="{row}"><el-button link type="primary" @click="draft={...row}">编辑与预览</el-button><el-button link type="primary" @click="draft={...row,id:uid(),name:row.name+'（副本）'}">复制</el-button><el-button link type="danger" @click="remove(row)">删除</el-button></template></el-table-column></el-table></section>
<el-dialog :model-value="!!draft" title="编辑业务消息模板" width="min(660px,95vw)" @close="draft=undefined">
  <el-form v-if="draft" label-position="top"><el-form-item label="模板名称"><el-input v-model.trim="draft.name" placeholder="请输入模板名称"/></el-form-item><div class="two-columns"><el-form-item label="渠道"><select v-model="draft.channel"><option v-for="c in channels" :key="c">{{c}}</option></select></el-form-item><el-form-item label="用途"><select v-model="draft.purpose"><option>邀请</option><option>提醒</option></select></el-form-item></div><el-form-item label="模板内容"><el-input v-model="draft.body" type="textarea" :rows="4" placeholder="请输入模板内容"/></el-form-item><div class="inline"><el-button v-for="v in variables" :key="v" size="small" @click="draft.body+='{'+v+'}'">插入{{v}}</el-button></div><h3 class="spaced">替换预览</h3><div class="rule-text message-preview">{{renderMessage(draft.body,sample)||'填写内容后显示预览'}}</div><p class="muted">供应商报备、签名及技术通道由平台侧管理。</p></el-form>
  <template #footer><el-button @click="draft=undefined">取消</el-button><el-button type="primary" @click="save">保存模板</el-button></template>
</el-dialog>
</template>
