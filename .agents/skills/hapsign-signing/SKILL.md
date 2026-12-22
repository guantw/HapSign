---
name: hapsign-signing
description: Inspect, debug-sign, re-sign, install or deploy HarmonyOS HAPs with HapSign. Use for device selection, Profile ACLs, SDK permission lookup and installation errors.
---

# HapSign

Run **one** command for the authorized task. Use `HAPSIGN_CLI` if provided, otherwise the packaged launcher (`hapsign.cmd` on Windows) or `hapsign` on PATH. Use absolute paths and a fresh output.

| Request | Command |
| --- | --- |
| Inspect only | `hapsign inspect --hap INPUT.hap --json` |
| Sign only | `hapsign sign --agent --hap INPUT.hap --output NEW.hap` |
| Re-sign only | `hapsign sign --agent --hap SIGNED.hap --resign --output NEW.hap` |
| Install the exact file | `hapsign install --agent --hap SIGNED.hap --serial auto` |
| Sign and install | `hapsign deploy --agent --hap INPUT.hap --serial auto --output NEW.hap` |
| Re-sign and install | `hapsign deploy --agent --hap SIGNED.hap --resign --serial auto --output NEW.hap` |

- Signing and installation require separate authorization. Use `--resign` only to replace a signature with permission. Otherwise a signed input keeps its signature.
- Use the user's serial when given. For a connected device `--serial auto` selects the sole USB candidate. Never guess or switch targets. For signing alone, add the requested target or omit it to reuse a cached device offline. Use `--device-udid` only for a trusted, authorized offline target.
- `--agent` includes preflight, ACL checks, SDK verification and JSON. Skip routine extra commands. Require exit 0, `ok=true` and `verified=true`. Re-signing also requires `resigned=true`. Installation also requires `installed=true`. Never read back installed files or infer runtime success.
- Report `signed_hap`, the bundle and actual outcome. If system_basic was requested, check `apl` and report any `capability_fallback`.
- Reuse the original signing identity. Automatic Profile updates and a near-expiry notice need no certificate approval. Signing, re-signing or refreshing never authorizes a new certificate, a switch or revocation.
- On a `certificate_*` decision, stop and show the team, app, slots used, certificate names, remaining validity and local key availability. Ask before creating or switching. Offer [HarmonyOS 开发者中心](https://developer.huawei.com/consumer/cn/hdc-console) → 开发者管理 → ID、证书和Profile → 证书. Leave revocation to the user. See [certificate decisions](references/recovery.md#certificate-decisions).
- On `auth_required`, keep the process running while the user logs in. See [browser handoff](references/recovery.md#browser-handoff) for remote login. Never handle credentials or expose tokens, UDIDs, Profiles or keys.
- Only on failure, read [permission diagnosis](references/permissions.md) for permission, ACL or Profile request errors, or [recovery](references/recovery.md) for other issues.
- Do not repeat unchanged failures, bypass checks, reverse-engineer the launcher or manually strip signatures or permissions. Obtain approval before cache migration, forced refresh or replacement of a signing identity.
