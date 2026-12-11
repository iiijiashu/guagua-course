import {test} from 'node:test';
import assert from 'node:assert/strict';
import {createService,emptyState,validateState,DEFAULT_LIMITS} from './service.mjs';
import {mkdtemp,rm} from 'node:fs/promises';
import {tmpdir} from 'node:os';
import {join} from 'node:path';
import {randomBytes,randomUUID} from 'node:crypto';

test('authorization, invite lifecycle, revisions, durable membership and revocation',async()=>{
 const dir=await mkdtemp(join(tmpdir(),'npu-groups-')); let now=Date.now();
 let svc;
 async function start(){svc=createService({dbPath:join(dir,'test.sqlite'),now:()=>now,rateLimit:10000});await new Promise(r=>svc.server.listen(0,'127.0.0.1',r));}
 async function call(method,path,body,token){if(path==='/v1/devices'&&method==='POST')body={credential:randomBytes(32).toString('base64url'),...body};if(path==='/v1/groups'&&method==='POST')body={requestId:randomUUID(),...body};const r=await fetch(`http://127.0.0.1:${svc.server.address().port}${path}`,{method,headers:{...(body!==undefined?{'Content-Type':'application/json'}:{}),...(token?{Authorization:`Bearer ${token}`}:{})},body:body===undefined?undefined:JSON.stringify(body)});const data=r.status===204?null:await r.json();return {status:r.status,data:path==='/v1/devices'&&r.ok?{...data,credential:body.credential}:data,headers:r.headers};}
 try {await start();
 const a=(await call('POST','/v1/devices',{})).data;const b=(await call('POST','/v1/devices',{})).data;
 assert.equal((await call('GET','/v1/groups')).status,401);
 const g=(await call('POST','/v1/groups',{displayName:'Owner'},a.credential)).data;
 assert.equal((await call('GET',`/v1/groups/${g.groupId}`,undefined,b.credential)).status,404);
 const m=(await call('POST','/v1/groups/join',{inviteCode:g.inviteCode,displayName:'Member'},b.credential)).data;
 const initial=(await call('GET',`/v1/groups/${g.groupId}`,undefined,a.credential)).data;
 assert.equal(initial.members[0].coverageStart,null);assert.equal(initial.members[0].updatedAt,null);
 assert.equal((await call('POST',`/v1/groups/${g.groupId}/invite`,{},b.credential)).status,403);
 assert.equal((await call('DELETE',`/v1/groups/${g.groupId}/members/${g.memberId}`,undefined,b.credential)).status,403);
 assert.deepEqual((await call('POST','/v1/groups/join',{inviteCode:g.inviteCode,displayName:'Member'},b.credential)).data,m);
 assert.equal((await call('DELETE',`/v1/groups/${g.groupId}`,undefined,b.credential)).status,403);
 const body={baseRevision:0,coverageStart:now,coverageEnd:now+86400000,busy:[{start:now,end:now+60000}]};
 const updates=await Promise.all([call('PUT',`/v1/groups/${g.groupId}/busy`,body,b.credential),call('PUT',`/v1/groups/${g.groupId}/busy`,body,b.credential)]);
 assert.deepEqual(updates.map(x=>x.status).sort(),[200,409]);
 assert.equal((await call('PUT',`/v1/groups/${g.groupId}/busy`,{...body,courseTitle:'private'},b.credential)).status,400);
 assert.equal((await call('PUT',`/v1/groups/${g.groupId}/busy`,{...body,baseRevision:1,busy:[{start:now,end:now-1}]},b.credential)).status,400);
 assert.equal((await call('PUT',`/v1/groups/${g.groupId}/busy`,{...body,baseRevision:1,coverageStart:now+1},b.credential)).status,400);
 assert.equal((await call('PUT',`/v1/groups/${g.groupId}/busy`,{...body,baseRevision:1,busy:Array(2001).fill({start:now,end:now+1})},b.credential)).status,400);
 assert.equal((await call('PUT',`/v1/groups/${g.groupId}/busy`,{...body,extra:'x'.repeat(262144)},b.credential)).status,413);
 const malformed=await fetch(`http://127.0.0.1:${svc.server.address().port}/v1/groups`,{method:'POST',headers:{'Content-Type':'application/json',Authorization:`Bearer ${a.credential}`},body:'{'});assert.equal(malformed.status,400);
 await svc.close();await start();
 assert.equal((await call('GET','/v1/groups',undefined,b.credential)).data.groups.length,1);
 const roster=await call('GET',`/v1/groups/${g.groupId}`,undefined,a.credential);
 assert.equal(roster.headers.get('cache-control'),'no-store');assert.equal(roster.data.members.find(x=>x.memberId===m.memberId).revision,1);
 const invite=(await call('POST',`/v1/groups/${g.groupId}/invite`,{},a.credential)).data;
 assert.equal((await call('POST','/v1/groups/join',{inviteCode:g.inviteCode,displayName:'x'},b.credential)).status,400);
 now+=8*86400000;
 assert.equal((await call('POST','/v1/groups/join',{inviteCode:invite.inviteCode,displayName:'x'},b.credential)).status,400);
 assert.equal((await call('DELETE',`/v1/groups/${g.groupId}/members/${m.memberId}`,undefined,a.credential)).status,204);
 assert.equal((await call('GET',`/v1/groups/${g.groupId}`,undefined,b.credential)).status,404);
 const nextInvite=(await call('POST',`/v1/groups/${g.groupId}/invite`,{},a.credential)).data;
 await call('POST','/v1/groups/join',{inviteCode:nextInvite.inviteCode,displayName:'Member'},b.credential);
 assert.equal((await call('DELETE',`/v1/groups/${g.groupId}/membership`,undefined,b.credential)).status,204);
 assert.equal((await call('GET',`/v1/groups/${g.groupId}`,undefined,b.credential)).status,404);
 assert.equal((await call('DELETE',`/v1/groups/${g.groupId}/membership`,undefined,a.credential)).status,409);
 assert.equal((await call('DELETE',`/v1/groups/${g.groupId}`,undefined,a.credential)).status,204);
 assert.equal((await call('GET',`/v1/groups/${g.groupId}`,undefined,a.credential)).status,404);
 } finally{if(svc)await svc.close();await rm(dir,{recursive:true,force:true});}
});

