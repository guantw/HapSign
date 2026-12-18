# HapSign recovery

Read only the relevant section. Check the exit code, `error.type`, `error.message` and `error.next_action` when present. `retryable=true` permits a retry after correcting the cause within the original authorization. For `false` or missing retry guidance, diagnose first. Never loop on the same inputs. Keep stderr diagnostics private.

## Unknown permissions

1. On `unknown_permissions`, read `error.permissions`, `error.compile_sdk_version` and `error.definitions`. The CLI stopped before requesting a Profile. If the version is unavailable, search by permission name.
2. Look for `PermissionDefinitions.json` in installed command-line SDKs, DevEco Studio and beside `hap-sign-tool.jar`. Check `OHOS_SDK_HOME` and the SDK under `DEVECO_HOME`. A common suffix is `default/openharmony/toolchains/lib/PermissionDefinitions.json`. Revisions at the same API level can differ.
3. If local definitions are insufficient, search official Huawei developer documentation and SDK releases by public permission name and SDK version. Check availability, `availableLevel` and `provisionEnable`. Use a matching official definition file directly or extract it into a temporary directory from a trusted SDK. Keep private app data local. Do not synthesize a table from web snippets or replace the installed SDK.
4. Run `hapsign inspect --hap INPUT.hap --definitions FILE --json` with the same signing mode, including `--resign` for a re-sign. Check `permissions.missing_definitions`. An embedded grant can make `unknown_permissions` empty even when definitions are missing. On older versions check that the SDK or module defines all requested names.
5. When coverage is complete, repeat the authorized command with `--definitions FILE`. Otherwise report the missing names and sources checked. Keep the input intact and clean up any temporary download.

## Profile and installation

- Compare the actual Profile APL, `required_acls` and `missing_acls`. A normal Profile can include cross-level grants when allowed. ACL counts vary. HapSign can renew an insufficient cached Profile while retaining a compatible key and certificate.
- `profile_request_rejected` — report the service code. Compare `requested_acls` with `mentioned_permissions`. The response may mention a permission without rejecting that specific permission.
- `profile_acl_missing` — the returned Profile lacks the listed ACLs. Compare them with `requested_acls` and the actual APL. Signing stopped. Preserve the cache.
- `ungrantable_permissions` — check the SDK and required APL. Use `--enable-capability` only when the task requires Real Profile/system_basic. A fallback to normal leaves that requirement unmet. Never change levels just to fix missing ACLs.
- `invalid_profile`, `profile_permissions`, `device_mismatch` or `verification_failed` — report the specific issue. An install-only request never authorizes re-signing.
- `install_failed` — `error.signed_hap` passed SDK verification. For grant errors inspect that exact file and check the SDK and Profile first. After resolving the cause, reuse the file with `install --agent` if still suitable and authorized.
- `install_unconfirmed` — HDC reported success but the bundle check failed. Report uncertainty and check the same device. Avoid reinstalling just for confirmation.

## Tools, devices and materials

- `missing_tools` or launcher failure — use `hapsign doctor --json` to locate the full application image, capabilities and paths. In PowerShell invoke a quoted launcher with `&`. Offline signing can work without HDC.
- `device_required` or `device_selection_required` — check `error.serials` and USB authorization. If needed run `devices list --connected-only --json`. Resolve ambiguity with the user. TCP devices and emulators need an explicit serial.
- Existing output — choose a fresh path unless the user explicitly authorized `--overwrite-output` for that file.
- `migration_required` or `signing_refresh_required` — review `error.migration_warnings` when present. Check device, mode, lifetime and the original `--state-dir` or bundle-specific `--work-dir`. A date change alone never requires a refresh. Explain the impact before requesting approval.
- Only for `migratable=true` and a user-confirmed legacy type, run `hapsign migrate-cache --hap INPUT.hap --state-dir STATE --profile-type normal --json` (or `system-basic`). Require `ok=true`. This backs up metadata. Full refresh can replace a local key and a team certificate used by other apps. Back up materials privately and obtain explicit approval before refresh. Protect state from shared or cloud-synced storage.

## Browser handoff

Keep the original process running. The user completes login, consent, CAPTCHA and second factor. For `HAPSIGN_EVENT=` with method `browser`, use the opened browser. For `manual_loopback`, open the one-time URI on the same host. For `ssh_loopback` or `loopback_forwarding`, forward the exact callback port privately from the browser host, for example `ssh -N -L 127.0.0.1:PORT:127.0.0.1:PORT HOST`. Give the URI only to the authorizing user on that host. Never log it or bind publicly.

Use `auth status --json` only to diagnose the local cache. It does not test online acceptance. `--browser auto` uses isolated Edge/Chrome or a remote handoff. For a requested standalone login use `auth --events json --json`. Never delete the cache to diagnose a login.

## Older CLI

If the parser rejects a flag, check the actual launcher's `doctor --json` for `features` and the relevant command's `--help`. Prefer a compatible image. If re-signing is unsupported, say so. Passing a signed input to legacy `sign` can just copy it. Never drop safeguards to retry a failed operation.

For a legacy CLI without `--agent`, inspect the input and resolve destructive warnings first. Pin the authorized serial for device work. For authorized unsigned input use `sign --hap INPUT.hap --output NEW.hap --browser auto --events json --json`. Verify the exact signed file with SDK `verify-app` and check embedded ACLs and device coverage before delivery or authorized `install --hap SIGNED.hap --serial SERIAL --json`. Stop if checks cannot be completed. Never fall back to raw HDC installation.
