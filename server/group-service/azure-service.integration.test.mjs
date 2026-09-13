import test from 'node:test';
import assert from 'node:assert/strict';
import {randomBytes,randomUUID} from 'node:crypto';
import {createAzureTableStorage} from './azure-table-storage.mjs';
import {fakeTable} from './azure-table-fake.mjs';
const {createService,validateState,DEFAULT_LIMITS}=await import(process.env.NPU_GROUP_SERVICE_TEST_MODULE||'./service.mjs');

test('two HTTP service instances enforce group cap, revisions and membership revocation through Table',async()=>{
 const fake=fakeTable();
 const storage=()=>createAzureTableStorage({accountName:'testaccount',tableName:'Groups',validateState,limits:DEFAULT_LIMITS,fetchImpl:fake.fetch,tokenProvider:async()=>'test-token'});
 const instances=[createService({storage:storage(),quotas:{maxGroups:1},rateLimit:10000}),createService({storage:storage(),quotas:{maxGroups:1},rateLimit:10000})];
 await Promise.all(instances.map(s=>new Promise(r=>s.server.listen(0,'127.0.0.1',r))));
 const call=async(index,method,path,body,credential)=>{
  const response=await fetch(`http://127.0.0.1:${instances[index].server.address().port}${path}`,{method,headers:{'Content-Type':'application/json',...(credential?{Authorization:`Bearer ${credential}`}:{})},...(body===undefined?{}:{body:JSON.stringify(body)})});
  return {status:response.status,data:response.status===204?null:await response.json()};
 };
 try{
  const a=randomBytes(32).toString('base64url'),b=randomBytes(32).toString('base64url');
  await call(0,'POST','/v1/devices',{credential:a});await call(1,'POST','/v1/devices',{credential:b});
  const creations=await Promise.all([call(0,'POST','/v1/groups',{displayName:'A',requestId:randomUUID()},a),call(1,'POST','/v1/groups',{displayName:'B',requestId:randomUUID()},b)]);
  assert.deepEqual(creations.map(c=>c.status).sort(),[201,503]);
  const winner=creations.findIndex(c=>c.status===201),loser=1-winner,credentials=[a,b];
  const group=creations[winner].data;
  const joined=await call(loser,'POST','/v1/groups/join',{displayName:'member',inviteCode:group.inviteCode},credentials[loser]);assert.equal(joined.status,200);
  const now=Date.now(),body={baseRevision:0,coverageStart:now,coverageEnd:now+86400000,busy:[{start:now+1000,end:now+2000}]};
  const updates=await Promise.all([call(0,'PUT',`/v1/groups/${group.groupId}/busy`,body,credentials[loser]),call(1,'PUT',`/v1/groups/${group.groupId}/busy`,body,credentials[loser])]);
  assert.deepEqual(updates.map(u=>u.status).sort(),[200,409]);
  assert.equal((await call(winner,'DELETE',`/v1/groups/${group.groupId}/members/${joined.data.memberId}`,undefined,credentials[winner])).status,204);
  assert.equal((await call(loser,'GET',`/v1/groups/${group.groupId}`,undefined,credentials[loser])).status,404);
  assert.equal((await call(loser,'PUT',`/v1/groups/${group.groupId}/busy`,{...body,baseRevision:1},credentials[loser])).status,404);
  assert.equal((await call(loser,'POST','/v1/groups/join',{displayName:'member',inviteCode:group.inviteCode},credentials[loser])).status,400);
 }finally{await Promise.all(instances.map(s=>s.close()));}
});
