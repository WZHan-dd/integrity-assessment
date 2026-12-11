<script setup lang="ts">
import {computed,ref} from 'vue'
import {ElMessage,ElMessageBox} from 'element-plus'
import {emailPattern,phonePattern,type Contact} from './model'
const props=defineProps<{people:Contact[];editable:boolean;canExport?:boolean}>()
const emit=defineEmits<{change:[Contact[]];import:[];pick:[];export:[]}>()
const search=ref(''), group=ref(''), page=ref(1), selected=ref<Contact[]>([]), adding=ref(false)
const person=ref<Contact>({name:'',phone:'',email:'',group:''})
const groups=computed(()=>[...new Set(props.people.map(p=>p.group).filter(Boolean))])
const matches=computed(()=>props.people.filter(p=>(!group.value||p.group===group.value)&&[p.name,p.phone,p.email,p.group].some(v=>v.includes(search.value.trim()))))
const shown=computed(()=>matches.value.slice((page.value-1)*20,page.value*20))
function add(){
  const p=person.value
  if(!p.name||!phonePattern.test(p.phone)||(p.email&&!emailPattern.test(p.email))){ElMessage.warning('请检查姓名、手机号或邮箱格式');return}
  if(props.people.some(existing=>existing.phone===p.phone)){ElMessage.warning('该手机号已在本次活动名单中');return}
  emit('change',[...props.people,{...p}]);adding.value=false
}
async function remove(){
  const phones=new Set(selected.value.map(p=>p.phone))
  if(!phones.size)return
  try{await ElMessageBox.confirm('从本次活动移除 '+phones.size+' 位联系人？','确认批量删除',{confirmButtonText:'移除',cancelButtonText:'取消'})}catch{return}
  emit('change',props.people.filter(p=>!phones.has(p.phone)));selected.value=[];page.value=1
}
</script>
<template>
<div class="filters whitelist-tools">
  <el-input v-model="search" placeholder="搜索活动名单" clearable @input="page=1"/><el-select v-if="groups.length" v-model="group" placeholder="全部分组" clearable @change="page=1"><el-option v-for="option in groups" :key="option" :value="option" :label="option"/></el-select><el-button v-if="canExport" @click="emit('export')">导出名单</el-button>
  <template v-if="editable">
    <el-button type="primary" @click="emit('import')">批量导入</el-button>
    <el-button @click="person={name:'',phone:'',email:'',group:''};adding=true">手动添加</el-button>
    <el-button @click="emit('pick')">从联系人库选择</el-button>
    <el-button type="danger" plain :disabled="!selected.length" @click="remove">批量删除（{{selected.length}}）</el-button>
  </template>
</div>
<el-table :data="shown" row-key="phone" empty-text="没有符合条件的调查对象" @selection-change="(value:Contact[])=>selected=value">
  <el-table-column v-if="editable" type="selection" reserve-selection/>
  <el-table-column prop="name" label="姓名"/><el-table-column prop="phone" label="手机号"/><el-table-column prop="email" label="邮箱" min-width="160"/><el-table-column prop="group" label="分组"/>
</el-table>
<el-pagination v-model:current-page="page" :page-size="20" :total="matches.length" layout="total, prev, pager, next" class="spaced"/>
<el-dialog v-model="adding" title="手动添加调查对象" width="min(450px,94vw)">
  <el-form label-position="top"><el-form-item label="姓名"><el-input v-model.trim="person.name"/></el-form-item><el-form-item label="手机号"><el-input v-model.trim="person.phone"/></el-form-item><el-form-item label="邮箱"><el-input v-model.trim="person.email"/></el-form-item><el-form-item label="分组"><el-input v-model.trim="person.group"/></el-form-item></el-form>
  <template #footer><el-button @click="adding=false">取消</el-button><el-button type="primary" @click="add">加入活动白名单</el-button></template>
</el-dialog>
</template>
