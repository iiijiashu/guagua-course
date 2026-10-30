import {DatabaseSync} from 'node:sqlite';
export const DEFAULT_LIMITS=Object.freeze({maxDevices:200,maxGroups:50,maxMembers:400,maxBusyIntervals:100000,maxStateBytes:8*1024*1024,maxCreations:1000,maxCreationsPerDevice:100});
const ENV_LIMIT_KEYS={MAX_DEVICES:'maxDevices',MAX_GROUPS:'maxGroups',MAX_CREATIONS_PER_DEVICE:'maxCreationsPerDevice'};
/** Operator env overrides for selected durable caps; missing or invalid values fall back to coded defaults. */
export function envLimitOverrides(env=process.env){const overrides={};for(const [envName,key] of Object.entries(ENV_LIMIT_KEYS)){const value=Number.parseInt(env[envName]??'',10);if(Number.isSafeInteger(value)&&value>=1)overrides[key]=value;}return overrides;}
export const emptyState=()=>({version:1,devices:[],groups:[],members:[],creations:[]});
const uuid=value=>typeof value==='string'&&/^[a-f0-9-]{36}$/.test(value);
const digest=value=>typeof value==='string'&&/^[a-f0-9]{64}$/.test(value);
const integer=Number.isSafeInteger;
/** Reject corrupt state, never reinterpret it as an empty installation. */
export function validateState(state,limits=DEFAULT_LIMITS){
 const assert=condition=>{if(!condition)throw new Error('INVALID_DURABLE_STATE');};
 assert(state&&state.version===1&&Object.keys(state).sort().join(',')==='creations,devices,groups,members,version');
 for(const key of ['devices','groups','members','creations'])assert(Array.isArray(state[key]));
 assert(state.devices.length<=limits.maxDevices&&state.groups.length<=limits.maxGroups&&state.members.length<=limits.maxMembers&&state.creations.length<=limits.maxCreations);
 assert(Buffer.byteLength(JSON.stringify(state))<=limits.maxStateBytes);
 const deviceIds=new Set(),hashes=new Set(),groupIds=new Set(),inviteHashes=new Set(),memberIds=new Set(),pairs=new Set(),requestKeys=new Set();
 for(const d of state.devices){assert(uuid(d.id)&&digest(d.credentialHash)&&!deviceIds.has(d.id)&&!hashes.has(d.credentialHash));deviceIds.add(d.id);hashes.add(d.credentialHash);}
 for(const g of state.groups){assert(uuid(g.id)&&digest(g.inviteHash)&&integer(g.inviteExpires)&&!groupIds.has(g.id)&&!inviteHashes.has(g.inviteHash));groupIds.add(g.id);inviteHashes.add(g.inviteHash);}
 let totalBusy=0;
 for(const m of state.members){
  assert(uuid(m.id)&&!memberIds.has(m.id)&&groupIds.has(m.groupId)&&deviceIds.has(m.deviceId)&&!pairs.has(m.groupId+':'+m.deviceId));memberIds.add(m.id);pairs.add(m.groupId+':'+m.deviceId);
  assert(typeof m.name==='string'&&m.name.trim().length>=1&&m.name.length<=40&&!/[\x00-\x1f\x7f]/.test(m.name)&&['owner','member'].includes(m.role)&&integer(m.revision)&&m.revision>=0&&Array.isArray(m.busy)&&m.busy.length<=2000);
  if(m.revision===0)assert(m.updatedAt===null&&m.coverageStart===null&&m.coverageEnd===null&&m.busy.length===0);
  else assert(integer(m.updatedAt)&&integer(m.coverageStart)&&integer(m.coverageEnd)&&m.coverageStart<m.coverageEnd&&m.coverageEnd-m.coverageStart<=400*86400000);
  let end=-Infinity;for(const b of m.busy){assert(integer(b.start)&&integer(b.end)&&b.start>=end&&b.start>=m.coverageStart&&b.end<=m.coverageEnd&&b.end>b.start&&b.end-b.start<=86400000);end=b.end;}
  totalBusy+=m.busy.length;
 }
 assert(totalBusy<=limits.maxBusyIntervals);
 for(const id of groupIds){const members=state.members.filter(m=>m.groupId===id);assert(members.length<=32&&members.filter(m=>m.role==='owner').length===1);}
 for(const id of deviceIds)assert(state.members.filter(m=>m.deviceId===id).length<=20);
 for(const c of state.creations){assert(deviceIds.has(c.deviceId)&&uuid(c.requestId)&&integer(c.createdAt)&&(c.groupId===null||groupIds.has(c.groupId))&&!requestKeys.has(c.deviceId+':'+c.requestId));requestKeys.add(c.deviceId+':'+c.requestId);if(c.groupId!==null)assert(state.members.some(m=>m.groupId===c.groupId&&m.deviceId===c.deviceId&&m.role==='owner'));}
 for(const id of deviceIds)assert(state.creations.filter(c=>c.deviceId===id).length<=limits.maxCreationsPerDevice);
 return state;
}
/** Sync callback inside SQLite BEGIN IMMEDIATE; shared async storage interface. */
export function createSqliteStorage(dbPath=':memory:'){
 const db=new DatabaseSync(dbPath,{timeout:5000,defensive:true});
 if(db.prepare("SELECT name FROM sqlite_master WHERE type='table' AND name='devices'").get()){db.close();throw new Error('Legacy group database needs explicit migration');}
 db.exec('PRAGMA journal_mode=WAL; PRAGMA synchronous=FULL; CREATE TABLE IF NOT EXISTS durable_state(id INTEGER PRIMARY KEY CHECK(id=1),json TEXT NOT NULL)');
 db.prepare('INSERT OR IGNORE INTO durable_state VALUES (1,?)').run(JSON.stringify(emptyState()));
 return {
  async transaction(fn){db.exec('BEGIN IMMEDIATE');try{const before=db.prepare('SELECT json FROM durable_state WHERE id=1').get().json;const state=JSON.parse(before);const result=fn(state);if(result&&typeof result.then==='function')throw new Error('Storage mutation callback must be synchronous');const after=JSON.stringify(state);if(after!==before)db.prepare('UPDATE durable_state SET json=? WHERE id=1').run(after);db.exec('COMMIT');return result;}catch(error){db.exec('ROLLBACK');throw error;}},
  close(){db.close();}
 };
}
