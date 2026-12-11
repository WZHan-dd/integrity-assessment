import {status,type Activity} from './model'
import type {Database} from './mock'
export function actions(a:Activity,db:Database){
  const draft=!a.published&&!a.archived
  const involved=db.deliveries.some(d=>d.activityId===a.id&&['正式邀请（模拟）','邀请重试','作答验证码（模拟）'].includes(d.kind))||
    db.redeemed.some(token=>token.startsWith(a.id+':'))||db.responses.some(r=>r.activityId===a.id)
  const state=status(a)
  return {draft,remove:draft&&!involved,retract:a.published&&!a.archived&&!a.ended&&!involved&&state!=='已结束',end:state==='进行中'||state==='未开始',archive:state==='已结束',restore:a.archived&&a.published,send:state==='未开始'||state==='进行中'}
}
