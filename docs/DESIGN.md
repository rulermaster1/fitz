# Fitz — Final Design Spec

Status: panel-approved synthesis of proposals A, B, C (see `docs/proposals/TALLY.md`). This document is self-contained and normative. No code; names of surfaces, tokens, animations and fields are the names to use in code.

Vocabulary: **Action** = saved task (code type `Routine`). **Task** = one line of the visible plan (`TaskStep`). **Step** = one tool call (`ActionLog`). **Run** = one execution of the agent loop. **Applet** = AI-built mini UI. **Hub** = the launcher Activity.

---

## 1. Product principles

1. **Over, never instead.** Fitz is a layer on the user's current screen. No core flow requires opening the Hub.
2. **One sentence of UI while working.** While the agent drives the phone the user sees the Halo and the Bead; nothing else intercepts touches.
3. **Show the hand.** Every agent touch is drawn on screen. Trust comes from seeing.
4. **The user holds the Leash.** Risk is enforced by the engine per tool call and per app, never left to the model.
5. **Everything good gets kept.** Any result can become a Memory, Rule, Action or Applet through one approval primitive (the Proposal).
6. **The spectrum means the AI is alive.** Rainbow colour appears only where the agent is present or acting. Everything else is ink, glass and one violet accent.
7. **Idle costs nothing.** No windows, timers, animations, WebViews or accessibility event subscriptions unless a run or a visible surface needs them.

---

## 2. Brand

### 2.1 Story, tagline, voice
- **Name story.** Fitz is a friendly, name-like helper: short to say, easy to summon ("Hey Fitz, order the usual"). You stay in charge; Fitz acts for you, visibly and accountably. (The project was designed under the working name "Archon"; the proposals in `docs/proposals/` use that name.)
- **Concept: the Arc and the Dot.** The **Arc** is Fitz's attention (edge glow, summon ripple, voice visualiser, progress rings, the icon's arch). The **Dot** is Fitz's hand (the Bead pill is a stretched dot; ghost touch; send button; list bullets; step beads). Every surface is one of these two shapes in some state.
- **Tagline.** "Hold. Ask. Handled." Secondary: "Your phone, handled."
- **Personality.** A calm, capable steward. Dark and still at rest, luminous only when working. Playful in motion, never in words.
- **UI voice.** Present participle while working ("Opening Gmail"), past tense when done ("Sent to Dana"), imperative when it needs the user ("Sign in to Robinhood, then tap Done"). No "I", no exclamation marks, no apology longer than three words. Max 6 words on the Bead, 2 lines on a tray title. Confirmations name the consequence ("Send to Maya?"), buttons are verbs (Send, Not yet, Stop, Keep, Save as Action). Errors state cause and next step ("Lost connection. Retry?").

### 2.2 App icon — "the Arch and the Pill"
Adaptive icon, 108 × 108 dp canvas, all geometry inside the 66 dp safe circle centred (54, 54). The mark reads as a capital A: an arch with the task pill as its crossbar.

| Layer | Geometry |
|---|---|
| Background | Solid `#0B0C10`; radial gradient centred (54, 62), radius 60: `#1B1640` at 0 → `#0B0C10` at 1 |
| Foreground: Arch | One open path, stroke 9, round caps and joins, no fill. (35, 76) → line to (35, 52) → semicircular arc radius 19 through (54, 33) to (73, 52) → line to (73, 76). Paint: horizontal linear gradient x 35→73: `#7C5CFF` 0, `#3BA7FF` 0.28, `#2EE6A6` 0.52, `#FFC247` 0.76, `#FF5C8A` 1 |
| Foreground: Pill | Rounded rect 18 × 7, corner radius 3.5, centred (54, 64), fill `#FFFFFF`; 6 dp gap to each leg |
| Foreground: glow (optional) | Arch path repeated underneath, stroke 15, 18 % alpha, same gradient |
| Monochrome | Same arch and pill, single colour, no gradient, no glow |

- **Notification / status-bar glyph (24 dp, one colour, static):** arch stroke 2.25 from (6, 19) to (6, 12), arc radius 6 over (12, 6), down to (18, 19); pill 6 × 2.5 centred (12, 15). Never animated.
- **QS tile:** the same glyph. Label "Fitz"; subtitle "Tap to ask", or the Bead text while a run is active (tile in active state).
- **In-app animated mark:** arch line-draws left foot to right foot (420 ms) with the gradient sweeping, then the pill drops in (Bounce). Used in onboarding and as the loader (pill bobs under the arch).
- **Wordmark:** "fitz" lowercase, Fraunces 600, SOFT 100, tracking −1 %, white or ink; never gradient-filled.

### 2.3 Type (all OFL; bundle as variable fonts, Latin + Latin-Ext subset)

| Role | Font | Weights / axes | Use |
|---|---|---|---|
| Display | **Fraunces** (wght, opsz, SOFT, WONK) | 500, 600; SOFT 100; WONK 1 only at ≥ 28 sp | Wordmark, onboarding headlines, tray titles, Hub tab headers, empty states, hero numbers. **Never below 22 sp.** |
| UI | **Figtree** (wght) | 400 body, 500 labels, 600 buttons/titles, 700 emphasis | All chrome, chat text, settings, Bead sentence |
| Mono | **Martian Mono** (wght, wdth) | 400, 600; wdth 87.5 | Counters ("3 of 8"), timers, receipts, model ids, code, tickers, prices, key fields |

- Scale (sp): 11 caption · 13 label · 15 body (line height 22) · 17 title · 22 headline · 30 display · 44 hero. Sentence case everywhere.
- Lockup rule: **counters are mono, sentences are sans.** `3 of 8` (Martian Mono 600) + `Opening Gmail` (Figtree 500) is the brand in miniature. Changing numbers are always tabular.

### 2.4 Colour tokens

| Token | Dark (default) | Light | Use |
|---|---|---|---|
| `ink` | `#0B0C10` | `#F6F5F2` | Hub background, opaque fallbacks |
| `glass` | `#12131A` @ 72 % | `#FFFFFF` @ 80 % | Panels and trays over the blurred backdrop |
| `glassRaised` | `#1B1D27` @ 82 % | `#FFFFFF` @ 92 % | Cards, bubbles, menus on glass |
| `surface` (Hub, opaque) | `#12131A` | `#FFFFFF` | Hub cards |
| `surfaceRaised` (Hub) | `#1B1D27` | `#EEEBE4` | Hub raised cards, inputs |
| `pillSurface` | `#0B0C10` @ 88 % | `#14151C` @ 88 % | Bead, Done bar, ghost labels (dark in both schemes) |
| `hairline` | `#FFFFFF` @ 10 % | `#0B0C10` @ 10 % | 1 dp borders, dividers |
| `textPrimary` | `#F4F4F7` | `#14151C` | |
| `textSecondary` | `#B5B7C4` | `#4B4E5C` | |
| `textMuted` | `#7C7F90` | `#868999` | |
| `accent` | `#8B6CFF` | `#6A48F2` | The single non-spectrum accent: links, selection, toggles |
| `userBubble` | `#2A2550` | `#E8E2FF` | User messages |
| `good` | `#2EE6A6` | `#0FA877` | Done |
| `warn` | `#FFB020` | `#C97F00` | Waiting for the user |
| `bad` | `#FF4D6A` | `#D92B4B` | Error |

- **Spectrum** (identical in both schemes, drawn at 90 % in light): violet `#7C5CFF` → blue `#3BA7FF` → mint `#2EE6A6` → amber `#FFC247` → rose `#FF5C8A`. Allowed only on: Halo, Prism Burst, ghost touch, Bead rim and state dot, send button, focus ring on the composer, running rows, the rim of "alive" surfaces. Never on text, never as a background fill.
- **Phase colours:** thinking = violet↔blue · acting = full spectrum · waiting = `warn` · paused = white 30 % · error = `bad` · done = `good`.
- **Accent palettes** (System › Look): superseded by §13 (Gold, Brass, Cream, Mono).

### 2.5 Shape, glass, elevation, icons
- **Arched shoulders.** Sheets and trays: top corners 32 dp, bottom corners 20 dp (0 when flush with the screen bottom). Cards 20, inputs 16, chips and Bead fully round. Message bubbles 20/20/20/6 with the small corner toward the speaker. Bubble menus and editors are detached, floating 12 dp from screen edges.
- **Arch + pill recurrence.** The sheet drag handle is a small pill under the sheet's arch; the composer is a pill; selected-tab indicators are pills.
- **Glass recipe** (overlay surfaces only): blurred snapshot → 30 % scrim → `glass` fill → 1 dp top inner highlight (white 14 % fading to 0 over 24 dp) → `hairline` border → static noise tile at 2 % alpha (prevents banding). **Never live blur.** The Hub is opaque: glass always means "floating over your stuff".
- **Elevation is light, not shadow.** Dark: raised = brighter glass + highlight. Light: one shadow (y 8, blur 24, ink 12 %).
- **Alive rim.** Surfaces the agent is currently speaking or acting through (Bead, trays, the running task row, an applet being refreshed) get a static 1.5 dp spectrum sweep-gradient stroke plus a 12 dp outer glow at 25 %. The rim does not animate, except the Bead's, which rotates at the Halo's speed.
- **Icons.** 24 dp, 2 dp stroke, round caps. Redraw the brand-critical dozen from arcs and dots (history = arc with a dot at its end; settings = three dots on three arcs; actions = dot with a motion arc; applets = 2 × 2 squircles with one dot; memory = dot inside an arc; plus mic, send, stop, pause, rule, key, eye). Phosphor (MIT) restyled to 2 dp round for the long tail.
- **Empty states.** One continuous 2 dp arch line-drawing with spectrum at 60 % (arch over a clock, grid, folder, thread). No mascots.

---

## 3. Surfaces

### 3.1 Windows and Activity

