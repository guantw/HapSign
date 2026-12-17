# Deployment exceptions

Use the exit code and `error.type` / `error.message`. Never repeat the entire deployment blindly.

- `install_failed` — the file at `error.signed_hap` passed SDK verification. Resolve the installation error first. Reuse the exact file with `install --agent` if an installation retry is appropriate and authorized.
- `install_unconfirmed` — HDC reported success but the bundle check failed. Report the uncertainty, check the selected device, and avoid reinstalling just to obtain confirmation.
- `device_selection_required` — ask which listed serial to use if ambiguous. If none qualify, check connection and USB authorization. Use `devices list --connected-only --json` for further diagnosis. Require an explicit serial for TCP or emulators.
- `unknown_permissions` — supply matching SDK metadata with `--definitions /absolute/PermissionDefinitions.json`. For missing ACLs, device mismatch or failed verification, preserve the original. Do not turn an install-only request into re-signing.
- `migration_required` or `signing_refresh_required` — explain the returned impact and check the original state directory, device and capability mode. Stop for user choice before replacing materials. A certificate change can affect other apps. Use `--enable-capability` only if required. Report a normal fallback separately.
- `auth_required` — keep the process running. The user handles the browser, consent and challenges. For `ssh_loopback` or `loopback_forwarding`, set up private same-port forwarding from the browser host, e.g. `ssh -N -L 127.0.0.1:PORT:127.0.0.1:PORT HOST`. Share the one-time URI only with the authorizing user. Never log it or expose the port publicly.

If an older CLI rejects `--agent`, prefer a compatible image. Otherwise run `doctor --json`, `inspect --hap INPUT.hap --json` and `devices list --connected-only --json`. Resolve destructive warnings and pin the approved serial. When signing is authorized, sign separately. Verify the exact local signed file with SDK `verify-app`, its device grant and its ACLs against SDK permission definitions before `install --hap SIGNED.hap --serial SERIAL --json`. Stop if checks cannot be completed. Do not fall back to raw HDC installation.
