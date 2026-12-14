# Archon — Proposal C: "Film"

*Designer C. One idea runs through everything: Archon is a thin iridescent film laid over your phone. It never becomes a destination app; it is a surface tension on top of the apps you already have. Soap-film colour, bubble physics, and an arch-shaped mark are the whole identity.*

---

## 1. Product principles

1. **Over, not instead.** Archon's primary surface is an overlay on the user's current screen. The launcher activity ("Atrium") is a library and a settings cabinet, not where work happens.
2. **One hand, one breath.** Hold key, speak, let go. Every flow must be completable with a thumb and under two decisions.
3. **Show the plan, hide the machinery.** The user always sees *what step* and *why*; never tool names, JSON, token counts (those live in a Receipt, one tap away).
4. **Earn trust per app.** Autonomy is not a global switch; it is a per-app leash that loosens as the user approves things.
5. **Everything is promotable.** A reply can become a memory, a rule, an action, or an applet with one gesture. Nothing useful is trapped in a chat.
6. **Light is state.** Colour and motion of the film *is* the status language (thinking / acting / waiting / error / done). No spinners anywhere.
7. **Idle costs zero.** No animation, service work, WebView, or wake-up exists unless a run or a visible surface needs it.

---

## 2. Brand & visual identity

**Concept.** *Arch + On.* An arch is a doorway over something; the edge glow around the screen is literally a glowing arch. The dot beside it is the side key — the "on". Material metaphor: **soap film** — transparent, iridescent by interference (not neon RGB), bulging, wobbling, popping.

**Personality.** Quick, composed, slightly playful. A capable concierge, not a mascot. Never apologetic, never chatty.

**Tagline.** **"Hold the key. Let go."** (Secondary: "Your phone, handled.")

**UI voice.** Present-tense verb phrases, no pronouns, no exclamation marks, max ~6 words in chrome. Pill: `3 of 8 · Opening Gmail`. Needs-you: `Your turn — sign in to Fidelity`. Done: `Done · 42 s`. Error: `Stuck on the payment page`. Empty history: `Nothing kept yet`. Confirm: `Send this to Maya?` / buttons `Send` · `Not yet`.

### 2.1 App icon — "Arch and Key" (adaptive, 108×108 dp canvas, 66 dp safe circle centred 54,54)

- **Background layer:** solid Obsidian `#0B0A12`, plus a radial gradient centred at (79,50), radius 60: `#2A1F55` at 0 → `#0B0A12` at 1 (a faint iris bloom leaking from the key).
- **Foreground layer, shape 1 (Arch):** a single open stroke, width 9, round caps and joins, no fill. Path: move to (35,75); line up to (35,52); clockwise semicircular arc radius 16 to (67,52); line down to (67,75). Stroke paint: linear gradient from (35,75) to (67,75) following the arch visually — stops Ember `#FF6B4A` 0, Sol `#FFC24B` 0.22, Mint `#3DE8A0` 0.45, Sky `#4CB8FF` 0.68, Iris `#9B7BFF` 0.86, Rose `#FF5FA8` 1.
- **Foreground shape 2 (Key):** filled circle radius 4.5 at (79,50), colour Spark `#FFF6E5`. It sits just outside the right leg, at side-key height.
- **Foreground shape 3 (optional sheen):** a 2-wide stroke arc, radius 16, centre (51,52), from 200° to 250°, white at 35 % alpha, offset 1.5 inward — the soap-film highlight.
- **Monochrome layer (themed icons):** the same arch stroke and key dot, single colour, no sheen.
- **Notification small icon (24 dp):** arch stroke width 2.5 from (6,19)→(6,11)→arc r5.5→(17,11)→(17,19) plus dot r1.5 at (21,10.5). **QS tile glyph:** identical; active state fills the dot, inactive shows dot as a 1.5 ring. **Running-task notification variant:** arch with a short gap travelling along it (3-frame animated vector, only while expanded).
- **Wordmark:** "archon" lowercase in Fraunces 600, SOFT 100, WONK 1, tracking -1 %, followed by the Spark dot as a full stop: `archon.` The final "n" is drawn to the arch glyph's proportions.

### 2.2 Type (all OFL, bundled as variable fonts, subset Latin + Latin-Ext)

| Role | Font | Weights / axes | Use |
|---|---|---|---|
| Display / wordmark | **Fraunces** (variable: wght, opsz, SOFT, WONK) | 500, 600; SOFT 100; WONK 1 at ≥ 28 sp only | Wordmark, onboarding headlines, result-tray title, empty states, big numbers in applets |
| UI | **Figtree** (variable wght) | 400 body, 500 labels, 600 buttons/titles, 700 emphasis | All chrome, chat text, settings |
| Mono | **Martian Mono** (variable wght/wdth) | 400, 600; wdth 87.5 | Pill counter `3/8`, timers, receipts, code, tickers, prices |

Scale (sp): 11 caption · 13 label · 15 body · 17 title · 22 headline · 30 display · 44 hero. Chat body 15/22. Numbers always tabular (Martian Mono or Figtree `tnum`).
A soft serif display against a geometric sans is deliberately unlike every other AI app's grotesk; SOFT 100 gives Fraunces the same "inflated" feel as the bubbles.

### 2.3 Colour system

**Film spectrum** (the only saturated colours; always used as a gradient or as a single phase accent):
Ember `#FF6B4A` · Sol `#FFC24B` · Mint `#3DE8A0` · Sky `#4CB8FF` · Iris `#9B7BFF` · Rose `#FF5FA8`.

| Token | Dark ("Obsidian") | Light ("Porcelain") |
|---|---|---|
| bg | `#0B0A12` | `#F6F3EE` |
| surface (bubble) | `#17151F` @ 78 % | `#FFFFFF` @ 82 % |
| surface-raised | `#221F2E` | `#FFFFFF` |
| hairline | `#FFFFFF` @ 10 % | `#1B1830` @ 10 % |
| text | `#F4F1FA` | `#1B1830` |
| text-dim | `#A9A3BD` | `#625C78` |
| accent (interactive) | Iris `#9B7BFF` | `#6A48E8` |
| ok / warn / danger | Mint / Sol / Ember | `#0FA36B` / `#C98A00` / `#E0452A` |
| user bubble | Iris → Sky gradient, text `#0B0A12` | `#1B1830`, text white |

