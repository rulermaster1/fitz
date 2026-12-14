# Designer A — review of proposals A, B, C

Judged on best-looking + best UX + buildable in Compose by a small team. I voted against my own proposal wherever another was better; A wins no area outright, but several A ideas are on the must-steal list.

## 1. Scores and votes

| Area | A | B | C | Vote | Why |
|---|---|---|---|---|---|
| Brand concept & name story | 7 | 9 | 8 | **B** | Arc + dot explains icon, ripple, glow, pill and send button with one idea. Keep A's "entrusted magistrate" line as the name story. |
| Tagline | 8 | 9 | 7 | **B** | "Hold. Ask. Handled." has the rhythm and the promise. C's "Let go" is ambiguous. |
| App icon | 8 | 6 | 9 | **C** | Arch + key dot at side-key height is a diagram of the summon and is asymmetric, so it is ownable. B's triple rainbow reads as a generic rainbow/Wi-Fi glyph. A's is a clean "A" but less of a story. |
| Fonts | 7 | 8 | 9 | **C** | Fraunces SOFT against Figtree is unlike every grotesk AI app and matches the inflated shapes. Martian Mono beats my JetBrains Mono for the counter. Restrict Fraunces to 22 sp and up. |
| Colour system | 7 | 9 | 8 | **B** | Six-stop spectrum, each agent phase owns one colour, warm Paper light theme. Cleanest mapping of status to brand. |
| Shape / glass / elevation | 7 | 8 | 9 | **C** | Detached squircle bubbles with a static iridescent rim look the most distinctive and are cheap (one sweep gradient stroke). |
| Summon ripple + edge glow | 8 | 9 | 8 | **B** | Rings hit the bounds and become the Halo; amber pools behind the tray; 0 fps when waiting. Most complete state table. |
| Overlay chat UX | 8 | 8 | 9 | **C** | Eye toggle states plainly what is shared; Context chip opens the App Card; unboxed assistant text. |
| Phone-mode pill + task list | 7 | 9 | 9 | **C** | Bead row, hold-to-stop ring, auto-dodge, and the Nudge field (steer without restarting) edge out B. |
| Trays | 8 | 8 | 9 | **C** | Three explicit variants (Result / Your turn / Stuck), verb buttons, "Not watching" during handoff. |
| History | 8 | 7 | 9 | **C** | Unfinished section with one-tap resume and the "This app" default filter are the fastest route back to work. |
| Settings / IA | 7 | 9 | 8 | **B** | Five-tab Hub (Actions, Applets, Mind, Models, System) in a real Activity. My all-in-overlay settings is the riskiest choice of the three (IME, pickers, system dialogs). |
| Memory & rules model | 7 | 8 | 9 | **C** | Trails as a memory kind, precedence rules, token cap plus `recall`. |
| Actions model | 8 | 9 | 8 | **B** | Two lanes with a screen-lane queue, `ifBusy`, instruction versions, inputs. |
| Promotion loop | 8 | 9 | 8 | **B** | At most one proposal per run in a Keep bar, with declined types muted. My multi-chip version would nag. |
| Trust & safety | 7 | 9 | 9 | **C** | Engine-enforced risk levels, payment class never pre-approvable, Hands-off apps disable the Eye. B is close. |
| Applet UI kit | 8 | 8 | 9 | **C** | Most complete: binding, themes with motion personalities (Ledger is the right finance theme), crash → "let Archon fix it", and a worked skeleton in the guide. |
| Motion language | 8 | 9 | 8 | **B** | Four named springs (Jelly / Bounce / Snap / Drift) that every animation references is the easiest to implement consistently. |
| Battery / perf | 8 | 9 | 9 | **B** | Window-level screenshot on API 34+, coalesced streaming recomposition, explicit fps tiers. C is equal on content. |

**Tally: B 9 areas, C 10 areas, A 0.** Recommended base: B's brand system, structure and engine model, with C's icon, type, surface look and overlay UX.

## 2. Must-steal list

