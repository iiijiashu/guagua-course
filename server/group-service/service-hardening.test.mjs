import {test} from 'node:test';
import assert from 'node:assert/strict';
import {createService,emptyState} from './service.mjs';
import {randomBytes,randomUUID} from 'node:crypto';

const credential=()=>randomBytes(32).toString('base64url');
const listen=async svc=>new Promise(r=>svc.server.listen(0,'127.0.0.1',r));
const register=async(svc,value=credential())=>fetch(`http://127.0.0.1:${svc.server.address().port}/v1/devices`,{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify({credential:value})});

test('healthz caches the storage check, fails closed and is exempt from the ip bucket',async()=>{
 let checks=0,fail=false;
 const storage={async transaction(fn){checks++;await new Promise(r=>setImmediate(r));if(fail)throw new Error('storage down');return fn(emptyState());},close(){}};
 let now=Date.now();
 const svc=createService({storage,now:()=>now,rateLimit:10000});await listen(svc);
 const get=async()=>fetch(`http://127.0.0.1:${svc.server.address().port}/healthz`);
 try{
  assert.equal((await get()).status,200);assert.equal(checks,1);
  assert.equal((await get()).status,200);assert.equal(checks,1);
  assert.deepEqual(await Promise.all([get(),get()]).then(rs=>rs.map(r=>r.status)),[200,200]);assert.equal(checks,1);
  now+=30001;assert.equal((await get()).status,200);assert.equal(checks,2);
  fail=true;now+=30001;assert.equal((await get()).status,503);assert.equal(checks,3);
  assert.equal((await get()).status,503);assert.equal(checks,3);
  fail=false;now+=30001;assert.equal((await get()).status,200);assert.equal(checks,4);
 }finally{await svc.close();}
 const limited=createService({now:()=>now,rateLimit:1});await listen(limited);
 try{const statuses=[];for(let i=0;i<12;i++)statuses.push((await fetch(`http://127.0.0.1:${limited.server.address().port}/healthz`)).status);assert.deepEqual(statuses,Array(12).fill(200));}finally{await limited.close();}
});

test('TRUST_XFF trusts only a valid rightmost forwarded hop',async()=>{
 let now=Date.now();
 const post=(svc,xff)=>fetch(`http://127.0.0.1:${svc.server.address().port}/v1/devices`,{method:'POST',headers:{'Content-Type':'application/json',...(xff?{'X-Forwarded-For':xff}:{})},body:JSON.stringify({credential:credential()})});
 const off=createService({now:()=>now,rateLimit:1});await listen(off);
 try{assert.equal((await post(off,'9.9.9.9')).status,201);assert.equal((await post(off,'8.8.8.8')).status,429);}finally{await off.close();}
 process.env.TRUST_XFF='1';
 const on=createService({now:()=>now,rateLimit:1});await listen(on);
 try{
  assert.equal((await post(on,'9.9.9.9, 10.10.10.10')).status,201);
  assert.equal((await post(on,'8.8.8.8, 10.10.10.10')).status,429);
  assert.equal((await post(on,'9.9.9.9, 2001:db8::1')).status,201);
  assert.equal((await post(on)).status,201);
  assert.equal((await post(on,'9.9.9.9, invalid')).status,429);
  assert.equal((await post(on,'9.9.9.9, ')).status,429);
 }finally{delete process.env.TRUST_XFF;await on.close();}
});

test('TRUST_XFF keys the bucket by the rightmost hop, so a forged prefix cannot split it',async()=>{
 let now=Date.now();
 // A distinct instance with a one-request bucket so the very first rightmost hop fills it.
 process.env.TRUST_XFF='1';
 const svc=createService({now:()=>now,rateLimit:1});await listen(svc);
 const post=xff=>fetch(`http://127.0.0.1:${svc.server.address().port}/v1/devices`,{method:'POST',headers:{'Content-Type':'application/json',...(xff?{'X-Forwarded-For':xff}:{})},body:JSON.stringify({credential:credential()})});
 try{
  // The rightmost hop is 10.10.10.10; a different leftmost prefix must land in the SAME bucket.
  assert.equal((await post('9.9.9.9, 10.10.10.10')).status,201);
  assert.equal((await post('1.1.1.1, 10.10.10.10')).status,429);
  assert.equal((await post('2.2.2.2, 10.10.10.10')).status,429);
  // A different rightmost hop is a different bucket and is admitted.
  assert.equal((await post('9.9.9.9, 8.8.8.8')).status,201);
 }finally{delete process.env.TRUST_XFF;await svc.close();}
});

