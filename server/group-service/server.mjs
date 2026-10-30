import {mkdirSync} from 'node:fs';
import {dirname} from 'node:path';
import {createService} from './service.mjs';
const dbPath=process.env.DB_PATH||'./data/groups.sqlite';mkdirSync(dirname(dbPath),{recursive:true});
const port=Number(process.env.PORT||8080);if(!Number.isInteger(port)||port<1||port>65535)throw new Error('Invalid PORT');
const service=createService({dbPath});
service.server.listen(port,process.env.HOST||'127.0.0.1',()=>console.log(`Group service listening on port ${port}`));
for(const signal of ['SIGINT','SIGTERM'])process.once(signal,()=>service.close().then(()=>process.exit(0)).catch(()=>process.exit(1)));
