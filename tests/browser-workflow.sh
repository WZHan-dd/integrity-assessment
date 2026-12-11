#!/usr/bin/env bash
set -euo pipefail
project="$(cd "$(dirname "$0")/.." && pwd)"
browser(){ agent-browser --session integrity-flow-qa "$@"; }
run(){
  local flow
  flow=$(cat)
  browser eval "(async()=>{
    const all=(s)=>[...document.querySelectorAll(s)].filter(e=>e.getClientRects().length);
    const delay=(ms=250)=>new Promise(r=>setTimeout(r,ms));
    const check=(v,m)=>{if(!v)throw Error(m)};
    const has=(v)=>document.body.innerText.includes(v);
    let clicks=0, inputs=0;
    const click=async(text,sel='button,[role=tab]')=>{const e=all(sel).find(e=>e.textContent.trim()===text);check(e,'缺少控件 '+text);clicks++;e.click();await delay()};
    const radio=async(text)=>click(text,'label');
    const fill=async(sel,value)=>{const e=all(sel).at(-1);check(e,'缺少输入 '+sel);inputs++;e.value=value;e.dispatchEvent(new Event('input',{bubbles:true}));await delay()};
    const change=async(sel,value)=>{const e=all(sel).at(-1);check(e,'缺少选择 '+sel);clicks++;e.value=value;e.dispatchEvent(new Event('change',{bubbles:true}));await delay()};
    const end=(task)=>({task,主要点击:clicks,输入:inputs});
    $flow
  })()"
}
browser open http://127.0.0.1:4173/
run <<'JS'
localStorage.removeItem('integrity-prototype-v1');
JS
browser reload
run <<'JS'
await click('问卷库');await click('从材料识别');
const material='合作廉洁情况调查\n请根据最近一次合作经历填写。\n1、您是否遇到不规范请求？【单选，必填】\nA. 没有  B. 有\n若第1题选B，显示第2题。\n2、请补充发生情况。【问答】\n3、请评价流程透明度（1—7分，必填）。';
await fill('[placeholder="粘贴问卷原文"]',material);await click('识别问卷');
check(has('3 道题 · 1 条已匹配逻辑')&&has('评分 1–7 分'),'自由文本题目、分值或追问识别错误');
await click('定位题目');check(all('[data-recognition-row="1"].issue-focus').length,'待核对项没有定位');
const row=all('[data-recognition-row="1"]').at(-1);row.querySelector('label').click();clicks++;
await radio('已查看待核对项，保留原文并带入设计器');await click('生成可编辑草稿');
await click('查看原始材料');check(has('若第1题选B，显示第2题。'),'原文未保留');
await click('','.el-dialog__headerbtn');await click('保存问卷');
return end('一：自由文本识别、规则、必填修正、原文');
JS
run <<'JS'
await click('从材料识别');
JS
browser upload 'input[type=file]' "$project/demo/常见格式廉洁调查.docx"
run <<'JS'
await delay(700);
check(has('5 道题 · 1 条已匹配逻辑')&&has('最多选择 2 项')&&has('这段未归入题干或选项'),'Word 多类型、条件或未归类反馈失败');
await click('定位题目');check(all('.recognition-row.issue-focus').length,'Word 关注行无法定位');
await radio('已查看待核对项，保留原文并带入设计器');await click('生成可编辑草稿');await click('保存问卷');
check(has('外部合作廉洁调查'),'Word 草稿没有保存');
return end('二：Word 上传、核对遗漏和生成草稿');
JS
run <<'JS'
await click('从材料识别');
JS
browser upload 'input[type=file]' "$project/demo/文字型调查样例.pdf"
run <<'JS'
for(let i=0;i<20&&!all('[aria-label="识别标题"]').length;i++)await delay(250);
check(all('[aria-label="识别标题"]').at(-1)?.value==='Integrity Survey'&&has('1 道题'),'文字型 PDF 提取或识别失败');
await click('','.el-dialog__headerbtn');await click('返回');
return end('补充：可提取文字 PDF');
JS
run <<'JS'
await click('从材料识别');
JS
browser upload 'input[type=file]' "$project/demo/十题导入样例.xlsx"
run <<'JS'
check(has('10 道题 · 1 条已匹配逻辑'),'Excel 回归失败');
await click('','.el-dialog__headerbtn');await click('返回');await click('按需求起草（示例）');
await fill('[placeholder="描述调查对象、目的和期望题型"]','请为外部工程服务商编制廉洁问卷');
await click('生成合成示例');check(has('合成示例')&&has('当前没有调用模型理解需求'),'需求入口未标记合成能力');
await click('','.el-dialog__headerbtn');await click('返回');
return end('补充：Excel 回归、自然语言合成示例');
JS
run <<'JS'
const row=all('tbody tr').find(r=>r.innerText.includes('合作廉洁情况调查'));
check(row,'任务一问卷未找到');const start=[...row.querySelectorAll('button')].find(b=>b.innerText.trim()==='发起测评');check(start,'缺少发起测评');start.click();clicks++;await delay();
await fill('[placeholder="请输入活动名称"]','任务流验收活动');await click('保存草稿');
check(has('活动工作指引'),'没有工作指引');await click('导入调查对象');
return end('三甲：由问卷发起、保存活动、推荐导入');
JS
browser upload 'input[type=file]' "$project/demo/500条白名单验收样例.xlsx"
run <<'JS'
check(has('可导入 497 行，错误 3 行'),'500 行白名单识别错误');await click('确认导入有效行');await click('检查并试答');
await radio('没有');await radio('7');await click('完成试答');
check(has('试答完成')&&has('试答未计入回收结果'),'试答没有完成');
await click('继续发布设置');await click('确认发布');await click('确认发布','.el-message-box button');
check(has('准备群发')&&has('预计触达 497 人、发送 994 条')&&has('回收 0 / 497 份'),'发布后未直接预填群发或试答计数错误');
await click('确认群发任务');await click('确认模拟群发','.el-message-box button');
check(all('tbody tr').filter(r=>r.innerText.includes('正式邀请（模拟）')).length===2,'双渠道批次没有立即展示');
return end('三乙：导入、试答、发布、批量群发');
JS
run <<'JS'
check(has('有 2 条暂时失败的发送记录'),'指引未提示失败记录');
await click('处理失败记录');await click('重试失败');await click('确认重试','.el-message-box button');
check(has('邀请重试')&&has('有 1 条暂时失败的发送记录'),'未在当前活动重试单个失败批次');
await click('重试失败');await click('确认重试','.el-message-box button');
check(has('目前还没有提交的答卷'),'两次重试后未更新下一步');
return end('六：在当前活动重试两个渠道');
JS
url=$(browser eval 'document.querySelector("a[href^=\"/s/\"]").href' | tr -d '"')
browser set viewport 390 844
browser open "$url"
run <<'JS'
check(document.documentElement.scrollWidth<=390&&has('约 2 分钟')&&has('截止'),'手机说明页布局或必要信息缺失');
await fill('[placeholder="请输入手机号"]','123');await click('获取验证码');check(has('11 位有效手机号'),'未检查手机号格式');
await fill('[placeholder="请输入手机号"]','19999999999');await click('获取验证码');await delay(450);
check(has('当前无法获取作答资格')&&!has('不在活动白名单'),'错误提示泄露名单状态');
await fill('[placeholder="请输入手机号"]','19910000000');
await click('本地演示选项','summary');await change('[aria-label="模拟异常"]','验证码发送失败');await click('获取验证码');await delay(450);check(has('验证码暂未发出'),'验证码发送失败反馈缺失');
await click('获取验证码');await delay(450);check(has('演示验证码：246810'),'验证码未获取');
await fill('[placeholder="请输入6位验证码"]','000000');await click('验证并开始作答');check(has('验证码错误'),'未反馈错误验证码');
await click('模拟验证码过期');await click('验证并开始作答');check(has('验证码已过期'),'未反馈过期验证码');
await click('重新获取');await delay(450);await fill('[placeholder="请输入6位验证码"]','246810');await click('验证并开始作答');
check(has('请评价流程透明度')&&!has('下一题'),'手机未进入连续作答');
return end('四及五甲：手机说明、失败、验证码及进入连续作答');
JS
run <<'JS'
await radio('有');check(all('textarea[aria-label*="请补充发生情况"]').length===1,'追问未显示');
await click('提交答卷');check(has('请填写：请补充发生情况')&&document.activeElement?.classList.contains('answer-error'),'漏填未滚动聚焦');
await fill('textarea[aria-label*="请补充发生情况"]','应该清除的答案');await radio('没有');check(!all('textarea[aria-label*="请补充发生情况"]').length,'追问未隐藏');
await radio('有');check(all('textarea[aria-label*="请补充发生情况"]').at(-1).value==='','隐藏答案未清空');
await fill('textarea[aria-label*="请补充发生情况"]','合成回收答案');await radio('7');
await change('[aria-label="模拟异常"]','网络请求失败');await click('提交答卷');await delay(600);check(has('网络连接失败，当前答案已保留')&&all('textarea[aria-label*="请补充发生情况"]').at(-1).value==='合成回收答案','网络失败没有保留答案');
await change('[aria-label="模拟异常"]','提交超时');
const button=all('button').find(e=>e.textContent.trim()==='提交答卷');button.click();button.click();clicks+=2;await delay(700);
check(has('暂未收到提交确认')&&has('确认提交状态'),'超时反馈缺失');
await click('确认提交状态');await delay(600);check(has('答卷提交成功')&&!has('19910000000')&&!has('匿名-'),'成功页展示身份或可关联标识');
return end('五乙：漏填、改答、网络失败、超时及重复点击');
JS
browser reload
run <<'JS'
await fill('[placeholder="请输入手机号"]','19910000000');await click('获取验证码');await delay(600);
check(has('当前无法获取作答资格')&&!has('演示验证码'),'重复作答未被阻止');
return end('五丙：同一活动重复进入');
JS
browser set viewport 1440 900
browser open http://127.0.0.1:4173/
run <<'JS'
await click('测评活动');await click('任务流验收活动');await click('测评结果');
check(has('收到 1 份匿名答卷'),'试答或重复提交产生了额外回收');
await click('查看答卷');check(has('合成回收答案')&&!has('应该清除的答案')&&!has('19910000000'),'回收或匿名明细不符');
return end('核对：仅一份正式答卷');
JS
browser set viewport 390 844
browser open http://127.0.0.1:4173/s/demo
run <<'JS'
await fill('[placeholder="请输入手机号"]','19900000001');await click('获取验证码');await delay(450);
await fill('[placeholder="请输入6位验证码"]','246810');await click('验证并开始作答');
await radio('未遇到');await radio('4');await click('提交答卷');await delay(500);
check(has('答卷提交成功'),'手机正常路径未完成');
return end('四：无异常手机正常路径');
JS
browser set viewport 1440 900