**Phase colours:** thinking = Iris↔Sky · acting = full spectrum · waiting-for-user = Sol · error = Ember · done = Mint.

**Material — "Film glass".** A bubble surface = translucent fill + 1 dp hairline + a 1 dp *iridescent rim* (sweep gradient of the spectrum at 35 % alpha, rotated by a per-surface seed so no two bubbles match) + inner top highlight (white 6 %, 12 dp tall). Behind chat: the blurred screen snapshot dimmed 35 % (dark) / lightened 45 % (light). No drop shadows in dark mode — elevation is expressed by **rim brightness + glow bleed** (raised = rim 60 %, 24 dp blurred spectrum bleed at 12 %). Light mode uses a soft `#1B1830` 10 % shadow plus rim.

**Shape.** Superellipse ("squircle", n≈4) everywhere; radii 28 (sheets), 22 (cards/bubbles), 999 (pills, chips, buttons). Nothing has a sharp corner. Message bubbles have one tighter corner (8) toward the speaker. Modals are *detached* bubbles floating 12 dp from screen edges, never edge-to-edge sheets.

**Iconography.** Custom 24 dp set, 2 dp stroke, round caps, every glyph built from arcs + dots (echoing arch + key): history = arch with three dots beneath; settings = two arcs with dots as sliders; mic = arch over a dot; send = dot leaving an arch. ~28 glyphs; fall back to Material Symbols Rounded (Apache) for the long tail.

**Motifs.** (1) Arch + dot. (2) The rim — any "alive" thing has an iridescent rim. (3) Beads — progress is a row of dots (one per plan step) that fill with phase colour; used in pill, notification, history rows, action cards.

**How ripple and glow tie in.** The summon ripple ("Bloom") *starts at the physical side key* — the icon's dot — and spreads as a soap-film interference ring; when it reaches the far edges it doesn't vanish, it **settles into the screen border as the edge glow ("Halo")**. So: key dot → bloom → arch around the screen. The icon is a diagram of the summon.

---

## 3. Information architecture

```
SUMMON (side key · QS tile · a11y button · launcher shortcut · notification)
  └─ OVERLAY (a11y overlay windows)
       ├─ Lens  (chat over blurred screen)        UiMode.CHAT
       │    ├─ Context chip  → App Card (rules/policy for the app underneath)
       │    ├─ Shelf         → pinned actions + applets (horizontal beads)
       │    ├─ History bubble → History sheet
       │    └─ Settings bubble → Quick Settings bubble → "All settings" (Atrium)
       ├─ Halo + Bead (edge glow + pill)           UiMode.PHONE
       │    └─ Bead tap → Unfurl (live task list, Nudge field, Pause/Stop)
       └─ Tray (Result · Your-turn · Stuck)
NOTIFICATION (background runs: bead row + task list, Stop / Open; result; your-turn)
ATRIUM (launcher activity)   tabs: Deck · Actions · Applets · Memory · Settings
```

### 3.1 Lens (chat mode)
- **Backdrop:** one screenshot taken at summon, downsampled ⅛, blurred once (static bitmap), dimmed. Never live blur.
- **Header (floating bubbles, not a bar):** left = **Context chip** (`Gmail · 2 rules`, app icon); right = History bubble, Settings bubble. Centre top = tiny model chip (`Sonnet · Medium`) — tap opens model/thinking picker bubble.
- **Body:** messages. Assistant text is unboxed (plain text on the blur, Figtree 15); user messages are bubbles. Plan steps render inline as a collapsible bead row. Applets render inline as cards (tap → full-screen bubble).
- **Shelf:** above the composer when the conversation is empty: pinned actions and applets as round chips; long-press to edit; swipe up on the shelf to open the Deck.
- **Composer:** one pill. Left **Eye toggle** (`Seeing this screen` on/off — attaches the screenshot + tree; on by default, visibly tells the user what is shared). Centre text field. Right **Mic/Send morph**. Hold-to-talk on mic; the composer rim becomes a live waveform in spectrum colours. Slash-less shortcuts: typing `@` lists apps, `/` lists actions.
- **Dismiss:** swipe down, back gesture, or tap the blur → chat "pops" (bubble burst), screen unblurs.

### 3.2 Halo + Bead (phone mode)
- Glow window: full-screen, `NOT_TOUCHABLE | NOT_FOCUSABLE`. Pill window: separate, wraps content only (~44 dp tall), draggable to any edge, remembers position; auto-dodges: if the agent's next tap target lies under the pill, pill hops to the opposite edge first.
- **Bead** content: app icon (current app) · `3/8` in mono · current action text · bead row beneath text (2 dp dots). Long-press = Stop (with a filling ring, 600 ms — no accidental stops).
- **Ghost taps:** every agent tap/swipe draws a 28 dp iridescent ring (or a comet trail for swipes) at the touch point for 300 ms in the glow window. The user can always see *where* the agent's "finger" is. Toggle in settings.
- **Unfurl:** tap Bead → it inflates into a task-list bubble (max 60 % height): steps with status beads, the running step shows the live sub-action; footer has **Nudge** field ("also cc Sam" — injected into the run as a user note at the next turn boundary, no restart), **Pause**, **Stop**, **Open chat**. While Unfurl is open the agent keeps working if its targets aren't covered; otherwise it pauses with `Paused while you look`.

### 3.3 Tray
A detached bottom bubble, three variants:
- **Result:** Fraunces title (first line of answer), body markdown (max 40 % height, expandable), inline applets, and a **Keep** button that splits (metaball) into `Remember` · `Make action` · `Make applet` · `Share`. Footer: reply field (continues the chat), Receipt link (`42 s · 11 steps · $0.03`).
- **Your turn:** Sol rim, one sentence, one or two buttons. Collapses to a Sol-coloured Bead when the user needs the screen (`Your turn · tap when done`).
- **Stuck:** Ember rim, what failed in plain words, `Try again` · `Take over` · `Details`.
Auto-collapses to Bead after 8 s without touch (result persists in history); notification mirrors it if the screen turns off.

