# Permission failures

Match `error.permission`, HDC `PermissionName` or `error.permissions` exactly. For install errors check `error.signed_hap`. On older CLIs run `hapsign inspect --hap FILE.hap --json` on the local file with the same definitions. Compare `requested_permissions`, `apl` and `allowed_acls`. Missing fields mean unknown.

| Signal | Next check |
| --- | --- |
| `unknown_permissions` | Preflight stopped before any Profile request. Check the SDK below. |
| Device names a permission the SDK lacks | The SDK may be older than the target. Compare revisions even at the same API level. If `declared_in_hap=false`, verify the file and module first. |
| ACL missing from the output | Compare `required_acls` with the original grant. For `profile_source=cache`, check for stale grants. `requested_from_service=null` means no request this run, `false` means the request omitted it. Neither proves rejection. |
| `profile_permissions` or `ungrantable_permissions` | Compare `availableLevel` with actual APL. If higher, check `provisionEnable`. Even `normal` can carry eligible ACLs. A fallback to `normal` leaves a requested `system_basic` unmet. |
| `profile_request_rejected` | Check `service_code`, `requested_acls` and account eligibility. Treat `mentioned_permissions` as clues only. For system-only restrictions check `availableType` and official docs. `grantMode=system_grant` alone is inconclusive. |
| `profile_acl_missing` | Compare `missing_acls` with `requested_acls` and the returned APL. Signing stopped. Preserve the cache. |
| `granted_in_profile=true` but the device refuses | Check target OS and device type against `since`, `deviceTypes` and application restrictions before considering another Profile. |

## Check the SDK

1. Check the SDK revision behind `error.definitions` against `error.compile_sdk_version`. Look beside `hap-sign-tool.jar` or under `OHOS_SDK_HOME` and DevEco's SDK for `default/openharmony/toolchains/lib/PermissionDefinitions.json`. If needed, search official Huawei docs and SDK releases using only the public name and version.
2. Use a matching official file with `hapsign inspect --hap INPUT.hap --definitions FILE --json` (add `--resign` for re-signing). Check `permissions.missing_definitions` even if the original Profile grants the ACL. On older CLIs compare requested names directly with SDK and module definitions. Never invent definitions or replace the SDK.
3. For `unknown_permissions`, retry with the same `--definitions FILE` only after coverage is complete. Otherwise report missing names and sources checked. Never change APL as a workaround or re-sign for an install-only request.
