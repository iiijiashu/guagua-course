import {createServer} from 'node:http';
import {randomBytes,createHash,createHmac,randomUUID,timingSafeEqual} from 'node:crypto';
import {isIP} from 'node:net';
import {createSqliteStorage,validateState,DEFAULT_LIMITS,envLimitOverrides} from './state.mjs';
export {validateState,DEFAULT_LIMITS,emptyState,envLimitOverrides} from './state.mjs';
const DAY=86400000,MAX_BODY=262144,HEALTH_TTL=30000;
const secret=()=>randomBytes(32).toString('base64url');
const hash=value=>createHash('sha256').update(value).digest('hex');
/** Constant-time digest comparison; length is compared first so malformed input cannot throw. */
const hashEqual=(a,b)=>{const x=Buffer.from(a,'hex'),y=Buffer.from(b,'hex');return x.length===y.length&&timingSafeEqual(x,y);};
class HttpError extends Error {constructor(status,code){super(code);this.status=status;this.code=code;}}
const fail=(status,code)=>{throw new HttpError(status,code);};
const rateBucket=(windowMs=60000,maxKeys=10000)=>({windowMs,maxKeys,counters:new Map(),nextExpiry:Infinity});
function rateLimited(remainingMs){
 const error=new HttpError(429,'RATE_LIMITED');
 error.retryAfter=Math.max(1,Math.ceil(remainingMs/1000));
 throw error;
}
function limit(bucket,key,max,time){
 const {counters,windowMs,maxKeys}=bucket;
 let counter=counters.get(key);
 if(!counter&&counters.size>=maxKeys){
  // Keep existing clients' counters and quotas intact when admission is full.
  if(time>=bucket.nextExpiry){
   bucket.nextExpiry=Infinity;
   for(const [existing,value] of counters){
    if(value.until<=time)counters.delete(existing);
    else bucket.nextExpiry=Math.min(bucket.nextExpiry,value.until);
   }
  }
  if(counters.size>=maxKeys)rateLimited(bucket.nextExpiry-time);
 }
 if(!counter||counter.until<=time){
  counter={count:0,until:time+windowMs};
  counters.set(key,counter);
  bucket.nextExpiry=Math.min(bucket.nextExpiry,counter.until);
 }
 if(++counter.count>max)rateLimited(counter.until-time);
}
function fields(value,keys){if(!value||typeof value!=='object'||Array.isArray(value)||Object.keys(value).some(k=>!keys.includes(k))||keys.some(k=>!(k in value)))fail(400,'INVALID_REQUEST');}
const isCredential=value=>typeof value==='string'&&/^[A-Za-z0-9_-]{43}$/.test(value);
const isUuid=value=>typeof value==='string'&&/^[a-f0-9-]{36}$/.test(value);
function name(value){if(typeof value!=='string'||value.trim().length<1||value.length>40||/[\x00-\x1f\x7f\u200b-\u200f\u202a-\u202e\u2066-\u2069\ufeff]/.test(value))fail(400,'INVALID_REQUEST');return value.trim();}
async function body(req){
 if(!/^application\/json(?:\s*;.*)?$/i.test(req.headers['content-type']||'')||(req.headers['content-encoding']&&req.headers['content-encoding']!=='identity'))fail(415,'JSON_REQUIRED');
 let size=0;const chunks=[];for await(const chunk of req){size+=chunk.length;if(size>MAX_BODY)fail(413,'PAYLOAD_TOO_LARGE');chunks.push(chunk);}
 try{return JSON.parse(Buffer.concat(chunks).toString('utf8'));}catch{fail(400,'INVALID_REQUEST');}
}

