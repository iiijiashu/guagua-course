const {test}=require('node:test');
const assert=require('node:assert/strict');
const fs=require('node:fs');
const vm=require('node:vm');
const source=fs.readFileSync('app/src/main/java/com/example/npucourse/domain/importer/GmuAcademicBridge.kt','utf8');
const script=source.match(/internal const val SCRIPT = """([\s\S]*?)"""/)[1];
function card(url='https://gmu.jw.chaoxing.com/admin/scanLogin?s=synthetic-only',hidden=false){return {clicks:0,getAttribute:n=>n==='name'?'教务系统':n==='dataurl'?url:null,getClientRects:()=>hidden?[]:[{}],click(){this.clicks++}};}
function run(cards,href='https://i.chaoxing.com/base?t=example'){return vm.runInNewContext(script,{URL,location:{href},document:{querySelectorAll:()=>cards},getComputedStyle:()=>({display:'block',visibility:'visible'})});}
test('uses the official account portal card without returning its session URL',()=>{const c=card();assert.equal(run([c]),'clicked');assert.equal(c.clicks,1)});
test('missing or hidden school card does not navigate to a different account login',()=>{const c=card(undefined,true);assert.equal(run([c]),'missing');assert.equal(run([]),'missing');assert.equal(c.clicks,0)});
test('wrong portal and non-HTTPS origins never click',()=>{for(const url of ['https://i.chaoxing.com.evil.test/base','http://i.chaoxing.com/base','https://user:pass@i.chaoxing.com/base','https://i.chaoxing.com:8443/base','https://i.chaoxing.com/other']){const c=card();assert.equal(run([c],url),'wrong-page');assert.equal(c.clicks,0)}});
test('foreign hosts, account login and destructive paths never qualify as the academic card',()=>{for(const url of ['https://gmu.jw.chaoxing.com.evil.test/admin/scanLogin','http://gmu.jw.chaoxing.com/admin/scanLogin','https://user:pass@gmu.jw.chaoxing.com/admin/scanLogin','https://gmu.jw.chaoxing.com:8443/admin/scanLogin','https://gmu.jw.chaoxing.com/admin/login','https://gmu.jw.chaoxing.com/admin/logout','javascript:alert(1)']){const c=card(url);assert.equal(run([c]),'untrusted');assert.equal(c.clicks,0)}});
test('ambiguous visible school cards require manual selection',()=>{const a=card(),b=card();assert.equal(run([a,b]),'ambiguous');assert.equal(a.clicks+b.clicks,0)});