From **A**
- Ripple front *wipes in* the blurred backdrop (refraction applied to the static snapshot, not live content).
- Glow "blink" on each screenshot: turns a capture necessity into a "the agent is looking" cue.
- Chat panel detents (Compact / Half / Full) so the user still sees their screen while typing.
- Applets made in chat are **drafts** until kept, so the library does not fill with one-offs.
- One-attribute charts: `source="stock:NVDA" types="…" ranges="…"` with no script at all for the common case.
- Host-enforced applet invariants (outer frame, focus ring, loader) so every theme still feels like Archon.
- Health checklist with fix buttons; 5 s countdown pill before a scheduled screen run; quick replies in the result tray.
- `inputJson` (data pushed by the Action) kept separate from `stateJson` (user choices). B has this too.

From **B**
- Glass is used only for surfaces floating over the user's screen; the Hub is opaque.
- "Counters are mono, sentences are sans" as the pill lockup; step-budget ring on the counter.
- Key-prefix provider detection on paste; onboarding ends in a real summon.
- Summon during a run opens that run's conversation; typing steers it.
- Third identical "Do it" for the same app + verb proposes a pre-approval rule; Learned chip with Undo.
- Quoted preview card with **Edit** on confirms; receipts; porthole strip that keeps the real status bar sharp.
- Hop: the pill moves off the next tap target (see risk note: this is required, not optional).

From **C**
- Eye toggle; App Card from the Context chip; Nudge; "Not watching"; Stuck tray; Unfinished + "This app" in History; fork from message.
- Trails (auto-learned app paths) with decay and delete-after-two-failures.
- Bead row as the universal progress motif (pill, notification, history rows, action cards).
- Thinking level as a 5-stop bead slider with unsupported stops hollow.
- Quick Settings bubble in the overlay, with "All settings" opening the Hub.
- Ripple-origin calibration by dragging the dot during the first summon.
- Battery saver forces the reduce-motion set; accessibility event types set to none while idle.
- Applet crash capture offered back to the AI; per-applet `ask` daily limit.

## 3. Cut, defer, or treat as risky

- **Our own touchable windows intercept the agent's injected gestures.** Any tap dispatched under the pill, an open task list or a tray lands on us. So Hop/dodge is CORE, and the screen lane must pause while the task list or a tray covers the target. C's "keeps working if targets aren't covered" is fine; anything looser is a bug source.
- **Pause on user touch.** Only practical signal is outside-touch events on the pill window; injected agent gestures will likely trigger it too and must be filtered by timing. Needs a prototype before it is promised, and it must be a setting (B's "no setting" is too strong).
- **"Snapshot before any Archon pixel" versus instant ripple.** Screenshot capture is asynchronous and can take a few hundred ms, and the platform rate-limits captures. Plan: haptic at once, ring-only ripple may start, backdrop appears when the bitmap lands. Do not promise an 80 ms first frame *with* blur (my own number was optimistic).
- **Refraction/displacement of live content is impossible** from an overlay; it can only distort the snapshot. Shader path is API 33+ only; ship the plain ring first, shader LATER.
- **Metaballs** (C's Split/Merge, B's gooey Jelly Dock) and **Jelly scroll skew**: cut from CORE. Stagger-pop gives 90% of the feel at none of the cost.
- **Animated notification small icon** (A, C): not supported; use a static glyph. Android 16 promoted live updates: LATER.
- **Exact alarms**: the permission is restricted and often denied. Default to inexact windows; exact only if the user grants it.
- **Foreground service type**: `dataSync` has runtime limits on recent Android. The accessibility service already keeps the process alive; decide the type deliberately and test long runs.
- **Pyodide**: do not bundle (APK size). Download on first use, as B specifies; keep Python optional.
- **Tree diffing** (B): good idea, real complexity; LATER. "Only newest tree in full" is enough for v1.
- **Clipboard auto-detect of keys** (C): reading the clipboard unprompted shows a system notice and looks invasive. Detect prefix only after the user pastes.
- **Trails saved silently**: screen labels can contain personal data. Keep auto-save, but scrub to structural hints and list them visibly with a master switch.
- **Settings fully inside the overlay** (A): cut. Use the Activity Hub plus C's quick bubble.
- **Floating applets** (A), seven themes in both schemes at launch, spend caps needing a price table, two-finger-tap multi-select (B): defer or drop. Ship four themes: default, Ledger, Paper, one playful.
- **Fraunces WONK** below 22 sp, and per-surface *animated* rims: don't. Rims are static; only the Halo moves.
