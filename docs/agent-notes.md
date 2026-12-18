## Shellcase on Android

- This Ubuntu shell runs on an ARM64 Android phone. Use Linux arm64 packages. `sudo` can install Ubuntu packages with `apt` but cannot grant Android privileges. Check for systemd before relying on services.
- Keep repositories and virtual environments in the private workspace. Prefer relative paths in a project. When tools disagree about a path, use the same resolved Android directory for Git, T3 and Codex. Avoid symlink aliases.
- Check access before using shared files such as `/storage/emulated/0/Download`. Android permissions and Codex approvals are separate. Ask before changing permissions or touching unrelated files.
- If a sandbox fails to create namespaces, report the failure. Don't work around review settings. Check `nproc` before parallel builds because Android can change CPU availability in the background.
- Use `python3 -m venv .venv` for Python packages. If a download fails, check DNS and proxy settings without printing credentials. The Codex login proxy is for the client only.
