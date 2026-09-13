# Azure Table deployment adapter

## Deployment verified on 2026-09-10

The ARM deployment `npucourse-groups-20260910` succeeded in `rg-sylphiette-learning-prod-pc`. The app is `ca-npucourse-groups`, with image `sylphiettelearnzjh923.azurecr.io/npucourse-groups:20260910-1` and dedicated table `npucoursegroupsv1` in the existing storage account. It reuses the existing Container Apps environment and registry. New resources are limited to the app, its user-assigned identity, the table, and the two scoped role assignments.

Public endpoint: https://ca-npucourse-groups.icyfield-b7bbeb88.polandcentral.azurecontainerapps.io

Live HTTPS checks with synthetic data verified registration/create replay, member joins, revision conflicts, owner authorization, invitation rotation/removal, and persistence through a real app revision restart. A separate-network check also passed: Windows created a group, an Azure VM independently joined/uploaded, and Windows observed revision 1. Disposable acceptance groups were dissolved. This establishes backend behavior; Android group-screen acceptance is still pending. Local backend and Azure adapter checks pass 23 tests. `/livez` checks the process and `/healthz` checks durable storage.

The adapter is integrated beside `service.mjs`, `state.mjs` and `package.json`. `server-azure.mjs` uses the same HTTP/authentication/cap/replay core; local `server.mjs` remains a SQLite entrypoint. Dockerfile.azure copies only runtime files and uses Node24.13.0 built-ins. No added npm dependencies.

`createAzureTableStorage({accountName,tableName,validateState,limits})` implements `transaction(state => result)` and async `close()`. The callback must be synchronous and rerunnable on an ETag conflict, must authenticate/authorize inside the callback, and must throw before returning for invalid mutations. Arrays are the version1 devices/groups/members/creations schema exported by the core.

A dedicated Table holds one partition. Every mutation uses one batch containing the head ETag plus conditional diffs of entity rows; this serializes the whole domain even during revision overlap. No disk is used for durability. Snapshot reads use head-query-head with continuation and version validation. Generic UTF8 JSON is split into32KiB binary properties, preserving busy timestamps and schema exactly. Payloads are limited to512KiB per entity,8MiB state,2000entities,8pages,100batch operations including head and4MiB batch body. No write result is acknowledged until every batch subresponse succeeds. Ambiguous transport failure invalidates process cache; a later request reloads the actual remote state.

The adapter bounds conflicts to3attempts, HTTP operations to8seconds, transaction work+queue admission to a12second abort signal, and pending requests to16. The managed-identity request has its own5second timeout. Slow/failing storage returns the core's503; no local fallback, infinite retry or wildcard ETag. These limits favor data correctness and bounded resources over hiding outages. Reads validate stored state and never replace corruption with an empty database.

## Tests run locally

`node --test azure-table-storage.test.mjs azure-service.integration.test.mjs` after integration. For isolated staging only, set `NPU_GROUP_SERVICE_TEST_MODULE` to the file URL of the sibling group-service/service.mjs. The REST fake checks conditional batched writes and atomically executes conflicts; it is not an Azure emulator. Tests cover two HTTP service instances, global cap races, upload revision conflicts, revocation/invite invalidation, adapter restart, large busy payloads, lost acknowledgements, malformed responses, bounded conflicts/pages/queue, and mutation rollback. Real Table API/managed identity, RBAC, network, image pull, deployment/revision recovery and handset acceptance remain root's cloud gate.

## Infrastructure template

`azure-deployment.json` is the executable ARM template; `azure-deployment.bicep` is its readable equivalent. Both reference the existing resource group environment, ACR and storage account; creates only a dedicated Table, user-assigned identity, two scoped role assignments and a new app. Table data role is scoped to the dedicated table. ACR currently uses LegacyRegistryPermissions so AcrPull is appropriate. ACR's role is registry-scoped; if stronger repository-level isolation is required, design that separately without changing the existing registry's authorization mode here.

The deployer needs permissions to create app/identity/table and role assignments at the target table and registry. Runtime receives only the table data role and ACR pull. No storage keys, registry admin password, existing-app identity or secret is needed. Account/table identifiers and identity clientId are nonsecret environment values. Deployment used the executable ARM JSON after a scoped what-if; the Bicep equivalent was not compiled locally.

Before executing the template, root must verify proposed app/table/identity names are new and run a scoped deployment what-if/validation; using azure-deployment.json does not require a Bicep compiler. Supply a built immutable imageReference for the new repository, build with Dockerfile.azure and only the backend directory as context. Role assignment propagation can delay startup. Readiness checks Table reads; separately verify actual write/read/delete using task-owned test records before admitting users. Use synthetic data for cloud tests and exclude tokens/body/invites from logs.

Initial sizing is0.25vCPU/0.5Gi with min0/max1 and single active revision. ACA native TLS terminates HTTPS ingress8080. The HTTP /livez liveness probe checks process reachability while /healthz readiness checks storage, so a Table outage need not deliberately restart the process. Validate probe support against the environment API before deployment. Keep existing apps, VM, proxy443, storage account network/SKU and other tables unchanged. Shared free grants do not guarantee zero marginal cost; storage/transactions/logging/image build/egress may bill. Rollback only the new app image/revision; retain dedicated table data.

Official contracts checked: [Table entity groups](https://learn.microsoft.com/en-us/rest/api/storageservices/performing-entity-group-transactions), [Table data model](https://learn.microsoft.com/en-us/rest/api/storageservices/understanding-the-table-service-data-model), [Table ETags](https://learn.microsoft.com/en-us/rest/api/storageservices/update-entity2), [ACA managed identity REST](https://learn.microsoft.com/en-us/azure/container-apps/managed-identity), [Table RBAC scope](https://learn.microsoft.com/en-us/azure/storage/tables/assign-azure-role-data-access), [Container Apps ARM schema](https://learn.microsoft.com/en-us/azure/templates/microsoft.app/2024-03-01/containerapps).


