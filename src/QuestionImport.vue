<script setup lang="ts">
import {computed,nextTick,ref} from 'vue'
import {ElMessageBox} from 'element-plus'
import {choices,clone,types,uid,type Question,type Rule,type Survey} from './model'
import {localRecognition,validateRecognition,type RecognitionResult} from './recognition'
import {extractMaterial} from './extract-material'
import {checkSurvey} from './check'
const templateRoot=import.meta.env.BASE_URL+'templates/questionnaire'
const props=defineProps<{initialRequest?:boolean}>()
const emit=defineEmits<{close:[];apply:[Question[],Rule[],boolean,{title:string;description:string;text:string;label:string;note:string}]}>()
const text=ref(''), error=ref(''), busy=ref(false), replace=ref(false), kind=ref<'material'|'request'>(props.initialRequest?'request':'material')
const label=ref(props.initialRequest?'自然语言需求':'粘贴材料'), result=ref<RecognitionResult>(), selected=ref<number>(), acknowledged=ref(false)
const rows=computed(()=>result.value?.questions??[])
const issues=computed(()=>result.value?.issues??[])
const affected=computed(()=>new Set([...issues.value.flatMap(i=>i.question===undefined?[]:[i.question]),...checks.value.filter(i=>i.level==='错误'&&i.question).map(i=>rows.value.findIndex(q=>q.id===i.question))]))
async function fillExample(){
  try{
    const response=await fetch(templateRoot+'.txt')
    if(!response.ok)throw Error('示例加载失败，请重试')
    text.value=await response.text();label.value='纯文本示例';result.value=undefined;error.value=''
  }catch(e){error.value=(e as Error).message}
}
const checks=computed(()=>result.value?checkSurvey({id:'recognition',version:0,name:result.value.title||'待命名问卷',description:result.value.description,questions:rows.value,rules:result.value.rules}):[])
async function runRecognition(){
  if(!text.value.trim()){error.value='请先粘贴问卷材料或输入调查需求。';return}
  if(text.value.length>120000){error.value='文字超过 12 万字符，请拆分后识别。';return}
  busy.value=true;error.value='';result.value=undefined;selected.value=undefined;acknowledged.value=false
  try{result.value=validateRecognition(await localRecognition.recognize({text:text.value,kind:kind.value})).result}
  catch(e){error.value=(e as Error).message}finally{busy.value=false}
}
async function upload(e:Event){
  const input=e.target as HTMLInputElement,file=input.files?.[0]
  if(!file)return
  busy.value=true;error.value='';result.value=undefined;text.value='';kind.value='material';label.value=file.name
  try{text.value=await extractMaterial(file);await runRecognition()}
  catch(e){error.value='读取失败：'+(e as Error).message;busy.value=false}
  finally{input.value=''}
}
function setOptions(q:Question, value:string){
  const old=choices(q)
  q.options=value.split('|').map(v=>v.trim()).filter(Boolean)
  q.optionIds=q.options.map((label,i)=>old.find(o=>o.label===label)?.id??(old.length===q.options.length?old[i]?.id:undefined)??uid())
  if(new Set(q.optionIds).size!==q.optionIds.length)q.optionIds=q.options.map(()=>uid())
}
function typeChange(q:Question,value:string){q.type=value as Question['type'];q.optionIds=choices(q).map(()=>uid());if(q.type==='说明文字')q.required=false}
async function locate(index:number|undefined){
  if(index===undefined||index<0)return
  selected.value=index
  await nextTick()
  document.querySelector('[data-recognition-row="'+index+'"]')?.scrollIntoView({block:'center'})
  document.querySelector<HTMLElement>('[data-recognition-row="'+index+'"] input')?.focus({preventScroll:true})
}
async function apply(){
  const r=result.value
  if(!r||(!rows.value.length&&!text.value.trim()))return
  if(replace.value)try{await ElMessageBox.confirm('替换会清除当前草稿的题目和规则。','确认替换',{confirmButtonText:'替换草稿',cancelButtonText:'取消'})}catch{return}
  const note=[r.mode,...r.issues.map(i=>'第 '+i.line+' 行：'+i.message)].join('\n')
  emit('apply',clone(r.questions),clone(r.rules),replace.value,{title:r.title.trim(),description:r.description,text:text.value,label:label.value,note})
}
</script>
<template>
<el-dialog :model-value="true" title="从材料识别问卷" width="min(1120px,96vw)" @close="emit('close')">
  <p class="muted">下载模板或上传已有问卷，也可粘贴文本。核对题型、选项、必填和规则后，再生成可编辑问卷。</p>
  <div class="inline spaced">
    <el-radio-group v-model="kind" @change="result=undefined;error='';label=kind==='request'?'自然语言需求':'粘贴材料'"><el-radio-button value="material">问卷材料</el-radio-button><el-radio-button value="request">自然语言需求</el-radio-button></el-radio-group>
    <label v-if="kind==='material'" class="file-label">上传 Word、Excel 或 PDF <input type="file" accept=".docx,.xlsx,.pdf" aria-label="上传问卷材料" :disabled="busy" @change="upload"/></label>
  </div>
  <div v-if="kind==='material'" class="inline spaced">
    <a :href="templateRoot+'.docx'" download="问卷导入模板.docx">下载 Word 模板</a>
    <a :href="templateRoot+'.xlsx'" download="问卷导入模板.xlsx">下载 Excel 模板</a>
    <a :href="templateRoot+'.txt'" download="问卷粘贴示例.txt">下载纯文本示例</a>
    <el-button link @click="fillExample">填入纯文本示例</el-button>
  </div>
  <p class="muted spaced">{{kind==='material'?'可直接使用常见编号、题型标记或字母选项。可提取文字的文件会自动进入识别。':'企业 AI 待接入。可在此使用合成示例测试编辑流程。'}}</p>
  <el-input v-model="text" class="spaced" type="textarea" :rows="result?3:6" :placeholder="kind==='material'?'粘贴问卷原文':'描述调查对象、目的和期望题型'" @input="result=undefined"/>
  <el-button class="spaced" type="primary" :loading="busy" @click="runRecognition">{{kind==='material'?'识别问卷':'生成合成示例'}}</el-button>
  <el-alert v-if="error" class="spaced" :title="error" type="error" :closable="false"/>
  <template v-if="result">
    <div class="section-title spaced"><h3>{{result.mode}} · {{rows.length-affected.size}} 道可导入 · {{affected.size}} 道需修正 · {{result.rules.length}} 条已匹配逻辑</h3><span class="muted">{{issues.length}} 项待核对 · {{checks.filter(i=>i.level==='错误').length}} 项问卷检查错误</span></div>
    <div class="two-columns"><label>问卷标题 <el-input v-model="result.title" aria-label="识别标题" placeholder="可在设计器中补充"/></label><label>调查说明 <el-input v-model="result.description" aria-label="识别说明"/></label></div>
    <details v-if="issues.length||checks.length" class="panel spaced" open>
      <summary>集中核对与修正建议</summary>
      <div class="recognition-review">
        <div v-for="(i,index) in issues" :key="'m'+index" class="check-item"><div><strong>原文第 {{i.line}} 行 · {{i.message}}</strong><p class="muted">{{i.original}}</p><p>可在下方修正题干、题型或选项。条件规则可在生成后用整卷逻辑调整。</p></div><el-button v-if="i.question!==undefined" link type="primary" @click="locate(i.question)">定位题目</el-button></div>
        <div v-for="(i,index) in checks" :key="'c'+index" class="check-item"><div><strong>{{i.level}} · {{i.message}}</strong><p class="muted">{{i.fix}}</p></div><el-button v-if="i.question" link type="primary" @click="locate(rows.findIndex(q=>q.id===i.question))">定位题目</el-button></div>
      </div>
    </details>
    <div class="recognition-rows spaced">
      <div v-for="(q,i) in rows" :key="q.id" :data-recognition-row="i" class="panel recognition-row" :class="{'issue-focus':selected===i}">
        <div><strong>第 {{i+1}} 题</strong><pre class="recognition-source">{{result.evidence[i]?.text??'无逐题原文，参见上方材料。'}}</pre></div>
        <div>
          <div class="inline"><select :value="q.type" :aria-label="'第 '+(i+1)+' 题题型'" @change="typeChange(q,($event.target as HTMLSelectElement).value)"><option v-for="type in types" :key="type">{{type}}</option></select><el-checkbox v-model="q.required" :disabled="q.type==='说明文字'">必填</el-checkbox></div>
          <el-input v-model="q.title" :aria-label="'第 '+(i+1)+' 题题干'" class="spaced"/>
          <el-input v-if="['单选题','多选题','下拉选择题','矩阵单选题'].includes(q.type)" :model-value="q.options.join('|')" :aria-label="'第 '+(i+1)+' 题选项'" class="spaced" placeholder="选项以 | 分隔" @change="(value:string)=>setOptions(q,value)"/>
          <p v-if="q.type==='评分题'" class="muted">评分 {{q.scoreMin??1}}–{{q.scoreMax??5}} 分</p>
          <p v-if="q.maxChoices" class="muted">最多选择 {{q.maxChoices}} 项</p>
        </div>
      </div>
    </div>
    <el-radio-group v-model="replace" class="spaced"><el-radio :value="false">追加到当前问卷</el-radio><el-radio :value="true">替换当前草稿题目</el-radio></el-radio-group>
    <el-checkbox v-if="issues.length" v-model="acknowledged" class="spaced">已查看待核对项，保留原文并带入设计器</el-checkbox>
  </template>
  <template #footer><el-button @click="emit('close')">取消</el-button><el-button type="primary" :disabled="!result||(issues.length>0&&!acknowledged)" @click="apply">生成可编辑草稿</el-button></template>
</el-dialog>
</template>
