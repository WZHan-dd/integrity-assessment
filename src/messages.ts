import {emailPattern,phonePattern,type Activity,type Contact} from './model'
export type Channel='短信'|'邮件'
export interface Template { id:string; revision?:number; name:string; channel:Channel; purpose:'邀请'|'提醒'; body:string }
export interface RecipientDelivery { phone:string; address:string; state:string; reason?:string }
export const channels:Channel[]=['短信','邮件']
export const variables=['活动名称','调查说明','截止时间','公共问卷链接']
export function renderMessage(body:string,a:Activity,origin=location.origin){
  const values:Record<string,string>={'活动名称':a.name,'调查说明':a.description,'截止时间':a.end.replace('T',' '),'公共问卷链接':origin+'/s/'+(a.slug??a.id),'链接':origin+'/s/'+(a.slug??a.id)}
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
