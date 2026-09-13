import test from 'node:test';
import assert from 'node:assert/strict';
import {createAzureTableStorage,createManagedIdentityTokenProvider,StorageUnavailableError} from './azure-table-storage.mjs';

const fresh=()=>({version:1,devices:[],groups:[],members:[],creations:[]});
function validate(state){assert.equal(state.version,1);for(const key of ['devices','groups','members','creations'])assert.ok(Array.isArray(state[key]));}
import {fakeTable} from './azure-table-fake.mjs';
function store(fake,extra={}){return createAzureTableStorage({accountName:'testaccount',tableName:'Groups',validateState:validate,fetchImpl:fake.fetch,tokenProvider:async()=>'test-token',...extra});}

test('managed identity requests correct audience, single-flights and expires cache',async()=>{
 let now=100000,calls=0;const provider=createManagedIdentityTokenProvider({env:{IDENTITY_ENDPOINT:'http://localhost/identity',IDENTITY_HEADER:'test',AZURE_CLIENT_ID:'client'},now:()=>now,fetchImpl:async(url,opts)=>{
  calls++;assert.equal(url.searchParams.get('resource'),'https://storage.azure.com/');assert.equal(url.searchParams.get('client_id'),'client');assert.equal(opts.headers['X-IDENTITY-HEADER'],'test');
  return new Response(JSON.stringify({access_token:'token',expires_on:String(now/1000+120)}));
 }});
 assert.deepEqual(await Promise.all([provider(),provider()]),['token','token']);assert.equal(calls,1);now+=61000;assert.equal(await provider(),'token');assert.equal(calls,2);
});

test('missing identity fails closed without fallback account key',async()=>{
 await assert.rejects(createManagedIdentityTokenProvider({env:{}})(),/MANAGED_IDENTITY_UNAVAILABLE/);
});

test('state survives adapter restart and large binary-chunked busy payload roundtrips',async()=>{
 const fake=fakeTable(),a=store(fake);const busy=Array.from({length:2000},(_,i)=>({start:1800000000000+i*60000,end:1800000000000+i*60000+30000}));
 await a.transaction(s=>{s.devices.push({id:'d1',credentialHash:'hash'});s.members.push({id:'m1',groupId:'g1',deviceId:'d1',busy});});
 const b=store(fake);const state=await b.transaction(s=>s);assert.deepEqual(state.members[0].busy,busy);assert.equal(state.devices[0].id,'d1');
 const entity=[...fake.rows.values()].find(r=>r.value.RowKey.includes(':members:')).value;assert.ok(entity.chunks>1);for(let i=0;i<entity.chunks;i++)assert.ok(Buffer.from(entity[`p${i}`],'base64').length<=32768);
 const writes=fake.calls.filter(c=>c.path==='$batch').length;await b.transaction(s=>s.members.length);assert.equal(fake.calls.filter(c=>c.path==='$batch').length,writes);
});

test('two adapters racing the same revision yield one update, one conflict result',async()=>{
 const fake=fakeTable(),a=store(fake),b=store(fake);await a.transaction(s=>s.members.push({id:'m',groupId:'g',deviceId:'d',revision:0,busy:[]}));
 const upload=storage=>storage.transaction(s=>{const member=s.members[0];if(member.revision!==0)return 'conflict';member.revision++;return 'updated';});
 const results=await Promise.all([upload(a),upload(b)]);assert.deepEqual(results.sort(),['conflict','updated']);assert.equal((await a.transaction(s=>s.members[0])).revision,1);
});

test('revoked member cannot write through another adapter cached snapshot',async()=>{
 const fake=fakeTable(),a=store(fake),b=store(fake);await a.transaction(s=>s.members.push({id:'m',groupId:'g',deviceId:'d',revision:0,busy:[]}));await b.transaction(s=>s.members.length);
 await a.transaction(s=>{s.members=[];});await assert.rejects(b.transaction(s=>{if(!s.members.find(m=>m.id==='m'))throw new Error('NOT_FOUND');}),/NOT_FOUND/);
});

test('conditional conflict reruns callback on fresh committed state',async()=>{
 const fake=fakeTable(),a=store(fake);await a.transaction(()=>null);fake.conflictOnce=true;let attempts=0;
 await a.transaction(s=>{attempts++;s.groups.push({id:'g',inviteHash:'h',inviteExpires:9});});assert.equal(attempts,2);assert.equal((await a.transaction(s=>s.groups)).length,1);
});

