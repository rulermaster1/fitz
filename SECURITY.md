# Security policy

Fitz can operate apps on a user's phone, so security problems matter. Thank you for reporting them responsibly.

## Reporting a vulnerability

Please **do not open a public issue** for security problems. Use GitHub's private vulnerability reporting instead:
**Security → Report a vulnerability** on <https://github.com/rulermaster1/fitz>.

Include what you found, how to reproduce it, the affected version, and the impact you see. You'll get an
acknowledgement within a few days. Fixes are released as normal updates, and reporters are credited unless they ask
not to be.

## In scope

- Ways a web page, app, notification, applet or other on-screen content can make Fitz take actions the user did not
  ask for (prompt injection that bypasses the confirmation/Leash system).
- Bypasses of confirmation for irreversible or payment actions, or of per-app "hands off" policies.
- Leaks of API keys, conversation data or screen content to anyone other than the configured provider.
- Applet sandbox escapes (an applet reaching hosts, files or bridge calls it was not granted).
- Update-system issues (installing an APK not signed with the release key, checksum bypass).

## Supported versions

Only the latest release receives fixes.
