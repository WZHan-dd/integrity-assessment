<script setup lang="ts">
import {computed,ref,watch} from 'vue'
import {ElMessageBox} from 'element-plus'
import {activityApi,type ImportRow} from './activity-api'
import {headings,parse,workbook} from './files'
import type {Contact} from './model'
const props=defineProps<{existing:Contact[]; title:string;allowReplace?:boolean;activityId?:string;serverPreview?:boolean}>()
const emit=defineEmits<{close:[];import:[Contact[],boolean,ImportRow[]]}>()
const rows=ref<Awaited<ReturnType<typeof parse>>>([])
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
  if(replace.value)try{await ElMessageBox.confirm('以 '+valid.value.length+' 条有效记录覆盖当前活动草稿名单？','确认覆盖调研对象名单',{confirmButtonText:'覆盖名单',cancelButtonText:'取消'})}catch{return}
  emit('import',valid.value.map(row=>row.person),replace.value,rows.value)
}
</script>
<template>
<el-dialog :model-value="true" :title="title" width="min(760px, 94vw)" @close="emit('close')">
  <p class="muted">填写模板后上传。系统会按手机号去重，错误行可修正后重新上传。</p>
  <el-radio-group v-if="allowReplace" v-model="replace" class="spaced"><el-radio :value="false">追加导入</el-radio><el-radio :value="true">覆盖草稿名单</el-radio></el-radio-group><div class="inline spaced"><el-button @click="workbook('名单导入模板.xlsx',[headings])">下载 Excel 模板</el-button><input type="file" aria-label="上传 Excel 名单" accept=".xlsx" @change="upload"/></div>
  <el-alert v-if="error" class="spaced" :title="error" type="error" :closable="false"/>
  <template v-if="rows.length"><p>可导入 {{valid.length}} 行，错误 {{rows.length-valid.length}} 行。</p>
    <el-checkbox v-model="onlyErrors" @change="page=1">只看错误行</el-checkbox><el-table :data="shown" max-height="320"><el-table-column prop="line" label="行号" width="70"/><el-table-column prop="person.name" label="姓名"/><el-table-column prop="person.phone" label="手机号"/><el-table-column prop="person.email" label="邮箱"/><el-table-column label="校验"><template #default="{row}"><el-tag :type="row.error?'danger':'success'">{{row.error||'通过'}}</el-tag></template></el-table-column></el-table><el-pagination v-model:current-page="page" :total="filtered.length" :page-size="20" layout="total, prev, pager, next"/>
    <el-button v-if="valid.length!==rows.length" link type="primary" class="spaced" @click="workbook('名单错误行.xlsx',[[...headings,'校验错误'],...rows.filter(row=>row.error).map(row=>[row.person.name,row.person.phone,row.person.email,row.person.group,row.person.company??'',row.error])])">下载错误行</el-button>
  </template>
  <template #footer><el-button @click="emit('close')">取消</el-button><el-button type="primary" :loading="busy" :disabled="!valid.length" @click="confirmImport">确认导入有效行</el-button></template>
</el-dialog>
</template>