### 3.4 History sheet (in overlay and in Atrium › Deck)
- Search field (full-text across titles + messages, plus filter chips: `Chats` `Action runs` `Has applet` `Needs you` `This app`).
- Sections: **Unfinished** (runs that ended needing the user or were stopped — one-tap resume), **Pinned**, **Folders** (emoji + colour, collapsible), **Recent** (grouped Today / This week / Older).
- Row: title, preview, bead row of the last run, app icons touched, time. Swipe right = pin, swipe left = archive; long-press → bubble menu: Rename · Move to folder · Pin · Duplicate (fork) · Export (Markdown) · Turn into action · Archive · Delete. Multi-select via long-press-drag. Drag a row onto a folder to move. Auto-titles by the model after the first exchange; auto-suggested folder (`Move to "Stocks"?`) when ≥3 similar titles exist (LATER).
- "This app" filter is on by default when summoned over an app that has past conversations — the fastest way to continue relevant work.

### 3.5 Atrium (launcher activity)
- **Deck:** live grid of pinned applets (real WebViews only for visible cards; others show cached thumbnails), row of pinned actions with next-run time, Unfinished section, history entry.
- **Actions:** list (emoji, name, schedule, last-run bead row, enable switch). Detail = editor (see flow 4.7).
- **Applets:** grid with thumbnails; detail: preview, theme picker, linked actions, permissions (hosts it may fetch, may it call the AI), state size, version history (revert), `Ask Archon to change…`, duplicate, export HTML, delete.
- **Memory:** three segments — `About me` (facts/preferences), `Rules` (grouped: Everywhere / per app / per action), `Trails` (learned app paths). Each item: enable switch, scope chip, "learned from" link to the conversation, use count. `Proposed` inbox at top for AI-suggested items awaiting approval.
- **Settings:** Models & Keys · Actions (shortcut to tab) · Applets (shortcut to tab + default theme + global applet permissions) · Memory & Rules · Autonomy & Apps (leash + per-app policy) · Voice · Summon (triggers, ripple origin calibration) · Look & Feel (theme, glow intensity, ghost taps, reduce motion, haptics) · Tools (search engine, Python on/off, workspace browser) · Spend & Battery (daily cap, background model, Wi-Fi/charging constraints) · Data (export/import, wipe) · About.
- **Models & Keys:** one card per provider (Anthropic, OpenAI, Gemini, xAI, Mistral, DeepSeek, Groq, OpenRouter, Together, Custom). Card: key field (paste, eye, `Test` → rim turns Mint with latency), base URL (Custom/Ollama), model list fetched from the provider + manual add + favourites. Thinking level is a 5-stop **bead slider** (Off · Low · Medium · High · Max); stops unsupported by the chosen model are hollow and it snaps to the nearest supported one, with a caption (`This model thinks at Low–High`).

---

## 4. Key flows

**4.1 First run (≤ 90 s, 4 bubbles, each one skippable except the service).**
1. *Hello* — wordmark, tagline, a looping Bloom demo. `Begin`.
2. *Bring a brain* — provider grid; pick one, paste key, `Test`. (Clipboard key auto-detected by prefix: offer `Paste sk-ant… key?`.) Model + thinking preselected.
3. *Give it hands* — enable accessibility service (deep link; an animated arch points at the toggle on return detection). Explains plainly: reads screen, taps for you, only when summoned.
4. *Give it the key* — set as default assistant (RoleManager request), notification permission, mic permission. Then **calibration**: "Hold the side key now" → first real Bloom; user drags the origin dot to where their key is (saves rippleOrigin). Ends inside the Lens with three suggested first asks.

**4.2 Side-key summon → voice ask → agent uses apps → result.**
1. Long-press side key → VoiceInteractionSession fires → haptic thud → **Bloom** from key position (450 ms) while the screenshot is captured before any overlay pixel is drawn.
2. Bloom settles into Halo (thinking colours, dim); backdrop blurs in (180 ms); Lens composer pops up; if `listenOnSummon`, mic is live and composer rim shows waveform.
3. User: "Find the cheapest flight to Lisbon Friday and text it to Maya." Release / pause → transcript appears as user bubble.
4. Agent posts a plan (bead row + 5 steps) within the first turn. Because step 1 needs the screen: **Slip** — chat slides down and bursts, backdrop unblurs, Halo brightens to acting spectrum, Bead appears: `1 of 5 · Opening Chrome`.
5. Agent works; ghost taps visible; Bead text updates per tool `describe()`.
6. Step 5 is "send text" (irreversible) → Your-turn tray: `Send this to Maya?` with the message preview. `Send` · `Edit` · `Not yet`. Also a small `Always allow sending in Messages` checkbox (loosens leash for that app).
7. Done → Halo does one Mint sweep and fades over 1.2 s; Result tray settles: answer + Keep.

**4.3 Scheduled background action.**
1. 07:30 alarm (exact alarm via AlarmManager → WorkManager expedited job; no persistent service).
2. If action mode is BACKGROUND (tools only): foreground service of type `dataSync` starts, ongoing notification: title `Morning portfolio`, bead row, `2 of 4 · Fetching quotes`, expanded view lists steps; actions `Stop` · `Open`.
3. Finishes → service stops; result notification with summary text + applet thumbnail as BigPicture; tap opens the applet full-screen in the overlay over whatever the user is doing.
4. If the action needs the SCREEN and the phone is locked/in use: it is queued; notification `Ready: Check Gmail inbox — run now?` (or auto-run at next unlock if the user chose `Run when I unlock`). Archon never drives the screen behind a lock or mid-typing.

**4.4 Needs-user handoff.**
- *Login/captcha:* agent calls HANDOFF → Halo turns Sol and breathes; tray: `Your turn — sign in to Fidelity`. Tray collapses to a Sol Bead after 2 s so the screen is free. Archon blanks its own view: no screenshots/tree are read while in handoff (stated in the tray: `Not watching`). User taps Bead `Done` → agent resumes, re-reads screen.
- *Risky action:* CONFIRM tray with exact preview (recipient, amount, text). Buttons use verbs, never Yes/No. Payment-class actions always ask regardless of leash.
- *Timeout:* no answer in 2 min → run parks as **Unfinished**; notification `Waiting on you: sign in to Fidelity`. Resumable from notification or History.

