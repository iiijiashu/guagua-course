import {randomUUID} from 'node:crypto';

const EMPTY = () => ({version:1,devices:[],groups:[],members:[],creations:[]});
const COLLECTIONS = ['devices','groups','members','creations'];
const PARTITION = 'v1';
const VERSION = '2019-02-02';
const CHUNK_BYTES = 32 * 1024;
const MAX_ENTITY_BYTES = 512 * 1024;

export class StorageUnavailableError extends Error {
  constructor(code='STORAGE_UNAVAILABLE') { super(code); this.name='StorageUnavailableError'; }
}
class Conflict extends Error {}

async function responseText(response, limit) {
  const length = response.headers.get('content-length');
  if (length && Number(length) > limit) throw new StorageUnavailableError('STORAGE_RESPONSE_TOO_LARGE');
  if (!response.body) return '';
  const reader = response.body.getReader();
  const buffers=[]; let bytes=0;
  try {
    while (true) {
      const {done,value}=await reader.read(); if(done)break;
      bytes+=value.byteLength;
      if(bytes>limit) throw new StorageUnavailableError('STORAGE_RESPONSE_TOO_LARGE');
      buffers.push(Buffer.from(value));
    }
    return Buffer.concat(buffers).toString('utf8');
  } finally { await reader.cancel().catch(()=>{}); reader.releaseLock(); }
}

/** Only the trusted platform environment supplies this endpoint/header. Never log either. */
export function createManagedIdentityTokenProvider({
  env=process.env, fetchImpl=globalThis.fetch, now=Date.now, timeoutMs=5000
}={}) {
  let cached, pending;
  return async function token() {
    if(cached && cached.expires>now()+60_000) return cached.token;
    if(pending)return pending;
    pending=(async()=>{
      const endpoint=env.IDENTITY_ENDPOINT, identityHeader=env.IDENTITY_HEADER;
      if(!endpoint || !identityHeader)throw new StorageUnavailableError('MANAGED_IDENTITY_UNAVAILABLE');
      let url;
      try {url=new URL(endpoint);}catch{throw new StorageUnavailableError('MANAGED_IDENTITY_UNAVAILABLE');}
      if(!['http:','https:'].includes(url.protocol) || url.username || url.password)throw new StorageUnavailableError('MANAGED_IDENTITY_UNAVAILABLE');
      url.searchParams.set('resource','https://storage.azure.com/');
      url.searchParams.set('api-version','2019-08-01');
      if(env.AZURE_CLIENT_ID)url.searchParams.set('client_id',env.AZURE_CLIENT_ID);
      let response;
      try {response=await fetchImpl(url,{headers:{'X-IDENTITY-HEADER':identityHeader},signal:AbortSignal.timeout(timeoutMs),redirect:'error'});}
      catch{throw new StorageUnavailableError('MANAGED_IDENTITY_UNAVAILABLE');}
      if(!response.ok)throw new StorageUnavailableError('MANAGED_IDENTITY_UNAVAILABLE');
      let body;
      try {body=JSON.parse(await responseText(response,64*1024));}catch{throw new StorageUnavailableError('MANAGED_IDENTITY_UNAVAILABLE');}
      const expires=Number(body.expires_on)*1000;
      if(typeof body.access_token!=='string' || !body.access_token || !Number.isFinite(expires) || expires<=now()+5000)throw new StorageUnavailableError('MANAGED_IDENTITY_UNAVAILABLE');
      cached={token:body.access_token,expires};return cached.token;
    })();
    try{return await pending;}finally{pending=undefined;}
  };
}

