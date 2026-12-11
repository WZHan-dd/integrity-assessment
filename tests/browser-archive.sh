#!/usr/bin/env bash
set -euo pipefail
project="$(cd "$(dirname "$0")/.." && pwd)"
browser(){ agent-browser --session integrity-archive-qa "$@"; }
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
    $flow
  })()"
}
browser open http://127.0.0.1:4173/
run <<'JS'
localStorage.removeItem('integrity-prototype-v1');
JS
browser reload
run <<'JS'
await click('测评活动');await click('外部合作方廉洁测评示例');await click('结束活动');await click('结束活动','.el-message-box button');
await click('归档活动');await click('归档活动','.el-message-box button');
check(has('测评活动 → 已归档'),'归档缺少查找路径');
await click('查看已归档活动');check(has('外部合作方廉洁测评示例')&&!has('未开始演示'),'归档入口未筛选');
await click('外部合作方廉洁测评示例');await click('测评结果');
check(has('收到 1 份匿名答卷'),'归档活动历史结果丢失');
await click('活动概览');await click('复制活动');await click('保存草稿');
check(has('回收 0 / 0 份')&&has('历史版本副本'),'复制未保留快照或带入历史答卷/名单');
await click('‹ 返回活动列表');await click('已归档活动');await click('外部合作方廉洁测评示例');
await click('恢复至已结束');await click('恢复至已结束','.el-message-box button');
check(has('已结束')&&!has('此活动已归档'),'恢复后未回到已结束');
await click('测评结果');check(has('收到 1 份匿名答卷'),'恢复归档导致历史结果变化');
await select('[aria-label="切换演示角色"]',1);
check(!all('nav button').some(item=>item.innerText.trim()==='测评活动'),'科技管理员看到了业务入口');
return '归档筛选、提示、历史结果、复制、恢复与模拟角色边界通过';
JS
