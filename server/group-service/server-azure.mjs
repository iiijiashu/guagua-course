import {createService,validateState,DEFAULT_LIMITS,envLimitOverrides} from './service.mjs';
import {createAzureTableStorage} from './azure-table-storage.mjs';

const port=Number(process.env.PORT||8080);
if(!Number.isInteger(port)||port<1||port>65535)throw new Error('Invalid PORT');
const overrides=envLimitOverrides(),limits={...DEFAULT_LIMITS,...overrides};
const storage=createAzureTableStorage({
 accountName:process.env.AZURE_STORAGE_ACCOUNT,
 tableName:process.env.AZURE_STORAGE_TABLE,
 validateState,limits,maxStateBytes:DEFAULT_LIMITS.maxStateBytes
});
const service=createService({storage,quotas:overrides});
service.server.listen(port,process.env.HOST||'0.0.0.0',()=>console.log(`Group service listening on port ${port}`));
for(const signal of ['SIGINT','SIGTERM'])process.once(signal,()=>service.close().then(()=>process.exit(0)).catch(()=>process.exit(1)));