export function createService({dbPath,storage,now=Date.now,rateLimit=120,inviteLifetimeMs=7*DAY,quotas={}}={}){
 const limits={...DEFAULT_LIMITS,...envLimitOverrides(),...quotas};
 if(Object.keys(limits).some(key=>!(key in DEFAULT_LIMITS)||!Number.isSafeInteger(limits[key])||limits[key]<1))throw new Error('Invalid service limits');
 storage??=createSqliteStorage(dbPath);
 const trustXff=process.env.TRUST_XFF==='1';
 const ipRate=rateBucket(),registrationRate=rateBucket(),registrationHourRate=rateBucket(3600000);
 const credentialRate=rateBucket(60000,limits.maxDevices);
 function clientIp(req){
  const xff=trustXff?req.headers['x-forwarded-for']:undefined;
  // Container Apps appends the address it observed after any client-supplied entries.
  const hop=typeof xff==='string'?xff.slice(xff.lastIndexOf(',')+1).trim():'';
  return isIP(hop)&&!hop.includes('%')?hop:req.socket.remoteAddress;
 }
 const budgetOverride=Number.parseInt(process.env.REGISTRATION_BUDGET_PER_IP_HOUR??'',10);
 const registrationBudget=Number.isSafeInteger(budgetOverride)&&budgetOverride>=1?budgetOverride:Math.max(60,Math.min(rateLimit,20)*60);
 const timeoutEnv=(name,fallback)=>{const value=Number.parseInt(process.env[name]??'',10);return Number.isSafeInteger(value)&&value>=1000?value:fallback;};
 let healthAt=-Infinity,healthOk=false,healthTask=null;
 async function health(){const time=now();if(time<healthAt+HEALTH_TTL){if(!healthOk)fail(503,'SERVICE_UNAVAILABLE');return;}healthTask??=(async()=>{try{await storage.transaction(state=>{validateState(state,limits);return null;});healthOk=true;}catch(error){healthOk=false;throw error;}finally{healthAt=now();healthTask=null;}})();await healthTask;}
 if(process.listenerCount('unhandledRejection')===0)process.on('unhandledRejection',reason=>{console.error(`unhandledRejection ${reason instanceof Error?`${reason.name}: ${reason.message}`:typeof reason}`);process.exit(1);});
 if(process.listenerCount('uncaughtException')===0)process.on('uncaughtException',error=>{console.error(`uncaughtException ${error instanceof Error?`${error.name}: ${error.message}`:String(error)}`);process.exit(1);});
 function capacity(state){if(state.devices.length>limits.maxDevices||state.groups.length>limits.maxGroups||state.members.length>limits.maxMembers||state.creations.length>limits.maxCreations||state.members.reduce((sum,m)=>sum+m.busy.length,0)>limits.maxBusyIntervals||Buffer.byteLength(JSON.stringify(state))>limits.maxStateBytes)fail(503,'CAPACITY_REACHED');}
 const membership=m=>({groupId:m.groupId,memberId:m.id,displayName:m.name,role:m.role});
 function addMember(state,groupId,deviceId,displayName,role){const m={id:randomUUID(),groupId,deviceId,name:displayName,role,revision:0,updatedAt:null,coverageStart:null,coverageEnd:null,busy:[]};state.members.push(m);return m;}
 function member(state,groupId,deviceId){const m=state.members.find(m=>m.groupId===groupId&&m.deviceId===deviceId);if(!m)fail(404,'NOT_FOUND');return m;}
 function dispatch(state,method,path,data,token,device){
  if(method==='POST'&&path==='/v1/devices'){
   fields(data,['credential']);if(!isCredential(data.credential))fail(400,'INVALID_REQUEST');
   const digest=hash(data.credential),existing=state.devices.find(d=>hashEqual(d.credentialHash,digest));if(existing)return [200,{deviceId:existing.id}];
   const device={id:randomUUID(),credentialHash:digest};state.devices.push(device);return [201,{deviceId:device.id}];
  }
  if(method==='GET'&&path==='/v1/groups')return [200,{groups:state.members.filter(m=>m.deviceId===device.id).map(m=>({...membership(m),ownerDisplayName:state.members.find(x=>x.groupId===m.groupId&&x.role==='owner').name}))}];
  if(method==='POST'&&path==='/v1/groups'){
   fields(data,['displayName','requestId']);const displayName=name(data.displayName);if(!isUuid(data.requestId))fail(400,'INVALID_REQUEST');
   const inviteCode=createHmac('sha256',token).update('group-invite:'+data.requestId).digest('base64url');
   const old=state.creations.find(c=>c.deviceId===device.id&&c.requestId===data.requestId);
   if(old){if(old.groupId===null)fail(410,'GROUP_GONE');const m=member(state,old.groupId,device.id),g=state.groups.find(g=>g.id===old.groupId);return [200,{...membership(m),inviteCode:hashEqual(g.inviteHash,hash(inviteCode))&&g.inviteExpires>now()?inviteCode:null,inviteExpiresAt:g.inviteExpires}];}
   if(state.members.filter(m=>m.deviceId===device.id).length>=20)fail(409,'GROUP_LIMIT');
   // Recycle the device's oldest dissolved tombstones when the lifetime creation
   // budget is full, so a create/dissolve loop cannot permanently lock the device
   // at 503. Active creations (groupId!==null) and their requestId replay stay intact.
   if(state.creations.filter(c=>c.deviceId===device.id).length>=limits.maxCreationsPerDevice){
    const mine=state.creations.filter(c=>c.deviceId===device.id&&c.groupId===null).sort((a,b)=>a.createdAt-b.createdAt);
    for(let i=0;i<mine.length&&state.creations.filter(c=>c.deviceId===device.id).length>=limits.maxCreationsPerDevice;i++)state.creations.splice(state.creations.indexOf(mine[i]),1);
   }
   if(state.creations.filter(c=>c.deviceId===device.id).length>=limits.maxCreationsPerDevice)fail(503,'CAPACITY_REACHED');
   const groupId=randomUUID(),inviteExpiresAt=now()+inviteLifetimeMs;state.groups.push({id:groupId,inviteHash:hash(inviteCode),inviteExpires:inviteExpiresAt});
   const m=addMember(state,groupId,device.id,displayName,'owner');state.creations.push({deviceId:device.id,requestId:data.requestId,groupId,createdAt:now()});return [201,{...membership(m),inviteCode,inviteExpiresAt}];
  }
  if(method==='POST'&&path==='/v1/groups/join'){
   fields(data,['inviteCode','displayName']);const displayName=name(data.displayName);if(!isCredential(data.inviteCode))fail(400,'INVALID_INVITE');
   const group=state.groups.find(g=>hashEqual(g.inviteHash,hash(data.inviteCode))&&g.inviteExpires>now());if(!group)fail(400,'INVALID_INVITE');
   const existing=state.members.find(m=>m.groupId===group.id&&m.deviceId===device.id);if(existing)return [200,membership(existing)];
   if(state.members.filter(m=>m.groupId===group.id).length>=32)fail(409,'GROUP_FULL');if(state.members.filter(m=>m.deviceId===device.id).length>=20)fail(409,'GROUP_LIMIT');
   return [200,membership(addMember(state,group.id,device.id,displayName,'member'))];
  }
  const match=/^\/v1\/groups\/([a-f0-9-]{36})(?:\/(busy|invite|membership|members\/([a-f0-9-]{36})))?$/.exec(path);if(!match)fail(404,'NOT_FOUND');
  const groupId=match[1],action=match[2],m=member(state,groupId,device.id),group=state.groups.find(g=>g.id===groupId);
  if(method==='GET'&&!action)return [200,{groupId,members:state.members.filter(m=>m.groupId===groupId).map(m=>({memberId:m.id,displayName:m.name,role:m.role,revision:m.revision,updatedAt:m.updatedAt,coverageStart:m.coverageStart,coverageEnd:m.coverageEnd,busy:m.busy}))}];
  if(method==='PUT'&&action==='busy'){
   fields(data,['baseRevision','coverageStart','coverageEnd','busy']);if(!Number.isSafeInteger(data.baseRevision)||data.baseRevision<0||!Array.isArray(data.busy)||data.busy.length>2000)fail(400,'INVALID_REQUEST');
   const time=now();if(!Number.isSafeInteger(data.coverageStart)||!Number.isSafeInteger(data.coverageEnd)||data.coverageStart<time-90*DAY||data.coverageEnd>time+400*DAY||data.coverageEnd<=data.coverageStart||data.coverageEnd-data.coverageStart>400*DAY)fail(400,'INVALID_REQUEST');let previousEnd=-Infinity;
   for(const interval of data.busy){fields(interval,['start','end']);if(!Number.isSafeInteger(interval.start)||!Number.isSafeInteger(interval.end)||interval.start<data.coverageStart||interval.end>data.coverageEnd||interval.end<=interval.start||interval.end-interval.start>DAY||interval.start<previousEnd)fail(400,'INVALID_REQUEST');previousEnd=interval.end;}
   if(data.baseRevision!==m.revision)fail(409,'REVISION_CONFLICT');m.busy=data.busy;m.revision++;m.updatedAt=Math.max(time,(m.updatedAt??0)+1);m.coverageStart=data.coverageStart;m.coverageEnd=data.coverageEnd;return [200,{revision:m.revision,updatedAt:m.updatedAt}];
  }
  if(method==='DELETE'&&action==='membership'){if(m.role==='owner')fail(409,'OWNER_MUST_DISSOLVE');state.members=state.members.filter(x=>x.id!==m.id);return [204];}
  if((method==='POST'&&action==='invite')||(method==='DELETE'&&(!action||action.startsWith('members/')))){
   if(m.role!=='owner')fail(403,'FORBIDDEN');
   if(action==='invite'){fields(data,[]);const inviteCode=secret(),inviteExpiresAt=now()+inviteLifetimeMs;group.inviteHash=hash(inviteCode);group.inviteExpires=inviteExpiresAt;return [200,{inviteCode,inviteExpiresAt}];}
   if(!action){state.members=state.members.filter(m=>m.groupId!==groupId);state.groups=state.groups.filter(g=>g.id!==groupId);for(const c of state.creations)if(c.groupId===groupId)c.groupId=null;return [204];}
   if(match[3]===m.id)fail(409,'OWNER_MUST_DISSOLVE');
   if(state.members.some(x=>x.groupId===groupId&&x.id===match[3])){state.members=state.members.filter(x=>!(x.groupId===groupId&&x.id===match[3]));group.inviteHash=hash(secret());group.inviteExpires=now();}return [204];
  }
  fail(404,'NOT_FOUND');
 }
 const server=createServer({maxHeaderSize:8192,requestTimeout:timeoutEnv('REQUEST_TIMEOUT',15000),headersTimeout:timeoutEnv('HEADERS_TIMEOUT',10000),keepAliveTimeout:5000},async(req,res)=>{
  res.setHeader('Cache-Control','no-store');res.setHeader('X-Content-Type-Options','nosniff');res.setHeader('Content-Type','application/json; charset=utf-8');
  const path=(req.url??'').split('?')[0];
  function send(status,value){if(res.destroyed)return;res.statusCode=status;res.end(value===undefined?undefined:JSON.stringify(value));}
  try{
   if((req.url?.length??0)>512)fail(414,'INVALID_REQUEST');if(req.url!==path)fail(400,'INVALID_REQUEST');
   if(req.method==='GET'&&path==='/livez'){send(200,{status:'ok'});return;}
   if(req.method==='GET'&&path==='/healthz'){await health();send(200,{status:'ok'});return;}
   const ip=clientIp(req),time=now();
   limit(ipRate,ip,rateLimit*10,time);
   if(req.headers['content-length']&&Number(req.headers['content-length'])>MAX_BODY)fail(413,'PAYLOAD_TOO_LARGE');
   const registration=req.method==='POST'&&path==='/v1/devices';
   const auth=req.headers.authorization,token=typeof auth==='string'&&auth.startsWith('Bearer ')&&isCredential(auth.slice(7))?auth.slice(7):null;
   if(registration){
    limit(registrationRate,ip,Math.min(rateLimit,20),time);
    limit(registrationHourRate,ip,registrationBudget,time);
   }else if(!token)fail(401,'UNAUTHORIZED');
   const digest=!registration?hash(token):null;
   let credentialCounted=digest!==null&&credentialRate.counters.has(digest);
   if(credentialCounted)limit(credentialRate,digest,rateLimit,time);
   const data=['POST','PUT'].includes(req.method)?await body(req):undefined;
   const result=await storage.transaction(state=>{
    validateState(state,limits);
    const device=digest?state.devices.find(d=>hashEqual(d.credentialHash,digest)):null;
    if(!registration&&!device)fail(401,'UNAUTHORIZED');
    if(device&&!credentialCounted){
     // Admit only verified credentials. An ETag retry still belongs to the same request.
     limit(credentialRate,digest,rateLimit,now());
     credentialCounted=true;
    }
    const result=dispatch(state,req.method,path,data,token,device);
    capacity(state);validateState(state,limits);return result;
   });
   send(...result);
  }catch(error){const httpError=error instanceof HttpError,code=httpError?error.code:'SERVICE_UNAVAILABLE';console.error(`${req.method} ${path} ${code}${httpError?'':` ${error instanceof Error?error.name:'UNKNOWN'}`}`);if(!res.destroyed){if(httpError&&error.code==='RATE_LIMITED')res.setHeader('Retry-After',String(error.retryAfter??60));send(httpError?error.status:503,{error:{code}});}}
 });
 server.maxRequestsPerSocket=100;server.maxConnections=64;
 let closed=false;return {server,async close(){if(closed)return;closed=true;await new Promise((resolve,reject)=>{server.close(error=>error&&error.code!=='ERR_SERVER_NOT_RUNNING'?reject(error):resolve());server.closeIdleConnections();});await storage.close?.();}};
}
