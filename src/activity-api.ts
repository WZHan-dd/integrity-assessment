import {callApi} from './questionnaire-api'
import type {Activity,Contact,Delivery,Survey} from './model'
import type {Template,Channel} from './messages'

const root='/admin-api/integrity/activities'
const templates='/admin-api/integrity/message-templates'
const path=(id:string)=>root+'/'+encodeURIComponent(id)
export interface GroupChange {action:'create'|'rename'|'delete'|'move';name?:string;previous?:string;phones?:string[]}
export interface Operation {actor:string;action:string;summary:string;time:string}
export type RosterInputMode='manual'|'paste'|'excel'
export interface ImportRow {line:number;person:Contact;error:string}
export interface SendRequest {
  requestId:string
  channels:Channel[]
  scope:'ALL'|'SELECTED'
  phones:string[]
  bodies:Record<Channel,string>
  test:Record<Channel,string>
  testOnly:boolean
  subject?:string
}
export interface SendPreview {link:string;subject?:string;peopleCount:number;channels:{channel:Channel;content:string;eligible:number;skipped:number;transport?:string}[]}
export const activityApi={
  list:(search='',status='')=>callApi<Activity[]>(root+'?'+new URLSearchParams({search,status})),
  get:(id:string)=>callApi<Activity>(path(id)),
  reserve:(a:Activity)=>callApi<Activity>(root+'/drafts/'+encodeURIComponent(a.id),'PUT',a),
  saveSurvey:(a:Activity,survey:Survey)=>callApi<Activity>(path(a.id)+'/draft-survey','PUT',{revision:a.revision,survey}),
  save:(a:Activity,publish=false,withRoster=true)=>{
    const base=a.revision?path(a.id):root
    return callApi<Activity>(base+(publish?'/publish':''),publish||!a.revision?'POST':'PUT',withRoster?a:{...a,people:undefined})
  },
  group:(a:Activity,change:GroupChange)=>callApi<Activity>(path(a.id)+'/groups','PUT',{...change,revision:a.revision}),
  extend:(a:Activity,end:string)=>callApi<Activity>(path(a.id)+'/deadline','PUT',{end,revision:a.revision}),
  check:(a:Activity)=>callApi<null>(root+'/check','POST',a),
  command:(id:string,action:string)=>callApi<Activity|null>(path(id)+'/commands/'+encodeURIComponent(action),'POST'),
  roster:(a:Activity,people:Contact[])=>callApi<Contact[]>(path(a.id)+'/roster?revision='+a.revision,'PUT',people),
  previewRoster:(id:string|undefined,rows:ImportRow[],replace:boolean)=>callApi<ImportRow[]>((id?path(id):root)+'/roster/preview','POST',{rows,replace}),
  importRoster:(id:string,rows:ImportRow[],replace:boolean,revision?:number)=>callApi<Activity&{importRows:ImportRow[]}>(path(id)+'/roster/import','POST',{rows,replace,revision}),
  operations:(id:string)=>callApi<Operation[]>(path(id)+'/operations'),
  exportRoster:(id:string)=>callApi<Contact[]>(path(id)+'/roster/export'),
  publicInfo:(slug:string)=>callApi<{name:string;status:string;start:string;end:string;submissionsEnabled:boolean;verificationEnabled?:boolean;description?:string;organizer?:string;successMessage?:string}>('/public-api/integrity/activities/'+encodeURIComponent(slug)),
  requestVerification:(slug:string,phone:string)=>callApi<{challengeId:string;retryAfterSeconds:number}>('/public-api/integrity/activities/'+encodeURIComponent(slug)+'/otp/request','POST',{phone}),
  verifyCode:(slug:string,challengeId:string,code:string)=>callApi<{verified:boolean}>('/public-api/integrity/activities/'+encodeURIComponent(slug)+'/otp/verify','POST',{challengeId,code}),
  listTemplates:()=>callApi<Template[]>(templates),
  saveTemplate:(t:Template)=>callApi<Template>(templates+(t.revision?'/'+encodeURIComponent(t.id):''),t.revision?'PUT':'POST',t),
  copyTemplate:(t:Template)=>callApi<Template>(templates+'/'+encodeURIComponent(t.id)+'/copy','POST'),
  deleteTemplate:(t:Template)=>callApi<null>(templates+'/'+encodeURIComponent(t.id)+'?revision='+t.revision,'DELETE'),
  batches:(id:string)=>callApi<Delivery[]>(path(id)+'/messages'),
  batch:(id:string,batch:string)=>callApi<Delivery>(path(id)+'/messages/'+encodeURIComponent(batch)),
  previewSend:(id:string,request:SendRequest)=>callApi<SendPreview>(path(id)+'/messages/preview','POST',request),
  send:(id:string,request:SendRequest)=>callApi<Delivery[]>(path(id)+'/messages','POST',request),
  retry:(id:string,batch:string,requestId:string)=>callApi<Delivery[]>(path(id)+'/messages/'+encodeURIComponent(batch)+'/retry','POST',{requestId}),
}