**4.5 Continue an old chat.** Summon → History bubble → `This app` or search "lisbon" → tap row → Lens opens with that conversation (messages hydrate lazily, last 20 first). Banner if Unfinished: `Stopped at step 4 of 5 — Resume`. Typing continues with full prior context (compacted summary + last turns). Long-press a message → `Fork from here`.

**4.6 Create a stock applet and save it to an action.**
1. "How's my portfolio doing?" → agent uses stock tools (no screen), answers in text.
2. Agent appends a suggestion chip: `Make this a live chart?` (or user says "make a widget").
3. Agent writes the applet with Film Kit (line/candle/area switch, 1D–5Y range tabs, holdings list). A skeleton card appears in chat immediately and the applet "inflates" in when ready.
4. User plays with it inline; tap expands to full-screen bubble. Card footer: `Keep` → named and saved to Applets, optionally pinned to Shelf/Deck.
5. Agent offers `Refresh every weekday at 9:30?` → creates Action "Portfolio check" with instructions, schedule, linked applet. Confirmation bubble shows name, schedule, prompt — editable in place — `Save`.
6. Later: "add a 50-day moving average" in the same chat → agent edits the applet (new version; old kept).

**4.7 Edit an action's prompt.** Atrium › Actions (or Settings › Actions, or long-press an action chip on the Shelf › `Edit`) → editor: name/emoji · **Instructions** (large mono-less text field, with `Improve with AI` and `Test run` buttons) · Mode (Background / Uses screen / Auto) · Schedule (bead day-picker + time) · Linked applets · Rules for this action · Model/thinking override · Deliver (Notify / Silent / Only if changed) · Run history (each run is a conversation). `Test run` executes now and shows the Unfurl list live.

**4.8 Add a rule for a specific app.** Three entrances, all end in the same bubble:
- *Contextual:* summon over Gmail → tap Context chip → App Card: policy (Free rein / Ask first / Hands off), rules list, trails, `Add rule` → text field prefilled scope "Gmail".
- *Conversational:* "In Gmail, never archive, always label instead" → agent saves an APP-scoped RULE and shows a toast bubble `Rule kept for Gmail · Undo`.
- *Corrective:* after the user rejects/edits a confirm ("Not yet — use my work address"), agent proposes `Remember for Gmail: use work address?`.
Manual: Atrium › Memory › Rules › `+`, pick scope from installed-app picker.

---

## 5. Agent behaviour model

- **Plan first, visibly.** First turn must call `set_plan` (2–8 steps, verb-first, ≤ 5 words) unless the answer needs no tools. The plan may be revised; revised steps animate (insert/strike). Step count in the Bead always reflects the current plan.
- **Cheapest path first.** Tool order of preference: memory/trail → API/web/search/Python → screen via accessibility tree → screenshot (vision) only when the tree is insufficient (canvas, games, images). Stated in the system prompt; it is also the battery policy.
- **The Leash (autonomy).** Global default + per-app override: `Free rein` (ask only for payment-class), `Ask risky` (default: ask before send/post/delete/buy/install/settings changes), `Ask every step`, `Hands off` (app is never opened or read; summoning over it disables the Eye). Tools declare a risk level; the engine, not the model, enforces prompts. "Always allow X in this app" answers write an APP rule and loosen that one class.
- **Memory application.** Each run's system prompt gets: all pinned About-me items; all GLOBAL rules; APP rules + Trails for the foreground app and for any app the plan names (re-injected when the agent opens a new app); ACTION rules for the running action; plus top-5 keyword-matched facts. Hard cap ~1,200 tokens; a `recall(query)` tool reaches the rest. Rules always beat Trails; user message beats rules (with a note: `Skipping rule "never archive" as asked`).
- **Learning.** Three learn modes (Auto / Ask / Off; default Ask). (a) Explicit: "remember…" → saved immediately. (b) Corrections: a rejected confirm or a Nudge becomes a *proposed* rule. (c) **Trails:** after a successful screen task, the agent distils the path that worked (`Uber: destination field is behind "Where to?" card; confirm button appears after 2 s`) into a ≤ 300-char APP-scoped Trail. Trails auto-save silently (they hold no personal data), are visible in Memory › Trails, decay if unused 60 days, and are deleted when they fail twice. Result: second runs are faster, cheaper, and cooler on battery.
- **Proposals.** At most one suggestion chip per result, chosen by heuristics: same/similar request seen ≥ 2 times → `Make this an action?`; result is tabular/time-series/list the user will revisit → `Make this a live applet?`; time words in request ("every morning") → schedule prefilled. Declining twice for a pattern mutes it.
- **Honesty.** Agent states when it guessed, when a page blocked it, and never claims an action it didn't verify on screen (must re-read screen after irreversible actions). Receipt lists apps touched and every irreversible action.
- **Interruptions.** User touch on the screen during PHONE mode = implicit pause (`Paused — you're driving` Bead, tap to resume). Incoming call, lock, or keyguard = pause. Nudges merge at turn boundaries.
- **Dev environment (headless, no browser opened):** `web_search` (DuckDuckGo HTML / Brave / Tavily), `fetch_page` (readability-extracted markdown), `http` (any method, JSON), `run_js` and `run_python` (one shared hidden WebView; Pyodide loaded lazily from bundled assets, numpy/pandas on demand; killed after 60 s idle), `files` (per-conversation workspace + shared `/keep` folder; applets and actions can read `/keep`), `stocks`/`news` data tools. Bead shows these as human text (`Crunching numbers`, `Reading 3 pages`).

---

## 6. Motion spec

All motion is spring-based (Compose `spring`); durations are approximate settle times. Names are the design vocabulary and the code vocabulary.

