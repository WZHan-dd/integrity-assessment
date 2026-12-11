import {choices,question,types,type Question,type Rule,type Survey} from './model'
import {checkSurvey} from './check'
import {identify,parseText} from './question-import'

export type RecognitionIssue={line:number; question?:number; message:string; original:string}
export interface RecognitionResult {
  title:string
  description:string
  questions:Question[]
  rules:Rule[]
  issues:RecognitionIssue[]
  evidence:{number:string;start:number;end:number;text:string}[]
  mode:'规则识别'|'合成示例'|'企业模型'
}
export interface RecognitionProvider {
  recognize(input:{text:string; kind:'material'|'request'}):Promise<unknown>
}
const numbered=/^\s*(?:第\s*)?(\d{1,3})(?:\s*题\s*[:：.]?|\s*[.、．)）:：])\s*(\S.*)$/
const logicHint=/^(?:逻辑[:：]?\s*)?(?:(?:若|如果|仅当|当|选择|选|答|回答|由第).*(?:显示|跳|转|结束|终止|继续|追问)|(?:显示|跳转|结束)[:：])/
const optionStart=/(?:^|[\s；;，,])([A-ZＡ-Ｚ])[.、．:：)）]\s*/g
const typeAliases:[RegExp,Question['type']][]=[[/矩阵/,'矩阵单选题'],[/下拉/,'下拉选择题'],[/多选|最多选|可选\s*\d|限选/,'多选题'],[/判断|是非/,'判断题'],[/评分|打分|量表|\d+\s*(?:[-—–~～至到])\s*\d+\s*分/,'评分题'],[/单选/,'单选题'],[/多行|问答|简答|开放/,'多行文本'],[/单行|填空/,'单行文本'],[/数字|数值/,'数字题'],[/说明文字/,'说明文字']]
function optionParts(text:string){
  const tokens=[...text.matchAll(optionStart)]
  return {stem:tokens.length?text.slice(0,tokens[0].index).trim():text, options:tokens.map((tag,i)=>({code:tag[1].normalize('NFKC'),label:text.slice(tag.index!+tag[0].length,tokens[i+1]?.index??text.length).trim().replace(/[；;,，]+$/,'')}))}
}
function optionValue(q:Question,code:string,labels:Map<string,string>){
  const plain=code.replace(/^[「“"'【（(]|[」”"'】）)]$/g,'').trim()
  return choices(q).find(o=>o.label===plain||o.label===labels.get(plain.toUpperCase()))?.id
}
export function recognizeMaterial(text:string):RecognitionResult {
  const result:RecognitionResult={title:'',description:'',questions:[],rules:[],issues:[],evidence:[],mode:'规则识别'}
  const lines=text.replace(/^\uFEFF/,'').split(/\r?\n/)
  if(lines.some(line=>/^(题型[\t｜]|(?:单选题|多选题|判断题|评分题|矩阵单选题|下拉选择题|单行文本|多行文本|说明文字|数字题)[\t｜])/.test(line))){
    const rows=parseText(text)
    const parsed=identify(rows)
    if(rows.some(r=>types.includes(r.type as Question['type']))){
      result.questions=parsed.questions;result.rules=parsed.rules
      rows.forEach((row,i)=>{
        result.evidence.push({number:String(i+1),start:row.line,end:row.line,text:lines[row.line-1]})
        if(parsed.errors[i])result.issues.push({line:row.line,question:i,message:parsed.errors[i],original:lines[row.line-1]})
      })
      return result
    }
  }
  const labels:Map<string,string>[]=[]
  const refs=new Map<string,number>()
  const instructions:{text:string;line:number;owner:number}[]=[]
  const intro:string[]=[]
  let current=-1
  for(const [i,raw] of lines.entries()){
    const line=raw.trim()
    if(!line)continue
    const match=line.match(numbered)
    const templateType=typeAliases.find(([re])=>re.test(line.slice(0,20)))?.[1]
    const startsQuestion=!!match||/^[【[(（](?:单选|多选|判断|评分|填空|问答|矩阵|下拉|说明|数字)[^】\])）]*[】\])）]/.test(line)||
      (!logicHint.test(line)&&!optionParts(line).options.length&&/[？?]$/.test(line))
    if(startsQuestion){
      current=result.questions.length
      const number=match?.[1]??String(current+1)
      if(refs.has(number))result.issues.push({line:i+1,question:current,message:'题号重复，请核对涉及该题号的逻辑。',original:raw})
      else refs.set(number,current)
      const {stem,options}=optionParts(match?.[2]??line)
      const q=question(templateType??(options.length?'单选题':'多行文本'))
      q.title=stem.trim()
      q.options=options.map(o=>o.label)
      q.rows=[]
      q.required=!/选填|非必填|可不填/.test(line)&&/必填|必答|[*＊]/.test(line)
      result.questions.push(q)
      labels.push(new Map(options.map(o=>[o.code,o.label])))
      result.evidence.push({number,start:i+1,end:i+1,text:raw})
      continue
    }
    if(current<0){
      if(!result.title)result.title=line.replace(/^(?:问卷)?标题[:：]\s*/,'')
      else intro.push(line.replace(/^(?:调查)?说明[:：]\s*/,''))
      continue
    }
    const evidence=result.evidence[current]
    evidence.end=i+1;evidence.text+='\n'+raw
    const q=result.questions[current]
    if(logicHint.test(line)){instructions.push({text:line,line:i+1,owner:current});continue}
    const parts=optionParts(line)
    if(parts.options.length&&!parts.stem){
      q.options.push(...parts.options.map(o=>o.label))
      for(const o of parts.options)labels[current].set(o.code,o.label)
      continue
    }
    const listed=line.match(/^选项\s*[:：]\s*(.*)$/)
    if(listed){q.options.push(...listed[1].split(/[|；;]/).map(v=>v.trim()).filter(Boolean));continue}
    const matrixRows=line.match(/^矩阵行\s*[:：]\s*(.*)$/)
    if(matrixRows){q.rows.push(...matrixRows[1].split(/[|、；;]/).map(v=>v.trim()).filter(Boolean));continue}
    result.issues.push({line:i+1,question:current,message:'这段未归入题干或选项，请参照原文手动补充。',original:raw})
  }
  result.description=intro.join('\n')
  for(const [i,q] of result.questions.entries()){
    const e=result.evidence[i]
    const issue=(message:string)=>result.issues.push({line:e.start,question:i,message,original:e.text})
    const hint=typeAliases.find(([re])=>re.test(q.title))?.[1]
    if(hint)q.type=hint
    else if(q.options.length)q.type=q.options.length===2&&q.options.includes('是')&&q.options.includes('否')?'判断题':'单选题'
    else issue('题型未明确，暂按多行文本，请核对。')
    if(!q.required&&!/选填|非必填|可不填/.test(q.title))issue('必填属性未注明，暂设为选填，请按需要修改。')
    if(q.type==='评分题'){
      const range=q.title.match(/(\d+)\s*(?:[-—–~～至到])\s*(\d+)\s*分?/)
      if(range&&+range[1]<=+range[2]&&+range[2]-+range[1]<=20){q.scoreMin=+range[1];q.scoreMax=+range[2]}
      else issue('评分范围未能确定，暂用 1–5 分。')
    }
    if(q.type==='多选题'){
      const max=q.title.match(/(?:至多|最多|限)(?:选择|选)?\s*(\d+)/)
      if(max)q.maxChoices=+max[1]
      if(/互斥|不可同时|不能同时/.test(e.text)){
        const exclusive=q.options.filter(option=>option&&e.text.includes(option+'互斥'))
        if(exclusive.length)q.exclusiveOptions=choices(q).filter(o=>exclusive.includes(o.label)).map(o=>o.id)
        else issue('发现互斥说明，需在题目属性中确认互斥选项。')
      }
    }
    if(['单选题','多选题','矩阵单选题','下拉选择题'].includes(q.type)&&q.options.length<2)issue('选项不足，请补充原始选项。')
    if(q.type==='说明文字')q.required=false
  }
  for(const {text:line,line:number,owner} of instructions){
    const expression=line.match(/^(?:逻辑[:：]?\s*)?(?:若|如果|当|仅当)?\s*(?:第\s*(\d+)\s*题\s*)?(?:选择|选|回答|答)\s*(.+?)\s*[,，；;]\s*(显示|跳至|跳到|跳转至|跳转到|转到|追问|结束|终止)(?:\s*第?\s*(\d+)\s*题?)?\s*(?:问卷)?[。.]?$/)
    const match=expression??line.match(/^(?:若|如果)?\s*(?:第\s*(\d+)\s*题\s*)?(?:选择|选|回答|答)\s*([A-ZＡ-Ｚ])\s*(显示|跳至|跳到|跳转至|跳转到|转到|追问|结束|终止)\s*(?:第?\s*(\d+)\s*题?)?(?:问卷)?[。.]?$/)
    if(match){
      const [,numberFrom,choice,verb,numberTo]=match
      const from=numberFrom?refs.get(numberFrom):owner
      const to=numberTo?refs.get(numberTo):undefined
      const q=from===undefined?undefined:result.questions[from]
      const action:Rule['action']=/结束|终止/.test(verb)?'结束':/显示|追问/.test(verb)?'显示':'跳转'
      const option=q&&optionValue(q,choice,labels[from!])
      if(q&&option&&(action==='结束'||(to!==undefined&&to>from!))){
        result.rules.push({id:q.id+'-line-'+number,action,anchor:action==='显示'?'':q.id,target:to===undefined?'':result.questions[to].id,relation:'且',conditions:[{questionId:q.id,optionId:option,operator:'选择了'}]})
        continue
      }
    }
    result.issues.push({line:number,question:owner,message:'条件或目标无法明确匹配，请按原文在整卷逻辑中修正。',original:line})
  }
  if(!result.questions.length)result.issues.push({line:1,message:'未找到可确定的题目。原文仍可查看，可手动添加题目。',original:text})
  return result
}

