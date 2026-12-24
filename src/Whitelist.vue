<script setup lang="ts">
import {computed,ref} from 'vue'
import {ElMessage,ElMessageBox} from 'element-plus'
import type {GroupChange,RosterInputMode} from './activity-api'
import {headings,workbook} from './files'
import {emailPattern,phonePattern,type Contact} from './model'
const props=defineProps<{people:Contact[];editable:boolean;canAppend?:boolean;canExport?:boolean;showCompletion?:boolean; groupNames?:string[]}>()
const emit=defineEmits<{change:[Contact[]];import:[RosterInputMode];export:[];group:[GroupChange]}>()
const search=ref(''), group=ref(''), page=ref(1), original=ref(''), selected=ref<Contact[]>([]), adding=ref(false)
const person=ref<Contact>({name:'',phone:'',email:'',group:''})
const groups=computed(()=>props.groupNames??[...new Set(props.people.map(p=>p.group).filter(Boolean))])
const moveTo=ref('')
const size=(name:string)=>props.people.filter(p=>p.group===name).length
function move(){
  if(!selected.value.length)return
  emit('group',{action:'move',name:moveTo.value,phones:selected.value.map(p=>p.phone)})
}
const matches=computed(()=>props.people.filter(p=>(!group.value||(group.value==='__ungrouped__'?!p.group:p.group===group.value))&&[p.name,p.phone,p.email,p.group,p.company??''].some(v=>v.includes(search.value.trim()))))
const missingEmail=computed(()=>props.people.filter(person=>!emailPattern.test(person.email)).length)
const shown=computed(()=>matches.value.slice((page.value-1)*20,page.value*20))
function edit(p:Contact){
  original.value=p.phone
  person.value={...p}
  adding.value=true
}
function add(){
  const p=person.value
  if(!p.name||!phonePattern.test(p.phone)||(p.email&&!emailPattern.test(p.email))){ElMessage.warning('请检查姓名、手机号或邮箱格式');return}
  if(props.people.some(existing=>existing.phone===p.phone&&existing.phone!==original.value)){ElMessage.warning('该手机号已在本次活动名单中');return}
  emit('change',props.people.map(item=>item.phone===original.value?{...p}:item));adding.value=false
}
async function remove(p?:Contact){
  const phones=new Set(p?[p.phone]:selected.value.map(p=>p.phone))
  if(!phones.size)return
  try{await ElMessageBox.confirm('从本次活动移除 '+phones.size+' 位联系人？',p?'确认删除':'确认批量删除',{confirmButtonText:'移除',cancelButtonText:'取消'})}catch{return}
  emit('change',props.people.filter(p=>!phones.has(p.phone)));selected.value=[];page.value=1
}
</script>
<template>
<p class="muted spaced">调研对象 {{people.length}} 人<span v-if="missingEmail">，{{missingEmail}} 人缺少有效邮箱</span></p>
<div class="filters whitelist-tools">
  <el-input v-model="search" placeholder="搜索姓名、手机号、邮箱或分组" clearable @input="page=1"/><el-select v-model="group" aria-label="筛选分组" placeholder="全部分类" clearable @change="page=1"><el-option value="__ungrouped__" :label="'未分类（'+size('')+'）'"/><el-option v-for="option in groups" :key="option" :value="option" :label="option+'（'+size(option)+'）'"/></el-select><el-button v-if="canExport" @click="emit('export')">导出名单</el-button>
  <template v-if="editable||canAppend">
    <el-button type="primary" @click="emit('import','manual')">手动新增</el-button>
    <el-button @click="emit('import','paste')">批量粘贴</el-button>
    <el-button @click="emit('import','excel')">Excel 批量导入</el-button>
    <el-button @click="workbook('调研对象导入模板.xlsx',[headings])">下载名单模板</el-button>
  </template>
  <el-button v-if="editable" type="danger" plain :disabled="!selected.length" @click="remove()">批量删除（{{selected.length}}）</el-button>
</div>
<div v-if="editable&&selected.length" class="inline spaced">
  <label>将所选 {{selected.length}} 人移至 <select v-model="moveTo" aria-label="目标分组"><option value="">未分类</option><option v-for="name in groups" :key="name">{{name}}</option></select></label>
  <el-button @click="move">批量调整分组</el-button>
</div>

<el-table :data="shown" row-key="phone" :empty-text="people.length?'没有符合条件的调研对象':editable||canAppend?'暂无调研对象，请手动新增、批量粘贴或导入 Excel。' :'暂无调研对象'" @selection-change="(value:Contact[])=>selected=value">
  <el-table-column v-if="editable" type="selection" reserve-selection/>
  <el-table-column prop="name" label="姓名"/><el-table-column prop="phone" label="手机号"/><el-table-column label="邮箱" min-width="160"><template #default="{row}">{{emailPattern.test(row.email)?row.email:'缺少有效邮箱'}}</template></el-table-column><el-table-column prop="group" label="分类"/><el-table-column prop="company" label="合作单位"/><el-table-column v-if="showCompletion" label="作答状态"><template #default="{row}">{{row.completed?'已完成':'未完成'}}</template></el-table-column>
  <el-table-column v-if="editable" label="操作" width="130"><template #default="{row}">
    <el-button link type="primary" @click="edit(row)">编辑</el-button><el-button link type="danger" @click="remove(row)">删除</el-button>
  </template></el-table-column>
</el-table>
<el-pagination v-model:current-page="page" :page-size="20" :total="matches.length" layout="total, prev, pager, next" class="spaced"/>
<el-dialog v-model="adding" title="编辑调研对象" width="min(450px,94vw)">
  <el-form label-position="top"><el-form-item label="姓名"><el-input v-model.trim="person.name"/></el-form-item><el-form-item label="手机号"><el-input v-model.trim="person.phone"/></el-form-item><el-form-item label="邮箱"><el-input v-model.trim="person.email"/></el-form-item><el-form-item label="合作单位"><el-input v-model.trim="person.company" maxlength="120"/></el-form-item><el-form-item label="分类"><el-input v-model.trim="person.group"/></el-form-item></el-form>
  <template #footer><el-button @click="adding=false">取消</el-button><el-button type="primary" @click="add">保存调研对象</el-button></template>
</el-dialog>
</template>