All overlay windows are `TYPE_ACCESSIBILITY_OVERLAY`, owned by the accessibility service, created on demand and removed when unused.

| Surface | Window | Present when | Touch |
|---|---|---|---|
| **Backdrop** | Full screen below the status bar | Chat mode | Consumes; tap outside the panel dismisses |
| **Chat panel** (also hosts History drawer, Quick Settings bubble, full-screen applet) | Bottom-anchored, focusable (IME) | Chat mode | All |
| **Halo** (edge glow; also draws Prism Burst and ghost touches) | Full screen | Summon and any running phase with the overlay attached | `NOT_TOUCHABLE`, `NOT_FOCUSABLE`, always |
| **Bead** (task pill) | Wrap-content, about 220 × 44 dp | Phone mode | Only its own bounds |
| **Task list** | Wrap-content bubble anchored to the Bead, max 60 % height | Bead tapped | Own bounds; tap outside closes |
| **Tray** (Result / Your turn / Stuck) | Bottom, wrap-content, max 45 % height | Run ended or needs the user | Own bounds; the rest of the screen stays usable |
| **Hub** | `HubActivity` (opaque) | Launcher icon, "All settings", notification deep links, onboarding | Normal Activity |

Rule: any touchable Fitz window intercepts the agent's injected gestures. Therefore the Bead must Hop off targets (3.4), and the engine closes the Task list or collapses a tray before dispatching a gesture underneath it.

### 3.2 Navigation map

```
Summon (side key · QS tile · accessibility button · launcher shortcut · notification)
  → Prism Burst → Chat panel (Compact)
Chat ─ send ─► (tools only) answer in chat
            └► (needs screen) Slip → Halo + Bead ─ tap ─► Task list
Bead ─ run ends ─► Result tray     ─ blocked ─► Your-turn tray    ─ failed ─► Stuck tray
Tray ─ Reply / swipe up ─► Chat    ─ swipe down ─► dismissed (saved in History)
Chat ─ History button ─► History drawer (from left)
Chat ─ Settings button ─► Quick Settings bubble ─ "All settings" ─► Hub
Summon during a run ─► Chat opens on that run's conversation; typing sends a Nudge
Notification tap ─► Chat on that conversation (or Tray for a result)
```

### 3.3 Chat panel

- **Backdrop.** One screenshot at summon, downscaled to 1/6, blurred once off the main thread, 30 % scrim, scale 1.04. The real status bar stays sharp above it (the "porthole"): the backdrop window starts below the status-bar inset.
- **Detents.** Compact (composer + last message, about 40 % height), Half, Full. Drag handle; swipe down past Compact dismisses Fitz. IME insets handled manually: the keyboard pushes the panel, never covers the composer.
- **Header.** History button · title chip (tap to rename) with model chip `Sonnet · Med` (opens the Model bubble) · Settings button · close.
- **Model bubble.** Providers that have keys (+ "Add key"), model list with favourites, thinking level as a 5-stop **bead slider** (Off · Low · Medium · High · Max); stops the model lacks are hollow and the slider snaps to the nearest supported stop with a one-line caption. Applies from the next turn; remembered per conversation.
- **Context chip** (under the header): icon + name of the app Fitz was summoned over, plus rule count (`Gmail · 2 rules`). Tap opens the **App Card**: this app's policy, rules, Trails and "Add rule". Hands-off apps show a lock and disable the Screen chip.
- **Transcript.** Assistant text sits directly on glass, unboxed; user messages are `userBubble` pills. Each assistant message with a run shows a collapsed **run strip** (app icons touched, bead row, step count) that expands to the task list and receipt. Applets render as cards (tap = full screen). Proposal chips sit under the message. Streaming text uses Ink Stream.
- **Empty state.** Up to 4 **context suggestions**, then the **Shelf**.
  - Context suggestions are built locally with no model call from foreground package, selected text, visible URL and time of day. Order: Actions whose `contextApps` include the foreground app; generic verbs for the screen type ("Summarise this page", "Reply to this", "Explain this", "Extract to table"); the newest Unfinished chat ("Continue: flight search"). Tap sends.
  - Shelf: horizontal row of pinned Actions (tap = run, long-press = edit) and pinned Applets (tap = open).
- **Composer** (a pill). `+` attach (photo, workspace file, applet) · **Screen chip** (eye icon + thumbnail + app name; on by default; tap toggles whether the snapshot and tree are attached) · text field (`@` lists apps, `/` lists Actions) · mic/send. The send button is the Dot: a spectrum disc.
- **Voice.** Hold to talk or tap to toggle. A voice arc bends with amplitude over the Dot; the live partial transcript replaces the placeholder; auto-send after 1.2 s silence; swipe left cancels. With `listenOnSummon` the mic is live on arrival. Short answers are spoken if `voiceReplies`.
- **Quick Settings bubble.** Model + thinking, Leash level, listen on summon, voice replies, show touches, and "All settings" (opens the Hub).

### 3.4 Bead and Task list (phone mode)

**Bead** — `pillSurface` capsule, default top-centre under the status bar, draggable to any edge (position remembered).
- Contents: current app icon · counter `3 of 8` (mono) inside a thin **step-budget arc** that fills as `stepCount` approaches `maxSteps` · sentence (`Opening Gmail`) · a **bead row** (one 2 dp dot per task, filled in phase colour) under the sentence. With no plan: `Thinking…` with three dots orbiting an arc. A queued run shows `+1`.
- Text changes use Ticker Roll. Width springs (Bounce).
- Gestures: tap = Task list. **Long-press = Stop**, with a ring filling for 600 ms (no accidental stops). Double-tap = back to Chat (run continues if it does not need the screen, otherwise pauses).
- **Hop (CORE).** Before every gesture the engine passes the target rect to the overlay; if it intersects the Bead, the Bead jumps along an arc to the nearest free edge slot and the engine waits for it to clear.
- At 80 % of the step budget the Bead turns amber and asks `Keep going?`.

**Task list** — the Bead inflates (Unfurl).
- Rows: status bead (pending ring, running pulse, done fill, failed cross, skipped dash), task title, app icon, and under the running task the live step line (mono). Footer chip `Applied: 2 rules` (tap lists them), elapsed time.
- **Nudge field:** "also cc Sam". The text is injected as a user note at the next turn boundary; the run does not restart. Nudged text appears in the transcript flagged as a nudge.
- Buttons: **Pause/Resume**, **Stop**, **Open chat**, **Add rule for <app>**.
- The agent keeps working while the list is open; if the next target lies under it, the list closes itself first. Auto-collapses after 4 s without touch.

**Ghost touch** (drawn in the Halo window): a 14 dp dot in the phase colour lands (scale 1.6 → 1), holds 120 ms, releases one thin spectrum ring to 44 dp. Swipes draw a tapering comet. Setting `showTouches`, on by default.

**Pause on user touch.** Setting `pauseOnTouch` (default on once the prototype proves reliable; ships behind the explicit Pause button first). Signal: outside-touch events on the Bead window and cancelled gesture callbacks, filtered against the engine's own gesture timestamps. When triggered the Bead reads `Paused · tap to resume`.

### 3.5 Trays

All three share the arched-shoulder shape and the alive rim in their phase colour. A tray collapses to a Bead-sized bar when the user needs the screen.

| Tray | Trigger | Contents | Behaviour |
|---|---|---|---|
| **Result** | Run finished in phone mode | Fraunces title (first line of the answer), markdown body (scrollable), inline applet cards, at most one **Proposal chip**, 2–3 **quick replies**, **Keep** button (Bubble Pop menu: Remember · Save as Action · Keep applet · Share), reply field, receipt line (`42 s · 11 steps · 3 apps`) that expands to the full receipt | Mint rim. Swipe up / Reply → Chat. Swipe down dismisses. Collapses to a `Done` Bead after 20 s without touch; the Bead fades after 2 min. Mirrored as a notification if the screen turns off |
| **Your turn** | `UserPrompt` | One sentence + kind-specific controls (below) | Amber rim; Halo pools at the bottom edge behind it. Parks after `timeoutSec` (default 120 s) as Unfinished with a notification |
| **Stuck** | Run failed or two failed attempts at a task | What failed in plain words; **Try again** · **Take over** · **Details** | Rose rim. Take over ends the run and leaves the screen as is |

Your-turn kinds:
- **CONFIRM:** quoted preview card of exactly what will happen (recipient, amount, text). Buttons are verbs: **Send** · **Edit** · **Not yet**. Optional checkbox `Always allow sending in Messages` (creates a scoped pre-approval rule; never offered for payment-class actions).
- **INPUT:** option chips and/or a text field (masked when `secret`).
- **HANDOFF** (login, captcha, payment, biometric): `Your turn — sign in to Fidelity`. After 2 s the tray shrinks to a **Done · Cancel** bar so the whole screen is the user's. The bar shows **Not watching**: while handed off Fitz reads neither tree nor screenshots. Done → the agent re-reads the screen and continues.

### 3.6 History drawer

Slides from the left inside the Chat panel at Full detent; the same component is full-screen in the Hub (top-bar button).

- **Search** (focused on pull-down): titles, message text, Action names, apps touched; `in:gmail` scopes to an app; matches highlighted.
- **Filter chips:** All · Chats · Action runs · Pinned · Needs you · Has applet · Archived · **This app** (preselected when summoned over an app that has past conversations).
- **Sections:** **Unfinished** (parked or stopped runs; row button `Resume from task 4`) · Pinned (horizontal row of small arched cards) · Folders (collapsible, colour dot) · Recent (Today / This week / Older).
- **Row:** title, preview, origin-app icon, bead row of the last run, status badge (running = spectrum thread on the left edge, needs you = amber, failed = rose), applet/action glyphs, time.
- **Gestures:** tap = open and continue · swipe right = pin · swipe left = archive (Undo snackbar) · long-press = multi-select with bar: Move · Pin · Archive · Delete · Export · drag rows onto a folder.
- **Row menu:** Rename · Move to folder · Pin · Save as Action · Duplicate · Export (Markdown) · Share as text · Archive · Delete.
- **Folder menu:** Rename · Colour · Delete (keep or delete contents). New folder button at the section header.
- New chats get an AI title after the first reply (background model). Opening a conversation loads the last 20 messages first; the backdrop remains the *current* screen and a fresh Screen chip is attached.