function idFor(collection,item){
  const id=collection==='creations'?`${item.deviceId}\0${item.requestId}`:item.id;
  if(typeof id!=='string'||!id||Buffer.byteLength(id)>600)throw new StorageUnavailableError('INVALID_STORED_STATE');
  return `e:${collection}:${Buffer.from(id).toString('base64url')}`;
}
function encode(rowKey,item,sequence){
  const bytes=Buffer.from(JSON.stringify(item));
  if(bytes.length>MAX_ENTITY_BYTES)throw new StorageUnavailableError('STORAGE_ENTITY_TOO_LARGE');
  const entity={PartitionKey:PARTITION,RowKey:rowKey,encoding:'json-utf8-v1',sequence:String(sequence),'sequence@odata.type':'Edm.Int64',chunks:Math.ceil(bytes.length/CHUNK_BYTES)};
  for(let i=0;i<entity.chunks;i++){
    entity[`p${i}`]=bytes.subarray(i*CHUNK_BYTES,(i+1)*CHUNK_BYTES).toString('base64');
    entity[`p${i}@odata.type`]='Edm.Binary';
  }
  return entity;
}
function decode(entity){
  if(entity.PartitionKey!==PARTITION||entity.encoding!=='json-utf8-v1'||!Number.isInteger(entity.chunks)||entity.chunks<1||entity.chunks>MAX_ENTITY_BYTES/CHUNK_BYTES)throw new StorageUnavailableError('INVALID_STORED_STATE');
  const buffers=[];
  for(let i=0;i<entity.chunks;i++){
    const text=entity[`p${i}`];
    if(typeof text!=='string'||text.length>Math.ceil(CHUNK_BYTES/3)*4||!/^(?:[A-Za-z0-9+/]{4})*(?:[A-Za-z0-9+/]{2}==|[A-Za-z0-9+/]{3}=)?$/.test(text))throw new StorageUnavailableError('INVALID_STORED_STATE');
    const bytes=Buffer.from(text,'base64');
    if(bytes.length>CHUNK_BYTES||bytes.toString('base64')!==text)throw new StorageUnavailableError('INVALID_STORED_STATE');
    buffers.push(bytes);
  }
  try{return JSON.parse(new TextDecoder('utf-8',{fatal:true}).decode(Buffer.concat(buffers)));}
  catch{throw new StorageUnavailableError('INVALID_STORED_STATE');}
}
function etag(entity,response){
  const tag=entity?.['odata.etag']??response?.headers.get('etag');
  if(typeof tag!=='string'||!tag||/[\r\n]/.test(tag))throw new StorageUnavailableError('MISSING_STORAGE_ETAG');
  return tag;
}

/**
 * Atomic plain-state callback contract. A global ETag head serializes ALL writes,
 * including cross-group caps. Callbacks must be synchronous and safe to rerun.
 * No acknowledged write depends on replica disk or process survival.
 */