| Name | Where | Feel (damping ratio / stiffness) |
|---|---|---|
| **Bloom** | Summon ripple | Ring of film colour expanding from key origin; radius ease-out 450 ms; ring width 18 % of radius; a second fainter ring 90 ms behind; background refracts 6 px at the ring front (API 33+ shader; otherwise ring only) |
| **Halo** | Edge glow | 10–14 dp inner-edge gradient following the display's rounded corners; see states below |
| **Pop** | Bubble modals/menus in | Scale 0.6→1 from the invoking control, overshoot ~12 % (0.55 / 380); out = 120 ms shrink + 3-dot burst particles |
| **Wobble** | Any press | Squash-stretch: scaleX 1.06 / scaleY 0.94 on down, releases with jelly ring-out (0.35 / 600); volume-preserving |
| **Slip** | Chat → phone mode | Chat column drops 40 dp + scales 0.92 + fades 160 ms; composer pill *morphs* into the Bead (shared element, 0.75 / 320) so the user's eye follows it; backdrop unblur 220 ms |
| **Unfurl** | Bead ↔ task list | Pill inflates, corner radius animates, rows stagger 24 ms each (0.7 / 420) |
| **Settle** | Tray in | Rises from bottom with one soft bounce (0.62 / 260); rim flashes phase colour once |
| **Split / Merge** | Keep button, FAB menus | Metaball: one blob stretches and divides into child bubbles (blur + alpha-threshold trick on API 31+, plain stagger-Pop below) |
| **Pour** | Streaming text | Words fade-rise 6 dp, 40 ms each; no cursor |
| **Bead fill** | Step completion | Dot fills with phase colour, 1.4× pulse, neighbours nudge 1 dp (0.5 / 500) |
| **Ghost tap** | Agent touches | 28 dp ring expands to 44 dp and fades 300 ms; swipes leave a tapered comet |
| **Jelly scroll** | Lists | Items skew ≤ 2° and gap-stretch with scroll velocity; overscroll squashes the whole list |
| **Sip** | Toggle/slider | Thumb stretches toward travel direction, snaps with overshoot |

**Halo states**

| Phase | Look | Motion | Brightness |
|---|---|---|---|
| Thinking | Iris↔Sky, soft 14 dp | Slow breathing 2.4 s, gradient drifts 20°/s | 45 % |
| Acting | Full spectrum, 10 dp, crisp | Travels clockwise 90°/s; a brighter "comet" segment jumps toward the screen edge nearest each tap | 100 % × glowIntensity |
| Waiting on user | Sol only | Two slow pulses then steady; thickens near the tray/Bead | 70 % |
| Error | Ember | One sharp shake (±3 dp, 2 cycles), then steady dim | 60 % |
| Done | Mint sweep | Single lap from Bead position around the screen in 700 ms, fades 1.2 s | 100 → 0 |
| Paused | Desaturated grey-violet | Static | 25 % |
| Background run (overlay closed) | none | — | — |

**Haptics** (VibrationEffect composition primitives; fall back to predefined effects): summon = QUICK_RISE→THUD; Slip = LOW_TICK; step done = TICK at 40 %; your-turn = two CLICKs 120 ms apart; done = soft SPIN-down or double-tick; error = heavy CLICK ×1; Wobble press = TICK 20 %. All gated by `haptics`.

**Reduce motion** (setting or system animator scale 0): Bloom → 200 ms full-edge fade-in; Halo static colours (state by colour only, plus Bead icon); springs → 150 ms fades; no Wobble/Jelly/particles; Pour → instant. Battery saver forces this set automatically.

---

## 7. Applet system — "Film Kit"

Applets are a single HTML body. The host injects `film.css`, `film.js` (custom elements + helpers, ~60 KB gz, bundled in assets, zero network), the theme tokens, and the `Archon` bridge. No external scripts allowed (CSP: `default-src 'none'`; inline script/style allowed; all network through the bridge).

### 7.1 Components (custom elements, attribute-driven)

- **Layout:** `f-stack` (gap, align), `f-row` (wrap, justify), `f-grid` (cols, min), `f-split` (ratio), `f-scroll` (x|y, snap), `f-spacer`, `f-divider`, `f-section` (title, action), `f-sheet` (in-applet bottom bubble), `f-tabs`/`f-tab`, `f-pager` (swipe pages with dots).
- **Surfaces:** `f-card` (tone, glow, pressable), `f-hero` (big number + label + delta), `f-stat` (label, value, delta, spark), `f-list`/`f-item` (leading, title, sub, trailing, swipe actions), `f-table` (sortable, sticky header), `f-chip`, `f-badge`, `f-avatar`, `f-banner`, `f-empty`, `f-skeleton`, `f-timeline`, `f-accordion`, `f-kv` (key-value rows), `f-quote`, `f-md` (markdown), `f-img` (proxied), `f-ticker` (marquee).
- **Inputs:** `f-button` (variant: solid/soft/ghost/danger; loading), `f-icon-button`, `f-segmented` (the range/type switcher), `f-toggle`, `f-slider`, `f-stepper`, `f-input`, `f-textarea`, `f-select`, `f-date`, `f-check`, `f-radio`, `f-search`, `f-rating`.
- **Feedback:** `f-progress` (bar|ring|beads), `f-countdown`/`f-timer`, `f-toast` (via `Film.toast`), `f-confetti`, `f-number` (animated count-up, formats: currency, percent, compact).
- **Charts** (`f-chart`, canvas-based, touch scrub with tooltip + haptic ticks, pinch-zoom on time axes, auto dark/light): `type` = `line | area | candle | bar | stacked | hbar | donut | radial | spark | scatter | heat | gauge | treemap`. Attributes: `data` (state key or inline JSON), `x`, `y` (one or many series), `range`, `compare`, `annotations`, `smooth`, `fill`, `legend`, `axis`. Changing `type` or `data` **morphs** between states (lines interpolate, bars grow, candles unfold) instead of redrawing. Companion: `f-range` (1D 1W 1M 3M 1Y 5Y All), `f-chart-type` (icon segmented control), `f-legend`.
- **Data binding:** any element takes `bind="key"` (two-way to `Archon.state`), `text="{expr}"`, `show="{expr}"`, `each="item in key"`. Tiny reactive store — no framework.

### 7.2 Themes (each = colour + type + shape + *motion* personality)

