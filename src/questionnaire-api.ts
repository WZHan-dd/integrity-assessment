import {upgrade,type Survey} from './model'

const root='/admin-api/integrity/questionnaires'
export class QuestionnaireError extends Error {
  constructor(message:string,readonly field='',readonly status=0){super(message)}
}
async function request<T>(path='',method='GET',body?:unknown):Promise<T>{
  let response:Response
  try{
    response=await fetch(root+path,{
      method,credentials:'same-origin',
      headers:body===undefined?undefined:{'Content-Type':'application/json'},
      body:body===undefined?undefined:JSON.stringify(body),
    })
  }catch{throw new QuestionnaireError('问卷服务连接失败，请检查本地后端后重试')}
  const result=await response.json().catch(()=>null)
  if(!response.ok||!result||result.code!==0){
    throw new QuestionnaireError(result?.msg||'问卷服务未返回有效结果',result?.data?.field||'',response.status)
  }
  return result.data as T
}
export const questionnaireApi={
  async list(){
    const result:Survey[]=[]
    for(let pageNo=1;pageNo<=100000;pageNo++){
      const page=await request<Survey[]>('?pageNo='+pageNo+'&pageSize=100')
      result.push(...page)
      if(page.length<100)return result
    }
    throw new QuestionnaireError('问卷列表超过可加载范围')
  },
  get:(id:string)=>request<Survey>('/'+encodeURIComponent(id)),
  versions:(id:string)=>request<Survey[]>('/'+encodeURIComponent(id)+'/versions'),
  validate:(survey:Survey)=>request<null>('/validate','POST',upgrade(survey)),
  save:(survey:Survey)=>survey.version
    ?request<Survey>('/'+encodeURIComponent(survey.id),'PUT',upgrade(survey))
    :request<Survey>('','POST',upgrade(survey)),
  copy:(survey:Survey)=>request<Survey>('/'+encodeURIComponent(survey.id)+'/copy','POST',{version:survey.version}),
  delete:(survey:Survey)=>request<null>('/'+encodeURIComponent(survey.id)+'?version='+survey.version,'DELETE'),
}
