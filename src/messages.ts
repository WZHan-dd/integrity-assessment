import {emailPattern,phonePattern,type Activity,type Contact} from './model'
export type Channel='短信'|'邮件'
export interface Template { id:string; revision?:number; name:string; channel:Channel; purpose:'邀请'|'提醒'|'截止提醒'; body:string; subject?:string; preset?:boolean }
export interface RecipientDelivery { phone:string; address:string; state:string; reason?:string;guidance?:string }
export const channels:Channel[]=['短信','邮件']
export const templatePresets:Template[]=channels.flatMap(channel=>([
  {purpose:'邀请',name:'调查邀请',body:'您好，诚邀您参加「{活动名称}」。请于 {截止时间} 前填写：{公共问卷链接}'},
  {purpose:'提醒',name:'调查提醒',body:'温馨提醒，「{活动名称}」正在进行，问卷链接：{公共问卷链接}'},
  {purpose:'截止提醒',name:'截止提醒',body:'「{活动名称}」将于 {截止时间} 截止，问卷链接：{公共问卷链接}'},
] as const).map(x=>({...x,id:'preset-'+channel+'-'+x.purpose,channel,name:x.name+'（'+channel+'）',preset:true,subject:channel==='邮件'?x.name+' · {活动名称}':''})))
export function smsLength(text:string){
  return {characters:text.length,segments:text.length<=70?Number(text.length>0):Math.ceil(text.length/67)}
}
export const variables=['活动名称','调查说明','截止时间','公共问卷链接']
export function renderMessage(body:string,a:Activity,origin=location.origin){
  const link=a.publicUrl??origin+'/s/'+(a.slug??a.id)
  const values:Record<string,string>={'活动名称':a.name,'调查说明':a.description,'截止时间':a.end.replace('T',' '),'公共问卷链接':link,'链接':link}
  return body.replace(/\{([^{}]+)\}/g,(token,key)=>values[key]??token)
}
export function simulateRecipients(people:Contact[],channel:Channel):RecipientDelivery[]{
  let failed=false
  return people.map(p=>{
    const address=channel==='短信'?p.phone:p.email
    if(!(channel==='短信'?phonePattern:emailPattern).test(address))return {phone:p.phone,address,state:'地址无效'}
    if(!failed){failed=true;return {phone:p.phone,address,state:'可重试'}}
    return {phone:p.phone,address,state:'已发送'}
  })
}

export interface InvitationTransport {
  send(recipients:Contact[],channel:Channel):Promise<RecipientDelivery[]>
  test(address:string,channel:Channel):Promise<RecipientDelivery[]>
}

export const localInvitationTransport:InvitationTransport = {
  async send(recipients,channel){return simulateRecipients(recipients,channel)},
  async test(address){return [{phone:'',address,state:'已发送'}]},
}
