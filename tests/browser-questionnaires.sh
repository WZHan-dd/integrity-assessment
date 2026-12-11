#!/usr/bin/env bash
set -euo pipefail
marker="${2:?需要数字验收编号}"
[[ "$marker" =~ ^[0-9]+$ ]]
project="$(cd "$(dirname "$0")/.." && pwd)"
browser(){ agent-browser --session integrity-persistence-qa "$@"; }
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
    const label='验收问卷-$marker';
    const until=async(fn,msg)=>{for(let i=0;i<28;i++){if(fn())return;await delay(100)};throw Error(msg);};
    $flow
  })()"
}
browser open http://127.0.0.1:4173/
if [[ "$1" == create ]]; then
run <<'JS'
await click('问卷库');check(!has('科技管理员')&&!all('[aria-label="切换演示角色"]').length,'残留独立角色切换');
await click('新建问卷');
await click('保存问卷');await until(()=>all('[data-field="name"].issue-focus').length,'后端校验没有定位标题');
await fill('[placeholder="请输入问卷名称"]',label);
await click('＋判断题');await fill('[placeholder="请输入题目内容"]','是否有补充情况？');
await click('＋多行文本');await fill('[placeholder="请输入题目内容"]','请补充详情');
await click('＋评分题');await fill('[placeholder="请输入题目内容"]','合作过程透明度');
await click('整卷逻辑（0）');await click('添加显示规则');
await select('[aria-label="目标题目"]',2);await select('[aria-label="来源题目"]',1);await select('[aria-label="触发选项"]',1);
await click('','.el-dialog__headerbtn');
await click('保存问卷');await until(()=>all('tbody tr').some(row=>row.innerText.includes(label)),'数据库保存后列表没有显示');
return '创建三种题型、条件规则，后端标题错误定位及真实保存通过';
JS
browser reload
run <<'JS'
await click('问卷库');await until(()=>all('tbody tr').some(row=>row.innerText.includes(label)),'浏览器刷新后数据库问卷缺失');
return '浏览器刷新后仍能查询问卷';
JS
elif [[ "$1" == after-restart ]]; then
run <<'JS'
await click('问卷库');
const rowFor=(name)=>all('tbody tr').find(r=>r.cells[0].innerText.trim()===name);
const action=async(name,command)=>{await until(()=>rowFor(name),'库中找不到 '+name);const button=[...rowFor(name).querySelectorAll('button')].find(b=>b.innerText.trim()===command);check(button,'未找到 '+command);button.click();await delay();};
await action(label,'编辑');await until(()=>all('[placeholder="请输入问卷名称"]').length,'重启后未读取数据库历史内容');
check(all('[placeholder="请输入问卷名称"]').at(-1).value===label,'重启后内容错误');
await click('问卷检查');await until(()=>has('检查通过，可以预览或发布。')||has('仅在显示且到达时必答'),'后端问卷检查未完成');await click('','.el-dialog__headerbtn');
await click('移动端预览');await radio('是');
check(all('textarea[aria-label="请补充详情"]').length,'条件预览未加载持久化规则');
await radio('否');check(!all('textarea[aria-label="请补充详情"]').length,'条件不成立时题目未隐藏');
await radio('4');await click('完成试答');check(has('试答完成'),'试答回归失败');
await click('','.el-dialog__headerbtn');await fill('[placeholder="请输入问卷名称"]',label+'（修订）');await click('保存问卷');
await action(label+'（修订）','版本');check(all('[role=dialog] tbody tr').length===2,'不可变版本未生成');
await click('','.el-dialog__headerbtn');await action(label+'（修订）','复制');
await until(()=>all('[placeholder="请输入问卷名称"]').length,'复制未返回');
check(all('[placeholder="请输入问卷名称"]').at(-1).value===label+'（修订）（副本）','副本名称未返回');
await fill('[placeholder="请输入问卷名称"]',label+'（独立副本）');await click('保存问卷');
await action(label+'（独立副本）','删除');await click('删除','.el-message-box button');
await until(()=>!rowFor(label+'（独立副本）'),'副本未删除');
check(rowFor(label+'（修订）'),'删除副本影响原问卷');
return '前后端重启后问卷及逻辑仍在，预览、更新、历史版本、独立复制和删除通过';
JS
run <<'JS'
await click('从材料识别');
JS
browser upload 'input[type=file]' "$project/demo/常见格式廉洁调查.docx"
run <<'JS'
await until(()=>has('5 道题 · 1 条已匹配逻辑'),'现有智能导入 Word 解析失败');
await radio('已查看待核对项，保留原文并带入设计器');await click('生成可编辑草稿');
await fill('[placeholder="请输入问卷名称"]',label+'（导入）');await click('保存问卷');
await until(()=>all('tbody tr').some(row=>row.innerText.includes(label+'（导入）')),'导入问卷未保存到真实问卷库');
return '现有 Word 智能导入已接入真实保存流程';
JS
else
  printf '用法: %s {create|after-restart} 数字编号\n' "$0" >&2
  exit 2
fi