test('lost durable ACK retries stable registration and create, never overwrites busy',async()=>{
 let state=emptyState(),lose=false;
 const storage={async transaction(fn){const next=structuredClone(state);const result=fn(next);state=next;if(lose){lose=false;throw new Error('simulated lost commit response');}return result;},close(){}};
 const svc=createService({storage,rateLimit:10000});await new Promise(r=>svc.server.listen(0,'127.0.0.1',r));
 const token=randomBytes(32).toString('base64url');
 async function call(path,body,method='POST'){const r=await fetch(`http://127.0.0.1:${svc.server.address().port}${path}`,{method,headers:{'Content-Type':'application/json',Authorization:`Bearer ${token}`},body:JSON.stringify(body)});return {status:r.status,data:await r.json()};}
 try{
  lose=true;assert.equal((await call('/v1/devices',{credential:token})).status,503);
  const deviceId=state.devices[0].id;
  assert.equal((await call('/v1/devices',{credential:token})).data.deviceId,deviceId);assert.equal(state.devices.length,1);
  const create={displayName:'Owner',requestId:randomUUID()};lose=true;
  assert.equal((await call('/v1/groups',create)).status,503);const groupId=state.groups[0].id;
  assert.equal((await call('/v1/groups',create)).data.groupId,groupId);assert.equal(state.groups.length,1);
  const now=Date.now(),upload={baseRevision:0,coverageStart:now,coverageEnd:now+3600000,busy:[]};lose=true;
  assert.equal((await call(`/v1/groups/${groupId}/busy`,upload,'PUT')).status,503);
  assert.equal((await call(`/v1/groups/${groupId}/busy`,upload,'PUT')).data.error.code,'REVISION_CONFLICT');assert.equal(state.members[0].revision,1);
 }finally{await svc.close();}
});

