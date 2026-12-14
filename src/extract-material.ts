import {header} from './question-import'

const maxChars=120_000
export async function extractMaterial(file:File):Promise<string>{
  if(file.size>10*1024*1024)throw Error('文件超过 10 MB，请拆分后上传。')
  const ext=file.name.toLowerCase().split('.').pop()
  let text=''
  if(ext==='docx'){
    const {default:Zip}=await import('jszip')
    const zip=await Zip.loadAsync(await file.arrayBuffer())
    const xml=await zip.file('word/document.xml')?.async('string')
    if(!xml)throw Error('Word 中没有可读取的正文。')
    const doc=new DOMParser().parseFromString(xml,'application/xml')
    if(doc.querySelector('parsererror'))throw Error('Word 正文格式无效。')
    text=Array.from(doc.getElementsByTagNameNS('*','p')).map(p=>Array.from(p.getElementsByTagName('*')).map(n=>n.localName==='t'?n.textContent:n.localName==='tab'?'\t':n.localName==='br'?'\n':'').join('')).join('\n')
  }else if(ext==='xlsx'){
    const {default:Excel}=await import('exceljs')
    const book=new Excel.Workbook()
    await book.xlsx.load(await file.arrayBuffer())
    text=book.worksheets.map(sheet=>{
      const lines:string[]=[]
      const standard=sheet.getRow(1).getCell(1).text.trim()===header[0]
      sheet.eachRow(row=>{
        const cells:string[]=[]
        row.eachCell({includeEmpty:true},(cell,index)=>{cells[index-1]=cell.text.trim()})
        lines.push(cells.join(standard?'\t':' '))
      })
      return lines.join('\n')
    }).join('\n\n')
  }else if(ext==='pdf'){
    const pdf=await import('pdfjs-dist/legacy/build/pdf.mjs')
    const {default:workerUrl}=await import('pdfjs-dist/legacy/build/pdf.worker.min.mjs?url')
    pdf.GlobalWorkerOptions.workerSrc=workerUrl
    const task=pdf.getDocument({data:await file.arrayBuffer(),isEvalSupported:false})
    try{
      const doc=await task.promise
      if(doc.numPages>80)throw Error('PDF 超过 80 页，请拆分后上传。')
      const pages:string[]=[]
      for(let i=1;i<=doc.numPages;i++){
        const page=await doc.getPage(i), body=await page.getTextContent()
        let line='',out='',y:number|undefined
        for(const item of body.items){
          if(!('str' in item))continue
          if(y!==undefined&&Math.abs(y-item.transform[5])>3){out+=line.trimEnd()+'\n';line=''}
          line+=item.str+(item.str?' ':'');y=item.transform[5]
          if(item.hasEOL){out+=line.trimEnd()+'\n';line='';y=undefined}
        }
        pages.push((out+line).trim())
      }
      text=pages.join('\n\n')
    }finally{await task.destroy()}
  }else throw Error('请选择 .docx、.xlsx 或可提取文字的 .pdf 文件。')
  if(!text.trim())throw Error('未提取到文字。扫描件可先转为可检索 PDF，或粘贴文字。')
  if(text.length>maxChars)throw Error('提取的文字超过 12 万字符，请拆分后识别。')
  return text.trim()
}