| Theme | Personality | Look | Motion |
|---|---|---|---|
| **Film** (default) | Archon itself; calm iridescent | Obsidian/Porcelain glass, rims, Fraunces numbers | Soft overshoot springs |
| **Ledger** | Serious finance desk | Near-black, hairlines, Martian Mono numbers, green/red deltas, no rims | Fast, critically damped, no bounce |
| **Paper** | Editorial morning read | Warm off-white, ink text, Fraunces headlines, thin rules, no cards | Gentle fades, page-turn pager |
| **Arcade** | Playful, loud | Saturated blocks, 3 dp black outlines, hard offset shadows, chunky 800 type | Very bouncy, squash-stretch, confetti |
| **Terminal** | Hacker utility | Black, phosphor green/amber, all mono, square corners (the one sharp theme), scanline option | Stepped/typewriter, cursor blink |
| **Bloom** | Lush, ambient | Animated mesh-gradient background, frosted cards, large radii | Slow, floaty, parallax |
| **Clay** | Tactile, friendly | Pastel fills, inner+outer soft shadows (claymorphism), round everything | Jelly press, slow settle |

All themes ship dark + light. `data-theme` on root; user can switch any applet's theme from Applets settings without regenerating it. Tokens: `--f-bg --f-surface --f-text --f-dim --f-accent --f-ok --f-warn --f-bad --f-radius --f-gap --f-font-display --f-font-ui --f-font-mono --f-spring`.

### 7.3 Animation primitives

- Attribute form: `anim="rise | fade | pop | slide-l | slide-r | flip | blur-in | draw"` with `delay`, `stagger` (on containers), `on="load | view | tap | change"`.
- `Film.spring(el, props, {bounce, speed})`, `Film.tween(el, props, ms, ease)`, `Film.stagger(els, anim, gap)`, `Film.morph(elA, elB)` (shared-element FLIP), `Film.count(el, to)`, `Film.shake(el)`, `Film.pulse(el)`, `Film.jelly(el)`, `Film.confetti()`, `Film.timeline([...])`, `Film.onScroll(el, fn)` (parallax), `Film.gesture(el, {drag, swipe, pinch, longpress})`.
- All run on WAAPI/transform+opacity only; honour reduce-motion automatically; paused when the applet is off-screen.

### 7.4 Bridge surface (`Archon.*`, all async, Promise-based)

- `fetch(url, {method, headers, body, as})` — native-proxied, CORS-free, host must be in the applet's allowed list (first use of a new host prompts the user once).
- `stocks.quote(symbols)`, `stocks.history(symbol, range, interval)`, `stocks.search(q)`; `news.search(q, {days, limit})`, `news.forSymbol(symbol)`; `search(q)` (web search results).
- `state.get(key)`, `state.set(key, value)`, `state.patch(obj)`, `state.watch(key, fn)`, `state.clear()` — persisted JSON, 256 KB cap.
- `ask(prompt, {json, system, maxTokens})` — one-shot model call, no tools; rate-limited (default 20/day per applet, user-adjustable).
- `agent(request)` — hands a request to the full agent (opens the Lens with it prefilled; user must send). `runAction(id)`.
- `params` (values passed by the launching action/run), `onRefresh(fn)` (pull-to-refresh, action re-run, or schedule tick), `refresh()`.
- `ui.toast(msg)`, `ui.haptic(kind)`, `ui.resize(heightDp)`, `ui.expand()`, `ui.open(url)`, `ui.share({text, image})`, `ui.copy(text)`, `ui.theme` (name, dark), `ui.notify(title, body)` (permissioned).
- `files.read(path)`, `files.write(path, data)` under `/keep/applets/<id>/`.
- `log(...)` — surfaced to the AI when it debugs the applet. Uncaught errors are captured and offered back: `Applet crashed — let Archon fix it?`

### 7.5 Authoring guide (the text given to the model, verbatim)

> **Film Kit — applet rules.** You write ONE HTML fragment (no `<html>`, no external scripts, fonts, or CDNs). `film.css`, `film.js`, and `Archon` are already loaded.
> 1. **Structure:** root is one `<f-stack>`; mobile-first, width 320–420 px, no fixed heights except charts (`height="220"`). Never write raw CSS colours — use tokens (`var(--f-accent)`) or `tone="ok|warn|bad|accent|dim"`.
> 2. **Use components, not divs:** numbers → `f-hero`/`f-stat`/`f-number`; choices → `f-segmented`; collections → `f-list`; anything over time → `f-chart`. Custom CSS only for what the kit lacks, ≤ 30 lines.
> 3. **State:** keep everything the user chose in `Archon.state` and bind it (`bind="range"`). The applet must look right when reopened tomorrow from saved state alone.
> 4. **Data:** load in `Archon.onRefresh(async () => {...})`; it runs at open and on refresh. Show `f-skeleton` first, `f-empty` on no data, `f-banner tone="bad"` on error with a retry button. Use `Archon.stocks/news` before `Archon.fetch`; list any extra hosts in a first-line comment `<!-- hosts: api.example.com -->`. Never embed API keys.
> 5. **Charts:** `<f-chart type="line" data="series" x="t" y="close" bind-type="chartType" bind-range="range">` plus `<f-range bind="range">` and `<f-chart-type bind="chartType" options="line,area,candle">`. Changing bound values morphs the chart — do not rebuild it.
> 6. **Motion:** add `anim="rise" stagger="40"` to the root; use `Film.count` for changing numbers; one accent animation per interaction, never loops (except `f-skeleton`).
> 7. **Theme:** set `data-theme` only if the user asked or the content strongly fits (finance → `ledger`, reading → `paper`, fun → `arcade`, dev → `terminal`); otherwise omit (inherits Film).
> 8. **AI inside:** `Archon.ask` only on an explicit user tap, with `json:true` and a strict shape. To *do* something on the phone, call `Archon.agent("…")`.
> 9. **Size:** ≤ 250 lines. Declare `<!-- name: … | emoji: … | height: 360 | refresh: 15m -->` on line 1.
> 10. **Check before returning:** works offline from cached state; no horizontal overflow; all taps ≥ 44 px; dark and light both readable.
> Skeleton: `<!-- name: Portfolio | emoji: 📈 | height: 380 | refresh: 15m --> <f-stack gap="12" anim="rise" stagger="40"> <f-hero bind="total" format="currency" delta="{dayPct}"></f-hero> <f-row><f-range bind="range"></f-range><f-spacer></f-spacer><f-chart-type bind="chartType" options="line,area,candle"></f-chart-type></f-row> <f-chart height="220" data="series" x="t" y="close" bind-type="chartType" bind-range="range"></f-chart> <f-list each="h in holdings">…</f-list> </f-stack> <script> Archon.onRefresh(async () => { const r = await Archon.state.get('range') || '1M'; Archon.state.patch({ series: await Archon.stocks.history('AAPL', r) }); }); Archon.state.watch('range', Archon.refresh); </script>`