test('quota failure rolls back busy, replacement uses actual total and corrupt state fails closed',async()=>{
 let state=emptyState();const storage={async transaction(fn){const next=structuredClone(state);const result=fn(next);state=next;return result;},close(){}};
 const svc=createService({storage,quotas:{maxBusyIntervals:1,maxMembers:1},rateLimit:10000});await new Promise(r=>svc.server.listen(0,'127.0.0.1',r));
 const token=randomBytes(32).toString('base64url'),other=randomBytes(32).toString('base64url');
 async function call(path,body,method='POST',auth=token){const r=await fetch(`http://127.0.0.1:${svc.server.address().port}${path}`,{method,headers:{'Content-Type':'application/json',Authorization:`Bearer ${auth}`},body:body===undefined?undefined:JSON.stringify(body)});return {status:r.status,data:await r.json()};}
 try{
  await call('/v1/devices',{credential:token});await call('/v1/devices',{credential:other});const group=(await call('/v1/groups',{displayName:'Owner',requestId:randomUUID()})).data;
  assert.equal((await call('/v1/groups/join',{displayName:'Other',inviteCode:group.inviteCode},'POST',other)).data.error.code,'CAPACITY_REACHED');assert.equal(state.members.length,1);
  const now=Date.now(),upload={baseRevision:0,coverageStart:now,coverageEnd:now+3600000,busy:[{start:now,end:now+1},{start:now+2,end:now+3}]};
  assert.equal((await call(`/v1/groups/${group.groupId}/busy`,upload,'PUT')).data.error.code,'CAPACITY_REACHED');assert.equal(state.members[0].revision,0);
  upload.busy.pop();assert.equal((await call(`/v1/groups/${group.groupId}/busy`,upload,'PUT')).status,200);
  upload.baseRevision=1;assert.equal((await call(`/v1/groups/${group.groupId}/busy`,upload,'PUT')).status,200);
  state.version=999;assert.equal((await call('/v1/groups',undefined,'GET')).status,503);
  assert.throws(()=>validateState(emptyState(),{...DEFAULT_LIMITS,maxStateBytes:1}),/INVALID_DURABLE_STATE/);
 }finally{await svc.close();}
});

test('registration rate limiting is bounded and expires',async()=>{
 let now=Date.now();const svc=createService({now:()=>now,rateLimit:1});await new Promise(r=>svc.server.listen(0,'127.0.0.1',r));
 const register=()=>fetch(`http://127.0.0.1:${svc.server.address().port}/v1/devices`,{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify({credential:randomBytes(32).toString('base64url')})});
 try{assert.equal((await register()).status,201);const limited=await register();assert.equal(limited.status,429);assert.equal(limited.headers.get('retry-after'),'60');now+=60001;assert.equal((await register()).status,201);}finally{await svc.close();}
});

