# Signing exceptions

Read the relevant section only. Stdout is one JSON document. On failure, use the exit code and `error.type` / `error.message`. Keep stderr diagnostics private.

## Inputs, tools and permissions

- `missing_tools` or launcher failure — use `hapsign doctor --json` for the selected image, capabilities and paths. A standalone launcher needs its full Java image. In PowerShell invoke a quoted launcher with `&`. Cached or offline signing can work without HDC.
- `device_required` — select an authorized target. For `device_selection_required`, use `error.serials` to resolve ambiguity. Use an emulator only by explicit serial and request.
- `unknown_permissions` — pass a matching SDK's `--definitions /absolute/PermissionDefinitions.json`. For full details use `inspect --hap INPUT.hap --json` with the same SDK and mode flags. Include `--resign` when inspecting a re-sign.
- `invalid_profile`, `profile_permissions`, `device_mismatch` or `verification_failed` — report the specific issue. Do not label the original installable. Re-sign only with authorization. HapSign can renew a deficient debug Profile while retaining the key and certificate. Do not strip permissions, switch levels to evade a denial, or repeat a rejected request.
- Add `--enable-capability` only when Real Profile/system_basic is needed. A normal fallback does not satisfy that requirement.
- Output already exists — choose another path unless the user explicitly authorized `--overwrite-output` for that file.

## Existing materials

`migration_required` includes `error.migration_warnings`. Explain impact and remediation before proceeding. For `signing_refresh_required`, also check device, mode, material lifetime, and `--state-dir` or bundle-specific `--work-dir`. Use the existing installation's state where appropriate. The CLI checks actual validity, so a change of date alone never requires refresh.

For a mode mismatch match the intended cached mode. Only for `migratable=true` and user-confirmed legacy type, run `hapsign migrate-cache --hap INPUT.hap --state-dir STATE --profile-type normal --json` (or `system-basic`). Require `ok=true`. This backs up metadata. A full refresh can overwrite a local key and replace a team certificate. Back up affected materials privately and obtain explicit approval before using refresh flags. Protect state from shared or cloud-synced storage.

## Browser handoff

Keep the original process running. The user completes login, consent, CAPTCHA and second factor. For `HAPSIGN_EVENT=` with method `browser`, use the opened browser. For `manual_loopback`, open the one-time URI on the same host. For `ssh_loopback` or `loopback_forwarding`, forward the exact callback port privately from the browser host, for example `ssh -N -L 127.0.0.1:PORT:127.0.0.1:PORT HOST`. Give the URI only to the authorizing user on that host. Never log it or bind publicly.

Use `auth status --json` only to diagnose the local cache. It does not test online acceptance. `--browser auto` uses isolated Edge/Chrome or a remote handoff. For a requested standalone login use `auth --events json --json`. Never delete the cache to diagnose a login.

## Older CLI

If the parser rejects `--agent`, check the actual launcher and `sign --help`. Do not drop safeguards after an operation failed. Prefer an available compatible image. With a legacy CLI use `doctor --json`, `inspect --hap INPUT.hap --json` and resolve any destructive warnings first. Check declared permissions using the matching SDK and cached Profile. For an unsigned input use `sign --hap INPUT.hap --output NEW.hap --browser auto --events json --json`. Verify the returned `signed_hap` with SDK `verify-app` and check its embedded Profile before delivery. A signature block alone is insufficient. Report any unavailable checks or unsupported re-signing explicitly.
