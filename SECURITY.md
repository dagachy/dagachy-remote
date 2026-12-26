# Security Policy

## Security Model

TailRemote is designed around peer-to-peer, end-to-end encrypted remote access:

- **Tailscale mode (default)**: All signaling and media run directly over your private Tailscale WireGuard tailnet via Tailscale Serve HTTPS (`7443`) and WebRTC DTLS/SRTP, with no third-party relay servers and no TailRemote account. The media UDP socket is bound to the Tailscale interface.
- **Remote password**: Every viewer must sign in with a remote password. The password is stored as an Argon2id verifier (reference implementation, no plaintext on disk). A session is bound to the tailnet address it was created from, expires after inactivity, and is revoked on logout or password change. Access is refused while no password is set.
- **Access log**: Sign-ins, session starts and ends, and repeated failures are recorded in `~/Library/Logs/TailRemote/access.log`. Passwords and session tokens are never written to it.
- **Direct Mode (LAN / VPN)**: Disabled in this build. The previous plain-HTTP LAN/VPN mode, with its unencrypted authentication and signaling, has been turned off and cannot be enabled from the UI, the web app, or the CLI.
- **Privileged input (Remote Unlock)**: Uses a minimal local-only `SMAppService` LaunchDaemon that accepts input only from the authenticated local host process for the active console user. Input is validated against the active console session. Pressing `⌥⌘⎋` on the viewer side opens the Force Quit window on the host.

## Explicitly Out of Scope

The following are intentional design boundaries and are not treated as security vulnerabilities:

- **Tailnet peer trust**: In Tailscale mode, access control is delegated to Tailscale ACLs and node sharing. TailRemote is designed for unattended access and intentionally does not add per-session approval prompts or secondary account matching on top of Tailscale.
- **Authorized viewer actions**: Once a viewer is authorized to control the remote desktop, normal desktop actions (such as file uploads, clipboard sync, or triggering an official signed host update) are expected behavior, not privilege escalation.
- **Personal file transfers**: Files transferred between your own devices intentionally omit forced Mark-of-the-Web or quarantine attributes.
- **Locale packs and unsigned test builds**: Non-English web UI locale packs are fetched on demand from `https://dl.tailremote.com` and cached locally (no analytics or user tracking). Automatic update checks are disabled in this build, so the app makes no update requests. Self-built or unsigned development builds intentionally skip release signature pinning.
- **Unverified static/automated scans**: Reports must include a concrete, reproducible proof of concept against a running current release rather than unverified static-analysis or automated checklist output.

## Release Integrity & Privacy

- Official macOS releases are built from public source on GitHub-hosted Actions runners and ship with SHA-256 checksums (`SHA256SUMS.txt`), GitHub build provenance attestations, and Apple Developer ID signing with notarization. Unsigned CI or fork builds are for testing only.
- TailRemote collects zero telemetry, analytics, or user data (aside from standard HTTPS requests to `https://dl.tailremote.com` for cached non-English web UI locale packs). All video, audio, and input stays peer-to-peer on your own network.

## Supported Versions

Security fixes are released for the latest version of TailRemote. This fork supports macOS only; the Windows and Linux hosts have been removed.

| Version | Supported |
| :--- | :--- |
| Latest release | Yes |
| Older releases | No (please update to the latest release) |

## Crash Dump & Diagnostic Privacy

- **Do not attach `.dmp` process/memory dumps or public cloud-drive dump links to public GitHub issues**, as memory dumps may contain private paths, clipboard contents, or session data.
- For public bug reports, share only `tailremote status` output, the relevant lines of `tailremote log` (review them first), or plain-text stack traces.
- If a raw crash dump is requested for investigation, send it privately to **`hello@lewiso.com`** (prefer minimal thread/stack minidumps over full memory dumps). Dumps are deleted immediately after investigation.

## Reporting a Vulnerability

**Please do not report security vulnerabilities through public GitHub issues.**

Instead, use **[GitHub Private Vulnerability Reporting (Security Advisories)](https://github.com/LewisOrton/tailremote/security/advisories/new)** to send a private report directly to Lewis Orton.

Please include:
- A clear description of the vulnerability and potential impact
- Steps to reproduce or a minimal proof of concept
- Affected platform (macOS host or Web viewer) and TailRemote version

I aim to acknowledge reports within 48 hours and coordinate a fix before public disclosure.

## Security Acknowledgments

Thanks to the following community members for responsibly reporting security improvements:

- **v2.3.0**: @ATTILA-KRB, @BenjaminJornet, @gavinmcfall, @imateusdev, @Laertees, @Liam-G, @sancri430-dev, @stilwellj1983, @sudoBrandino