test('unknown bearer tokens cannot exhaust the credential rate-limit bucket',async t=>{
 t.mock.method(console,'error',()=>{});
 const now=Date.now(),svc=createService({now:()=>now,rateLimit:2000});
 svc.server.maxRequestsPerSocket=0; // Keep the flood on reusable loopback connections.
 await listen(svc);
 const known=credential(),fresh=credential();
 const get=token=>fetch(`http://127.0.0.1:${svc.server.address().port}/v1/groups`,{headers:{Authorization:`Bearer ${token}`}});
 try{
  assert.equal((await register(svc,known)).status,201);
  assert.equal((await register(svc,fresh)).status,201);
  assert.equal((await get(known)).status,200);
  for(let i=0;i<10005;i++){
   const response=await get(credential());
   assert.equal(response.status,401);
   await response.arrayBuffer();
  }
  assert.equal((await get(known)).status,200);
  assert.equal((await get(fresh)).status,200);
 }finally{await svc.close();}
});

test('a full source bucket preserves existing quotas and admits new sources after expiry',async t=>{
 t.mock.method(console,'error',()=>{});
 let now=Date.now();
 process.env.TRUST_XFF='1';
 const svc=createService({now:()=>now,rateLimit:2});
 delete process.env.TRUST_XFF;
 svc.server.maxRequestsPerSocket=0;
 await listen(svc);
 const token=credential(),home='2001:db8::a:1';
 async function get(ip,credential){
  const response=await fetch(`http://127.0.0.1:${svc.server.address().port}/v1/groups`,{
   headers:{'X-Forwarded-For':ip,...(credential?{Authorization:`Bearer ${credential}`}:{})}
  });
  await response.arrayBuffer();
  return response;
 }
 try{
  assert.equal((await register(svc,token)).status,201);
  assert.equal((await get(home,token)).status,200);
  for(let i=1;i<=9998;i++)assert.equal((await get(`2001:db8:1::${i.toString(16)}`)).status,401);
  const newIp='2001:db8:2::1';
  const full=await get(newIp);
  assert.equal(full.status,429);
  assert.equal(full.headers.get('retry-after'),'60');
  assert.equal((await get(home,token)).status,200);
  assert.equal((await get(home,token)).status,429);
  now+=60001;
  assert.equal((await get(newIp)).status,401);
  assert.equal((await get(home,token)).status,200);
 }finally{await svc.close();}
});

test('a retried storage transaction spends the credential budget once',async()=>{
 const state=emptyState();
 let retry=false;
 const storage={async transaction(fn){if(retry)fn(structuredClone(state));return fn(state);}};
 const svc=createService({storage,rateLimit:1});await listen(svc);
 const token=credential();
 const get=()=>fetch(`http://127.0.0.1:${svc.server.address().port}/v1/groups`,{headers:{Authorization:`Bearer ${token}`}});
 try{
  assert.equal((await register(svc,token)).status,201);
  retry=true;
  assert.equal((await get()).status,200);
  assert.equal((await get()).status,429);
 }finally{await svc.close();}
});

test('registration hourly budget is independent of the minute bucket',async()=>{
 let now=Date.now();
 process.env.REGISTRATION_BUDGET_PER_IP_HOUR='2';
 const svc=createService({now:()=>now,rateLimit:10000});await listen(svc);
 try{
  assert.equal((await register(svc)).status,201);assert.equal((await register(svc)).status,201);
  const limited=await register(svc);assert.equal(limited.status,429);assert.equal(limited.headers.get('retry-after'),'3600');
  now+=3600001;assert.equal((await register(svc)).status,201);
 }finally{delete process.env.REGISTRATION_BUDGET_PER_IP_HOUR;await svc.close();}
});

