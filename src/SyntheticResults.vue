<script setup lang="ts">
import {computed,nextTick,onMounted,onUnmounted,ref,watch} from 'vue'
import {ElMessage} from 'element-plus'
import {callApi} from './questionnaire-api'
import {answerText,date,exportWorkbook,filterBallots,isText,match,primary,rate,type Details,type ExportKind,type Summary} from './result-report'
const props=defineProps<{activityId:string;synthetic?:boolean}>()
const base='/admin-api/integrity/activities/'+encodeURIComponent(props.activityId)+(props.synthetic?'/synthetic-results':'/results')
const summary=ref<Summary>(), details=ref<Details>(), error=ref(''), detailsError=ref(''), loading=ref(false)
const tab=ref('统计概览'), questionFilter=ref(''), detailQuery=ref(''), textQuery=ref('')
const percentage=(n:number,d:number)=>d?100*n/d:0
const notes=computed(()=>{
  const index=new Map<string,string[]>()
  for(const ballot of details.value??[])for(const field of ballot){
    if(!isText(field)||field.status!=='已作答')continue
    const values=index.get(field.questionId)??[]
    values.push(answerText(field));index.set(field.questionId,values)
  }
  return index
})
const visibleBallots=computed(()=>filterBallots(details.value??[],questionFilter.value,detailQuery.value))
const numbers=computed(()=>new Map(summary.value?.questions.map(q=>[q.id,q.number])))
const filtered=computed(()=>!!questionFilter.value||!!detailQuery.value.trim())
function visibleNotes(id:string){return (notes.value.get(id)??[]).filter(value=>match(value,textQuery.value))}
let timer:number|undefined
let detailRequest=0, summaryRequest=0
async function refresh(){
  const request=++summaryRequest
  try{
    const next=await callApi<Summary>(base)
    if(request!==summaryRequest)return
    const changed=summary.value?.submitted!==next.submitted
    summary.value=next;error.value=''
    if(changed&&tab.value!=='统计概览')void disclose()
  }catch(e){if(request===summaryRequest)error.value=(e as Error).message}
}
onMounted(()=>{void refresh();timer=window.setInterval(refresh,5000)})
onUnmounted(()=>clearInterval(timer))
watch(tab,name=>{if(name!=='统计概览')void disclose()})
async function disclose(){
  const request=++detailRequest
  try{
    const next=await callApi<Details>(base+'/details')
    if(request===detailRequest){details.value=next;detailsError.value=''}
  }catch(e){if(request===detailRequest)detailsError.value=(e as Error).message}
}
async function locate(id:string){
  tab.value='逐题分析'
  await nextTick()
  const target=document.getElementById('analysis-'+id)
  target?.scrollIntoView({block:'start'})
  target?.focus({preventScroll:true})
}
async function copy(value:string){
  try{await navigator.clipboard.writeText(value);ElMessage.success('已复制反馈')}
  catch{ElMessage.warning('当前浏览器无法访问剪贴板，请选中文字后复制。')}
}
async function exportResults(kind:ExportKind){
  if(loading.value)return
  loading.value=true;error.value=''
  try{
    const report=await callApi<{details:Details;summary:Summary}>(base+'/export-report')
    const rows=kind==='details'?filterBallots(report.details,questionFilter.value,detailQuery.value):report.details
    await exportWorkbook(report.summary,rows,kind,kind==='details'&&filtered.value?'当前筛选':'全部已提交答卷')
  }catch(e){error.value=(e as Error).message}
  finally{loading.value=false}
}
</script>
<template>
  <el-alert v-if="error" :title="error" type="warning" :closable="false"/>
  <template v-if="summary">
    <div class="section-title">
      <h2>测评结果</h2>
      <div class="inline">
        <el-button @click="async()=>{await refresh();if(tab!=='统计概览')await disclose()}">刷新统计</el-button>
        <el-button :disabled="loading" @click="exportResults('summary')">导出统计汇总</el-button>
        <el-button :disabled="loading" @click="exportResults('details')">导出答卷明细</el-button>
        <el-button type="primary" :disabled="loading" @click="exportResults('all')">导出全部结果</el-button>
      </div>
    </div>
    <dl class="result-metrics" aria-label="回收指标">
      <div><dt>应调查人数</dt><dd>{{summary.initialRoster}} 人</dd></div>
      <div><dt>已回收人数</dt><dd>{{summary.submitted}} 人</dd></div>
      <div><dt>未作答人数</dt><dd>{{summary.initialRoster-summary.submitted}} 人</dd></div>
      <div><dt>回收率</dt><dd>{{rate(summary.submitted,summary.initialRoster)}}</dd></div>
    </dl>
    <el-tabs v-model="tab">
      <el-tab-pane label="统计概览" name="统计概览">
        <p class="muted">{{summary.surveyTitle}} · 发布版本 {{summary.version}} · {{date(summary.start)}} 至 {{date(summary.end)}}（北京时间）</p>
        <p class="muted">{{synthetic?'合成数据验收 · ':''}}仅计入成功提交的答卷，回收率以当前调研对象人数为分母。</p>
        <el-table :data="summary.questions" empty-text="暂无可统计题目">
          <el-table-column prop="number" label="题号" width="70"/>
          <el-table-column prop="title" label="题目" min-width="230"/>
          <el-table-column prop="answered" label="有效作答人数" width="120"/>
          <el-table-column label="主要结果" min-width="200"><template #default="{row}">{{primary(row)}}</template></el-table-column>
          <el-table-column label="操作" width="100"><template #default="{row}"><el-button link type="primary" @click="locate(row.id)">查看分析</el-button></template></el-table-column>
        </el-table>
        <details v-if="summary.trend.length" class="spaced"><summary>每日回收</summary>
          <el-table :data="summary.trend"><el-table-column prop="date" label="日期（北京时间）"/><el-table-column prop="count" label="新增答卷"/></el-table>
        </details>
        <details v-if="summary.focus.length" class="spaced"><summary>已标记选项统计</summary>
          <p>涉及已标记选项的匿名答卷 {{summary.focusedBallots}} 份，每份答卷计一次。选项标记仅供分类分析。</p>
          <el-table :data="summary.focus"><el-table-column prop="question" label="题目"/><el-table-column prop="option" label="选项"/><el-table-column prop="count" label="人数"/><el-table-column label="占作答人数"><template #default="{row}">{{rate(row.count,row.answered)}}</template></el-table-column></el-table>
        </details>
      </el-tab-pane>
      <el-tab-pane label="逐题分析" name="逐题分析" lazy>
        <p class="muted">单选占比与多选选择率均以本题有效作答人数为分母。多选合计可超过 100%，矩阵按维度计算。</p>
        <el-input v-model="textQuery" clearable placeholder="搜索文字反馈" aria-label="搜索文字反馈" style="max-width:320px"/>
        <el-alert v-if="detailsError" :title="detailsError" type="warning" :closable="false"/>
        <section v-for="q in summary.questions" :id="'analysis-'+q.id" :key="q.id" class="question-result" tabindex="-1">
          <h3>{{q.number}}. {{q.title}}</h3>
          <p class="muted">{{q.type}} · 触发 {{q.reached}} 人 · 有效作答 {{q.answered}} 人 · 未作答 {{q.reached-q.answered}} 人 · 未触发 {{summary.submitted-q.reached}} 人
            <template v-if="q.parentIds.length"> · 追问填写率 {{rate(q.answered,q.reached)}}</template>
          </p>
          <p v-if="q.average!==null">平均值 <strong>{{q.average.toFixed(2)}}</strong>
            <template v-if="q.type==='数字题'"> · 最小值 {{q.minimum}} · 最大值 {{q.maximum}} · 纳入数值计算 {{q.numericCount}} 人</template>
          </p>
          <div v-for="option in q.distribution" :key="option.option" class="result-bar">
            <span>{{option.option}}</span><el-progress :show-text="false" :percentage="percentage(option.count,q.answered)"/>
            <span>{{option.count}} 人 · {{rate(option.count,q.answered)}}</span>
          </div>
          <section v-for="row in q.matrixRows" :key="row" class="matrix-result"><h4>{{row}}</h4>
            <div v-for="cell in q.matrix[row]" :key="cell.option" class="result-bar">
              <span>{{cell.option}}</span><el-progress :show-text="false" :percentage="percentage(cell.count,q.matrix[row].reduce((n,c)=>n+c.count,0))"/>
              <span>{{cell.count}} 人 · {{rate(cell.count,q.matrix[row].reduce((n,c)=>n+c.count,0))}}</span>
            </div>
          </section>
          <template v-if="isText(q)">
            <p>文字反馈 {{q.answered}} 条<span v-if="textQuery">，匹配 {{visibleNotes(q.id).length}} 条</span></p>
            <ul v-if="details" class="result-notes"><li v-for="(note,i) in visibleNotes(q.id)" :key="i">{{note}} <el-button link type="primary" @click="copy(note)">复制</el-button></li></ul>
          </template>
          <details v-for="follow in summary.questions.filter(item=>item.parentIds.includes(q.id))" :key="follow.id" class="matrix-result">
            <summary>关联追问 {{follow.number}}. {{follow.title}}（{{follow.answered}} / {{follow.reached}} 人填写，{{rate(follow.answered,follow.reached)}}）</summary>
            <p>{{primary(follow)}}</p>
            <ul v-if="isText(follow)&&details" class="result-notes"><li v-for="(note,i) in visibleNotes(follow.id)" :key="i">{{note}} <el-button link type="primary" @click="copy(note)">复制</el-button></li></ul>
            <el-button link type="primary" @click="locate(follow.id)">查看该追问完整统计</el-button>
          </details>
        </section>
      </el-tab-pane>
      <el-tab-pane label="答卷明细" name="答卷明细" lazy>
        <div class="inline spaced">
          <el-select v-model="questionFilter" aria-label="筛选答卷题目" style="width:250px">
            <el-option value="" label="全部题目"/><el-option v-for="q in summary.questions" :key="q.id" :value="q.id" :label="q.number+'. '+q.title"/>
          </el-select>
          <el-input v-model="detailQuery" clearable placeholder="搜索答案或作答状态" aria-label="搜索答案" style="max-width:260px"/>
        </div>
        <el-alert v-if="detailsError" :title="detailsError" type="warning" :closable="false"/>
        <template v-if="details">
          <p>匹配 {{visibleBallots.length}} 份匿名答卷。导出答卷明细沿用当前筛选，导出全部结果包含全部答卷。</p>
          <el-collapse>
            <el-collapse-item v-for="(ballot,i) in visibleBallots" :key="i" :title="'匿名答卷 '+(i+1)">
              <dl class="result-notes"><template v-for="field in ballot" :key="field.questionId">
                <dt><strong>{{numbers.get(field.questionId)}}. {{field.title}}</strong></dt><dd class="survey-description">{{answerText(field)}}</dd>
              </template></dl>
            </el-collapse-item>
          </el-collapse>
        </template>
      </el-tab-pane>
    </el-tabs>
  </template>
</template>
