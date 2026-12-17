---
name: hapsign-hap-deploy
description: Install an authorized signed HarmonyOS HAP or sign and deploy it to a device using HapSign. Use hapsign-signing for sign-only work.
---

# Deploy a HAP

Require installation authorization. Use `HAPSIGN_CLI` if provided, otherwise the packaged `hapsign` or the launcher on PATH. Choose **one** command with absolute paths.

```sh
hapsign install --agent --hap SIGNED.hap --serial auto
hapsign deploy --agent --hap INPUT.hap --serial auto --output NEW.hap
```

- Installation alone uses `install` and preserves the exact file. Use `deploy` with a fresh output when signing is also authorized. Add `--resign` only to replace an existing signature with permission.
- Replace `auto` with the user's serial when given. Otherwise only a single connected USB candidate qualifies. If selection fails, use `error.serials` to resolve the target. Never guess or switch devices.
- Both commands include tool, Profile, ACL and SDK signature checks plus installation confirmation. Skip routine doctor, inspect, device listing, login and post-install commands.
- Require exit 0 and JSON `ok`, `verified`, `installed` all true. Report the bundle and result, including any `capability_fallback`. Installation does not establish runtime behavior. Never read back the installed files.

Keep the command running during user login. Never handle credentials or disclose tokens, keys, Profiles or UDIDs. Do not retry by refreshing or re-signing without approval. Read [recovery](references/recovery.md) only for failures, remote login or an older CLI.
