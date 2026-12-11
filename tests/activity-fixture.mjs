import ExcelJS from 'exceljs'
const workbook = new ExcelJS.Workbook()
const rows = [['联系人姓名', '联系电话', '电子邮箱', '部门']]
for (let i = 0; i < 500; i++) {
  const phone = '1994' + String(i).padStart(7, '0')
  rows.push([
    i === 499 ? '' : '合成联系人' + i,
    i === 496 ? '19940000000' : i === 497 ? 'invalid' : phone,
    i === 0 ? '' : i === 498 ? 'invalid' : 'fixture' + i + '@example.test',
    i % 2 ? '甲组' : '乙组',
  ])
}
workbook.addWorksheet('合成名单').addRows(rows)
await workbook.xlsx.writeFile(process.argv[2] ?? '.local/activity-roster-500.xlsx')
