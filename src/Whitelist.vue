<script setup lang="ts">
import {computed,ref} from 'vue'
import {ElMessage,ElMessageBox} from 'element-plus'
import type {GroupChange} from './activity-api'
import {headings,workbook} from './files'
import {emailPattern,phonePattern,type Contact} from './model'
const props=defineProps<{people:Contact[];editable:boolean;canExport?:boolean; groupNames?:string[]}>()
const emit=defineEmits<{change:[Contact[]];import:[];pick:[];export:[];group:[GroupChange]}>()
const search=ref(''), group=ref(''), page=ref(1), original=ref(''), selected=ref<Contact[]>([]), adding=ref(false)
const person=ref<Contact>({name:'',phone:'',email:'',group:''})
const groups=computed(()=>props.groupNames??[...new Set(props.people.map(p=>p.group).filter(Boolean))])
const managing=ref(false), moveTo=ref('')
const size=(name:string)=>props.people.filter(p=>p.group===name).length
async function groupName(previous?:string){
  try{
    const {value}=await ElMessageBox.prompt('请输入分组名称',previous?'重命名分组':'新建分组',{
      inputValue:previous??'',inputValidator:value=>!!value.trim()||'请输入分组名称',confirmButtonText:'保存分组',cancelButtonText:'取消'
    })
    emit('group',{action:previous?'rename':'create',previous,name:value.trim()})
    if(previous===group.value)group.value=''
  }catch{return}
}
async function deleteGroup(previous:string){
  try{await ElMessageBox.confirm('该分组内的对象将移至未分组，名单会保留。','删除分组',{confirmButtonText:'删除分组',cancelButtonText:'取消'})}
  catch{return}
  emit('group',{action:'delete',previous})
  if(previous===group.value)group.value=''
}
function move(){
  if(!selected.value.length)return
  emit('group',{action:'move',name:moveTo.value,phones:selected.value.map(p=>p.phone)})
}
const matches=computed(()=>props.people.filter(p=>(!group.value||(group.value==='__ungrouped__'?!p.group:p.group===group.value))&&[p.name,p.phone,p.email,p.group].some(v=>v.includes(search.value.trim()))))
const missingEmail=computed(()=>props.people.filter(person=>!emailPattern.test(person.email)).length)
const shown=computed(()=>matches.value.slice((page.value-1)*20,page.value*20))
function edit(p?:Contact){
  original.value=p?.phone??''
  person.value=p?{...p}:{name:'',phone:'',email:'',group:''}
  adding.value=true
}
function add(){
  const p=person.value
  if(!p.name||!phonePattern.test(p.phone)||(p.email&&!emailPattern.test(p.email))){ElMessage.warning('请检查姓名、手机号或邮箱格式');return}
  if(props.people.some(existing=>existing.phone===p.phone&&existing.phone!==original.value)){ElMessage.warning('该手机号已在本次活动名单中');return}
  emit('change',original.value?props.people.map(item=>item.phone===original.value?{...p}:item):[...props.people,{...p}]);adding.value=false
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
  <el-input v-model="search" placeholder="搜索姓名、手机号、邮箱或分组" clearable @input="page=1"/><el-select v-model="group" aria-label="筛选分组" placeholder="全部分组" clearable @change="page=1"><el-option value="__ungrouped__" :label="'未分组（'+size('')+'）'"/><el-option v-for="option in groups" :key="option" :value="option" :label="option+'（'+size(option)+'）'"/></el-select><el-button v-if="canExport" @click="emit('export')">导出名单</el-button>
  <template v-if="editable">
    <el-button type="primary" @click="emit('import')">批量导入</el-button>
    <el-button @click="workbook('调研对象导入模板.xlsx',[headings])">下载名单模板</el-button>
    <el-button @click="managing=true">管理分组</el-button>
    <el-button @click="edit()">手动新增</el-button>
    <el-button @click="emit('pick')">从联系人库选择</el-button>
    <el-button type="danger" plain :disabled="!selected.length" @click="remove()">批量删除（{{selected.length}}）</el-button>
  </template>
</div>
<div v-if="editable&&selected.length" class="inline spaced">
  <label>将所选 {{selected.length}} 人移至 <select v-model="moveTo" aria-label="目标分组"><option value="">未分组</option><option v-for="name in groups" :key="name">{{name}}</option></select></label>
  <el-button @click="move">批量调整分组</el-button>
</div>
<el-dialog v-model="managing" title="管理活动分组" width="min(580px,96vw)">
  <el-button type="primary" @click="groupName()">新建分组</el-button>
  <p class="muted spaced">未分组 {{size('')}} 人。选择名单中的对象后可批量调整分组。</p>
  <el-table :data="groups.map(name=>({name,count:size(name)}))" empty-text="尚无分组"><el-table-column prop="name" label="分组"/><el-table-column prop="count" label="人数" width="75"/><el-table-column label="操作" width="150"><template #default="{row}">
    <el-button link @click="groupName(row.name)">重命名</el-button><el-button link type="danger" @click="deleteGroup(row.name)">删除分组</el-button>
  </template></el-table-column></el-table>
</el-dialog>
<el-table :data="shown" row-key="phone" empty-text="没有符合条件的调研对象" @selection-change="(value:Contact[])=>selected=value">
  <el-table-column v-if="editable" type="selection" reserve-selection/>
  <el-table-column prop="name" label="姓名"/><el-table-column prop="phone" label="手机号"/><el-table-column label="邮箱" min-width="160"><template #default="{row}">{{emailPattern.test(row.email)?row.email:'缺少有效邮箱'}}</template></el-table-column><el-table-column prop="group" label="分组"/>
  <el-table-column v-if="editable" label="操作" width="130"><template #default="{row}">
    <el-button link type="primary" @click="edit(row)">编辑</el-button><el-button link type="danger" @click="remove(row)">删除</el-button>
  </template></el-table-column>
</el-table>
<el-pagination v-model:current-page="page" :page-size="20" :total="matches.length" layout="total, prev, pager, next" class="spaced"/>
<el-dialog v-model="adding" :title="original?'编辑调研对象':'手动新增调研对象'" width="min(450px,94vw)">
  <el-form label-position="top"><el-form-item label="姓名"><el-input v-model.trim="person.name"/></el-form-item><el-form-item label="手机号"><el-input v-model.trim="person.phone"/></el-form-item><el-form-item label="邮箱"><el-input v-model.trim="person.email"/></el-form-item><el-form-item label="分组"><el-input v-model.trim="person.group"/></el-form-item></el-form>
  <template #footer><el-button @click="adding=false">取消</el-button><el-button type="primary" @click="add">保存调研对象</el-button></template>
</el-dialog>
</template>
