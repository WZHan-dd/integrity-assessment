<script setup lang="ts">
import {computed,ref,watch} from 'vue'
import {ElMessageBox} from 'element-plus'
import {activityApi,type ImportRow,type RosterInputMode} from './activity-api'
import {headings,parse,workbook} from './files'
import type {Contact} from './model'
const props=defineProps<{existing:Contact[]; mode:RosterInputMode;saving?:boolean;allowReplace?:boolean;activityId?:string;serverPreview?:boolean}>()
const emit=defineEmits<{close:[];import:[Contact[],boolean,ImportRow[]]}>()
const rows=ref<ImportRow[]>([])
const titles={manual:'手动新增调研对象',paste:'批量粘贴手机号',excel:'Excel 批量导入调研对象'}
const person=ref<Contact>({name:'',phone:'',email:'',group:'',company:''})
const pasted=ref('')
const duplicates=computed(()=>rows.value.filter(row=>row.error==='手机号重复').length)
function invalidate(){rows.value=[];error.value='';page.value=1;onlyErrors.value=false}
async function previewInput(){
  if(busy.value||props.saving)return
  invalidate()
  const input=props.mode==='manual'?[{line:1,person:{...person.value},error:''}]:
    pasted.value.trim().split(/[\s,，、;；]+/u).filter(Boolean).map((phone,i)=>({
      line:i+1,person:{name:'未填写姓名',phone,email:'',group:'',company:''},error:''
    }))
  if(!input.length){error.value='请粘贴至少一个手机号';return}
  busy.value=true
  try{
    rows.value=await activityApi.previewRoster(props.activityId,input,false)
    if(props.mode==='manual'){
      if(valid.value.length)await confirmImport()
      else error.value=rows.value[0]?.error||'无法校验调研对象'
    }
  }catch(e){error.value=(e as Error).message}
  finally{busy.value=false}
}
const error=ref(''), busy=ref(false), replace=ref(false), uploaded=ref<File>()
watch(replace,()=>{if(uploaded.value)void parseFile(uploaded.value)})
const onlyErrors=ref(false), page=ref(1)
const filtered=computed(()=>onlyErrors.value?rows.value.filter(row=>row.error):rows.value)
const shown=computed(()=>filtered.value.slice((page.value-1)*20,page.value*20))
const valid=computed(()=>rows.value.filter(row=>!row.error))
async function upload(event:Event){
  const file=(event.target as HTMLInputElement).files?.[0]
  if(!file)return
  uploaded.value=file
  await parseFile(file)
}
async function parseFile(file:File){
  rows.value=[];page.value=1;onlyErrors.value=false;error.value='';busy.value=true
  try{const parsed=await parse(file,replace.value?[]:props.existing);rows.value=props.serverPreview?(await activityApi.previewRoster(props.activityId,parsed,replace.value)).map((row,i)=>!props.activityId&&parsed[i]?.error?{...row,error:parsed[i].error}:row):parsed;if(!rows.value.length)error.value='模板中没有数据行'}catch(e){error.value=(e as Error).message||'无法解析 Excel 文件'}finally{busy.value=false}
}
async function confirmImport(){
  if(props.saving||!valid.value.length)return
  if(replace.value)try{await ElMessageBox.confirm('以 '+valid.value.length+' 条有效记录覆盖当前活动草稿名单？','确认覆盖调研对象名单',{confirmButtonText:'覆盖名单',cancelButtonText:'取消'})}catch{return}
  emit('import',valid.value.map(row=>row.person),replace.value,rows.value)
}
</script>
<template>
<el-dialog :model-value="true" :title="titles[mode]" width="min(760px, 94vw)"  :show-close="!busy&&!saving" :close-on-click-modal="!busy&&!saving" :close-on-press-escape="!busy&&!saving" @close="emit('close')">
  <el-form v-if="mode==='manual'" label-position="top" :disabled="busy||saving" @submit.prevent="previewInput">
    <el-form-item label="姓名" required><el-input v-model.trim="person.name" aria-label="姓名" maxlength="120"/></el-form-item>
    <el-form-item label="手机号" required><el-input v-model.trim="person.phone" aria-label="手机号" inputmode="tel" maxlength="11"/></el-form-item>
    <el-form-item label="邮箱"><el-input v-model.trim="person.email" aria-label="邮箱" maxlength="254"/></el-form-item>
    <el-form-item label="合作单位"><el-input v-model.trim="person.company" aria-label="合作单位" maxlength="120"/></el-form-item>
    <el-form-item label="分类"><el-input v-model.trim="person.group" aria-label="分类" maxlength="120"/></el-form-item>
  </el-form>
  <template v-else-if="mode==='paste'">
    <p class="muted">可用换行、空格或逗号分隔手机号。仅粘贴手机号时，姓名显示为「未填写姓名」。</p>
    <el-input v-model="pasted" type="textarea" :rows="5" class="spaced" aria-label="粘贴手机号" :disabled="busy||saving" placeholder="粘贴手机号" @input="invalidate"/>
    <el-button :loading="busy" :disabled="saving||!pasted.trim()" @click="previewInput">校验名单</el-button>
  </template>
  <template v-else>
  <p class="muted">填写模板后上传。系统会按手机号去重，错误行可修正后重新上传。</p>
  <el-radio-group v-if="allowReplace" :disabled="busy||saving" v-model="replace" class="spaced"><el-radio :value="false">追加导入</el-radio><el-radio :value="true">覆盖草稿名单</el-radio></el-radio-group><div class="inline spaced"><el-button @click="workbook('名单导入模板.xlsx',[headings])">下载 Excel 模板</el-button><input type="file" aria-label="上传 Excel 名单" accept=".xlsx" :disabled="busy||saving" @change="upload"/></div>
  </template>
  <el-alert v-if="error" class="spaced" :title="error" type="error" :closable="false"/>
  <template v-if="mode!=='manual'&&rows.length"><p>可新增 {{valid.length}} 人，重复跳过 {{duplicates}} 人，校验失败 {{rows.length-valid.length-duplicates}} 人。</p>
    <el-checkbox v-model="onlyErrors" @change="page=1">只看错误行</el-checkbox><el-table :data="shown" max-height="320"><el-table-column prop="line" label="行号" width="70"/><el-table-column prop="person.name" label="姓名"/><el-table-column prop="person.phone" label="手机号"/><el-table-column prop="person.email" label="邮箱"/><el-table-column label="校验"><template #default="{row}"><el-tag :type="row.error?'danger':'success'">{{row.error||'通过'}}</el-tag></template></el-table-column></el-table><el-pagination v-model:current-page="page" :total="filtered.length" :page-size="20" layout="total, prev, pager, next"/>
    <el-button v-if="valid.length!==rows.length" link type="primary" class="spaced" @click="workbook('名单错误行.xlsx',[[...headings,'校验错误'],...rows.filter(row=>row.error).map(row=>[row.person.name,row.person.phone,row.person.email,row.person.group,row.person.company??'',row.error])])">下载错误行</el-button>
  </template>
  <template #footer><el-button :disabled="busy||saving" @click="emit('close')">取消</el-button><el-button v-if="mode==='manual'" type="primary" :loading="busy||saving" @click="previewInput">保存调研对象</el-button><el-button v-else type="primary" :loading="busy||saving" :disabled="!valid.length" @click="confirmImport">{{replace?'确认覆盖草稿名单':'确认新增有效行'}}</el-button></template>
</el-dialog>
</template>