test('durable retry identity, creation replay, global caps and harmless duplicate removal',async()=>{
 const svc=createService({rateLimit:10000,quotas:{maxDevices:2,maxGroups:1,maxMembers:2}});await new Promise(r=>svc.server.listen(0,'127.0.0.1',r));
 const owner=randomBytes(32).toString('base64url'),guest=randomBytes(32).toString('base64url');
 async function call(method,path,body,token=owner){const r=await fetch(`http://127.0.0.1:${svc.server.address().port}${path}`,{method,headers:{...(body?{'Content-Type':'application/json'}:{}),Authorization:`Bearer ${token}`},body:body?JSON.stringify(body):undefined});return {status:r.status,data:r.status===204?null:await r.json()};}
 try {
  const first=await call('POST','/v1/devices',{credential:owner});assert.equal(first.status,201);
  assert.equal((await call('POST','/v1/devices',{credential:owner})).data.deviceId,first.data.deviceId);
  await call('POST','/v1/devices',{credential:guest});
  assert.equal((await call('POST','/v1/devices',{credential:randomBytes(32).toString('base64url')})).data.error.code,'CAPACITY_REACHED');
  assert.equal((await call('POST','/v1/devices',{credential:owner})).status,200);
  const request={displayName:'Owner',requestId:randomUUID()};
  const created=(await call('POST','/v1/groups',request)).data;
  assert.equal((await call('POST','/v1/groups',request)).data.groupId,created.groupId);
  assert.equal((await call('POST','/v1/groups',request)).data.inviteCode,created.inviteCode);
  assert.equal((await call('POST','/v1/groups',{...request,requestId:randomUUID()})).data.error.code,'CAPACITY_REACHED');
  const member=(await call('POST','/v1/groups/join',{displayName:'Guest',inviteCode:created.inviteCode},guest)).data;
  await call('DELETE',`/v1/groups/${created.groupId}/members/${member.memberId}`);
  const fresh=(await call('POST',`/v1/groups/${created.groupId}/invite`,{})).data;
  assert.equal((await call('POST','/v1/groups',request)).data.inviteCode,null);
  await call('DELETE',`/v1/groups/${created.groupId}/members/${member.memberId}`);
  assert.equal((await call('POST','/v1/groups/join',{displayName:'Guest',inviteCode:fresh.inviteCode},guest)).status,200);
  await call('DELETE',`/v1/groups/${created.groupId}`);
  assert.equal((await call('POST','/v1/groups',request)).data.error.code,'GROUP_GONE');
 } finally {await svc.close();}
});

test('dissolving a group recycles a tombstone so a create/dissolve loop cannot lock the device',async()=>{
 const svc=createService({rateLimit:10000,quotas:{maxDevices:1,maxGroups:50,maxMembers:50,maxCreationsPerDevice:2}});
 await new Promise(r=>svc.server.listen(0,'127.0.0.1',r));
 const owner=randomBytes(32).toString('base64url');
 async function call(method,path,body){const r=await fetch(`http://127.0.0.1:${svc.server.address().port}${path}`,{method,headers:{...(body?{'Content-Type':'application/json'}:{}),Authorization:`Bearer ${owner}`},body:body?JSON.stringify(body):undefined});return {status:r.status,data:r.status===204?null:await r.json()};}
 try{
  await call('POST','/v1/devices',{credential:owner});
  const reqA={displayName:'A',requestId:randomUUID()},reqB={displayName:'B',requestId:randomUUID()};
  // Fill the lifetime budget of 2 with two live groups.
  const gA=(await call('POST','/v1/groups',reqA)).data;assert.equal(gA.groupId!==undefined,true);
  const gB=(await call('POST','/v1/groups',reqB)).data;assert.equal(gB.groupId!==undefined,true);
  // Budget is now full: a third live create is refused.
  assert.equal((await call('POST','/v1/groups',{displayName:'C',requestId:randomUUID()})).data.error.code,'CAPACITY_REACHED');
  // Dissolve the older group: its creation becomes a tombstone, freeing one slot.
  await call('DELETE',`/v1/groups/${gA.groupId}`);
  // Replay of the dissolved requestId still reports GROUP_GONE (tombstone retained).
  assert.equal((await call('POST','/v1/groups',reqA)).data.error.code,'GROUP_GONE');
  // A fresh create now succeeds because the freed slot admitted it (oldest tombstone recycled).
  const reqC={displayName:'C',requestId:randomUUID()};
  const gC=(await call('POST','/v1/groups',reqC)).data;assert.equal(gC.groupId!==undefined,true);
  // Replay of the still-live group B still returns the same group.
  assert.equal((await call('POST','/v1/groups',reqB)).data.groupId,gB.groupId);
 } finally {await svc.close();}
});