---

## 8. Battery & performance rules

1. **No always-on work.** The accessibility service subscribes to *no* event types while idle (set event types to 0; re-arm only during a run). No wake word, no polling.
2. **Blur once.** One screenshot at summon → ⅛ downsample → single blur pass (RenderEffect API 31+, stack-blur on 30) → static bitmap. Recaptured only when returning to chat from phone mode.
3. **Glow budget.** Halo is one draw call: AGSL `RuntimeShader` on API 33+, rotating sweep-gradient stroke on 30–32. Capped at 30 fps for thinking/waiting, 60 fps only during Bloom and for 400 ms after each agent action. Static in battery saver. Frame loop stops entirely when the screen is off or the phase is stable-static.
4. **Overlay hygiene.** Glow window is non-touchable, hardware-layered, thin geometry only (no full-screen alpha layer → no overdraw on the app beneath). The glow blanks for the single frame when the agent captures a screenshot so the model never sees our UI; the pill window is excluded from the accessibility tree the model receives.
5. **Tree before pixels.** Screenshots (JPEG q70, long edge ≤ 1024) only when the tree is thin or the model asks; older screens collapsed to one line in context; prompt caching kept warm by a stable prefix (system + rules + tools).
6. **Wait smart.** After an action, wait on accessibility window-content-changed quiescence (debounced 250 ms, max 3 s) instead of fixed sleeps.
7. **WebViews.** One shared tool WebView (JS/Pyodide), created lazily, destroyed after 60 s idle. Applets: max 3 live; off-screen ones are snapshotted to bitmaps; Deck shows thumbnails until scrolled into view. Applet timers pause when hidden.
8. **Scheduling.** AlarmManager + WorkManager; coalesce actions due within 5 min into one wake; per-action constraints (Wi-Fi only, charging only, not in battery saver); optional cheaper "background model".
9. **Compose.** Stable/immutable state classes, `derivedStateOf` for Bead text, lazy lists with keys, animations via `graphicsLayer` (no recomposition per frame), baseline profile shipped, R8 full mode.
10. **Storage.** Index file of ConversationMeta in memory; messages loaded per conversation, paged; screenshots in history stored as 320 px thumbnails only.
11. **Spend guard.** Daily cost cap + per-run step cap; the Bead turns Sol at 80 % of max steps and asks `Keep going?`.

---

## 9. Data-model changes (field names + meaning)

**Models.kt**
- `Folder`: + `colorSeed:Int` (rim hue), + `collapsed:Boolean`.
- `ConversationMeta`: + `sourcePackage` / `sourceLabel` (app the user was in at summon → "This app" filter), + `unfinished:Boolean` and `resumeHint:String?` (why it parked: needs-user text or "stopped at step 4"), + `appsTouched:List<String>` (packages), + `hasApplet:Boolean`, + `costMicros:Long` (cumulative), + `forkedFromId:String?`, + `summary:String?` (compaction for long chats), + `lastStepBeads:List<StepStatus>` (bead row without loading messages). `kind` gains `APPLET_SESSION` (chats started from an applet).
- `TaskStep`: + `appPackage:String?` (icon in Bead), + `startedAt`/`endedAt`, + `risk:RiskLevel?`.
- `ActionLog`: + `appPackage:String?`, + `irreversible:Boolean`, + `x`,`y` (for replaying ghost taps in history; optional).
- `ChatMessage`: + `receipt:RunReceipt?` (`durationMs`, `steps`, `inputTokens`, `outputTokens`, `costMicros`, `appsTouched`, `irreversibleActions`), + `suggestions:List<Suggestion>` (`kind` = REMEMBER / RULE / ACTION / APPLET / SCHEDULE; `label`; `payloadJson`; `state` = OFFERED / ACCEPTED / DISMISSED), + `screenThumbPath:String?` (what the Eye attached), + `source:RunSource`, + `thinking:String?` (collapsed reasoning summary), + `nudge:Boolean` (user note injected mid-run).
- `MemoryKind`: + `TRAIL` (learned path through an app). `Memory`: + `status` (PROPOSED / ACTIVE), + `pinned:Boolean` (always injected), + `keywords:List<String>` (retrieval), + `useCount:Int`, `lastUsedAt:Long?`, `failCount:Int` (trail decay), + `sourceConversationId:String?`, + `riskClass:String?` (when the rule is an "always allow X" grant).
- `Schedule`: + `timezoneId`, + `onlyIfUnlocked:Boolean` (derived default for screen actions), + `jitterMinutes:Int` (coalescing window).
- `Routine` (UI name: **Action**): replace `background:Boolean` with `mode` (BACKGROUND / SCREEN / AUTO); `appletId` → `appletIds:List<String>`; + `deliver` (NOTIFY / SILENT / ONLY_IF_CHANGED); + `modelOverride:String?`, `thinkingOverride:ThinkingLevel?`; + `autonomyOverride:Autonomy?`; + `params:Map<String,String>` (named variables usable in instructions and passed to applets); + `constraints` (`wifiOnly`, `chargingOnly`, `skipInBatterySaver`); + `maxSteps:Int?`; + `lastStatus:StepStatus?`, `runCount:Int`, `lastDigest:String?` (hash for only-if-changed); + `shelfOrder:Int?`.
- `Applet`: + `theme:String`, + `allowedHosts:List<String>`, + `permissions` (`ask`, `agent`, `notify` booleans + `askDailyLimit:Int`), + `refreshMinutes:Int?`, + `revisions:List<AppletRevision>` (`html`, `at`, `note`; last 10), + `thumbnailPath:String?`, + `sourceConversationId:String?`, + `lastError:String?`, + `lastDataAt:Long?`, + `sizeClass` (CHIP / CARD / FULL). `routineId` → `actionIds:List<String>`.

