# Changelog

## 0.9.1

- Fewer permissions so Google Play Protect is less likely to block installs: removed the app-install permission and
  the contacts permission.
- Updates now download to your Downloads folder and are verified (checksum and signature) before you install them
  from there.
- Speech-to-text no longer reads contacts; names are still learned from your memories and chats.
- README: install routes for when Play Protect blocks the APK (adb, pausing scanning, Obtainium).

## 0.9.0 — first public release

- Agent that sees and uses your apps through the accessibility service, with a visible plan, status pill, live task
  list and mid-run nudges.
- Any AI provider: Anthropic, OpenAI, Google Gemini, xAI, Mistral, DeepSeek, Groq, OpenRouter, Together, and
  OpenAI-compatible endpoints (Ollama, LM Studio).
- Checkpoints with rich questions (big one-tap options, photos, multiple questions), confirmation previews for risky
  actions, per-app Leash, hands-off apps.
- Memories and rules, automatic learning from clarifications, passive app-route learning, vision fallback when stuck.
- Saved Actions with schedules and background runs; notifications for progress, results and questions.
- Applets built with the Film Kit, and the Applet Studio for editing them in place.
- Web search, page reading, stocks and news, JavaScript and Python sandbox.
- Speech-to-text with cloud engines, a personal noun dictionary and fast-model cleanup.
- Screen annotation, full-screen chat over a blurred snapshot, bubble-ripple summon.
- In-app bug reporting (user, agent and crash reports, scrubbed and reviewed before sending).
- Auto-updates from GitHub releases with checksum and signature verification.
