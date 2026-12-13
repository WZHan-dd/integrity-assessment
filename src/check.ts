import {choiceTypes,choices,scoreRange,pathFor,questionNumbers,types,upgrade,type Answer,type Question,type Rule,type Survey} from './model'
export interface Issue { level:'错误'|'待确认'|'建议'; question?:string; rule?:string; field:string; message:string; fix:string }
export function describe(rule:Rule,survey:Survey){
  const numbers=questionNumbers(survey.questions)
  const name=(id:string)=>{
    const question=survey.questions.find(q=>q.id===id)
    if(!question)return '未指定或已删除的题目'
    return (question.type==='说明文字'?'说明文字':'第 '+numbers.get(id)+' 题')+'「'+(question.title||'未命名')+'」'
  }
  const clauses=rule.conditions.map(c=>{
    const q=survey.questions.find(item=>item.id===c.questionId)
    return name(c.questionId)+c.operator+'「'+(q?choices(q).find(o=>o.id===c.optionId)?.label??'未指定或已删除的选项':'未指定选项')+'」'
  }).join(' '+rule.relation+' ')
  return (rule.action==='显示'?'':('回答 '+name(rule.anchor)+' 后，'))+'若 '+(clauses||'未设置条件')+'，'+(rule.action==='结束'?'结束问卷':(rule.action==='显示'?'显示 ':'跳转至 ')+name(rule.target))
}
function scenarios(survey:Survey,sourceIds:Set<string>){
  const domains:[string,Answer[]][]=[]
  let size=1
  for(const q of survey.questions.filter(q=>sourceIds.has(q.id))){
    const ids=choices(q).map(o=>o.id)
    if(q.type==='多选题'&&ids.length>8)return
    const values:Answer[]=q.type==='多选题'?Array.from({length:2**ids.length-1},(_,i)=>ids.filter((_,bit)=>Boolean((i+1)&(1<<bit)))):ids
    if(q.type==='多选题'){
      for(let i=values.length-1;i>=0;i--){
        const selected=values[i] as string[]
        if(selected.length>(q.maxChoices??ids.length)||(selected.length>1&&selected.some(id=>q.exclusiveOptions?.includes(id))))values.splice(i,1)
      }
    }
    if(!q.required)values.push('')
    size*=Math.max(1,values.length)
    if(size>4096)return
    domains.push([q.id,values])
  }
  const rows:Record<string,Answer>[]=[{}]
  for(const [id,values] of domains)if(values.length)rows.splice(0,rows.length,...rows.flatMap(row=>values.map(value=>({...row,[id]:value}))))
  return rows
}
export function checkSurvey(input:Survey):Issue[]{
  const s=upgrade(input), issues:Issue[]=[]
  const add=(message:string,fix:string,field:string,question?:string,rule?:string,level:Issue['level']='错误')=>issues.push({level,question,rule,field,message,fix})
  const index=(id:string)=>s.questions.findIndex(q=>q.id===id)
  if(!s.name.trim())add('缺少问卷标题','填写能识别用途的标题','name')
  if(!s.questions.some(q=>q.type!=='说明文字'))add('至少需要一道作答题','从题型面板添加题目','add')
  const optionsValid=(q:Question)=>q.options.length>=2&&q.options.every(o=>o.trim())&&new Set(q.options.map(o=>o.trim())).size===q.options.length
  for(const q of s.questions){
    if(!q.title.trim())add('题干为空','填写题目内容','title',q.id)
    if(!types.includes(q.type))add('题型无效','重新选择题型','type',q.id)
    if(['单选题','多选题','下拉选择题','矩阵单选题'].includes(q.type)&&!optionsValid(q))add('选项为空、重复或少于两项','填写至少两个不同选项','options',q.id)
    if(q.type==='评分题'&&!scoreRange(q))add('评分范围无效','填写整数起止分值，区间最多 21 个分值','score',q.id)
    if(q.type==='多选题'&&q.maxChoices!==undefined&&(!Number.isInteger(q.maxChoices)||q.maxChoices<1||q.maxChoices>q.options.length))add('多选上限无效','填写 1 至选项数量之间的整数','options',q.id)
    if(q.type==='多选题'&&q.exclusiveOptions?.some(id=>!choices(q).some(o=>o.id===id)))add('互斥选项已删除','重新选择当前题目的互斥选项','options',q.id)
    if(q.type==='矩阵单选题'&&(!q.rows.length||q.rows.some(r=>!r.trim())||new Set(q.rows).size!==q.rows.length))add('矩阵行为空或重复','填写不重复的矩阵行','rows',q.id)
    if(typeof q.required!=='boolean'||(q.type==='说明文字'&&q.required))add('必答配置不适用','修正必答设置，说明文字应为非必答','required',q.id)
  }
  const rules=s.rules!
  for(const r of rules){
    const point=r.action==='显示'?r.target:r.anchor
    const at=index(point)
    const problem=(msg:string,fix:string)=>add(msg,fix,'logic',point,r.id)
    if(at<0)problem('规则的作用题目不存在','选择现有题目或删除规则')
    if(r.action==='跳转'&&index(r.target)<=at)problem('跳转目标缺失或可能形成循环','选择触发题之后的现有题目')
    if(!r.conditions.length)problem('缺少触发条件','添加至少一条答案条件')
    for(const c of r.conditions){
      const from=index(c.questionId), q=s.questions[from]
      if(from<0){problem('引用的来源题目已删除或未设置','重新选择来源题目');continue}
      if(from>at||(from===at&&r.action==='显示'))problem('来源题目尚未作答','改用前置题目，或调整排序')
      if(!choiceTypes.includes(q.type)||!choices(q).some(o=>o.id===c.optionId))problem('引用的选项已删除或未设置','选择来源题目的现有选项')
    }
    const inputs=scenarios(s,new Set(r.conditions.map(c=>c.questionId)))
    if(inputs&&!inputs.some(values=>conditionMatches(r,values)))problem('规则条件无法同时或单独成立','检查互斥选项与且 / 或关系')
  }
  if(!issues.some(i=>i.level==='错误')){
    const inspected=new Set<string>()
    for(const r of rules.filter(r=>r.action!=='显示')){
      const peers=rules.filter(other=>other.id!==r.id&&other.action!=='显示'&&other.anchor===r.anchor&&(other.action!==r.action||other.target!==r.target))
      for(const peer of peers){
        const pair=[r.id,peer.id].sort().join(':')
        if(inspected.has(pair))continue
        inspected.add(pair)
        const sample=scenarios(s,new Set([...r.conditions,...peer.conditions].map(c=>c.questionId)))
        if(!sample||sample.some(v=>conditionMatches(r,v)&&conditionMatches(peer,v)))add('同一答题节点存在重叠的跳转或结束动作','调整条件使两条规则互斥','logic',r.anchor,r.id)
      }
    }
    const sourceIds=new Set(rules.flatMap(r=>r.conditions.map(c=>c.questionId)))
    const all=scenarios(s,sourceIds)
    if(!all)add('这份问卷有多条条件规则，请确认常见作答路径。','通过移动端试答核对典型回答能否看到应答的题目。','logic',undefined,undefined,'待确认')
    else {
      const marked=Object.fromEntries(s.questions.filter(q=>!sourceIds.has(q.id)&&q.type!=='说明文字').map(q=>[q.id,'已作答']))
      const reached=new Set(all.flatMap(a=>pathFor(s,{...marked,...a}).questions.map(q=>q.id)))
      for(const q of s.questions)if(!reached.has(q.id))add('题目无法到达','检查前置跳转、结束与显示条件','logic',q.id)
    }
  }
  for(const rule of rules.filter(r=>r.action==='显示')){
    if(issues.some(i=>i.level==='错误'&&(i.rule===rule.id||i.question===rule.target)))continue
    const target=s.questions.find(q=>q.id===rule.target)
    if(target)add(describe(rule,s)+'。请确认符合调查要求。','如需更改触发答案，打开此条规则；也可分别选择不同答案试答。','logic',rule.target,rule.id,'待确认')
  }
  return issues
}
function conditionMatches(r:Rule,values:Record<string,Answer>){
  const checks=r.conditions.map(c=>{
    const value=values[c.questionId]
    if(!value)return false
    const hit=Array.isArray(value)?value.includes(c.optionId):value===c.optionId
    return c.operator==='选择了'?hit:!hit
  })
  return checks.length>0&&(r.relation==='且'?checks.every(Boolean):checks.some(Boolean))
}
