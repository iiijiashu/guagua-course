const fs=require('node:fs'),path=require('node:path'),vm=require('node:vm');
const {test}=require('node:test'),assert=require('node:assert/strict');
const extractor=fs.readFileSync(path.join(__dirname,'../../app/src/main/java/com/example/npucourse/domain/importer/SchoolWebTableExtractor.kt'),'utf8');
const readerPath=path.join(__dirname,'../../app/src/main/java/com/example/npucourse/domain/importer/GmuTimetableGrid.kt');
const visible=()=>[1];
const cell=(text,rs=1,cs=1)=>({innerText:text,rowSpan:rs,colSpan:cs,getClientRects:visible});
const block=(name,week)=>`测试校区\n${name}（实验）\n测试教师 ${week}\n测试教室\n考试`;
function fixture({filtered=false,broken=false,foreign=false,unknownFooter=false,headerMerged=false,hole=false}={}){
 const a=cell(block('课程甲','1-3(单),7-8周')+'\n\n'+block('课程乙','2,11,15-16周'),2);
 const rows=[['','节次',...'一二三四五六日'].map((s,i)=>cell(i>1?'星期'+s:s)),
  [cell('上午',2),cell('1'),a,...Array.from({length:6},()=>cell(''))],
  [cell('2'),...Array.from({length:6},()=>cell(''))],
  [cell('备注'),cell(unknownFooter?'无法识别的额外课程信息':'理论课程：在线课程；授课教师；周；课程教学班；100人；',1,8)]];
 if(broken)rows[2][0]=cell('4');
 if(headerMerged)rows[0][0].rowSpan=2;
 if(hole){rows[1].at(-1).rowSpan=2;rows[2].pop();rows[2].pop();}
 const table={rows:rows.map(cells=>({cells,getClientRects:visible})),getClientRects:visible,querySelector:()=>null};
 const location={protocol:'https:',port:'',hostname:foreign?'evil.test':'gmu.jw.chaoxing.com',pathname:'/admin//xsd/pkgl/xskb/queryKbForXsd'};
 const fields={'02':table,xnxq1:{value:'2026-2027-1'},zxzc:{value:filtered?'3':''},zdzc:{value:''}};
 const document={location,getElementById:id=>fields[id]||null,querySelectorAll:s=>s==='table'?[table]:[]};
 return {document,location};
}
function run(options){
 const grid=fs.existsSync(readerPath)?fs.readFileSync(readerPath,'utf8').match(/internal const val SCRIPT = """([\s\S]*?)"""/)[1]:'null';
 const script=extractor.match(/internal const val SCRIPT = """([\s\S]*?)"""/)[1].replace('__ALLOWED_HOSTS__','["gmu.jw.chaoxing.com"]').replace('__GMU_GRID_READER__',grid);
 return JSON.parse(vm.runInNewContext(script,fixture(options)));
}
test('reads merged GMU personal timetable, local parity ranges and unscheduled footer',()=>{
 const r=run();assert.equal(r.ok,true);assert.equal(r.rowCount,3);
 assert(r.csv.includes('"星期一 第1-2节"'));
 assert(r.csv.includes('"1,3,7,8"'));
 assert(r.csv.includes('"2,11,15,16"'));
 assert(r.csv.includes('"在线课程"'));assert.equal(r.unscheduledCount,1);
});
test('filtered weekly view cannot silently replace the whole timetable',()=>assert.equal(run({filtered:true}).code,'GMU_FILTERED_WEEKS'));
test('broken merged-row geometry and unknown footer cannot drop data',()=>{
 assert.equal(run({broken:true}).code,'GMU_GRID_FORMAT');
 assert.equal(run({unknownFooter:true}).code,'GMU_GRID_FORMAT');
});
test('same-shaped table on another origin is never accepted',()=>assert.equal(run({foreign:true}).code,'UNSUPPORTED_PAGE'));
test('header rowspans and holes in merged geometry return a structured rejection',()=>{
 assert.equal(run({headerMerged:true}).code,'GMU_GRID_FORMAT');
 assert.equal(run({hole:true}).code,'GMU_GRID_FORMAT');
});
