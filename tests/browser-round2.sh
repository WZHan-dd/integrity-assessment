#!/usr/bin/env bash
set -euo pipefail
project="$(cd "$(dirname "$0")/.." && pwd)"
browser(){ agent-browser --session integrity-round2-qa "$@"; }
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
await click('问卷库');await click('从材料识别');
JS
browser upload 'input[type=file]' "$project/demo/十题导入样例.docx"
run <<'JS'
check(has('10 道题 · 1 条已匹配逻辑'),'Word 十题识别失败');
await fill('[placeholder="粘贴问卷原文"]','单选题｜文本方式题目｜同意|不同意｜是');await click('识别问卷');check(has('1 道题 · 0 条已匹配逻辑'),'文本识别失败');
JS
browser upload 'input[type=file]' "$project/demo/十题导入样例.xlsx"
run <<'JS'
check(has('10 道题 · 1 条已匹配逻辑'),'Excel 十题识别失败');await click('生成可编辑草稿');
await fill('[placeholder="请输入问卷名称"]','第二轮验收问卷');
await click('整卷逻辑（1）');await click('添加跳转规则');
await select('[aria-label="执行节点"]',1);await select('[aria-label="目标题目"]',3);
await select('[aria-label="来源题目"]',1);await select('[aria-label="触发选项"]',2);
await click('添加结束规则');await select('[aria-label="执行节点"]',1);
await select('[aria-label="来源题目"]',1);await select('[aria-label="触发选项"]',3);
check(has('跳转至 第 3 题')&&has('结束问卷'),'中文规则说明不正确');
await click('','[aria-label="Close this dialog"], .el-dialog__headerbtn');
await click('电脑端预览');await radio('需要');await fill('[aria-label="请说明具体情况"]','旧分支答案');
await radio('跳过');check(has('请评价透明程度')&&!all('textarea[aria-label="请说明具体情况"]').length,'跳转未跳过追问');
await radio('需要');check(all('textarea[aria-label="请说明具体情况"]').at(-1)?.value==='','隐藏答案未清除');
await radio('结束');check(has('根据当前答案，本次问卷填写到此结束'),'结束逻辑失败');
await click('完成试答');check(has('试答完成'),'试答未完成');await click('','[aria-label="Close this dialog"], .el-dialog__headerbtn');
await click('保存问卷');check(has('第二轮验收问卷'),'问卷保存失败');
return '文本、Word、Excel、十种题型、显示/跳转/结束、回退与隐藏答案清除通过';
JS
run <<'JS'
await click('复制','.el-table button');await click('删除','.editor-actions button');await click('问卷检查');check(has('来源题目已删除'),'未识别删除引用');
await click('立即修复');check(has('整卷逻辑')&&all('.issue-focus').length,'未定位规则面板');
await click('','[aria-label="Close this dialog"], .el-dialog__headerbtn');await fill('[placeholder="请输入问卷名称"]','错误验收问卷');
await click('保存问卷');
const row=all('tbody tr').find(r=>r.innerText.includes('错误验收问卷'));check(row,'错误草稿未保存');
row.querySelectorAll('button')[4].click();await delay();await fill('[placeholder="请输入活动名称"]','错误发布检查');
await click('下一步');await click('下一步');await click('手动添加');
const f=all('[role=dialog] .el-input input');check(f.length>=4,'手动添加表单缺失');
for(const [i,v] of ['测试','19900000021','test@example.test'].entries()){f[i].value=v;f[i].dispatchEvent(new Event('input',{bubbles:true}));await delay();}
await click('加入活动白名单');await click('下一步');await click('确认发布');
check(has('发布前问卷与活动检查')&&has('必须修复'),'错误问卷没有阻止发布');
await click('立即修复');check(has('问卷编辑器')&&has('整卷逻辑'),'发布错误未跳转定位');
await click('','[aria-label="Close this dialog"], .el-dialog__headerbtn');
await click('测评活动');await click('新建测评活动');await fill('[placeholder="请输入活动名称"]','生命周期草稿');
await click('保存草稿');await click('复制活动');await click('保存草稿');
check(has('生命周期草稿（副本）'),'草稿复制失败');await click('删除草稿');await click('删除草稿','.el-message-box button');
check(!all('tbody tr').some(r=>r.innerText.includes('生命周期草稿（副本）'))&&all('tbody tr').some(r=>r.innerText.includes('生命周期草稿')),'草稿删除错误');
return '已删除引用定位、错误发布拦截与定位、草稿创建/复制/删除通过';
JS
run <<'JS'
await click('问卷库');
const row=all('tbody tr').find(r=>r.innerText.includes('第二轮验收问卷'));check(row,'未找到正式测试问卷');row.querySelectorAll('button')[4].click();await delay();
await fill('[placeholder="请输入活动名称"]','第二轮群发活动');await click('下一步');await click('下一步');
await click('批量导入');
JS
browser upload 'input[type=file]' "$project/demo/500条白名单验收样例.xlsx"
run <<'JS'
check(has('可导入 497 行，错误 3 行'),'500条校验统计错误');await radio('只看错误行');check(has('手机号格式错误')&&has('手机号重复')&&has('邮箱格式错误'),'错误筛选未显示明细');
await click('确认导入有效行');check(all('.el-pagination__total').some(e=>e.innerText.includes('497')),'名单分页总数错误');
await click('下一步');await click('确认发布');await click('确认发布','.el-message-box button');
check(has('回收 0 / 497 份'),'发布快照人数错误');
await click('消息模板');await click('新建消息模板');await fill('[placeholder="请输入模板名称"]','验收短信模板');
await fill('[placeholder="请输入模板内容"]','请参加{活动名称}，截止{截止时间}：{公共问卷链接}');
check(has('外部合作方廉洁测评示例')&&has('/s/demo'),'模板变量未替换');await click('保存模板');
await click('测评活动');await click('第二轮群发活动');await click('消息发送');await click('新建群发任务');
const choose=all('[aria-label="短信模板"]').at(-1);check(choose,'短信模板入口缺失');choose.value=[...choose.options].find(o=>o.text==='验收短信模板').value;choose.dispatchEvent(new Event('change',{bubbles:true}));await delay();
check(has('请参加第二轮群发活动')&&has('短信 · 预计 497 条')&&has('邮件 · 预计 497 条'),'模板或预计发送数量错误');
await click('确认群发任务');await click('确认模拟群发','.el-message-box button');
check(all('tbody tr').filter(r=>r.innerText.includes('正式邀请（模拟）')).length===2,'双渠道批次不完整');
await click('重试失败');await click('确认重试','.el-message-box button');check(has('邀请重试'),'失败重试未生成记录');
return '500条名单、模板变量、向全部对象双渠道群发与失败重试通过';
JS
url=$(browser eval 'document.querySelector("a[href^=\"/s/\"]").href' | tr -d '"')
browser set viewport 390 844
browser open "$url"
run <<'JS'
check(document.documentElement.scrollWidth<=390,'移动端有横向溢出');
await fill('[placeholder="请输入手机号"]','19910000000');await click('获取验证码');await delay(450);
await fill('[placeholder="请输入6位验证码"]','246810');await click('验证并开始作答');
await radio('结束');await click('提交答卷');await delay(600);
check(has('答卷提交成功'),'正式匿名提交失败');
return '手机端身份验证、条件结束与匿名提交通过';
JS
browser set viewport 1440 900
browser open http://127.0.0.1:4173/
run <<'JS'
await click('测评活动');await click('第二轮群发活动');await click('测评结果');
check(has('收到 1 份匿名答卷'),'试答计入统计或活动回收错误');
await click('查看答卷');check(!has('19910000000')&&!has('虚构联系人1')&&has('结束'),'匿名明细出现身份或缺答案');
await click('','[aria-label="Close this dialog"], .el-dialog__headerbtn');await click('活动概览');
check(!all('button').some(e=>['删除草稿','撤回发布'].includes(e.innerText.trim())),'正式活动有危险入口');
await click('‹ 返回活动列表');await click('外部合作方廉洁测评示例');await click('测评结果');
check(has('收到 1 份匿名答卷')&&!has('旧分支答案'),'活动数据混入');
await click('问卷库');
const surveyRow=all('tbody tr').find(r=>r.innerText.includes('第二轮验收问卷'));surveyRow.querySelector('button').click();await delay();
await fill('[placeholder="请输入题目内容"]','已更新公共库题干');await click('保存问卷');
await click('测评活动');await click('第二轮群发活动');await click('调查问卷');
check(has('是否需要追问？')&&!has('已更新公共库题干'),'公共问卷修改影响了活动快照');
await click('活动概览');await click('结束活动');await click('结束活动','.el-message-box button');check(has('已结束'),'主动结束失败');
await click('归档活动');await click('归档活动','.el-message-box button');check(has('已归档'),'归档失败');
await click('测评活动');await click('未开始演示');await click('撤回发布');await click('撤回发布','.el-message-box button');check(has('继续编辑'),'未发出通知的活动撤回失败');
await select('[aria-label="切换演示角色"]',1);
check(!all('nav button').some(e=>e.innerText.trim()==='测评活动'),'平台管理员可访问业务菜单');
return '试答与活动隔离、快照冻结、正式活动删除保护、结束归档、撤回及角色边界通过';
JS