export function createAzureTableStorage({
  accountName,tableName,validateState,limits,fetchImpl=globalThis.fetch,
  tokenProvider=createManagedIdentityTokenProvider({fetchImpl}),timeoutMs=8000,
  maxAttempts=3,maxPages=8,maxEntities=2000,maxStateBytes=8*1024*1024,
  transactionTimeoutMs=12000,maxPending=16
}) {
  if(!/^[a-z0-9]{3,24}$/.test(accountName??'')||!/^[A-Za-z][A-Za-z0-9]{2,62}$/.test(tableName??''))throw new Error('Invalid Azure Table configuration');
  if(typeof validateState!=='function')throw new Error('validateState is required');
  if(!Number.isInteger(maxAttempts)||maxAttempts<1||maxAttempts>5)throw new Error('Invalid maxAttempts');
  const endpoint=`https://${accountName}.table.core.windows.net`;
  let cache=null,activeSignal;
  const entityPath=key=>`${tableName}(PartitionKey='${PARTITION}',RowKey='${key}')`;
  async function request(method,path,body,extra={}){
    let response;
    try {
      const token=await tokenProvider();
      response=await fetchImpl(`${endpoint}/${path}`,{
        method,headers:{Authorization:`Bearer ${token}`,'x-ms-version':VERSION,'x-ms-date':new Date().toUTCString(),DataServiceVersion:'3.0',MaxDataServiceVersion:'3.0',Accept:'application/json;odata=fullmetadata',...(body===undefined?{}:{'Content-Type':'application/json'}),...extra},
        ...(body===undefined?{}:{body:typeof body==='string'?body:JSON.stringify(body)}),signal:activeSignal?AbortSignal.any([activeSignal,AbortSignal.timeout(timeoutMs)]):AbortSignal.timeout(timeoutMs),redirect:'error'
      });
    }catch(error){if(error instanceof StorageUnavailableError)throw error;throw new StorageUnavailableError();}
    const text=await responseText(response,Math.max(maxStateBytes*2,4*1024*1024));
    return {response,text};
  }
  function parse(text){try{return JSON.parse(text);}catch{throw new StorageUnavailableError('INVALID_STORAGE_RESPONSE');}}
  async function head(){
    let result=await request('GET',entityPath('head'));
    if(result.response.status===404){
      const params=new URLSearchParams({'$filter':`PartitionKey eq '${PARTITION}'`,'$top':'1'});
      const existing=await request('GET',`${tableName}()?${params}`);
      if(existing.response.status!==200)throw new StorageUnavailableError();
      const rows=parse(existing.text).value;
      if(!Array.isArray(rows))throw new StorageUnavailableError('INVALID_STORAGE_RESPONSE');
      if(!rows.length&&(existing.response.headers.has('x-ms-continuation-NextPartitionKey')||existing.response.headers.has('x-ms-continuation-NextRowKey')))throw new StorageUnavailableError('STORAGE_INITIALIZATION_INCOMPLETE');
      if(rows.length){
        // Another initializer may have won. Otherwise orphaned rows are corruption,
        // never permission to create a new generation over existing user data.
        result=await request('GET',entityPath('head'));
        if(result.response.status!==200)throw new StorageUnavailableError('MISSING_STORAGE_HEAD');
      }else{
        const create=await request('POST',tableName,{PartitionKey:PARTITION,RowKey:'head',generation:'0','generation@odata.type':'Edm.Int64'});
        if(![201,204,409].includes(create.response.status))throw new StorageUnavailableError();
        result=await request('GET',entityPath('head'));
      }
    }
    if(result.response.status!==200)throw new StorageUnavailableError();
    const value=parse(result.text);
    if(typeof value.generation!=='string'||!/^\d{1,18}$/.test(value.generation))throw new StorageUnavailableError('INVALID_STORED_STATE');
    return {etag:etag(value,result.response),generation:BigInt(value.generation)};
  }
  function check(state){
    const size=Buffer.byteLength(JSON.stringify(state));
    if(size>maxStateBytes)throw new StorageUnavailableError('STORAGE_STATE_TOO_LARGE');
    validateState(state,limits);
  }
  async function load(){
    const before=await head();
    if(cache?.head.etag===before.etag)return {...cache,state:structuredClone(cache.state)};
    const records=new Map();let nextPartition,nextRow,totalBytes=0,finished=false;
    for(let page=0;page<maxPages;page++){
      const params=new URLSearchParams({'$filter':`PartitionKey eq '${PARTITION}' and RowKey ge 'e:' and RowKey lt 'f:'`,'$top':'1000'});
      if(nextPartition)params.set('NextPartitionKey',nextPartition);
      if(nextRow)params.set('NextRowKey',nextRow);
      const {response,text}=await request('GET',`${tableName}()?${params}`);
      if(response.status!==200)throw new StorageUnavailableError();
      const rows=parse(text).value;if(!Array.isArray(rows))throw new StorageUnavailableError('INVALID_STORAGE_RESPONSE');
      for(const entity of rows){
        const collection=entity.RowKey?.split(':')[1];
        if(!COLLECTIONS.includes(collection)||records.has(entity.RowKey))throw new StorageUnavailableError('INVALID_STORED_STATE');
        const item=decode(entity);const json=JSON.stringify(item);
        totalBytes+=Buffer.byteLength(json);
        if(totalBytes>maxStateBytes||records.size>=maxEntities)throw new StorageUnavailableError('STORAGE_STATE_TOO_LARGE');
        if(idFor(collection,item)!==entity.RowKey||!/^\d{1,18}$/.test(String(entity.sequence)))throw new StorageUnavailableError('INVALID_STORED_STATE');
        records.set(entity.RowKey,{collection,item,json,etag:etag(entity),sequence:BigInt(entity.sequence)});
      }
      nextPartition=response.headers.get('x-ms-continuation-NextPartitionKey');
      nextRow=response.headers.get('x-ms-continuation-NextRowKey');
      if(!nextPartition&&!nextRow){finished=true;break;}
    }
    if(!finished)throw new StorageUnavailableError('STORAGE_PAGE_LIMIT');
    const after=await head();if(before.etag!==after.etag)throw new Conflict();
    const state=EMPTY();
    for(const collection of COLLECTIONS){
      state[collection]=[...records.values()].filter(r=>r.collection===collection).sort((a,b)=>a.sequence<b.sequence?-1:a.sequence>b.sequence?1:0).map(r=>r.item);
    }
    check(state);
    cache={head:after,state:structuredClone(state),records};return {head:after,state,records};
  }
  async function commit(snapshot,state){
    check(state);
    const desired=new Map();let sequence=[...snapshot.records.values()].reduce((v,r)=>r.sequence>v?r.sequence:v,0n);
    for(const collection of COLLECTIONS){
      for(const item of state[collection]){
        const key=idFor(collection,item);if(desired.has(key))throw new StorageUnavailableError('INVALID_STORED_STATE');
        const original=snapshot.records.get(key);
        desired.set(key,{collection,item,json:JSON.stringify(item),sequence:original?.sequence??++sequence,etag:original?.etag});
      }
    }
    if(desired.size>maxEntities)throw new StorageUnavailableError('STORAGE_STATE_TOO_LARGE');
    const operations=[];
    for(const [key,record]of desired){
      const original=snapshot.records.get(key);
      if(original?.json===record.json)continue;
      operations.push({method:original?'PUT':'POST',path:original?entityPath(key):tableName,etag:original?.etag,body:encode(key,record.item,record.sequence)});
    }
    for(const [key,original]of snapshot.records)if(!desired.has(key))operations.push({method:'DELETE',path:entityPath(key),etag:original.etag});
    if(!operations.length)return;
    operations.unshift({method:'PUT',path:entityPath('head'),etag:snapshot.head.etag,body:{PartitionKey:PARTITION,RowKey:'head',generation:String(snapshot.head.generation+1n),'generation@odata.type':'Edm.Int64'}});
    if(operations.length>100)throw new StorageUnavailableError('STORAGE_BATCH_LIMIT');
    const boundary=`batch_${randomUUID()}`,change=`changeset_${randomUUID()}`;
    const lines=[`--${boundary}`,`Content-Type: multipart/mixed; boundary=${change}`,''];
    operations.forEach((op,index)=>{
      lines.push(`--${change}`,'Content-Type: application/http','Content-Transfer-Encoding: binary',`Content-ID: ${index+1}`,'',`${op.method} ${endpoint}/${op.path} HTTP/1.1`,'Accept: application/json;odata=fullmetadata','DataServiceVersion: 3.0','MaxDataServiceVersion: 3.0');
      if(op.etag)lines.push(`If-Match: ${op.etag}`);
      if(op.body)lines.push('Content-Type: application/json',`Content-Length: ${Buffer.byteLength(JSON.stringify(op.body))}`);
      lines.push('',op.body?JSON.stringify(op.body):'');
    });
    lines.push(`--${change}--`,`--${boundary}--`,'');
    const body=lines.join('\r\n');
    if(Buffer.byteLength(body)>4*1024*1024)throw new StorageUnavailableError('STORAGE_BATCH_LIMIT');
    const {response,text}=await request('POST','$batch',body,{'Content-Type':`multipart/mixed; boundary=${boundary}`});
    // Invalidate even on timeout/ambiguous acknowledgement; never reuse local edits.
    cache=null;
    if([409,412].includes(response.status))throw new Conflict();
    if(response.status!==202)throw new StorageUnavailableError();
    const statuses=[...text.matchAll(/^HTTP\/1\.[01] (\d{3})[^\r\n]*$/gm)].map(m=>Number(m[1]));
    if(statuses.some(s=>s===409||s===412))throw new Conflict();
    if(statuses.length!==operations.length||statuses.some(s=>s<200||s>=300))throw new StorageUnavailableError('INVALID_BATCH_RESPONSE');
  }
  let queue=Promise.resolve(),pending=0;
  async function run(fn){
    for(let attempt=0;attempt<maxAttempts;attempt++){
      try{
        if(activeSignal?.aborted)throw new StorageUnavailableError('STORAGE_DEADLINE');
        const snapshot=await load();const state=structuredClone(snapshot.state);
        const result=fn(state);
        if(result&&typeof result.then==='function')throw new Error('Storage transaction callback must be synchronous');
        await commit(snapshot,state);return result;
      }catch(error){
        cache=null;
        if(error instanceof Conflict){if(attempt+1<maxAttempts)continue;throw new StorageUnavailableError('STORAGE_CONFLICT');}
        throw error;
      }
    }
  }
  return {
    transaction(fn){
      if(pending>=maxPending)return Promise.reject(new StorageUnavailableError('STORAGE_BUSY'));
      pending++;
      const signal=AbortSignal.timeout(transactionTimeoutMs);
      const task=queue.then(async()=>{activeSignal=signal;try{return await run(fn);}finally{activeSignal=undefined;}}).finally(()=>{pending--;});
      queue=task.catch(()=>{});return task;
    },
    async close(){await queue;cache=null;}
  };
}
