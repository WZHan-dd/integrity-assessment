<script setup lang="ts">
import {onMounted,onUnmounted,ref} from 'vue'
import {callApi} from './questionnaire-api'
import {workbook} from './files'
const props=defineProps<{activityId:string}>()
interface Bucket {option:string;count:number}
interface Item {id:string;title:string;type:string;answered:number;distribution:Bucket[];matrix:Record<string,Bucket[]>;average:number|null}
interface Summary {submitted:number;initialRoster:number;questions:Item[]}
type Details={title:string;value:unknown}[][]
const base='/admin-api/integrity/activities/'+encodeURIComponent(props.activityId)+'/synthetic-results'
const summary=ref<Summary>(), details=ref<Details>(), error=ref(''), loading=ref(false)
const rate=(n:number,d:number)=>d ? ((100*n)/d).toFixed(1)+'%' : '—'
let timer:number|undefined
async function refresh(){
  try{summary.value=await callApi<Summary>(base)}
  catch(e){error.value=(e as Error).message}
}
onMounted(()=>{void refresh();timer=window.setInterval(refresh,5000)})
onUnmounted(()=>clearInterval(timer))
async function disclose(exportFile=false){
  loading.value=true;error.value=''
  try{
    const data=await callApi<Details>(base+(exportFile?'/export':'/details'))
    if(!exportFile){details.value=data;return}
    await workbook('匿名测试答卷.xlsx',[
      ['匿名答卷序号','题目','答案'],
      ...data.flatMap((ballot,i)=>ballot.map(field=>[String(i+1),field.title,typeof field.value==='string'?field.value:JSON.stringify(field.value)])),
    ])
  }catch(e){error.value=(e as Error).message}
  finally{loading.value=false}
}
</script>
<template>
  <el-alert v-if="error" :title="error" type="warning" :closable="false"/>
  <template v-if="summary">
    <el-alert title="隔离测试结果。试答、邀请送达、验证码核验均不计入回收。" type="info" :closable="false"/>
    <p>已回收 {{summary.submitted}} 份 · 发布时调研对象 {{summary.initialRoster}} 人 · 回收率 {{rate(summary.submitted,summary.initialRoster)}}</p>
    <p class="muted">回收率按提交份数除以发布时名单计算。各题以实际有效作答人数为分母，多选比例之和可超过 100%，矩阵按每行有效人数计算。</p>
    <el-button :loading="loading" @click="disclose()">查看匿名明细与文本意见</el-button>
    <el-button :loading="loading" @click="disclose(true)">导出 Excel 测试结果</el-button>
    <el-collapse class="spaced">
      <el-collapse-item v-for="q in summary.questions" :key="q.id" :title="q.title+' · 有效作答 '+q.answered+' 人'">
        <p v-if="q.average!==null">平均分 {{q.average.toFixed(2)}}</p>
        <p v-for="option in q.distribution" :key="option.option">{{option.option}} · {{option.count}} 人 · {{rate(option.count,q.answered)}}</p>
        <div v-for="(cells,row) in q.matrix" :key="row">
          <strong>{{row}} · 有效 {{cells.reduce((n,c)=>n+c.count,0)}} 人</strong>
          <p v-for="cell in cells" :key="cell.option">{{cell.option}} · {{cell.count}} 人 · {{rate(cell.count,cells.reduce((n,c)=>n+c.count,0))}}</p>
        </div>
        <p v-if="['单行文本','多行文本','数字题'].includes(q.type)">内容请在获准的匿名明细中查看。</p>
      </el-collapse-item>
    </el-collapse>
    <template v-if="details">
      <h3>匿名答卷与文本意见</h3>
      <p v-if="!details.length">暂无答卷</p>
      <el-collapse>
        <el-collapse-item v-for="(ballot,index) in details" :key="index" :title="'本页答卷 '+(index+1)">
          <p v-for="(field,i) in ballot" :key="i"><strong>{{field.title}}</strong> {{field.value}}</p>
        </el-collapse-item>
      </el-collapse>
    </template>
  </template>
</template>
