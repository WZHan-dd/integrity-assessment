import {upgrade,type Survey} from './model'

const root='/admin-api/integrity/questionnaires'
export class QuestionnaireError extends Error {
  constructor(message:string,readonly field='',readonly status=0){super(message)}
}
export async function callApi<T>(url:string,method='GET',body?:unknown):Promise<T>{
  const controller=new AbortController()
  const timer=setTimeout(()=>controller.abort(),20000)
  let response:Response
  try{
    response=await fetch(url,{
      method,credentials:'same-origin',signal:controller.signal,
      headers:body===undefined?undefined:{'Content-Type':'application/json'},
      body:body===undefined?undefined:JSON.stringify(body),
    })
  }catch{
    if(controller.signal.aborted)throw new QuestionnaireError('请求超时，请刷新确认操作结果后再重试')
    throw new QuestionnaireError('网络连接失败，请检查网络后重试')
  }finally{clearTimeout(timer)}
  const result=await response.json().catch(()=>null)
  if(response.status===401&&url.startsWith('/admin-api/integrity/')&&!url.includes('/auth/'))
    window.dispatchEvent(new Event('integrity-auth-expired'))
  if(!response.ok||!result||result.code!==0){
    throw new QuestionnaireError(result?.msg||'业务服务未返回有效结果',result?.data?.field||'',response.status)
  }
  return result.data as T
}
const request=<T>(path='',method='GET',body?:unknown)=>callApi<T>(root+path,method,body)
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
