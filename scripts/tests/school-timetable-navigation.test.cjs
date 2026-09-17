const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');
const {test} = require('node:test');
const assert = require('node:assert/strict');
const source = fs.readFileSync(path.join(__dirname, '../../app/src/main/java/com/example/npucourse/domain/importer/SchoolTimetableNavigation.kt'), 'utf8');
const script = source.match(/internal const val SCRIPT = """([\s\S]*?)"""/)[1];
const origin = 'https://gmu.jw.chaoxing.com';
const link = (text, href, hidden=false) => ({innerText:text,getClientRects:()=>hidden?[]:[1],getAttribute:key=>key==='href'?href:null});
const run = nodes => JSON.parse(vm.runInNewContext(script, {URL,location:{href:origin+'/selection'},document:{querySelectorAll:()=>nodes}}));
test('finds a timetable link supplied by a selection landing page', () => {
  assert.deepEqual(run([link('选课','/choose'),link('我的课表','/test-fixture/timetable')]), [{label:'我的课表',url:origin+'/test-fixture/timetable'}]);
});
test('no menu means no guessed endpoint', () => assert.deepEqual(run([link('开始选课','/choose')]), []));
test('GMU menu exposes its literal timetable path without executing handler code',()=>{
  const node={...link('我的课表','javascript:void(0)'),getAttribute:key=>({href:'javascript:void(0)',onclick:"openTabForMain('/admin//xsd/pkgl/xskb/queryKbForXsd','我的课表',false,this)"}[key]||null)};
  assert.deepEqual(run([node]),[{label:'我的课表',url:origin+'/admin//xsd/pkgl/xskb/queryKbForXsd'}]);
});
test('recognizes the academic home link reported on GMU selection portal', () => {
  assert.deepEqual(run([link('教务首页','/admin')]), [{label:'教务首页',url:origin+'/admin'}]);
});
test('never runs scripts, hidden menus or external account links', () => {
  assert.deepEqual(run([link('我的课表','javascript:open()'),link('我的课表','https://evil.test/timetable'),link('我的课表','//gmu.jw.chaoxing.com.evil.test/x'),link('我的课表','/timetable',true),link('我的课表','https://user@gmu.jw.chaoxing.com/x')]), []);
});
test('does not follow enrollment actions and deduplicates identical links', () => {
  assert.deepEqual(run([link('我的课表','/selectCourse/123'),link('返回教务系统','/test-fixture/home'),link('返回教务系统','/test-fixture/home')]), [{label:'返回教务系统',url:origin+'/test-fixture/home'}]);
});

const homeScript = source.match(/internal const val HOME_SCRIPT = """([\s\S]*?)"""/)[1];
const runHome = (nodes, hostname='gmu.jw.chaoxing.com') => vm.runInNewContext(homeScript,
  {location:{protocol:'https:',hostname,port:''},document:{querySelectorAll:()=>nodes}});
test('academic home executes only the explicitly named visible navigation control', () => {
  let homeClicks=0, enrollmentClicks=0;
  const home={...link('教务首页','javascript:void(0)'),contains:()=>false,click:()=>homeClicks++};
  const enroll={...link('开始选课','/choose'),contains:()=>false,click:()=>enrollmentClicks++};
  assert.equal(runHome([enroll,home]),'clicked');
  assert.equal(homeClicks,1);
  assert.equal(enrollmentClicks,0);
  assert.equal(runHome([home],'evil.test'),'unavailable');
  assert.equal(homeClicks,1);
});
test('ambiguous hidden and form controls never navigate', () => {
  const action={...link('教务首页','/home'),contains:()=>false,click:()=>assert.fail('must not click')};
  assert.equal(runHome([action,{...action}]),'unavailable');
  assert.equal(runHome([{...action,getClientRects:()=>[]}]),'unavailable');
  assert.equal(runHome([{...action,form:{},type:'submit'}]),'unavailable');
});
