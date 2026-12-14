<div align="center">

<img src="docs/media/fitz-banner.svg" width="640" alt="Fitz bow tie logo with the wordmark fitz and the tagline Hold. Ask. Handled." />

# Fitz

**Hold. Ask. Handled.**

An open-source AI agent that lives over your Android screen. Hold the side key, ask by voice or text, and Fitz
sees what's on screen and uses your apps for you — while you watch every tap.

[Download the latest APK](https://github.com/rulermaster1/fitz/releases/latest) ·
[Report a bug](https://github.com/rulermaster1/fitz/issues/new?template=bug_report.md) ·
[Design spec](docs/DESIGN.md)

<img src="docs/media/chat.png" width="250" alt="Fitz chat over the home screen" />
<img src="docs/media/answer.png" width="250" alt="An applet built in chat" />
<img src="docs/media/studio.png" width="250" alt="Applet Studio" />
<img src="docs/media/settings.png" width="250" alt="Settings Hub with the health checklist" />

</div>

> **Status: beta (0.9).** Fitz drives real apps on your phone with a model you choose. It asks before risky actions,
> but you are responsible for what you let it do. Read [Safety](#safety) before using it with banking or messaging apps.

## What it does

- **Uses your apps for you.** Fitz reads the screen through Android's accessibility service, plans the task, and
  taps, types and scrolls. A small status pill shows "3 of 8 · Opening Gmail"; tap it for the live task list, or
  type a nudge mid-run.
- **Bring any model.** Anthropic Claude, OpenAI, Google Gemini, xAI, Mistral, DeepSeek, Groq, OpenRouter, Together,
  or any OpenAI-compatible endpoint — including local models via Ollama or LM Studio. Your keys stay on the device,
  encrypted with the Android Keystore.
- **Checkpoints, not surprises.** For shopping, booking and anything with choices, Fitz stops at the right moment and
  asks — with the product photo, price and big one-tap options. Sends, posts, deletes and payments always need your
  confirmation, with a preview of exactly what will happen.
- **Per-app trust ("the Leash").** Free rein, ask risky, ask first, or hands off — per app.
- **Memories and rules.** Fitz remembers what you tell it ("my wife is Sana on WhatsApp"), learns app routes
  passively so repeat tasks get faster, and follows rules you set per app.
- **Saved Actions.** Turn any chat into a reusable Action — check inbox, morning brief, portfolio check — and
  schedule it. Background Actions run without touching the screen and notify you with the result.
- **Applets.** Fitz can build small interactive widgets (charts with range/type switching, lists, trackers) with the
  bundled **Film Kit** UI library, and you can refine them in the **Applet Studio**: tap the part you want changed,
  draw on it, say what to change.
- **A real toolbox.** Web search without opening a browser, page reading, HTTP, stocks and news, JavaScript and
  Python (Pyodide, downloaded on first use), and a private workspace.
- **Voice that knows your words.** Cloud or on-device speech-to-text, cleaned up by a fast model using your personal
  noun dictionary — app names, contacts you've mentioned, and your own vocabulary.
- **Annotate the screen.** Draw, add shapes and text over a screenshot to explain something to Fitz.
- **Bug reports built in.** Report odd behaviour yourself, ask Fitz to file one, or let it draft one when something
  breaks — you review everything before it leaves the device.
- **Auto-updates** from this repository's releases, with signature and checksum verification.

## Install

1. Download `fitz-<version>.apk` from [Releases](https://github.com/rulermaster1/fitz/releases/latest) and open it.
   Android will ask you to allow installs from your browser or file manager.
2. **Google Play Protect** flags apps that use an accessibility service, because that service can read the screen —
   which is exactly what Fitz needs to see and use your apps. Depending on your phone and region you'll see either:
   - a warning: tap **More details → Install anyway**, or
   - a hard block ("App blocked to protect your device", only an OK button). Install another way:
     - **From a computer:** enable USB debugging, then `adb install fitz-<version>.apk`.
     - **Pause scanning:** Play Store → your profile → Play Protect → ⚙ → turn off *Scan apps with Play Protect*,
       install the APK, then turn scanning back on.
     - **[Obtainium](https://github.com/ImranR98/Obtainium):** add `https://github.com/rulermaster1/fitz` as an app
       source; it installs releases and keeps Fitz updated.
3. Open Fitz and follow setup: paste an API key, enable the accessibility service, and set Fitz as your default
   digital assistant so a long-press of the side key summons it.
   - Android 13+ may grey out the accessibility toggle ("Restricted setting"). Go to **Settings › Apps › Fitz ›
     ⋮ › Allow restricted settings**, then enable it.
   - Samsung: Settings › Advanced features › Side button › Press and hold › Digital assistant.
   - Pixel: Settings › System › Gestures › Press and hold power button › Digital assistant.

Fitz checks this repository for new releases, downloads the update to your Downloads folder and verifies its checksum
and signature (it must be signed with the same key as the app you have). Then open it from Downloads to install —
Fitz doesn't ask for permission to install apps itself.

Fitz asks for as few permissions as possible: no SMS, call log, contacts, location, storage or app-install
permissions.

**Why not Google Play?** Play policy prohibits using the Accessibility API to autonomously plan and carry out
actions, which is exactly what Fitz does. Fitz is distributed here instead.

## Safety

- Fitz only acts when you ask, shows a pill and edge glow while it works, and draws every tap it makes.
- Irreversible actions (send, post, delete, install) and anything involving money require your confirmation.
  Payment and login steps are handed back to you. Password fields are never read.
- Screen content is sent **only** to the AI provider you configure. There is no Fitz server, no analytics and no
  telemetry. See [PRIVACY.md](PRIVACY.md).
- Models make mistakes. Use the per-app Leash, start with "Ask first" for apps that matter, and review results.

## Build from source

Requirements: JDK 17+, Android SDK (compileSdk 36).

```
git clone https://github.com/rulermaster1/fitz.git
cd fitz
./gradlew assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

Run the tests with `./gradlew testDebugUnitTest`. For testing the agent loop without an API key, point the Custom
provider at the scripted mock server in [`tools/mock_llm.py`](tools/mock_llm.py).

Release builds are signed with a key kept outside the repository (`~/.fitz/keystore.properties`); see
[CONTRIBUTING.md](CONTRIBUTING.md#releases).

## Project layout

| Path | What |
|---|---|
| `llm/` | Provider clients (Anthropic, OpenAI-compatible, Gemini), streaming, thinking levels |
| `agent/` | Agent loop, Leash, memory, app learning, checkpoints, tools |
| `device/` | Accessibility service, screen reader, gestures |
| `overlay/`, `voice/` | Summon ripple, chat over screen, status pill, trays, annotator, Applet Studio, speech |
| `applet/`, `assets/film/` | Film Kit applet UI library, WebView host and the `Fitz.*` bridge |
| `sandbox/` | Web search/fetch, stocks/news, JavaScript + Python sandbox |
| `ui/hub/`, `ui/history/` | Settings Hub, onboarding, history |
| `background/`, `assist/` | Notifications, scheduling, default-assistant integration |
| `reports/`, `update/` | Bug reporting and the auto-updater |

Design: [docs/DESIGN.md](docs/DESIGN.md) (decided by a three-designer review; proposals in `docs/proposals/`,
written under the working name "Archon"). Module contracts: [docs/CONTRACTS.md](docs/CONTRACTS.md).

## Contributing

Bug reports, ideas and pull requests are welcome — see [CONTRIBUTING.md](CONTRIBUTING.md). Security issues: see
[SECURITY.md](SECURITY.md).

## License

Fitz is free software: you can redistribute it and/or modify it under the terms of the **GNU General Public License
v3.0 or later**. See [LICENSE](LICENSE). Third-party components and fonts are listed in [NOTICE.md](NOTICE.md).