test('invisible and bidirectional control characters are rejected in display names',async()=>{
 const svc=createService({rateLimit:10000});await listen(svc);
 const owner=credential(),guest=credential();
 async function call(method,path,body,token){const r=await fetch(`http://127.0.0.1:${svc.server.address().port}${path}`,{method,headers:{...(body!==undefined?{'Content-Type':'application/json'}:{}),...(token?{Authorization:`Bearer ${token}`}:{})},body:body===undefined?undefined:JSON.stringify(body)});return {status:r.status,data:r.status===204?null:await r.json()};}
 try{
  await call('POST','/v1/devices',{credential:owner});await call('POST','/v1/devices',{credential:guest});
  assert.equal((await call('POST','/v1/groups',{displayName:'A\u200B',requestId:randomUUID()},owner)).status,400);
  assert.equal((await call('POST','/v1/groups',{displayName:'\u202Ebob',requestId:randomUUID()},owner)).status,400);
  assert.equal((await call('POST','/v1/groups',{displayName:'a\u2066b',requestId:randomUUID()},owner)).status,400);
  assert.equal((await call('POST','/v1/groups',{displayName:'\uFEFF',requestId:randomUUID()},owner)).status,400);
  const group=(await call('POST','/v1/groups',{displayName:'café ✓',requestId:randomUUID()},owner)).data;
  assert.equal((await call('POST','/v1/groups/join',{inviteCode:group.inviteCode,displayName:'\u200Bghost'},guest)).status,400);
  assert.equal((await call('POST','/v1/groups/join',{inviteCode:group.inviteCode,displayName:'ghost'},guest)).status,200);
 }finally{await svc.close();}
});

test('env quota overrides replace defaults and invalid values fall back',async()=>{
 process.env.MAX_DEVICES='2';
 const capped=createService({rateLimit:10000});await listen(capped);
 try{
  assert.equal((await register(capped)).status,201);assert.equal((await register(capped)).status,201);
  assert.equal((await register(capped)).status,503);
 }finally{await capped.close();}
 process.env.MAX_DEVICES='not-a-number';process.env.MAX_GROUPS='1';
 const mixed=createService({rateLimit:10000});await listen(mixed);
 const owner=credential();
 async function call(method,path,body){const r=await fetch(`http://127.0.0.1:${mixed.server.address().port}${path}`,{method,headers:{...(body?{'Content-Type':'application/json'}:{}),Authorization:`Bearer ${owner}`},body:body?JSON.stringify(body):undefined});return {status:r.status,data:r.status===204?null:await r.json()};}
 try{
  assert.equal((await register(mixed)).status,201);assert.equal((await register(mixed)).status,201);
  assert.equal((await register(mixed,owner)).status,201);
  assert.equal((await call('POST','/v1/groups',{displayName:'A',requestId:randomUUID()})).status,201);
  assert.equal((await call('POST','/v1/groups',{displayName:'B',requestId:randomUUID()})).status,503);
 }finally{delete process.env.MAX_DEVICES;delete process.env.MAX_GROUPS;await mixed.close();}
});

test('constant-time digest comparison keeps registration, invite and replay semantics',async()=>{
 const svc=createService({rateLimit:10000});await listen(svc);
 const owner=credential(),guest=credential(),stranger=credential();
 async function call(method,path,body,token){const r=await fetch(`http://127.0.0.1:${svc.server.address().port}${path}`,{method,headers:{...(body?{'Content-Type':'application/json'}:{}),...(token?{Authorization:`Bearer ${token}`}:{})},body:body?JSON.stringify(body):undefined});return {status:r.status,data:r.status===204?null:await r.json()};}
 try{
  const device=(await call('POST','/v1/devices',{credential:owner},owner)).data;
  assert.equal((await call('POST','/v1/devices',{credential:owner},owner)).data.deviceId,device.deviceId);
  await call('POST','/v1/devices',{credential:guest});
  assert.equal((await call('GET','/v1/groups',undefined,stranger)).status,401);
  const request={displayName:'Owner',requestId:randomUUID()};
  const group=(await call('POST','/v1/groups',request,owner)).data;
  assert.equal((await call('POST','/v1/groups',request,owner)).data.groupId,group.groupId);
  const flip=code=>code.slice(0,-1)+(code.endsWith('A')?'B':'A');
  assert.equal((await call('POST','/v1/groups/join',{inviteCode:flip(group.inviteCode),displayName:'Guest'},guest)).status,400);
  assert.equal((await call('POST','/v1/groups/join',{inviteCode:group.inviteCode,displayName:'Guest'},guest)).status,200);
 }finally{await svc.close();}
});

test('process failure handlers are registered at most once',async()=>{
 const first=createService({rateLimit:10000});
 const rejections=process.listenerCount('unhandledRejection'),exceptions=process.listenerCount('uncaughtException');
 createService({rateLimit:10000});
 assert.equal(process.listenerCount('unhandledRejection'),rejections);
 assert.equal(process.listenerCount('uncaughtException'),exceptions);
 await first.close();
});
