// Test the actual production JS without a browser or a private school session.
const fs = require('node:fs');
const vm = require('node:vm');
const assert = require('node:assert/strict');
const path = require('node:path');
const source = fs.readFileSync(path.join(__dirname, '../app/src/main/java/com/example/npucourse/domain/importer/SchoolWebTableExtractor.kt'), 'utf8');
const script = source.match(/internal const val SCRIPT = """([\s\S]*?)"""/)[1].replace('__ALLOWED_HOSTS__', '["jwportal.xust.edu.cn","gmu.jw.chaoxing.com"]').replace('__GMU_GRID_READER__', 'null');
const visible = () => [1];
const cell = (value, extra={}) => ({innerText: value, rowSpan: 1, colSpan: 1, ...extra});
const row = values => ({cells: values.map(v => typeof v === 'object' ? v : cell(v)), getClientRects: visible});
const table = rows => ({rows: rows.map(row), getClientRects: visible, querySelector: () => null});
function run(tables, location={protocol:'https:',port:'',hostname:'jwportal.xust.edu.cn'}, frames=[], passwords=[]) {
  return JSON.parse(vm.runInNewContext(script, {location, document:doc(tables, frames, passwords)}));
}
function doc(tables, frames=[], passwords=[]) { return {querySelectorAll: selector => selector === 'table' ? tables : selector === 'iframe,frame' ? frames : passwords}; }
function frame(tables, {host='jwportal.xust.edu.cn', hidden=false, nested=[]}={}) {
  return {getClientRects:()=>hidden?[]:[1], contentWindow:{location:{protocol:'https:',port:'',hostname:host,pathname:'/student/timetable'}},contentDocument:doc(tables,nested)};
}
const valid = () => table([['课程名称','上课时间','教师'],['数据,分析','星期二 1-2节','张"老师']]);
assert.deepEqual(run([valid()]), {ok:true,csv:'"课程名称","上课时间","教师"\r\n"数据,分析","星期二 1-2节","张""老师"',rowCount:1});
assert.equal(run([valid()], {protocol:'http:',port:'',hostname:'jwportal.xust.edu.cn'}).code,'UNSUPPORTED_PAGE');
assert.equal(run([valid()], {protocol:'https:',port:'',hostname:'jwportal.xust.edu.cn.evil.test'}).code,'UNSUPPORTED_PAGE');
assert.equal(run([valid()], {protocol:'https:',port:'8443',hostname:'jwportal.xust.edu.cn'}).code,'UNSUPPORTED_PAGE');
assert.equal(run([table([['姓名','成绩'],['张三','90']])]).code,'NO_COURSE_TABLE');
assert.equal(run([table([['节次','星期一','星期二'],['1-2','数学','英语']])]).code,'NO_COURSE_TABLE');
assert.equal(run([valid(),valid()]).code,'MULTIPLE_TABLES');
assert.equal(run([table([['课程名称','上课时间'],[cell('数学',{rowSpan:2}),'星期二']])]).code,'MERGED_CELLS');
assert.equal(run([table([['课程名称','上课时间'],['x'.repeat(4001),'星期二']])]).code,'TOO_LARGE');
assert.equal(run([table([['课程名称','上课时间']])]).code,'NO_COURSE_TABLE');
assert.equal(run([table([['课程名称','上课时间'],['数学']])]).code,'MISALIGNED_ROW');
assert.equal(run([{...valid(),rows:{length:30002}}]).code,'TOO_LARGE');
assert.equal(run([table([['课程名称','上课时间'],['数学\n进阶','星期二']])]).csv,'"课程名称","上课时间"\r\n"数学\n进阶","星期二"');
// Timetables embedded in a teaching portal must be read without importing course-selection lists.
assert.equal(run([], undefined, [frame([valid()])]).rowCount, 1);
assert.equal(run([valid()], undefined, [frame([valid()])]).code, 'MULTIPLE_TABLES');
assert.equal(run([], undefined, [frame([valid()], {host:'evil.test'})]).code, 'NO_COURSE_TABLE');
assert.equal(run([], undefined, [frame([valid()], {hidden:true})]).code, 'NO_COURSE_TABLE');
assert.equal(run([], undefined, [frame([], {nested:[frame([valid()])]})]).rowCount, 1);
assert.equal(run([table([['课程名称','上课时间','选课'],['医学','星期一','选择']])]).code, 'COURSE_SELECTION');
assert.equal(run([table([['课程名称','上课时间','剩余容量'],['医学','星期一','10']])]).code, 'COURSE_SELECTION');
assert.equal(run([], undefined, [{getClientRects:visible,get contentWindow(){throw Error('cross origin');}}]).code, 'NO_COURSE_TABLE');
assert.equal(run([valid()], undefined, [], [{getClientRects:visible}]).code, 'LOGIN_PAGE');
assert.equal(run([valid()], undefined, [], [{getClientRects:()=>[]}]).rowCount, 1);
assert.equal(run([], undefined, [frame([], {nested:[frame([], {nested:[frame([], {nested:[frame([valid()])]})]})]})]).code, 'TOO_LARGE');
const accountFrame=frame([valid()]); accountFrame.contentWindow.location.pathname='/admin/login';
assert.equal(run([], undefined, [accountFrame]).code, 'NO_COURSE_TABLE');
const insecureFrame=frame([valid()]); insecureFrame.contentWindow.location.protocol='http:';
assert.equal(run([], undefined, [insecureFrame]).code, 'NO_COURSE_TABLE');
const gmuPortal={protocol:'https:',port:'',hostname:'gmu.jw.chaoxing.com',pathname:'/admin'};
assert.equal(run([valid()],gmuPortal).code,'PORTAL_PAGE');
assert.equal(run([valid()],gmuPortal,[frame([valid()],{host:'gmu.jw.chaoxing.com'})]).rowCount,1);
assert.equal(run([valid()],{...gmuPortal,pathname:'/test-fixture/timetable'}).rowCount,1);
console.log('School DOM extraction contract tests passed (synthetic pages, not school online acceptance).');
