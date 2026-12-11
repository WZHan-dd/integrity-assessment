#!/usr/bin/env bash
set -euo pipefail
marker="${2:?需要数字验收编号}"
[[ "$marker" =~ ^[0-9]+$ ]]
project="$(cd "$(dirname "$0")/.." && pwd)"
browser(){ agent-browser --session integrity-activities-qa "$@"; }
run(){
  local flow
  flow=$(cat)
  browser eval "(async()=>{
    const all=(s)=>[...document.querySelectorAll(s)].filter(e=>e.getClientRects().length);
    const delay=(ms=250)=>new Promise(r=>setTimeout(r,ms));
    const check=(value,msg)=>{if(!value)throw Error(msg);};
    const has=(value)=>document.body.innerText.includes(value);
    const click=async(text,sel='button,[role=tab]')=>{const el=all(sel).find(e=>e.textContent.trim()===text);check(el,'缺少控件 '+text);el.click();await delay();};
    const fill=async(sel,value)=>{const el=all(sel).at(-1);check(el,'缺少输入 '+sel);el.value=value;el.dispatchEvent(new Event('input',{bubbles:true}));await delay();};
    const select=async(sel,index)=>{const el=all(sel).at(-1);check(el,'缺少选项 '+sel);el.selectedIndex=index;el.dispatchEvent(new Event('change',{bubbles:true}));await delay();};
    const radio=async(text)=>{const el=all('label').find(e=>e.textContent.trim()===text);check(el,'缺少答案 '+text);el.click();await delay();};
    const label='活动验收-$marker';
    const until=async(fn,msg)=>{for(let i=0;i<100;i++){if(fn())return;await delay(100)};throw Error(msg);};
    $flow
  })()"
}
browser open http://127.0.0.1:4173/
if [[ "$1" == create ]]; then
run <<'JS'
await click('问卷库');await click('新建问卷');
await fill('[placeholder="请输入问卷名称"]',label+'问卷');
await click('＋判断题');await fill('[placeholder="请输入题目内容"]','是否需要补充说明？');
await click('＋多行文本');await fill('[placeholder="请输入题目内容"]','冻结追问题干');
await click('整卷逻辑（0）');await click('添加显示规则');
await select('[aria-label="目标题目"]',2);await select('[aria-label="来源题目"]',1);await select('[aria-label="触发选项"]',1);await click('','.el-dialog__headerbtn');
await click('移动端预览');await radio('是');check(all('textarea[aria-label="冻结追问题干"]').length===1,'条件显示预览回归');await radio('否');check(!all('textarea[aria-label="冻结追问题干"]').length,'隐藏条件预览回归');await click('完成试答');
await click('','.el-dialog__headerbtn');await click('保存问卷');
const row=()=>all('tbody tr').find(r=>r.cells[0].innerText.trim()===label+'问卷');
await until(row,'问卷没有保存到真实列表');[...row().querySelectorAll('button')].find(b=>b.innerText.trim()==='发起测评').click();await delay();
await fill('[placeholder="请输入活动名称"]',label);await click('保存草稿');await until(()=>has('活动工作指引'),'未进入活动详情');
await click('导入调查对象');
return '问卷真实创建、条件预览及活动草稿入库通过';
JS
node "$project/tests/activity-fixture.mjs" "$project/.local/activity-roster-500.xlsx"
browser upload 'input[type=file]' "$project/.local/activity-roster-500.xlsx"
run <<'JS'
await until(()=>has('可导入 496 行，错误 4 行'),'500 行名单复核结果不符');
await radio('只看错误行');check(has('手机号重复')&&has('手机号格式错误')&&has('邮箱格式错误')&&has('姓名缺失'),'错误行提示不全');
await click('确认导入有效行');await until(()=>has('调查对象 496 人'),'真实名单没有保存');
await click('前往发布设置');await until(()=>has('确认发布设置'),'未进入发布设置');
await click('发布前检查');await until(()=>has('后端发布检查通过'),'服务端发布检查没有通过');
await click('确认发布');await click('确认发布','.el-message-box button');
await until(()=>has('准备群发'),'发布后未直接打开群发工作区');
await click('服务端预览');await until(()=>has('495 条可发送，1 条跳过'),'邮件缺失地址未提示');
await click('收起群发');
await click('消息模板');await click('新建消息模板');
await fill('[placeholder="请输入模板名称"]',label+'模板');
await fill('[placeholder="请输入模板内容"]','请参加{活动名称}并打开 {公共问卷链接}');
await click('保存模板');await until(()=>has(label+'模板'),'消息模板未保存');
await click('测评活动');await until(()=>all('tbody tr').some(r=>r.cells[0].textContent.includes(label)),'活动列表缺少记录');
await click(label);await until(()=>has('打开公共活动链接'),'发布链接没有生成');
const link=all('a[href^="/s/"]').at(-1);check(link&&!link.href.includes('?'),'链接包含跟踪参数');
await click('消息发送');await click('新建群发任务');
const selectEl=all('[aria-label="短信模板"]').at(-1);
selectEl.value=[...selectEl.options].find(o=>o.text===label+'模板').value;selectEl.dispatchEvent(new Event('change',{bubbles:true}));await delay();
await click('确认群发任务');await click('确认模拟群发','.el-message-box button');
await until(()=>all('tbody tr').filter(row=>row.innerText.includes('正式邀请（模拟）')).length===2,'正式请求没有形成两个批次');
await until(()=>all('button').filter(b=>b.innerText.trim()==='重试失败').length===2,'未记录两条 Mock 失败');
await click('发送明细');check(has('模拟供应商暂时失败'),'没有持久化失败原因');await click('','.el-dialog__headerbtn');
await click('重试失败');await click('确认重试','.el-message-box button');
await until(()=>has('邀请重试'),'失败重试没有形成新批次');
return 'Excel 表头别名、500 行复核、发布前检查、公共链接、模板、双渠道任务及重试通过';
JS
url=$(browser eval 'document.querySelector("a[href^=\"/s/\"]").href' | tr -d '"')
browser open "$url"
run <<'JS'
await until(()=>has('正式作答尚未开放'),'公开入口没有状态或未关闭作答');
check(!all('input,textarea').length,'公开入口暴露了表单');
return '公共入口只显示活动状态，不接受作答';
JS
elif [[ "$1" == after-restart ]]; then
run <<'JS'
await click('测评活动');await until(()=>all('tbody tr').some(r=>r.cells[0].textContent.includes(label)),'重启后活动缺失');
await click(label);await until(()=>has('调查对象 496 人'),'重启后名单丢失');
await click('消息发送');await until(()=>has('邀请重试'),'重启后消息批次及失败重试丢失');
await click('活动概览');await click('查看操作记录');check(has('创建模拟发送批次')&&has('重试 1 条失败消息'),'操作记录未保留');await click('','.el-dialog__headerbtn');
await click('消息模板');await until(()=>has(label+'模板'),'重启后消息模板丢失');
await click('问卷库');await until(()=>all('tbody tr').some(r=>r.cells[0].innerText.trim()===label+'问卷'),'原问卷丢失');
const row=all('tbody tr').find(r=>r.cells[0].innerText.trim()===label+'问卷');
[...row.querySelectorAll('button')].find(b=>b.innerText.trim()==='编辑').click();await delay();
const q=all('.question-tile').find(b=>b.innerText.includes('冻结追问题干'));q.click();await delay();
await fill('[placeholder="请输入题目内容"]','库中修订不影响历史活动');await click('保存问卷');
await until(()=>all('tbody tr').some(r=>r.cells[0].innerText.trim()===label+'问卷'&&r.innerText.includes('V2')),'原问卷新版本未写入');
await click('测评活动');await until(()=>all('tbody tr').some(r=>r.cells[0].textContent.includes(label)),'活动无法查询');
await click(label);await click('调查问卷');check(has('冻结追问题干')&&!has('库中修订不影响历史活动'),'发布快照被修改');
await click('活动概览');await click('结束活动');await click('结束活动','.el-message-box button');
await until(()=>has('归档活动'),'结束后无归档入口');await click('归档活动');await click('归档活动','.el-message-box button');
await until(()=>has('查看已归档活动'),'归档后未显示明确路径');await click('查看已归档活动');await click(label);
await click('恢复至已结束');await click('恢复至已结束','.el-message-box button');await until(()=>!has('此活动已归档'),'未恢复已结束');
await click('复制活动');await until(()=>has('设置测评活动'),'历史复制没创建新草稿');await click('保存草稿');
await until(()=>has('调查对象 0 人'),'复制错误带入名单');
await click('消息发送');check(has('暂无发送记录'),'历史消息被复制');
return '重启持久化、版本冻结、归档查询及恢复、历史复制隔离通过';
JS
else
  printf '用法: %s {create|after-restart} 数字编号\n' "$0" >&2
  exit 2
fi