export const localRecognition:RecognitionProvider={
  async recognize({text,kind}){
    if(kind==='material')return recognizeMaterial(text)
    const draft=recognizeMaterial('合作方廉洁测评示例\n请根据实际合作经历填写。\n1. 合作过程中是否遇到不规范行为？【单选，必填】\nA. 未遇到  B. 遇到过\n选B，显示第2题\n2. 请说明相关情况。【问答，选填】\n3. 请为流程透明度评分（1–5分，必填）。')
    draft.mode='合成示例'
    draft.issues.unshift({line:1,message:'这是合成示例。自然语言需求已保留，当前没有调用模型理解需求。',original:text})
    return draft
  }
}

export function validateRecognition(value:unknown):{result:RecognitionResult; checks:ReturnType<typeof checkSurvey>} {
  if(!value||typeof value!=='object')throw Error('识别服务未返回结构化数据')
  const result=value as RecognitionResult
  if(typeof result.title!=='string'||typeof result.description!=='string'||!Array.isArray(result.questions)||result.questions.length>500||
     !Array.isArray(result.rules)||!Array.isArray(result.evidence)||!Array.isArray(result.issues)||!['规则识别','合成示例','企业模型'].includes(result.mode))throw Error('识别结果结构不完整或题目超过 500 道')
  if(result.issues.some(i=>!i||typeof i.message!=='string'||typeof i.original!=='string'||!Number.isInteger(i.line)||(i.question!==undefined&&(!Number.isInteger(i.question)||i.question<0||i.question>=result.questions.length)))||
     result.evidence.some(e=>!e||typeof e.number!=='string'||typeof e.text!=='string'||!Number.isInteger(e.start)||!Number.isInteger(e.end)))throw Error('原文对照或待核对项结构无效')
  const strings=(items:unknown)=>Array.isArray(items)&&items.every(item=>typeof item==='string')
  const ids=new Set<string>()
  for(const q of result.questions){
    if(!q||typeof q.id!=='string'||!q.id||ids.has(q.id)||typeof q.title!=='string'||!types.includes(q.type)||typeof q.required!=='boolean'||!strings(q.options)||!strings(q.rows)||
       (q.optionIds!==undefined&&!strings(q.optionIds))||(q.exclusiveOptions!==undefined&&!strings(q.exclusiveOptions))||
       [q.scoreMin,q.scoreMax,q.maxChoices].some(num=>num!==undefined&&!Number.isSafeInteger(num)))throw Error('识别返回的题目字段无效')
    ids.add(q.id)
  }
  for(const r of result.rules){
    if(!r||typeof r.id!=='string'||typeof r.anchor!=='string'||typeof r.target!=='string'||!['显示','跳转','结束'].includes(r.action)||
       !['且','或'].includes(r.relation)||!Array.isArray(r.conditions)||r.conditions.some(c=>!c||typeof c.questionId!=='string'||typeof c.optionId!=='string'||!['选择了','未选择'].includes(c.operator)))throw Error('识别返回的逻辑字段无效')
  }
  const proposal:Survey={id:'recognition',name:result.title,description:result.description,version:0,questions:result.questions,rules:result.rules}
  return {result,checks:checkSurvey(proposal)}
}
