import assert from 'node:assert/strict';

export function fakeTable(){
 const rows=new Map();let clock=0;const calls=[];let conflictOnce=false,failBatch=false,truncateBatch=false,ambiguousOnce=false;
 const tag=()=>`W/"${++clock}"`;
 const respond=(body,status=200,headers={})=>new Response(body===null?null:typeof body==='string'?body:JSON.stringify(body),{status,headers});
 function keyOf(path){return path.match(/RowKey='([^']+)'/)?.[1];}
 function current(key){const row=rows.get(key);return row?{...row.value,'odata.etag':row.etag}:null;}
 const fetch=async(url,options={})=>{
  const u=new URL(url),method=options.method??'GET',path=decodeURIComponent(u.pathname.slice(1));calls.push({method,path,headers:options.headers});
  if(path==='$batch'){
   const chunks=options.body.split(/\r\n--changeset_[^\r\n]+/);const ops=[];
   for(const chunk of chunks){const m=chunk.match(/(PUT|POST|DELETE) https:\/\/[^\r\n]+?\/([^\r\n]+) HTTP\/1\.1\r\n([\s\S]*)/);if(!m)continue;
    const cut=m[3].indexOf('\r\n\r\n'),headers=m[3].slice(0,cut),body=m[3].slice(cut+4).trim();
    ops.push({method:m[1],path:m[2],key:keyOf(m[2]),etag:headers.match(/If-Match: ([^\r\n]+)/)?.[1],body:body?JSON.parse(body):undefined});
   }
   assert.ok(ops.length>0);assert.ok(ops.length<=100);assert.equal(ops[0].key,'head');assert.ok(ops.every(o=>o.method==='POST'||o.etag));
   if(conflictOnce){conflictOnce=false;const h=rows.get('head');h.etag=tag();h.value.generation=String(Number(h.value.generation)+1);}
   if(failBatch)return respond('unavailable',503);
   for(const op of ops){const key=op.key??op.body.RowKey,old=rows.get(key);if(op.method==='POST'?!!old:!old||old.etag!==op.etag)return respond('HTTP/1.1 412 Precondition Failed\r\n\r\n',202);}
   for(const op of ops){const key=op.key??op.body.RowKey;if(op.method==='DELETE')rows.delete(key);else rows.set(key,{value:op.body,etag:tag()});}
   if(ambiguousOnce){ambiguousOnce=false;throw new Error('connection lost after commit');}
   return respond(truncateBatch?'HTTP/1.1 204 No Content\r\n\r\n':ops.map(()=>`HTTP/1.1 204 No Content\r\nETag: ${tag()}\r\n\r\n`).join(''),202);
  }
  if(method==='GET'&&path.includes('RowKey=')){const value=current(keyOf(path));return value?respond(value,200,{etag:value['odata.etag']}):respond({},404);}
  if(method==='POST'){const value=JSON.parse(options.body);if(rows.has(value.RowKey))return respond({},409);rows.set(value.RowKey,{value,etag:tag()});return respond(null,204);}
  if(method==='GET'&&path==='Groups()')return respond({value:[...rows.keys()].filter(k=>k.startsWith('e:')).map(current)});
  throw new Error(`Unexpected fake request ${method} ${path}`);
 };
 return {rows,calls,fetch,set conflictOnce(v){conflictOnce=v;},set failBatch(v){failBatch=v;},set truncateBatch(v){truncateBatch=v;},set ambiguousOnce(v){ambiguousOnce=v;}};
}