test('an ambiguous acknowledgement does not reuse uncommitted local cache',async()=>{
 const fake=fakeTable(),a=store(fake);fake.ambiguousOnce=true;
 await assert.rejects(a.transaction(s=>s.devices.push({id:'d',credentialHash:'h'})),StorageUnavailableError);
 assert.equal((await a.transaction(s=>s.devices)).length,1);
});

test('failed batch preserves remote state and rejects result',async()=>{
 const fake=fakeTable(),a=store(fake);await a.transaction(()=>null);fake.failBatch=true;
 await assert.rejects(a.transaction(s=>s.groups.push({id:'g'})),StorageUnavailableError);fake.failBatch=false;assert.deepEqual(await a.transaction(s=>s.groups),[]);
});

test('batch operation limit fails before sending oversized transaction',async()=>{
 const fake=fakeTable(),a=store(fake);await assert.rejects(a.transaction(s=>{s.devices=Array.from({length:100},(_,i)=>({id:`d${i}`}));}),/STORAGE_BATCH_LIMIT/);assert.equal(fake.calls.filter(c=>c.path==='$batch').length,0);
});

test('corrupted stored binary fails closed',async()=>{
 const fake=fakeTable(),a=store(fake);await a.transaction(s=>s.devices.push({id:'d'}));const row=[...fake.rows.values()].find(r=>r.value.RowKey.startsWith('e:'));row.value.p0='not base64';
 await assert.rejects(store(fake).transaction(s=>s.devices),/INVALID_STORED_STATE/);
});

test('truncated batch response cannot be accepted as successful transaction',async()=>{
 const fake=fakeTable(),a=store(fake);fake.truncateBatch=true;await assert.rejects(a.transaction(s=>s.devices.push({id:'d'})),/INVALID_BATCH_RESPONSE/);
});


test('cross-replica conflicts stop after configured attempts',async()=>{
 const fake=fakeTable();let batches=0;
 const original=fake.fetch;fake.fetch=async(url,options)=>{
  if(new URL(url).pathname==='/$batch'){batches++;return new Response('HTTP/1.1 412 Precondition Failed\r\n\r\n',{status:202});}
  return original(url,options);
 };
 await assert.rejects(store(fake,{maxAttempts:2}).transaction(s=>s.devices.push({id:'d'})),/STORAGE_CONFLICT/);assert.equal(batches,2);
});

test('per-process transaction admission is bounded',async()=>{
 const fake=fakeTable();let release;const wait=new Promise(resolve=>{release=resolve;});let blocked=true;
 const original=fake.fetch;fake.fetch=async(url,options)=>{if(blocked){blocked=false;await wait;}return original(url,options);};
 const adapter=store(fake,{maxPending:1});const pending=adapter.transaction(()=>null);
 await assert.rejects(adapter.transaction(()=>null),/STORAGE_BUSY/);release();await pending;
});

test('transaction callback failure never publishes its partial edits',async()=>{
 const fake=fakeTable(),adapter=store(fake);
 await assert.rejects(adapter.transaction(state=>{state.devices.push({id:'partial'});throw new Error('FORBIDDEN');}),/FORBIDDEN/);
 assert.deepEqual(await adapter.transaction(state=>state.devices),[]);
});

test('continuation pages are bounded and not silently truncated',async()=>{
 const fake=fakeTable(),original=fake.fetch;await store(fake).transaction(()=>null);fake.fetch=async(url,options)=>{
  if(new URL(url).pathname==='/Groups()')return new Response(JSON.stringify({value:[]}),{headers:{'x-ms-continuation-NextPartitionKey':'v1','x-ms-continuation-NextRowKey':'more'}});
  return original(url,options);
 };
 await assert.rejects(store(fake,{maxPages:2}).transaction(()=>null),/STORAGE_PAGE_LIMIT/);
});

test('an incomplete empty initialization query never recreates the head',async()=>{
 const fake=fakeTable(),original=fake.fetch;fake.fetch=async(url,options)=>{
  if(new URL(url).pathname==='/Groups()')return new Response(JSON.stringify({value:[]}),{headers:{'x-ms-continuation-NextRowKey':'unknown'}});
  return original(url,options);
 };
 await assert.rejects(store(fake).transaction(()=>null),/STORAGE_INITIALIZATION_INCOMPLETE/);assert.equal(fake.rows.has('head'),false);
});

test('missing head with orphaned records is corruption, not a new database',async()=>{
 const fake=fakeTable(),adapter=store(fake);await adapter.transaction(s=>s.devices.push({id:'d'}));fake.rows.delete('head');
 await assert.rejects(store(fake).transaction(s=>s.devices),/MISSING_STORAGE_HEAD/);assert.equal(fake.rows.has('head'),false);
});
