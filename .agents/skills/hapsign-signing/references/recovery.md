# HapSign recovery

Read only the relevant section. Check the exit code, `error.type`, `error.message` and `error.next_action` when present. `retryable=true` permits a retry after correcting the cause within the original authorization. For `false` or missing retry guidance, diagnose first. Never loop on the same inputs. Keep stderr diagnostics private.

## Profile and installation

- For permission or ACL errors, use [permission diagnosis](permissions.md).
- `invalid_profile`, `device_mismatch` or `verification_failed` — report the specific issue. An install-only request never authorizes re-signing.
- `install_failed` — `error.signed_hap` passed SDK verification. After resolving the cause, reuse the file with `install --agent` if still suitable and authorized.
- `install_unconfirmed` — HDC reported success but the bundle check failed. Report uncertainty and check the same device. Avoid reinstalling just for confirmation.

## Certificate decisions

Show the user `error.team_name`, the bundle, `used/limit` and each certificate's name, ID, lifetime, status and eligibility. A missing count means unknown. Provide [HarmonyOS 开发者中心](https://developer.huawei.com/consumer/cn/hdc-console) → 开发者管理 → ID、证书和Profile → 证书. The user can check usage there and revoke an unused certificate themselves. Revocation invalidates related Profiles. Never revoke automatically.

- `certificate_selection_required` or `certificate_change_required` — offer only `reusable=true` entries. For a switch, explain the risk to in-place updates. After the user chooses, retry the original command with `--certificate-id ID`.
- `certificate_creation_required` — suggest restoring the matching private key and metadata from the original signing directory. Explain the cost of one slot and any key change. Only after explicit consent for this application, retry once with `--create-certificate TEAM_ID` using `error.team_id`. Never save this option as a default.
- `certificate_quota_exhausted` — restore the original materials or wait for the user to free a slot on the website. Query again without creation approval.
- `certificate_query_failed` or `certificate_creation_failed` — check the account, team, connection and website before retrying. Never assume a free slot or repeat an application when its outcome is unknown.

## Tools, devices and materials

- `missing_tools` or launcher failure — use `hapsign doctor --json` to locate the full application image, capabilities and paths. In PowerShell invoke a quoted launcher with `&`. Offline signing can work without HDC.
- `device_required` or `device_selection_required` — check `error.serials` and USB authorization. If needed run `devices list --connected-only --json`. Resolve ambiguity with the user. TCP devices and emulators need an explicit serial.
- Existing output — choose a fresh path unless the user explicitly authorized `--overwrite-output` for that file.
- `migration_required` or `signing_refresh_required` — review `error.migration_warnings` when present. Check device, mode, lifetime and the original `--state-dir` or bundle-specific `--work-dir`. A date change alone never requires a refresh. Explain the impact before requesting approval.
- Only for `migratable=true` and a user-confirmed legacy type, run `hapsign migrate-cache --hap INPUT.hap --state-dir STATE --profile-type normal --json` (or `system-basic`). Require `ok=true`. This backs up metadata. With `certificate_selection` in the CLI features, `--refresh-signing` refreshes the Profile and `--refresh-token` reauthenticates. Older versions may replace keys and certificates on refresh. Back up the full state directory privately. Protect state from shared or cloud-synced storage.

## Browser handoff

Keep the original process running. The user completes login, consent, CAPTCHA and second factor. For `HAPSIGN_EVENT=` with method `browser`, use the opened browser. For `manual_loopback`, open the one-time URI on the same host. For `ssh_loopback` or `loopback_forwarding`, forward the exact callback port privately from the browser host, for example `ssh -N -L 127.0.0.1:PORT:127.0.0.1:PORT HOST`. Give the URI only to the authorizing user on that host. Never log it or bind publicly.

Use `auth status --json` only to diagnose the local cache. It does not test online acceptance. `--browser auto` uses isolated Edge/Chrome or a remote handoff. For a requested standalone login use `auth --events json --json`. Never delete the cache to diagnose a login.

## Older CLI

If the parser rejects a flag, check the actual launcher's `doctor --json` for `features` and the relevant command's `--help`. Prefer a compatible image. If re-signing is unsupported, say so. Passing a signed input to legacy `sign` can just copy it. Never drop safeguards to retry a failed operation.

For a legacy CLI without `--agent`, inspect the input and resolve destructive warnings first. Pin the authorized serial for device work. For authorized unsigned input use `sign --hap INPUT.hap --output NEW.hap --browser auto --events json --json`. Verify the exact signed file with SDK `verify-app` and check embedded ACLs and device coverage before delivery or authorized `install --hap SIGNED.hap --serial SERIAL --json`. Stop if checks cannot be completed. Never fall back to raw HDC installation.
