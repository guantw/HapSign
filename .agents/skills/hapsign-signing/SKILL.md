---
name: hapsign-signing
description: Inspect, debug-sign, re-sign, or troubleshoot HarmonyOS HAPs with HapSign. For device installation use hapsign-hap-deploy.
---

# Sign a HAP

For authorized debug signing, run one command with absolute paths and a fresh output. Use `HAPSIGN_CLI` if provided, otherwise the packaged `hapsign` (`hapsign.cmd` on Windows) or the launcher on PATH.

```sh
hapsign sign --agent --hap INPUT.hap --output NEW.hap
```

- Add `--resign` only for an authorized re-sign. Otherwise a signed input is verified and copied unchanged.
- Use the requested `--serial SERIAL`. Without a target the CLI can reuse a cached device offline. For a connected device with no specified serial, `--serial auto` selects the sole USB candidate. Use `--device-udid` only for a trusted, authorized offline target.
- `--agent` includes preflight, ACL checks, SDK verification and JSON. Skip routine version, doctor, inspect, auth and post-sign calls. For an **inspection only** request use `hapsign inspect --hap INPUT.hap --json` instead.
- Require exit 0, `ok` and `verified`. Report `signed_hap` and whether the signature changed. Check `apl` and `capability_fallback` if system_basic was requested. Signing never authorizes installation.

On `auth_required`, keep the process running for user login. Never handle credentials or expose tokens, UDIDs, Profiles or keys. Do not force refresh, overwrite outputs or migrate without explicit approval. Follow [recovery](references/recovery.md) only for errors, remote login, special modes or an older CLI.