**Settings.kt**
- Replace `confirmRisky` with `autonomy:Autonomy` (FREE_REIN / ASK_RISKY / ASK_EVERY_STEP) and add `appPolicies:Map<String, AppPolicy>` (package → `autonomy` override, `handsOff:Boolean`, `label`).
- + `themeMode` (SYSTEM / DARK / LIGHT), `appletTheme:String` (default kit theme), `ghostTaps:Boolean`, `pillEdge` + `pillOffset` (remembered Bead position), `rippleSide` (LEFT/RIGHT) + `rippleOriginY:Float` (0..1 calibrated key position), `summonTriggers` (assistant / tile / a11y button flags).
- + `learnMode` (AUTO / ASK / OFF), `suggestions:Boolean`, `mutedSuggestionPatterns:List<String>`.
- + `backgroundProvider`/`backgroundModel:String?`, `dailySpendCapMicros:Long?`, `quietHours` (start, end minutes), `runWhenUnlocked:Boolean`.
- + `sttEngine` (ON_DEVICE / SYSTEM / PROVIDER), `ttsVoice:String?`, `eyeDefault:Boolean` (attach screen by default), `pythonEnabled:Boolean`, `searchApiKeyRef` note (Brave/Tavily keys live in SecretStore).
- `ProviderConfig`: + `enabled:Boolean`, + `cachedModels:List<ModelInfo>` (`id`, `label`, `vision`, `thinkingLevels`, `contextTokens`) with `fetchedAt`, + `label:String?` (multiple custom endpoints: providers map key becomes a string id for CUSTOM entries).

**AgentContracts.kt**
- `AgentPhase`: + `PAUSED` (user is driving / Unfurl covering target / call / lock).
- `AgentUiState`: + `focusPackage`/`focusLabel` (Bead icon), + `glow:GlowState` (derived from phase, but allows DONE sweep), + `pendingNudges:Int`, + `suggestions:List<Suggestion>`, + `receipt:RunReceipt?`, + `pausedReason:String?`, + `stepBudgetWarning:Boolean`, + `lastTouch:TouchMark?` (`x`,`y`,`kind`,`at` → ghost taps).
- `UserPrompt`: + `risk:RiskLevel`, + `preview:String?` (exact text/amount/recipient), + `confirmLabel`/`declineLabel` (verbs), + `rememberOption:String?` ("Always allow sending in Messages"), + `appPackage`, + `timeoutSec:Int`, + `notWatching:Boolean` (handoff privacy state).
- `RunSource`: + `TILE`, `A11Y_BUTTON`, `SHORTCUT`, `RESUME`.
- `ScreenHost`: + `showTouch(mark)`, + `setGlow(state)`, + `blankForCapture()` (hide our pixels for one frame), + `dodge(rect)` (move Bead off the next target), + `userTouched` signal (implicit pause).
- `Tool`: + `risk:RiskLevel` (SAFE / CAUTION / IRREVERSIBLE / PAYMENT), evaluated per call via `riskFor(args)`. `ToolOutput`: + `suggestions`, + `touch:TouchMark?`.
- `ToolContext`: + `suggest(suggestion)`, + `recall(query)`, + `policyFor(package)`, + `takeNudges()`, + `source:RunSource`, + `workspaceDir`.

---

## 10. Build list

**CORE (build now)**
1. Provider layer (10 providers + custom), key store, model fetch, thinking bead slider.
2. Summon paths (assistant role, QS tile, a11y button, launcher) + Bloom + calibration.
3. Lens chat over one-shot blurred snapshot; Eye toggle; voice (system/on-device STT) + text.
4. Phone mode: Halo (all states), Bead, Unfurl with Stop/Pause/Nudge, ghost taps, Slip morph.
5. Trays: Result (with Keep split), Your-turn (confirm/input/handoff, "Not watching"), Stuck.
6. Agent loop with visible plan, risk-enforced Leash + per-app policy (incl. Hands off), implicit pause on user touch.
7. Memory: facts, rules (global/app/action), contextual App Card, proposed-inbox, Trails (auto-learned).
8. Actions: editor, schedule, background vs screen mode, queue-until-unlock, notification with task list, test run.
9. Applets: Film Kit v1 (layout, surfaces, inputs, `f-chart` line/area/candle/bar/donut/spark, range + type switch, binding), themes Film + Ledger + Paper + Arcade, bridge (fetch, stocks, news, state, ask, onRefresh, ui), versions, Applets manager.
10. Dev tools: web search, fetch page, HTTP, JS + Pyodide, workspace files.
11. History: folders, pin, rename, move, delete, archive, search, Unfinished/resume, This-app filter, fork.
12. Motion system (Pop, Wobble, Settle, Unfurl, Pour, Bead fill), haptics, reduce-motion; brand assets (icon, fonts, icon set, both themes).
13. Performance rules 1–11; receipts and spend cap.

**LATER**
- Remaining kit themes (Terminal, Bloom, Clay), charts (heat, treemap, gauge, scatter), `Film.morph`/timeline extras.
- Home-screen widgets (Glance) showing applet snapshots; app shortcuts per pinned action.
- **Morning Brief:** one notification/applet deck that merges all overnight action results.
- Event triggers for actions (app opened, notification from X, location, charging).
- Split/Merge metaballs and Bloom refraction on API 33+ only; live-activity style progress notification (Android 16 ProgressStyle).
- Auto-folder suggestions, export/import of actions + applets as shareable files, applet gallery.
- Provider STT/TTS (Whisper-class), spoken replies with barge-in.
- Multi-run queue (two background actions concurrently), on-device small model for Trail distillation.
- Wear/lock-screen "Your turn" confirmations.
