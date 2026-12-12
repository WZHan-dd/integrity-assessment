<script setup lang="ts">
import {computed,onMounted,onUnmounted,ref} from 'vue'
import {callApi} from './questionnaire-api'
import {download} from './files'
const props=defineProps<{activityId:string;synthetic?:boolean}>()
interface Bucket {option:string;count:number}
interface Item {id:string;title:string;type:string;eligible:number;reached:number;answered:number;distribution:Bucket[];matrix:Record<string,Bucket[]>;average:number|null}
interface Focus {questionId:string;question:string;option:string;count:number;answered:number}
interface Summary {submitted:number;initialRoster:number;start:string;end:string;verified:number;trend:{date:string;count:number}[];messages:{channel:string;tasks:number;accepted:number;delivered:number;failed:number}[];questions:Item[];focus:Focus[];focusedBallots:number}
type Details={questionId:string;title:string;value:unknown;focus:string[];type:string}[][]
const base='/admin-api/integrity/activities/'+encodeURIComponent(props.activityId)+(props.synthetic?'/synthetic-results':'/results')
const summary=ref<Summary>(), details=ref<Details>(), error=ref(''), loading=ref(false)
const tab=ref('逐题统计'), question=ref(''), item=ref(''), keyword=ref('')
const rate=(n:number,d:number)=>d?((100*n)/d).toFixed(1)+'%':'—'
const text=(value:unknown)=>typeof value==='string'?value:JSON.stringify(value)
const percentage=(n:number,d:number)=>d?Math.min(100,100*n/d):0
const date=(value:string)=>value.replace('T',' ').slice(0,16)
const notes=computed(()=>(details.value??[]).flatMap(ballot=>ballot.filter(f=>['单行文本','多行文本'].includes(f.type))))
const flagged=computed(()=>(details.value??[]).filter(ballot=>ballot.some(f=>f.focus.length&&(!question.value||f.questionId===question.value)&&(!item.value||f.focus.includes(item.value)))&&(!keyword.value||ballot.some(f=>text(f.value).includes(keyword.value)))))
let timer:number|undefined
async function refresh(){
  try{summary.value=await callApi<Summary>(base)}
  catch(e){error.value=(e as Error).message}
}
onMounted(()=>{void refresh();void disclose();timer=window.setInterval(refresh,5000)})
onUnmounted(()=>clearInterval(timer))
async function disclose(){
  try{details.value=await callApi<Details>(base+'/details')}
  catch(e){error.value=(e as Error).message}
}
async function exportResults(){
  if(loading.value||!summary.value)return
  loading.value=true;error.value=''
  try{
    const {details:data,summary:result}=await callApi<{details:Details;summary:Summary}>(base+'/export-report')
    const {default:Excel}=await import('exceljs')
    const book=new Excel.Workbook()
    const cover=book.addWorksheet('调查汇总')
    cover.addRows([['指标','数值'],['发布名单',result.initialRoster],['有效答卷',result.submitted],['回收率',rate(result.submitted,result.initialRoster)],
      ['总体未回收',result.initialRoster-result.submitted],['核验通过',result.verified],['开始（北京时间）',date(result.start)],['截止（北京时间）',date(result.end)],
      ['涉重点匿名答卷',result.focusedBallots],[],['日期（北京时间）','回收'],...result.trend.map(day=>[day.date,day.count]),
      [],['重点题目','重点选项','人数','实际作答人数','比例'],...result.focus.map(f=>[f.question,f.option,f.count,f.answered,rate(f.count,f.answered)]),
      [],['渠道','发送任务','受理待确认','确认送达','明确失败'],...result.messages.map(m=>[m.channel,m.tasks,m.accepted,m.delivered,m.failed])])
    const stats=book.addWorksheet('逐题统计')
    stats.addRow(['题目','题型','符合显示条件','实际到达','实际作答','到达未答','平均分','维度','选项','人数','比例'])
    for(const q of result.questions){
      const common=[q.title,q.type,q.eligible,q.reached,q.answered,q.reached-q.answered,q.average]
      stats.addRow(common)
      for(const bucket of q.distribution)stats.addRow([...common,'',bucket.option,bucket.count,rate(bucket.count,q.answered)])
      for(const [row,buckets] of Object.entries(q.matrix)){
        const n=buckets.reduce((sum,b)=>sum+b.count,0)
        for(const bucket of buckets)stats.addRow([...common,row,bucket.option,bucket.count,rate(bucket.count,n)])
      }
    }
    const answers=book.addWorksheet('匿名答卷明细')
    answers.addRows([['本次导出序号','题目','答案','重点选项'],...data.flatMap((ballot,i)=>ballot.map(field=>[i+1,field.title,text(field.value),field.focus.join('、')]))])
    for(const sheet of book.worksheets){
      sheet.getRow(1).font={bold:true}
      sheet.columns.forEach((column,index)=>{column.width=index===0?36:23})
    }
    download('匿名测评统计.xlsx',await book.xlsx.writeBuffer() as ArrayBuffer,'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet')
  }catch(e){error.value=(e as Error).message}
  finally{loading.value=false}
}
</script>
<template>
  <el-alert v-if="error" :title="error" type="warning" :closable="false"/>
  <template v-if="summary">
    <div class="section-title"><h2>测评结果</h2><div class="inline"><el-button @click="async()=>{await refresh();if(tab!=='调查概况')await disclose()}">刷新统计</el-button><el-button :loading="loading" @click="exportResults">导出 Excel</el-button></div></div>
    <el-alert  :title="synthetic?'测试活动结果。仅成功提交的答卷计入回收。':'仅成功提交的答卷计入回收。'" type="info" :closable="false"/>
    <dl class="result-metrics" aria-label="回收指标">
      <div><dt>调研对象</dt><dd>{{summary.initialRoster}} 人</dd></div><div><dt>已回收问卷</dt><dd>{{summary.submitted}} 份</dd></div>
      <div><dt>未完成作答</dt><dd>{{summary.initialRoster-summary.submitted}} 人</dd></div><div><dt>回收率</dt><dd>{{rate(summary.submitted,summary.initialRoster)}}</dd></div>
    </dl>
    <el-tabs v-model="tab" @tab-change="(name:unknown)=>{if(name!=='调查概况')void disclose()}">
      <el-tab-pane label="调查概况" name="调查概况">
        <p>北京时间 {{date(summary.start)}} 至 {{date(summary.end)}} · 核验通过 {{summary.verified}} 人</p>
        <p class="muted">回收率以发布时名单为分母。发送任务含重试，不代表独立人数；受理、送达与填写状态分别计算。</p>
        <h3 class="spaced">每日回收</h3><el-table :data="summary.trend" empty-text="暂无回收"><el-table-column prop="date" label="日期（北京时间）"/><el-table-column prop="count" label="新增答卷"/></el-table>
        <h3 class="spaced">邀请发送情况</h3><el-table :data="summary.messages" empty-text="暂无邀请发送任务"><el-table-column prop="channel" label="渠道"/><el-table-column prop="tasks" label="发送任务"/><el-table-column prop="accepted" label="受理待确认"/><el-table-column prop="delivered" label="回执送达"/><el-table-column prop="failed" label="明确失败"/></el-table>
      </el-tab-pane>
      <el-tab-pane label="逐题统计" name="逐题统计">
        <p class="muted">选项占比以实际作答人数为分母。多选合计可超过 100%，矩阵每行单独计算。未作答指已经到达但未填写。</p>
        <section v-for="(q,index) in summary.questions" :key="q.id" class="question-result">
          <h3>{{index+1}}. {{q.title}}</h3>
          <p class="muted">{{q.type}} · 符合显示条件 {{q.eligible}} 人 · 应答范围（实际到达）{{q.reached}} 人 · 实际作答 {{q.answered}} 人 · 到达未答 {{q.reached-q.answered}} 人</p>
          <p v-if="q.average!==null">平均分 <strong>{{q.average.toFixed(2)}}</strong></p>
          <div v-for="option in q.distribution" :key="option.option" class="result-bar">
            <span>{{option.option}}</span><el-progress :show-text="false" :percentage="percentage(option.count,q.answered)"/>
            <span>{{option.count}} 人 · {{rate(option.count,q.answered)}}</span>
          </div>
          <section v-for="(cells,row) in q.matrix" :key="row" class="matrix-result"><h4>{{row}}</h4>
            <div v-for="cell in cells" :key="cell.option" class="result-bar">
              <span>{{cell.option}}</span><el-progress :show-text="false" :percentage="percentage(cell.count,cells.reduce((n,c)=>n+c.count,0))"/>
              <span>{{cell.count}} 人 · {{rate(cell.count,cells.reduce((n,c)=>n+c.count,0))}}</span>
            </div>
          </section>
          <template v-if="['单行文本','多行文本'].includes(q.type)">
            <p>匿名文字反馈 {{q.answered}} 条</p>
            <ul v-if="details" class="result-notes"><li v-for="(note,i) in notes.filter(n=>n.questionId===q.id)" :key="i">{{note.value}}</li></ul>
          </template>
        </section>
      </el-tab-pane>
      <el-tab-pane label="重点反馈" name="重点反馈">
        <p>至少涉及一项重点事项的匿名答卷 {{summary.focusedBallots}} 份。每份答卷只计一次。调查反馈供核查，不能据此认定违规事实。</p>
        <el-table :data="summary.focus" empty-text="本问卷未设置重点选项"><el-table-column prop="question" label="题目"/><el-table-column prop="option" label="重点选项"/><el-table-column prop="count" label="人数"/><el-table-column label="占作答人数"><template #default="{row}">{{rate(row.count,row.answered)}}</template></el-table-column></el-table>
        <div class="inline spaced"><select v-model="question" @change="item=''" aria-label="筛选题目"><option value="">全部题目</option><option v-for="q in summary.questions.filter(q=>summary?.focus.some(f=>f.questionId===q.id))" :key="q.id" :value="q.id">{{q.title}}</option></select><select v-model="item" aria-label="筛选重点事项"><option value="">全部重点事项</option><option v-for="o in [...new Set(summary.focus.filter(f=>!question||f.questionId===question).map(f=>f.option))]" :key="o" :value="o">{{o}}</option></select><input v-model.trim="keyword" placeholder="搜索反馈关键词"/></div>
        <ul><li v-for="(ballot,i) in flagged" :key="i"><p v-for="(f,j) in ballot" :key="j">{{f.title}}：{{f.value}}</p></li></ul>
      </el-tab-pane>
      <el-tab-pane label="匿名答卷" name="匿名答卷">
        <p v-if="details&&!details.length">暂无答卷</p>
        <el-collapse v-if="details"><el-collapse-item v-for="(ballot,i) in details" :key="i" :title="'本页答卷 '+(i+1)"><p v-for="(field,j) in ballot" :key="j">{{field.title}}：{{field.value}}</p></el-collapse-item></el-collapse>
      </el-tab-pane>
    </el-tabs>
  </template>
</template>
