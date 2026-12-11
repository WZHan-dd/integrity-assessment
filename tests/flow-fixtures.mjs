import fs from 'node:fs/promises'
import Zip from 'jszip'

const lines=[
  '外部合作廉洁调查',
  '请根据最近一次合作经历选择答案。',
  '1. 是否遇到不规范请求？【单选，必填】',
  'A. 没有    B. 有',
  '若第1题选B，显示第2题。',
  '2. 请描述具体情况（问答，必填）。',
  '3. 请评价流程透明度（1—7分，必填）。',
  '4. 合作方式有哪些？【多选，最多选2项，选填】',
  'A. 现场   B. 在线   C. 无接触',
  '5. 有哪些改进意见？【问答，选填】'
]
const zip=new Zip()
zip.file('[Content_Types].xml','<?xml version="1.0"?><Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types"><Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/><Override PartName="/word/document.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml"/></Types>')
zip.file('_rels/.rels','<?xml version="1.0"?><Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="word/document.xml"/></Relationships>')
zip.file('word/document.xml','<?xml version="1.0"?><w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main"><w:body>'+[...lines,'如对服务不满意请联系负责部门，是否继续请另行判断。'].map(line=>'<w:p><w:r><w:t xml:space="preserve">'+line+'</w:t></w:r></w:p>').join('')+'</w:body></w:document>')
await fs.writeFile('demo/常见格式廉洁调查.docx',await zip.generateAsync({type:'nodebuffer'}))
await fs.writeFile('demo/常见格式廉洁调查.txt',lines.join('\n'))

const stream=['BT /F1 12 Tf 50 750 Td','(Integrity Survey) Tj','0 -22 Td','(1. Which channel did you use?) Tj','0 -22 Td','(A. Online  B. In person) Tj','ET'].join('\n')
const objects=['<< /Type /Catalog /Pages 2 0 R >>','<< /Type /Pages /Kids [3 0 R] /Count 1 >>','<< /Type /Page /Parent 2 0 R /MediaBox [0 0 595 842] /Resources << /Font << /F1 4 0 R >> >> /Contents 5 0 R >>','<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>',`<< /Length ${stream.length} >>\nstream\n${stream}\nendstream`]
let pdf='%PDF-1.4\n'
const offsets=objects.map((body,index)=>{const offset=pdf.length;pdf+=`${index+1} 0 obj\n${body}\nendobj\n`;return offset})
const xref=pdf.length
pdf+='xref\n0 6\n0000000000 65535 f \n'+offsets.map(o=>String(o).padStart(10,'0')+' 00000 n \n').join('')+'trailer\n<< /Size 6 /Root 1 0 R >>\nstartxref\n'+xref+'\n%%EOF\n'
await fs.writeFile('demo/文字型调查样例.pdf',pdf)
