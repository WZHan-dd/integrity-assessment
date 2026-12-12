<script setup lang="ts">
import {onMounted,onUnmounted,ref} from 'vue'
import App from './App.vue'
import {callApi,QuestionnaireError} from './questionnaire-api'
const auth='/admin-api/integrity/auth'
const external=location.pathname.startsWith('/s/')
const identity=ref<{username:string;passwordManaged:boolean}>()
const loading=ref(!external), busy=ref(false), warning=ref('')
const username=ref(''), password=ref(''), current=ref(''), replacement=ref(''), confirm=ref('')
const changing=ref(false)
function toLogin(){
  identity.value=undefined
  if(location.pathname!=='/login'){
    const next=location.pathname+location.search
    history.replaceState(null,'','/login?'+new URLSearchParams({next}))
  }
}
async function session(){
  loading.value=true
  warning.value=''
  try{
    identity.value=await callApi(auth+'/session')
    if(location.pathname==='/login'){
      const next=new URLSearchParams(location.search).get('next')??'/'
      history.replaceState(null,'',/^\/(?![\/\\])(?:\?.*)?$/.test(next)?next:'/')
    }
  }catch(e){
    if(!(e instanceof QuestionnaireError&&e.status===401))warning.value=(e as Error).message
    toLogin()
  }finally{loading.value=false}
}
onMounted(()=>{
  if(external)return
  window.addEventListener('integrity-auth-expired',toLogin)
  void session()
})
onUnmounted(()=>window.removeEventListener('integrity-auth-expired',toLogin))
async function login(){
  if(busy.value)return
  busy.value=true;warning.value=''
  try{await callApi(auth+'/login','POST',{username:username.value.trim(),password:password.value});await session()}
  catch(e){warning.value=(e as Error).message}
  finally{password.value='';busy.value=false}
}
async function logout(){
  if(busy.value)return
  busy.value=true;warning.value=''
  try{await callApi(auth+'/logout','POST',{});toLogin()}
  catch(e){warning.value=(e as Error).message}
  finally{busy.value=false}
}
function openPassword(){warning.value='';current.value='';replacement.value='';confirm.value='';changing.value=true}
async function change(){
  if(busy.value)return
  warning.value=''
  if(replacement.value!==confirm.value){warning.value='两次输入的新密码不一致';return}
  busy.value=true
  try{
    await callApi(auth+'/password','POST',{current:current.value,replacement:replacement.value})
    changing.value=false;toLogin();warning.value='密码已修改，请用新密码重新登录。'
  }catch(e){warning.value=(e as Error).message}
  finally{busy.value=false;current.value='';replacement.value='';confirm.value=''}
}
</script>

<template>
  <App v-if="external"/>
  <p v-else-if="loading" class="operator-loading">正在检查登录状态…</p>
  <template v-else-if="identity">
    <App @operator-password="openPassword" @operator-logout="logout" :operator-name="identity.passwordManaged?identity.username:''"/>
    <el-alert v-if="warning&&!changing" :title="warning" type="warning" :closable="false"/>
    <el-dialog v-model="changing" title="修改密码" width="min(420px,92vw)">
      <el-form label-position="top" @submit.prevent="change">
        <el-form-item label="当前密码"><el-input v-model="current" type="password" autocomplete="current-password" show-password/></el-form-item>
        <el-form-item label="新密码"><el-input v-model="replacement" type="password" autocomplete="new-password" show-password/></el-form-item>
        <el-form-item label="确认新密码"><el-input v-model="confirm" type="password" autocomplete="new-password" show-password/></el-form-item>
        <el-alert v-if="warning" :title="warning" type="warning" :closable="false"/>
        <el-button class="spaced" type="primary" native-type="submit" :loading="busy">保存新密码</el-button>
      </el-form>
    </el-dialog>
  </template>
  <main v-else class="operator-login">
    <section class="panel">
      <h1>廉洁测评管理端</h1>
      <el-form label-position="top" @submit.prevent="login">
        <el-form-item label="账号"><el-input v-model="username" maxlength="64" autocomplete="username"/></el-form-item>
        <el-form-item label="密码"><el-input v-model="password" type="password" autocomplete="current-password" show-password/></el-form-item>
        <el-alert v-if="warning" :title="warning" type="info" :closable="false"/>
        <el-button class="full spaced" type="primary" native-type="submit" :loading="busy" :disabled="!username.trim()||!password">登录</el-button>
      </el-form>
    </section>
  </main>
</template>