### 3.7 Hub (`HubActivity`)

The Hub *is* Settings. Opaque surfaces. Five tabs in a floating dock; the selected icon stretches 1.25× vertically and settles (Jelly) and a spectrum dot slides under it. Each tab header is a large Fraunces word with a one-line plain-language summary of current state ("Asking before sends, payments and deletes").

| Tab | Contents |
|---|---|
| **Actions** | List, pinned first: emoji, name, next-run time, last-run bead row and status, enable switch, run-now button. **Action editor:** name/emoji/description · **Instructions** (full-height prompt editor; `{input}` tokens render as chips; bottom bar **Test run** (runs now; live task list then result in a tray over the editor), **Improve with AI** (rewrite shown as a diff to accept), **Versions** (restore)) · Inputs (named variables: key, label, default, options, ask each run) · Schedule (none / once / daily / weekly / interval ≥ 15 min; bead day-picker) · Constraints (Wi-Fi only, charging only, minimum battery, grace window) · Runs as (Background tools-only / Uses screen / Auto) · Notify (Always / Only when changed / Silent) · Linked applets · Rules for this action · Model and thinking override · Suggest in apps (`contextApps`) · Run history (links into History) |
| **Applets** | Grid of thumbnails (live only when visible). **Applet detail:** full-screen preview · theme picker (live re-theme) · **Available to AI** toggle · linked Actions and "used by" · permissions (allowed hosts, may ask AI + daily limit, may start runs, may notify) · state/data size · version history (restore) · **Edit with AI** (opens a chat bound to the applet) · View source · Duplicate · Delete. Section footer: default applet theme, global applet permissions, Drafts (unkept applets from chats, auto-purged with their conversation) |
| **Mind** | Segments: *About me* (facts, preferences) · *Rules* (grouped Everywhere / per app / per Action; each rule hard or soft) · *Trails* (learned app paths; master switch) · *Apps* (per-app policy list with that app's rules inline — the same App Card as in chat). **Suggested** inbox on top (AI proposals awaiting approval, expire after 14 days). Item: text, kind, scope chip, switch, "learned from" link, use count, last used. Add button with scope picker (installed-app picker / Action picker). Learning mode: Off / Suggest (default) / Auto-save facts |
| **Models** | One card per provider: Anthropic, OpenAI, Google Gemini, xAI, Mistral, DeepSeek, Groq, OpenRouter, Together, Custom OpenAI-compatible (multiple allowed, e.g. Ollama). Card: key field (paste, masked, **Test** → lit `good` dot with latency), base URL (Custom / proxy), model list fetched live + manual add + favourites. A single paste field at the top detects the provider from the pasted key's prefix. Default model + thinking bead slider · **Background model** (scheduled runs, titles, `Fitz.ask`) · vision toggle |
| **System** | **Health** (checklist, each with a Fix button: accessibility service, default assistant role, side-key mapping, notifications, microphone, battery-optimisation exemption, provider key valid) · Summon (QS tile, accessibility button, listen on summon, ripple on/off/subtle, ripple-origin calibrator) · Voice (recogniser, voice replies, voice) · Leash (global level, pause on touch, max steps) · Look & motion (theme, accent, glow intensity, show touches, haptics, reduce motion, reset Bead position) · Tools (search engine + key, Python on/off and download status, workspace browser with size meter) · Data (history retention, export/import everything, usage by model, clear caches, wipe) · About |

### 3.8 Applet surfaces
- **Inline card** in chat or tray (height = `heightDp`, max 420 dp). Live only while visible; otherwise its thumbnail.
- **Full screen** (Chat panel at Full): host header with name, Refresh, Theme, Edit with AI, menu.
- The outer frame, header, focus ring and loader belong to the host and cannot be restyled by the applet.

### 3.9 Notifications
Channels: *Working* (ongoing, low), *Results*, *Needs you* (high), *Scheduled*. Small icon = static arch glyph; accent = phase colour.
- **Working:** title = the Bead text exactly (`Morning brief · 3 of 6`); expanded = task list as text (`✓ Fetch quotes  ▸ Summarise news  ○ Build card`) with determinate progress; actions **Stop**, **Pause**, **Open**. Updated on state change, at most 1/s.
- **Results:** leads with the answer (BigText), applet snapshot image if any; actions **Open** (tray over the current screen), **Reply** (inline input continues the chat).
- **Needs you:** the prompt text; CONFIRM answers inline (verb buttons); HANDOFF opens the tray.
- **Scheduled:** `Ready: Check inbox` with **Run now** · **Skip**.

---

## 4. Key flows

**F1 First run** (one continuous scene in the Hub: the arch draws itself and each completed step lights another spectrum segment; the pill drops in at the end).
1. *Hello.* Animated mark, tagline, Start.
2. *Give it a brain.* One paste field; provider detected from the pasted key's prefix (never by reading the clipboard unprompted); validated with a minimal call; default model chosen. "Other provider" opens the full list.
3. *Give it hands.* Two-bullet disclosure (what is read; it goes only to the chosen provider); deep link to accessibility settings; return detected, auto-advance.
4. *Give it a button.* Default-assistant role request; device-specific side-key instructions (Samsung: map side key long-press to the digital assistant; Pixel: power-hold). Then "Now hold the side key": the first real summon. The user drags the origin dot to where their key is (calibration).
5. Lands in Chat with three starter suggestions; three starter Actions are offered as toggles (Morning brief, Check inbox, Portfolio check). Mic and notification permissions are requested at first use. Skipped steps appear in Health.

**F2 Summon → voice → agent uses apps → result.** See the timed sequence in 6.2, then: user speaks; transcript sends with the Screen chip → thinking Halo; plan streams into chat as a task card → first screen tool → Slip (composer becomes the Bead, backdrop unblurs, Halo to acting) → Bead ticks through tasks with ghost touches → irreversible step raises a CONFIRM tray → finish: Halo done sweep drains into the Result tray.

**F3 Scheduled Action.**
1. Inexact alarm window fires (WorkManager with constraints). The run is hosted by the accessibility service process with the Working notification.
2. Background (tools-only) Actions run immediately, screen on or off, using the background model.
3. Screen Actions: phone unlocked and idle → **countdown Bead** `Starting Check inbox · Cancel` for 5 s, then Halo + Bead. Locked or in use → *Scheduled* notification (Run now / Skip) and auto-run at the next unlock if still inside the grace window. Fitz never drives a locked phone.
4. Finish: Results notification (unless Only-when-changed and the result hash is unchanged); linked applets receive the new data; the run is stored as an Action-run conversation. Summoning during a background run shows it as a running chip at the top of Chat.

**F4 Needs-user handoff.** Login wall → HANDOFF: Halo amber pooling at the bottom, double haptic, Your-turn tray, shrinks to the Done bar with "Not watching" → user signs in, taps Done → Halo back to acting. Overlay not showing → Needs-you notification. No answer in 120 s → parked under Unfinished, resumable. Risky CONFIRM stays as a full tray with the quoted preview.

**F5 Continue an old chat.** Summon → History → `This app` or search → tap → transcript with collapsed run strips and a fresh Screen chip. Unfinished conversations show the banner `Stopped at task 4 of 7 — Resume`. A new message carries the rolling summary plus the last turns.

**F6 Stock applet saved to an Action.**
1. "How's my portfolio doing?" → data tools and Python, no phone mode.
2. The agent calls `make_applet` (Ledger theme, chart with type and range switchers, holdings list). A skeleton card appears at once; the applet Blooms in. It is a **draft**.
3. One Proposal chip: **Keep this card and refresh it weekdays at 9:30?** Accept opens the pre-filled Action editor bubble (instructions distilled from the chat, input `tickers`, applet linked, background). Save keeps the applet and creates the Action.
4. Both appear on the Shelf. Each run pushes fresh data into the applet; the applet's Refresh runs the Action. "Add a 50-day average" in the same chat patches the applet (new version; old kept).

**F7 Edit an Action's prompt.** Hub › Actions › row (or long-press the Action on the Shelf › Edit) → Instructions → edit → Test run → Save (previous text kept under Versions).

**F8 Rule for a specific app.** (a) Summon over Gmail → Context chip → App Card → Add rule. (b) Say "In Gmail never archive, label instead" → **Learned chip** `Rule for Gmail: label, never archive · Undo`. (c) Correct a run or answer "Not yet — use my work address" → Proposal `Remember for Gmail?`. (d) Task list › Add rule for Gmail. (e) Hub › Mind › Apps › Gmail › Add rule (text, hard/soft).

---

## 5. Agent behaviour

### 5.1 Loop and planning
- Observe (tree first; screenshot only when the tree is thin, the model asks, or a verify fails) → plan → act → verify → report.
- Multi-step requests must call `set_plan` first: 2–8 tasks, imperative, ≤ 5 words, each with a kind (THINK / SCREEN / WEB / CODE / ASK). One-step asks skip the list. Revised tasks animate in place.
- **Cheapest path first:** Trail/memory → intents and deep links → web/API/Python → screen via tree → screenshot.
- One run drives at a time (**single FIFO queue** in CORE). UI mode follows the tool: the first `needsScreen` tool triggers phone mode.
- After any irreversible action the agent re-reads the screen to verify before reporting. Two failed attempts at a task → Stuck tray; never a silent loop.
- Every run stores a **receipt**: duration, steps, tokens, estimated cost, apps touched, rules used, irreversible actions.

### 5.2 The Leash (engine-enforced)

Every tool call returns a risk level from `riskFor(args)`:

| Risk | Examples | Handling |
|---|---|---|
| SAFE | Read, scroll, navigate, search, fetch | Never asks |
| CAUTION | Type into fields, toggle settings | Asks only under Ask first |
| IRREVERSIBLE | Send, post, delete, install, grant permission, change account settings | CONFIRM unless a rule pre-approves that verb in that app |
| PAYMENT | Pay, purchase, transfer; credential, captcha, biometric entry | Always CONFIRM or HANDOFF; never pre-approvable |

| Leash level (global default, per-app and per-Action override) | Meaning |
|---|---|
| **Free rein** | Asks only for PAYMENT |
| **Ask risky** (default) | Asks for IRREVERSIBLE and PAYMENT |
| **Ask first** | Also confirms before the first action in that app per run, and for CAUTION |
| **Hands off** (per app only) | The agent may not open or read the app; summoning over it disables the Screen chip; the agent says so |

Banking and payment apps are suggested as Ask first on first encounter. Password fields are redacted from the tree. The third identical approval for the same app + verb raises a Proposal for a pre-approval rule.

### 5.3 Memory, rules, Trails
- **Kinds:** FACT, PREFERENCE, RULE (hard = constraint, soft = preference), TRAIL. **Scopes:** GLOBAL, APP, ROUTINE (Action).
- **Injection:** pinned About-me items; all GLOBAL rules; APP rules and Trails for the foreground app, re-injected as a short note whenever the foreground package changes; Action rules when an Action runs; top keyword-matched facts. Hard cap about 1,200 tokens; the `recall(query)` tool reaches the rest. Applied items are reported (Task list chip, receipt) and increment `useCount`.
- **Precedence:** the user's current message > hard rules > soft rules > Trails. Overrides are stated ("Skipping rule 'never archive' as asked").
- **Learning.** Mode Suggest (default): explicit statements ("always / never / from now on") save immediately and surface as a **Learned chip with Undo**; inferred preferences, corrections and repeated approvals become Proposals and wait in **Suggested** until accepted. Mode Auto-save facts activates FACT items only; rules always need a tap. Off disables proposals.
- **Trails** (resolution of the panel's open conflict): after a successful screen task the engine distils the path that worked into a ≤ 300-character APP-scoped (or Action-scoped) hint. Trails are **scrubbed to structural hints only** (control labels and order; no names, addresses, amounts or message text), **auto-saved**, surfaced **once** as a dismissible chip (`Learned a faster path in Uber · Undo`), always listed in Mind › Trails, and governed by one master switch. They decay after 60 days unused and are deleted after two failed uses.

### 5.4 Proposals (the single approval primitive)
- Types: MEMORY, RULE, ACTION, SCHEDULE, APPLET_KEEP, APPLET_UPDATE. States: PENDING → ACCEPTED / DISMISSED.
- **At most one AI-initiated Proposal per result.** Heuristics: similar request seen ≥ 2 times → ACTION; time words → SCHEDULE prefilled; tabular or time-series result the user will revisit → APPLET_KEEP. A type dismissed twice for a pattern is muted.
- Simple types accept in one tap with an Undo snackbar; ACTION opens the pre-filled editor bubble.
- Independent of the AI, every multi-step result offers the static **Keep** menu (Remember · Save as Action · Keep applet · Share).

### 5.5 Actions
- Instructions + inputs + schedule + constraints + run mode + notify mode + linked applets + scoped rules + optional model override.
- Run mode: BACKGROUND (tools only; may run with the screen off), SCREEN, AUTO (engine decides from the first screen tool; if the screen is unavailable it defers as in F3).
- Scheduling: inexact windows, minimum interval 15 min, runs due within 5 min are batched, global quiet hours, per-Action constraints.

### 5.6 Applet lifecycle
1. `make_applet` creates a **draft** tied to the conversation.
2. Keep (Proposal or menu) promotes it to the library; optional pin to the Shelf.
3. Linking to an Action: each Action run **pushes its payload** into the applet's `inputJson` (separate from user `stateJson`); the applet's Refresh runs the Action.
4. Edits go through `update_applet` as a patch; the previous HTML is kept as a version (last 5).
5. Uncaught errors are captured and offered back: `Applet crashed — let Fitz fix it?`

### 5.7 Local dev environment (no browser opened, no screen needed)
`web_search` (DuckDuckGo HTML by default; Brave / Tavily with a key) · `fetch_page` (readable Markdown) · `http_request` · `run_js` and `run_python` (one shared headless WebView; Pyodide **downloaded on first use**, cached, optional; workspace mounted at `/work`; 30 s default timeout; WebView destroyed after 60 s idle) · `files` (per-conversation scratch plus shared `keep/`) · `stock_quote` / `stock_history` / `news` · `make_applet` / `update_applet` · `remember` / `recall` / `propose` · `set_plan`, `ask_user`, `hand_to_user`, `finish`. The Bead describes these in human words ("Reading 3 pages", "Crunching numbers").

---

## 6. Motion

### 6.1 Spring tokens (Compose `spring(dampingRatio, stiffness)`)

| Token | Damping / stiffness | Feel | Default for |
|---|---|---|---|
| **Jelly** | 0.42 / 380 | Big wobble, two overshoots | Bubble menus, Task list, dock icons, toggles, press release |
| **Bounce** | 0.58 / 520 | One overshoot | Trays, chips, Bead morphs, panel rise |
| **Snap** | 0.82 / 900 | Fast, no wobble | Text, lists, dismissals, press down |
| **Drift** | tween 2400 ms, sine in-out, reversing | Ambient | Halo breathing, idle voice arc |

Every animation below uses one of these tokens; no ad-hoc spring values.

### 6.2 Summon sequence (Prism Burst)

| t | Event |
|---|---|
| 0 ms | Summon signal. Haptic. Screenshot requested. Halo window attached |
| ≤ 80 ms | First frame: three concentric spectrum rings (28 dp stroke, second and third 90 ms apart and fainter) start expanding from the calibrated side-key position (default right edge, 34 % from top; tile, launcher and accessibility-button summons originate from bottom centre). **Plain rings only** — no dependency on the snapshot |
| snapshot lands (typ. 100–300 ms) | Blurred backdrop is revealed **behind the ring front** (circular reveal tied to ring radius); if the ring has already passed, cross-fade 180 ms |
| 180 ms | Chat panel Bubble Rise to Compact |
| 480 ms | Rings reach the far bounds and **become the Halo** (200 ms hand-off) |
| ≤ 400 ms | Composer interactive (mic live if `listenOnSummon`) |
| +600 ms | With no run active, the Halo fades out; chat idle shows only the composer focus ring |

API 33+ optional garnish (LATER): 6 dp radial displacement of the *snapshot* at the ring front. Setting `summonEffect`: FULL / SUBTLE (single ring, 240 ms) / OFF.

### 6.3 Halo states
10 dp core stroke + 36 dp soft bloom (pre-blurred gradient) following the display's corner radius; `glowIntensity` scales alpha.

| Phase | Colour | Motion | Frame rate | Extra |
|---|---|---|---|---|
| Thinking | Violet → blue, 55 % | Breathing (Drift), gradient rotates 12°/s | 12 fps | Bead dots orbit |
| Acting | Full spectrum, 100 % | Rotates 90°/s; a brighter comet bulges toward the edge nearest each touch | 30 fps (60 for 400 ms after each action) | Ghost touches; dims to 20 % for 120 ms around a screenshot on API 30–33 ("the agent is looking") |
| Waiting | Amber `#FFB020` | Light pools along the bottom edge behind the tray, one 1.6 s pulse then steady; top edges 20 % | 0 fps after the pulse | Tray rim amber |
| Paused | White 30 % | Frozen | 0 fps | Bead "Paused" |
| Error | Rose `#FF4D6A` | Two 4 dp inward shudders (90 ms each), holds dim 2 s, fades | 60 then 0 | Stuck tray |
| Done | Spectrum → mint | One clockwise sweep in 420 ms, flash white 15 %, then the ring drains into the tray's top edge | 60 fps | Then no glow |
| Background run | none | — | — | Notification only |

### 6.4 Named animations

| Name | Trigger | Spec |
|---|---|---|
| **Prism Burst** | Summon | 6.2 |
| **Bubble Rise** | Chat panel enters | From below, scale 0.92 → 1, Bounce |
| **Slip** | Chat → phone mode | Messages fall with 20 ms stagger (Snap); the composer squashes to the Dot, travels to the Bead position and stretches into the Bead (Bounce); backdrop cross-fades to the live screen in 200 ms; chat windows removed at the end |
| **Return** | Bead or tray → chat | Reverse Slip: the Bead lands as the composer; fresh snapshot blur fades in 240 ms |
| **Ticker Roll** | Bead text change | Old line rolls up and out, new rolls in, 180 ms; counter digits roll individually; width springs (Bounce) |
| **Hop** | Gesture target under the Bead | Arc path to the nearest free edge slot, Bounce, before dispatch |
| **Unfurl** | Bead ↔ Task list | Container transform, corners full → 28 dp, Jelly; rows spring from the Bead's centre line with 30 ms stagger; close is Snap |
| **Tick** | Task done | Bead dot squashes, fills `good`, emits one small arc; neighbours nudge 1 dp |
| **Settle** | Tray enters | Rises with Bounce; top edge overshoots 10 dp; rim flashes once. Your-turn adds a ±3° double wobble (Jelly) |
| **Bubble Pop** | Menus, editors, modals | Scale from 0.6 at the touch point, Jelly; scrim 20 %; dismiss shrinks to origin in 140 ms. Multi-item menus stagger 30 ms |
| **Squish** | Every pressable | Scale 0.94 on down (Snap), release overshoots to 1.03 (Jelly). Long-press targets charge a ring arc |
| **Gummy Switch** | Toggles, segmented, bead slider | Thumb stretches 1.3× in the travel direction, settles with Jelly |
| **Ghost Touch** | Agent gesture | 3.4 |
| **Ink Stream** | Streaming text | Per word: fade + 4 dp rise, 60 ms; no cursor |
| **Bloom** | Applet or Proposal appears | Circular clip expands from centre + scale 0.9 → 1, 380 ms |
| **Drawer Peel** | History opens | Rotates in 6° about the left edge, Bounce; rows cascade 20 ms |
| **Fold** | Delete / archive row | Row compresses vertically to 0 with slight horizontal bulge, 220 ms |
| **Overscroll squash** | List edges | Whole list compresses up to 4 %, Jelly release |
| **Dock stretch** | Hub tab change | Icon 1.25× vertical then Jelly; spectrum dot slides under it (Bounce) |

### 6.5 Haptics (composition primitives with predefined-effect fallback; all gated by `haptics`; never in background runs)

| Event | Haptic |
|---|---|
| Summon | Rising double tick |
| Slip (enter phone mode) | Soft thud |
| Task done | Light tick, max one per 400 ms |
| Your turn | Two medium pulses 120 ms apart |
| Done | Heartbeat (light + heavy) |
| Error | Three short buzzes |
| Squish | Clock tick on release only |
| Chart scrub (applets) | Tick per data point crossed |

### 6.6 Reduce motion
Applies when `reduceMotion` is set, system animator scale is 0, or **battery saver is on**: Prism Burst → 200 ms full-edge fade; all springs → Snap with no overshoot (or 150 ms fades); Halo → static colour-coded line; no stagger, wobble, rotation or displacement; Ghost touch stays as a static dot; Ticker Roll → cross-fade; Ink Stream → instant.

---

## 7. Applet kit — "Film Kit"

An applet is one HTML fragment. The host loads it in a WebView from an app-assets origin and injects `film.css`, `film.js` (about 60 KB gzipped, bundled, versioned), the theme tokens and the `Fitz` bridge. CSP blocks all external resources; all network goes through the bridge.

### 7.1 Host-enforced invariants (not overridable by applets or themes)
- Outer card frame (arched shoulders, hairline), host header, spectrum focus ring, refresh indicator, arch-and-pill loader, Squish press feel.
- **No native popups:** the kit draws its own select, date picker, sheet, toast and dialog; `alert`, `confirm`, native `<select>` popups, file inputs and navigation are disabled.
- Animations pause when the applet is not visible and honour reduce-motion automatically.

### 7.2 Components (custom elements, `f-` prefix, attribute-driven)

| Group | Components |
|---|---|
| Layout | `f-stack` (gap, align), `f-row` (wrap, justify), `f-grid` (cols, min), `f-split` (ratio), `f-scroll` (x/y, snap), `f-pager`, `f-tabs` / `f-tab`, `f-section` (title, action), `f-sheet`, `f-accordion`, `f-spacer`, `f-divider` |
| Surfaces & content | `f-card` (tone, glow, pressable), `f-hero` (big number, label, delta), `f-stat` (label, value, delta, spark), `f-number` (count-up; currency / percent / compact), `f-list` / `f-item` (leading, title, sub, trailing, swipe actions), `f-table` (sortable, sticky header), `f-kv`, `f-chip`, `f-badge`, `f-avatar`, `f-icon` (bundled set), `f-img` (proxied), `f-banner`, `f-timeline`, `f-news` (headline, source, age), `f-md`, `f-code`, `f-ticker`, `f-empty`, `f-skeleton`, `f-loader` (bow-tie spinner; size) |
| Inputs | `f-button` (solid / soft / ghost / danger; loading), `f-icon-button`, `f-segmented`, `f-toggle`, `f-slider`, `f-stepper`, `f-input`, `f-textarea`, `f-select`, `f-date`, `f-check`, `f-radio`, `f-search`, `f-ask` (prompt box wired to `Fitz.ask`), `f-refresh` |
| Feedback | `f-progress` (bar / ring / beads), `f-timer` / `f-countdown`, `f-confetti`; toasts via `Film.toast` |
| Charts | `f-chart`, `f-range`, `f-chart-type`, `f-legend` |

**`f-chart`** (one canvas renderer; touch scrub with tooltip and haptic ticks; pinch-zoom on time axes).
- CORE types: `line`, `area`, `bar`, `candle`, `donut`, `spark`. LATER: `stacked`, `hbar`, `scatter`, `heat`, `gauge`, `radial`, `treemap`.
- **One-attribute mode:** `source="stock:NVDA" types="line,area,candle" ranges="1D,1W,1M,1Y,5Y"` loads its own data and renders its own type and range switchers. No script needed.
- **Bound mode:** `data="rows" x="t" y="close"` (one or several series) with `bind-type` / `bind-range` to store keys, and standalone `f-range` / `f-chart-type` controls.
- Other attributes: `compare`, `annotations`, `smooth`, `fill`, `legend`, `axis`, `height`.
- Changing type or data **morphs** (lines interpolate, bars grow from the baseline, candles unfold); it never redraws from blank.

### 7.3 Reactive store
- `Film.store(initial, {persist: [...]})` creates reactive state; persisted keys sync to `Fitz.state` and are restored before first paint.
- Attributes: `bind="key"` (two-way), `text="{expr}"`, `show="{expr}"`, `each="item in key"`, `on-tap="fn"`. No framework, no manual DOM work.

### 7.4 Themes
Each theme defines colour tokens, radius, font pair, shadow style, chart palette and a **motion personality** (default spring and stagger). All ship dark + light. Tokens: `--f-bg --f-surface --f-text --f-dim --f-accent --f-ok --f-warn --f-bad --f-radius --f-gap --f-font-display --f-font-ui --f-font-mono --f-spring`. Themes are switchable live from the Hub without regenerating the applet.

| Theme | Launch | Personality | Look | Motion |
|---|---|---|---|---|
| **Film** (default) | CORE | Fitz itself | Section 2 tokens: dark glass, arched cards, Fraunces numbers, spectrum focus | Bounce |
| **Ledger** | CORE | Serious finance desk | Near-black, hairlines, Martian Mono numbers, green/red deltas, no rims | Snap, no bounce |
| **Paper** | CORE | Editorial morning read | Warm off-white, ink text, Fraunces headlines, thin rules, no cards | Gentle fades, page-turn pager |
| **Arcade** | CORE | Playful, loud | Saturated blocks, 3 dp black outlines, hard offset shadows, 800-weight type | Jelly, confetti |
| Terminal | LATER | Hacker utility | Black, phosphor green/amber, all mono, square corners | Stepped, typewriter |
| Clay | LATER | Tactile, friendly | Pastel, soft inner/outer shadows | Jelly press, slow settle |
| Neon | LATER | Night-city | Outlined glowing cards, magenta/cyan | Flicker-in, glow trails |

### 7.5 Animation primitives
- Attributes: `anim="rise | fade | pop | jelly | slide-l | slide-r | flip | blur-in | draw | type"`, with `delay`, `stagger` (on containers), `on="load | view | tap | change"`.
- `Film.spring(el, props, preset)` with presets `jelly`, `bounce`, `snap`, `drift` (same numbers as 6.1); `Film.tween(el, props, ms, ease)`; `Film.stagger(els, anim, gap)`; `Film.timeline([...])`; `Film.flip(fn)` (animate every element moved by a DOM change); `Film.count(el, to)`; `Film.shake`, `Film.pulse`, `Film.jelly`, `Film.confetti`; `Film.gesture(el, {drag, swipe, longpress})`. LATER: `Film.morph(a, b)` shared-element, scroll parallax.
- Transform and opacity only.

### 7.6 Bridge (`Fitz.*`, all async)

| Call | Purpose |
|---|---|
| `fetch(url, {method, headers, body, ttl})` | Native-proxied HTTP, no CORS; host must be declared; first use of a new host asks the user once |
| `stocks.quote(symbols)`, `stocks.history(symbol, {range, interval})`, `stocks.search(q)` | Market data |
| `news.search(q, {days, limit})`, `news.forSymbol(symbol)`, `search(q)` | News and web search |
| `state.get(key)`, `state.set(key, value)`, `state.patch(obj)`, `state.watch(key, fn)`, `state.clear()` | Persistent per-applet JSON, 256 KB |
| `input`, `on("data", fn)` | Latest payload pushed by the linked Action's run |
| `params` | Values supplied by the launching Action (tickers, city) |
| `onRefresh(fn)`, `refresh()` | Called at open, on pull-to-refresh, and after a linked Action run; `refresh()` runs the linked Action if any, otherwise re-invokes the handler |
| `ask(prompt, {json, system, maxTokens})` | One-shot background-model call, no tools; daily limit per applet (default 20) |
| `agent(request)`, `runAction(id)` | Hand a request to the full agent; always user-confirmed |
| `ui.toast`, `ui.haptic(kind)`, `ui.resize(heightDp)`, `ui.expand()`, `ui.open(url)`, `ui.copy(text)`, `ui.share({text})`, `ui.notify(title, body)` (permissioned), `ui.theme` | Host helpers |
| `files.read(path)`, `files.write(path, data)` | Under `keep/applets/<id>/` |
| `meta` | Applet id, kit version, size, visibility events |
| `log(...)` | Shown to the AI when it debugs the applet |

### 7.7 Authoring guide (given to the model verbatim with `make_applet`)

> **Film Kit — applet rules.** Write ONE HTML fragment (no `<html>`, no external scripts, fonts or CDNs). `film.css`, `film.js` and `Fitz` are already loaded.
> 1. **Header.** Line 1 is a manifest comment: `<!-- name: … | emoji: … | height: 360 | refresh: 15m | hosts: api.example.com -->`. List every extra host you fetch from. Never embed API keys.
> 2. **Structure.** Root is one `<f-stack>`. Mobile-first, 320–420 px wide, any height; no fixed heights except charts. No horizontal page scroll; use `f-scroll x` or `f-pager`. Touch targets ≥ 44 px.
> 3. **Components, not divs.** Numbers → `f-hero` / `f-stat` / `f-number`; choices → `f-segmented`; collections → `f-list`; anything over time → `f-chart`. Custom CSS only for what the kit lacks, ≤ 30 lines, using tokens (`var(--f-accent)`) or `tone="ok|warn|bad|accent|dim"`. Never hard-code colours or fonts. Never use `alert`, native `<select>` or file inputs.
> 4. **Charts.** Simplest: `<f-chart source="stock:NVDA" types="line,area,candle" ranges="1D,1W,1M,1Y">` — data, type switcher and range switcher included, no script. For your own data: `<f-chart data="rows" x="t" y="close" bind-type="type" bind-range="range" height="220">` plus `<f-range bind="range">` and `<f-chart-type bind="type" options="line,area,candle">`. Change the bound value; the chart morphs. Never rebuild it.
> 5. **State.** `const s = Film.store({range:'1M', type:'line', rows:[]}, {persist:['range','type']})`. Wire UI with `bind`, `text`, `show`, `each`, `on-tap`. Do not touch the DOM by hand. The applet must look right when reopened tomorrow from saved state alone.
> 6. **Data.** Only `Fitz.stocks`, `Fitz.news`, `Fitz.fetch` — never `fetch` or `XMLHttpRequest`. Render first from `Fitz.input` (data pushed by the owning Action) or saved state, then load inside `Fitz.onRefresh(async () => { … })`. Show `f-skeleton` while loading (or `<f-loader size="40">`, the bow-tie spinner, for short waits), `f-empty` when there is nothing, `f-banner tone="bad"` with a retry button on failure. Never show raw errors or a blank card. Read `Fitz.params` for inputs and provide defaults so the applet works standalone.
> 7. **Motion.** Root gets `anim="rise" stagger="40"`. Numbers that change go in `f-number`. Wrap layout changes in `Film.flip(() => …)`. One accent animation per interaction; no endless loops.
> 8. **Theme.** Set `data-theme` on the root only if the user asked or the content strongly fits: finance → `ledger`, reading → `paper`, fun → `arcade`. Otherwise omit it (inherits `film`).
> 9. **AI inside.** `Fitz.ask(prompt, {json:true})` only on an explicit user tap, with a strict output shape; cache the answer in state. To do something on the phone call `Fitz.agent("…")`.
> 10. **Size and edits.** ≤ 250 lines, one purpose per applet. To change an existing applet call `update_applet` with a patch, not a rewrite.
> 11. **Check before returning.** Works from cached state offline; no overflow; dark and light both readable; every tap gives feedback.
>
> Skeleton:
> `<!-- name: Portfolio | emoji: 📈 | height: 380 | refresh: 15m -->`
> `<f-stack gap="12" anim="rise" stagger="40">`
> `<f-hero bind="total" format="currency" delta="{dayPct}"></f-hero>`
> `<f-chart source="stock:AAPL" types="line,area,candle" ranges="1D,1W,1M,1Y" height="220"></f-chart>`
> `<f-list each="h in holdings"><f-item title="{h.symbol}" sub="{h.shares} shares" trailing="{h.value}"></f-item></f-list>`
> `</f-stack>`
> `<script>const s = Film.store({total:0, dayPct:0, holdings:[]}); Fitz.onRefresh(async () => { const d = Fitz.input || await Fitz.state.get('last'); if (d) Object.assign(s, d); });</script>`

---

## 8. Battery and performance rules

1. **Idle is zero.** No overlay windows, animations or timers. The accessibility service subscribes to no event types while idle and re-arms only during a run.
2. **Tree first, pixels second.** Screenshots only when the tree is thin, the model asks, or a verify fails; long edge ≤ 768 px, WebP 70. Only the newest tree and screenshot are kept in full; older observations collapse to one line so the provider prompt cache stays warm.
3. **Clean captures.** API 34+: window-scoped screenshot of the target app window, so overlays never appear. API 30–33: hide the Bead and dim the Halo around the capture. Respect the platform screenshot rate limit.
4. **Event-driven waits.** After an action wait for window-content-changed quiescence (250 ms debounce, 3 s cap), never fixed sleeps.
5. **Halo budget.** One Canvas, one draw pass, a single animated float per frame (no recomposition). Frame tiers as in 6.3; stops when the screen is off. AGSL shader on API 33+, rotating sweep gradient on 30–32.
6. **Blur once.** Static snapshot, 1/6 scale, blurred once off the main thread (platform blur on API 31+, stack blur on 30). Blur/unblur is a cross-fade between bitmaps.
7. **Runs live in the accessibility service process** with a plain ongoing notification; no wake lock beyond the run. Schedules use inexact alarm windows and WorkManager constraints; no polling; due runs within 5 min are batched; no interval under 15 min.
8. **WebViews are pooled, max 2 live** (one visible applet, one headless tool WebView). Off-screen applets show cached thumbnails. The tool WebView is lazy and destroyed after 60 s idle. Pyodide is downloaded on first use, not shipped.
9. **Streaming UI** coalesces token updates to one recomposition per 50 ms. Bead and notification update only on state change (notification ≤ 1/s).
10. **Summon budget.** First ring frame ≤ 80 ms, composer interactive ≤ 400 ms. Context suggestions and Shelf are computed locally; no model call until the user sends.
11. **Storage.** Lightweight conversation index in memory; one file per conversation, paged; incremental search index; history screenshots stored as 320 px thumbnails.
12. **Compose hygiene.** Stable state classes, `derivedStateOf` for Bead text, keyed lazy lists, `graphicsLayer` animations, baseline profile, R8 full mode.
13. **Cost guardrails.** Background model for cheap calls, step cap with the Bead's budget arc and 80 % prompt, per-run token readout in the receipt.

---

## 9. Data-model changes

### 9.1 `Models.kt`

| Type | Field | Type | Meaning |
|---|---|---|---|
| `Folder` | `color` | Int? | Colour dot |
| | `collapsed` | Boolean | Collapsed in History |
| `ConversationMeta` | `status` | ConversationStatus (IDLE, RUNNING, NEEDS_USER, FAILED, STOPPED) | Badges; Unfinished = NEEDS_USER or STOPPED |
| | `resumeTaskIndex`, `resumeHint` | Int?, String? | "Stopped at task 4"; why it parked |
| | `originPackage`, `originLabel` | String? | App under the summon (row icon, This-app filter, `in:` search) |
| | `appsTouched` | List<String> | Packages used by runs |
| | `source` | RunSource | How it started |
| | `unread` | Boolean | Background result not yet seen |
| | `appletIds`, `savedRoutineId` | List<String>, String? | Glyphs; already saved as an Action |
| | `provider`, `model`, `thinking` | nullable | Per-conversation model choice |
| | `summary` | String? | Rolling compaction for continuation |
| | `lastBeads` | List<StepStatus> | Bead row without loading messages |
| | `draft` | String? | Unsent composer text |
| `ConversationKind` | + `APPLET_EDIT` | | Chat bound to an applet |
| `TaskStep` | `kind` | TaskKind (THINK, SCREEN, WEB, CODE, ASK) | Bullet glyph |
| | `appPackage`, `startedAt`, `endedAt` | String?, Long?, Long? | Icon and timing |
| `ActionLog` | `taskId`, `appPackage` | String? | Group steps under tasks |
| | `risk`, `irreversible` | RiskLevel, Boolean | Receipt |
| `ChatMessage` | `thinking` | String? | Collapsed reasoning summary |
| | `proposals` | List<Proposal> | Proposal chips |
| | `quickReplies` | List<String> | Follow-up chips |
| | `appliedMemoryIds`, `learnedIds` | List<String> | Applied chip; Learned chip Undo |
| | `prompt` | SavedPrompt? (kind, message, preview, options) | Replaces bare `needsUser`; lets a parked run resume |
| | `receipt` | RunReceipt? (`durationMs`, `stepCount`, `tokensIn`, `tokensOut`, `costEstimate`, `appsTouched`, `ruleIds`, `irreversibleActions`) | Receipt |
| | `screenThumbPath`, `contextPackage` | String? | What the Screen chip attached |
| | `nudge` | Boolean | User note injected mid-run |
| | `source` | RunSource | |
| New `Proposal` | `id`, `type` (MEMORY, RULE, ACTION, SCHEDULE, APPLET_KEEP, APPLET_UPDATE), `title`, `payloadJson`, `status` (PENDING, ACCEPTED, DISMISSED), `resultId` | | Unified approval primitive |
| `MemoryKind` | + `TRAIL` | | Learned app path |
| `Memory` | `status` | MemoryStatus (ACTIVE, SUGGESTED) | Suggested inbox vs live (`enabled` stays as the user switch) |
| | `hard` | Boolean | Constraint vs preference (rules) |
| | `pinned` | Boolean | Always injected |
| | `keywords` | List<String> | Retrieval |
| | `preApprovedVerb` | String? | Set when the rule is an "always allow X" grant |
| | `useCount`, `lastUsedAt`, `failCount`, `updatedAt` | Int, Long?, Int, Long | Ranking, Trail decay and deletion |
| | `sourceConversationId` | String? | Provenance |
| `Schedule` | `wifiOnly`, `chargingOnly`, `minBattery` | Boolean, Boolean, Int | Constraints |
| | `graceMinutes` | Int | Window for run-at-unlock |
| | `nextRunAt` | Long? | Computed, for lists |
| `Routine` | `description` | String | One line for lists and for the model |
| | `inputs` | List<RoutineInput> (`key`, `label`, `default`, `options`, `askEachRun`) | Variables |
| | `mode` | RunMode (BACKGROUND, SCREEN, AUTO) | Replaces `background` |
| | `notifyMode` | NotifyMode (ALWAYS, ON_CHANGE, SILENT) | Replaces `notifyResult` |
| | `appletIds` | List<String> | Replaces `appletId`; first is primary |
| | `contextApps` | List<String> | Packages where it is suggested |
| | `leash` | Leash? | Per-Action override (null = inherit) |
| | `provider`, `model`, `thinking` | nullable | Model override |
| | `versions` | List<InstructionVersion> (`instructions`, `at`, `byAi`) | Prompt history |
| | `sourceConversationId`, `createdByAi` | String?, Boolean | Provenance |
| | `runCount`, `lastStatus`, `lastDurationMs`, `lastResultHash` | Int, StepStatus?, Long?, String? | Stats; ON_CHANGE detection |
| | `shelfOrder` | Int? | Shelf membership and order (`pinned` stays for list pinning) |
| `Applet` | `theme`, `kitVersion` | String, Int | Theme and compatibility |
| | `draft` | Boolean | Not yet kept |
| | `availableToAi` | Boolean | AI may reuse or show it |
| | `inputJson`, `inputUpdatedAt` | String, Long? | Last payload pushed by its Action (separate from `stateJson`) |
| | `paramsJson` | String | Default inputs |
| | `allowedHosts` | List<String> | Network permission |
| | `canAsk`, `askDailyLimit`, `canRun`, `canNotify` | Boolean, Int, Boolean, Boolean | Permissions |
| | `refreshMinutes` | Int? | From the manifest |
| | `versions` | List<AppletVersion> (`html`, `at`, `note`; keep 5) | Undo |
| | `actionIds` | List<String> | Replaces `routineId` |
| | `thumbnailPath`, `sourceConversationId`, `lastOpenedAt`, `lastError`, `shelfOrder` | | Grid, provenance, crash offer, Shelf |

### 9.2 `Settings.kt`

| Field | Type | Meaning |
|---|---|---|
| `leash` | Leash (FREE_REIN, ASK_RISKY, ASK_FIRST) | Replaces `confirmRisky` |
| `appPolicies` | Map<String, AppPolicy> (`label`, `policy`: INHERIT / FREE_REIN / ASK_RISKY / ASK_FIRST / HANDS_OFF, `preApprovedVerbs`) | Per-package policy |
| `pauseOnTouch`, `showTouches` | Boolean | Trust controls |
| `backgroundProvider`, `backgroundModel` | nullable | Cheap model for scheduled runs, titles, `Fitz.ask` |
| `learning` | LearnMode (OFF, SUGGEST, AUTO_FACTS) | Learning mode |
| `trailsEnabled` | Boolean | Master switch for Trails |
| `suggestions` | Boolean | Context suggestions and AI Proposals on/off |
| `attachScreenOnSummon` | Boolean | Screen chip default |
| `themeMode` | SYSTEM / DARK / LIGHT | |
| `accent` | String | Accent palette |
| `summonEffect` | FULL / SUBTLE / OFF | Prism Burst |
| `summonOriginSide`, `summonOriginY` | LEFT / RIGHT / BOTTOM, Float 0..1 | Calibrated ripple origin |
| `beadEdge`, `beadOffset` | enum, Float | Remembered Bead position |
| `appletTheme` | String | Default kit theme |
| `pythonEnabled` | Boolean | Tool toggle |
| `sttEngine`, `ttsVoice` | enum, String? | Voice |
| `routineMinBattery`, `routineWifiOnly`, `quietHoursStart`, `quietHoursEnd` | | Global schedule limits |
| `historyRetentionDays` | Int? | Auto-clean |
| `ProviderConfig.favorites`, `.thinking`, `.label`, `.lastValidatedAt`, `.cachedModels` (`id`, `label`, `vision`, `thinkingLevels`) | | Favourites, per-provider thinking, multiple custom endpoints, Test state, model capabilities for the bead slider |

Existing `glowIntensity`, `reduceMotion`, `haptics`, `listenOnSummon`, `voiceReplies`, `vision`, `maxSteps`, `searchEngine`, `customInstructions` stay. Search-engine keys live in `SecretStore`.

### 9.3 `AgentContracts.kt`

| Type | Change | Meaning |
|---|---|---|
| `AgentPhase` | + `PAUSED` | User paused or touched the screen |
| `UiMode` | + `TRAY` | A tray is the visible surface; screen usable |
| `RunSource` | + `TILE`, `A11Y_BUTTON`, `LAUNCHER`, `SCHEDULE`, `RESUME` | Ripple origin, notification rules (`ROUTINE` = manual run) |
| New `RiskLevel` | SAFE, CAUTION, IRREVERSIBLE, PAYMENT | 5.2 |
| `PromptKind` | unchanged (CONFIRM, INPUT, HANDOFF) | |
| `UserPrompt` | + `risk`, `preview: String?`, `confirmLabel`, `declineLabel`, `editable: Boolean`, `rememberLabel: String?`, `appPackage`, `secret: Boolean`, `timeoutSec: Int` | Quoted preview, verb buttons, Edit, "always allow", masked input / Not watching, parking |
| `AgentUiState` | + `runId`, `source`, `startedAt`, `focusPackage`, `focusLabel`, `paused`, `pausedReason`, `queued: Int`, `proposals`, `quickReplies`, `appliedMemoryIds`, `learnedIds`, `pendingNudges: Int`, `lastTouch: TouchMark?` (`x`, `y`, `kind`, `at`), `maxSteps`, `receipt` | Everything Bead, Task list, trays and Halo need |
| `ScreenHost` | + `summon(source)` | Prism Burst + backdrop + chat |
| | + `showTouch(mark)` | Ghost touch |
| | + `avoid(rect)` (suspends until clear) | Hop; also closes Task list / collapses tray |
| | + `beginCapture()` / `endCapture()` | Hide Bead, dim Halo around screenshots (API 30–33) |
| | `showResultTray()` → `enterTrayMode(kind)` (suspends) | Engine can await the tray |
| | + `showCountdown(routineId, seconds)` | Scheduled screen-run countdown |
| | + `userTouched` (flow) | Pause-on-touch signal |
| `Tool` | + `riskFor(args): RiskLevel`, `backgroundSafe: Boolean` | Engine-enforced Leash; schedulable without the screen |
| `ToolOutput` | + `proposals`, `learnedIds`, `quickReplies`, `touch: TouchMark?` | |
| `ToolContext` | + `source`, `originPackage`, `screenAvailable`, `workspaceDir`, `propose(p)`, `recall(query)`, `policyFor(package)`, `reportApplied(ids)`, `takeNudges()`, `pushAppletInput(id, json)`, `backgroundAsk(prompt, system)` | Run context |
| Engine API | `pause()`, `resume()`, `stop()`, `nudge(text)`, `resumeParked(conversationId)` | Bead, notification, History controls |

---

## 10. Build list

**CORE, in priority order**
1. Provider layer (ten providers + custom), SecretStore, model fetch, Models tab, thinking bead slider, key-prefix detect on paste.
2. Onboarding scene, Health checklist, summon paths (assistant role, QS tile, accessibility button, launcher), side-key guidance, ripple calibration.
3. Overlay stack: Backdrop (blur once, porthole), Chat panel with detents, composer, Screen chip, text + voice input.
4. Agent loop: visible plan, tree-first observation, clean captures, event-driven waits, single queue, receipt.
5. Phone mode: Halo (all states, frame tiers), Bead (counter, bead row, budget arc, Hop, hold-to-stop), Task list with Nudge and explicit Pause/Stop, ghost touch, Slip / Return.
6. Trays: Result, Your turn (CONFIRM with preview and Edit, INPUT, HANDOFF with Not watching), Stuck. Leash with risk levels and per-app policy incl. Hands off; password redaction.
7. Prism Burst (plain rings + reveal), brand kit (icon, glyphs, fonts, tokens), four spring tokens, named animations, haptics, reduce-motion.
8. History: index, search (incl. `in:`), folders, pin, rename, move, archive, delete, export, multi-select, Unfinished + resume, This-app filter.
9. Mind: memories, rules (scopes, hard/soft), injection with cap + `recall`, Learned chip with Undo, Suggested inbox, App Card, Trails.
10. Proposals and Keep menu; Actions tab and editor (instructions, versions, Improve with AI diff, test run, inputs, schedule, constraints, run mode, notify mode); Shelf; scheduling; notifications; countdown Bead; run-at-unlock.
11. Dev tools: search, fetch, HTTP, JS, files, Python (downloaded on first use).
12. Film Kit v1: components, store, `f-chart` CORE types with one-attribute mode, themes Film / Ledger / Paper / Arcade, bridge, host invariants, drafts → kept, Action data push, versions, crash capture, Applets tab, Edit with AI.
13. Context suggestions, Quick Settings bubble, remaining System sections, pause-on-touch (after prototype), baseline profile.

**LATER**
- Kit: Terminal, Clay, Neon themes; remaining chart types; `Film.morph`; applet export/import; kit gallery.
- Concurrent background lane alongside the screen queue; tree diffing; snapshot displacement shader in Prism Burst (API 33+); Android 16 promoted progress notification.
- Floating applets; home-screen widgets mirroring an applet snapshot; share-sheet target.
- Teach by demonstration; event triggers (notification from an app, on unlock, on charge, location); watchers ("tell me if NVDA drops 5 %"); Morning Brief digest.
- TOPIC-scoped rules with "when…" triggers; conversation fork; auto-folder suggestions; ghost-touch replay; spend caps with a price table; provider speech models; wake word.

**Cut:** metaball effects, jelly-scroll skew, animated status-bar icons, an "ask every step" Leash level, bundling Pyodide in the APK, settings fully inside the overlay, two-finger multi-select, unprompted clipboard reading.

---

## 11. Sign-off amendments (binding; override anything above)

Designers A and B approved with these amendments; all accepted.

1. **Clean summon snapshot (6.2, 8.3).** Request the screenshot *before* attaching the Halo window; draw the first ring on the following frame. API 34+: window-scoped capture. If rings still leak into the capture in testing, hold the first ring until the capture callback returns.
2. **IME blocks gestures (3.1, 3.4, 3.5).** While any Fitz window holds IME focus, the engine dispatches no screen gestures (phase `PAUSED`, reason `typing`). Nothing auto-collapses while one of its fields is focused (Task list's 4 s rule is suspended).
3. **Applet ↔ Action link (9.1, 7.6).** `Routine.appletIds` is the single source of truth for data push. `Applet.actionIds` is replaced by `Applet.refreshRoutineId: String?` — the Action that the applet's Refresh runs.
4. **Hands off enforced continuously (5.2).** Before every observation and every gesture the engine checks the foreground package; if it is Hands-off it reads nothing, sends no tree or screenshot, and raises the Stuck tray ("Gmail opened Chase, which is hands-off").
5. **New chat (3.3, 3.6).** Chat header gets a **New chat** button next to History; the History drawer has one at the top. A summon with no active run opens a new chat by default.
6. **Summon during background runs (3.2, F3, 5.1).** "Summon opens the run's conversation, typing nudges" applies only to runs the user started from the overlay. For BACKGROUND/scheduled runs, summon opens a new chat with a running chip at the top. A user-started run pre-empts: the background run pauses at its next turn boundary and resumes afterwards.
7. **No idle detection (F3.3).** Screen on and unlocked → always show the 5 s countdown Bead with **Cancel** and **Later**. Locked or screen off → Scheduled notification and run-at-unlock within the grace window.
8. **Background run hosting (F3.1–2, 8.7).** BACKGROUND runs execute inside the WorkManager job as a long-running worker with a foreground notification and a partial wake lock held for the run only. SCREEN runs hand off to the accessibility service. The battery-optimisation exemption stays in Health.

---

## 12. Rebrand: Iris & Ember (superseded by §13; kept for history — only the summon-ripple rule below still applies)

The rainbow is no longer part of the brand. It appears **only** in the summon ripple.

| Token | Hex | Role |
|---|---|---|
| `Iris` | `#7B6CFF` | Fitz's attention: Halo glow, accents, focus rings, toggles, selection, links |
| `IrisLight` | `#A99FFF` | Glow highlights, thinking shimmer |
| `IrisDeep` | `#5847E0` | Pressed / deep accents, light-mode accent |
| `Ember` | `#FF8A4C` | Fitz's hand: the Bead's state dot, send Dot, ghost touches, the icon's pill |
| `EmberDeep` | `#F2603A` | Ember pressed / emphasis |

- **Brand gradient** (sparingly: primary CTA, send Dot): Iris → Ember, linear. **Alive rims / Halo**: Iris with a soft Ember highlight travelling around (duotone), never multi-hue.
- **Phase colours:** thinking = Iris breathing (IrisDeep ↔ IrisLight) · acting = Iris with an Ember comet toward each touch · waiting = `warn` · paused = white 30 % · error = `bad` · done = `good`.
- **Icon:** arch stroked with a vertical gradient `#B4ABFF` → `#5847E0`; the pill (crossbar) is solid Ember `#FF8A4C`; background unchanged (radial `#1C1838` → `#0B0C10`). Monochrome and notification glyphs unchanged.
- **Film Kit:** Film theme accent = Iris; `--f-spectrum` = Iris → Ember. Chart categorical palettes are data-viz, not brand, and may stay multi-hue.
- **Summon ripple (replaces Prism Burst rings):** a smooth liquid ripple / soap-bubble wave from the side-key origin. The wavefront is a soft Gaussian band (not a hard stroke) tinted with thin-film iridescence (the only rainbow), led by a specular highlight and followed by 2–3 decaying echo ripples with spring-damped spacing; it subtly refracts (displaces) the blurred snapshot behind it once that has landed (AGSL on API 33+; layered soft radial gradients on 30–32). As it reaches the screen edges the iridescence cools into the Iris Halo. Duration ~650 ms, ease-out with a gentle overshoot in ring spacing; reduce-motion → 200 ms Iris edge fade.

---

## 13. Rebrand: Fitz bow tie — navy, cream and gold (user decision; overrides the colour and logo rules of §2 and §12)

No violet, no orange, no cobalt or light blue as brand colours. The rainbow survives **only** in the summon ripple (`SummonRainbow`); chart categorical palettes are data-viz and may stay multi-hue.

### 13.1 Logo — "gathered fabric" bow tie
- **Single source of geometry:** `app/src/main/res/values/fitz_bow.xml` (path strings in the 108 × 108 adaptive-icon viewport, knot at 54, 54). Every Android surface references these strings; Compose parses them (`ui/components/Bow.kt`). The Film Kit (`assets/film/film.js`, `const BOW`) and the README banner (`docs/media/fitz-banner.svg`) carry mirrored copies; `FilmBowSyncTest` fails if film.js drifts.
- **Parts:** wing (`M50 49C41 41 31 35 24 35c-4 0-6 3-6 7v24c0 4 2 7 6 7 7 0 17-6 26-14z`, right wing mirrored), gather shade (bowed outer edge), two creases per wing (stroke 2.2, round caps), knot = rounded rect 18 × 22 r 6 at (45, 43), knot bands bowed outwards (stroke 1.8).
- **Colours.** On navy `#16213E`: wing `#FFC93C`, shade `#D4A933`, crease `#A87C12`, knot `#F5E6B8`, band `#D4A933`. On cream `#F7F1E3`: wing `#16213E`, shade `#2C3A66`, crease `#3D4D80`, knot `#FFC93C`, band `#B88A1E`.
- **Launcher icon:** background solid navy `#16213E`; foreground = the navy-variant bow (`drawable/fitz_bow`) inset to 0.78 so the wings sit comfortably inside a circle mask. **Monochrome:** wing + knot silhouettes only.
- **Notification / status-bar / QS glyph (24 dp, white):** wing + knot silhouettes at 1.25×, knot drawn as a ring (hole clipped out) so it reads at tiny sizes. Never animated.
- **In-app mark (`FitzMark`):** wings unfold from the knot (Bounce), knot pops (Jelly). Light theme uses the cream-variant colours.
- **Empty states (`EmptyBow`):** thin (1.75 dp) line-drawn bow (wings, creases, knot) tracing itself in; gold 70 % on navy, navy 55 % on cream.
- **Wordmark:** "fitz" lowercase Fraunces 600; lockups = bow + wordmark (onboarding hello, README banner).

### 13.2 Loader — `FitzSpinner(size, colors)`
The app's only loading indicator (buttons, Hub lists, key tests, update checks, reports refresh, applet cards and Studio, the Bead's thinking state, onboarding waits). Simplified bow (wings + creases + knot, no shading; creases dropped below 28 dp). Loop of two 1.4 s cycles: the wings flutter alternately about the knot (rotate ≤ 9°, squash to 0.84 height, springy overshoot, right wing 0.14 behind); the knot pulses (≤ 1.08); on every second cycle the bow card-flips (scaleX 1 → 0 → 1, eased) and shows its darker side (shade colour) edge-on. Single Canvas, clock read only in draw, no per-frame allocation. Reduce motion → static bow with a gentle opacity pulse. Sizes 16–64 dp. Film Kit equivalent: `<f-loader size>` plus the host loader and `f-button[loading]`, same keyframes (`BOW_SPIN_CSS`).

### 13.3 Colour tokens

| Token | Dark | Light |
|---|---|---|
| `ink` (background) | `#0E1530` | `#F7F1E3` |
| `surface` / `surfaceRaised` | `#16213E` / `#1E2A4D` | `#FFFDF7` / `#EFE7D3` |
| `glass` / `glassRaised` | `#16213E` @ 72 % / `#1E2A4D` @ 95 % | `#F7F1E3` @ 80 % / `#FFFDF7` @ 97 % |
| `pillSurface` | `#0E1530` @ 90 % | `#16213E` @ 92 % (navy in both) |
| `textPrimary` / `textSecondary` / `textMuted` | `#F5F1E6` / `#BFC3D4` / `#8189A3` | `#16213E` / `#4A5370` / `#8A8FA3` |
| `accent` (buttons, toggles, selection, focus) | gold `#FFC93C` | navy `#16213E` |
| `onAccent` (text / icons on an accent fill) | navy `#16213E` | cream `#F7F1E3` |
| `highlight` (send Dot, status dots, focus glow, Learned chips) | gold `#FFC93C` | brass `#D4A933` |
| `userBubble` | `#24325C` | `#E9DFC5` |
| `good` / `warn` / `bad` | `#2EE6A6` / `#FF9F1C` / `#FF4D6A` | `#0FA877` / `#C75A00` / `#D92B4B` |

- `warn` is orange-amber on purpose so it never reads as the brand gold.
- **`Spectrum`** (brand slots used by Halo, Bead glow, ghost touches, send button, focus rings, gradients): `Gold #FFC93C`, `GoldLight #FFE08A`, `Brass #D4A933`, `Cream #F5E6B8`, plus `Navy #16213E` / `NavyDeep #0E1530`. Gradients run light gold → gold → brass.
- **Halo:** thinking = gold breathing brass ↔ light gold (subtle); acting = gold with a cream highlight travelling toward each touch. **Ghost touches:** gold dot with a navy ring and cream centre so they read on light screens.
- **Phase colours:** thinking = `highlight`, acting = gold, waiting = `warn`, paused = desaturated gold, error = `bad`, done = `good`.
- **Accent palettes** (System › Look): **Gold** (default), **Brass**, **Cream**, **Mono** — all navy / cream / gold; each sets `accent`, `onAccent` and `userBubble`. Saved older names fall back to Gold.
- **Film Kit:** Film theme accent = gold on navy (dark) / navy on cream (light), `--f-accent-ink` = the opposite; `--f-spectrum` = gold → brass (dark) / brass → navy (light); bow spinner tokens `--f-bow-*`; focus ring gold with a navy halo. Ledger / Paper / Arcade keep their own palettes.
