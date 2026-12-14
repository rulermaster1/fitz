# Archon — Proposal B: "The Arc and the Dot"

Designer B. Independent proposal. No code; field names only where the data model is discussed.

**The idea in one line:** Archon is an *arc* of light (attention around your screen) and a *dot* (the fingertip doing the work). Every surface is one of those two shapes in a different state, so the brand, the summon effect, the working glow, the pill, the icon and the applet library are the same object seen at different sizes.

---

## 1. Product principles

1. **Over, never instead.** Archon lives on top of whatever you were doing. No "go to the Archon app" step exists in any core flow. The launcher icon opens the hub, but nothing requires it.
2. **One sentence of UI while working.** When the agent drives the phone, the user sees a glow and one line. Everything else is one tap away, never zero taps away.
3. **Show the hand.** Every tap the agent makes is visible (a dot lands where it touches). Trust comes from seeing, not from reading logs.
4. **You always have the wheel.** Touch the screen and the agent stops instantly. No setting, no button hunt.
5. **Ask once, remember forever.** Any correction, confirmation or preference can become a rule in one tap, scoped to the app it happened in.
6. **Everything good gets kept.** A result can be promoted to a saved Action, an Applet, or a Memory from the tray it arrived in. Archon proposes at most one promotion per run.
7. **Quiet by default, flashy on purpose.** Colour and motion appear only when Archon is summoned, working, or finished. Idle UI is ink and paper.
8. **Idle costs nothing.** No polling, no wake locks, no animation unless a run or a visible surface needs it.

---

## 2. Brand and visual identity

### 2.1 Concept
- **Name logic:** *Arch-on*. An arch is a doorway and a rainbow is an arc. The dot beneath it is the "on" light and the agent's fingertip.
- **Personality:** a calm, capable stagehand. Does the work in the dark, steps into the light only to hand you the result. Confident, brief, slightly playful in motion, never in words.
- **Tagline:** **"Hold. Ask. Handled."** Secondary: *"Your phone, with hands."*
- **UI voice:** present participle while working ("Opening Gmail", "Reading 12 emails"), past tense when done ("Sent to Dana"), plain imperative when it needs you ("Sign in to Robinhood, then tap Done"). No "I", no exclamation marks, no apologies longer than three words ("Couldn't find it."). Numbers over adjectives. Max 6 words on the pill, 2 lines on a tray title.

### 2.2 Motifs (used everywhere)
| Motif | Meaning | Where |
|---|---|---|
| **Arc** | Archon's attention | Edge glow, summon ripple, voice visualiser, progress rings, section dividers, icon |
| **Dot** | Archon's hand | Task pill (a stretched dot), ghost-touch marker, list bullets, send button, loading state, icon |
| **Spectrum** | Archon is active | Only on arcs and dots. Never on text, never as a background fill |

### 2.3 App icon (adaptive, 108dp canvas, 66dp safe circle)
- **Background layer:** solid Ink `#0B0B12` with a radial lift to `#191927` centred at (54, 62), radius 60.
- **Foreground layer:** three concentric semicircular arcs opening downward (an arch), all centred at (54, 60), round caps, spanning 180° to 360° (left springing point to right):
  - outer radius 24, stroke 5.5
  - middle radius 15.5, stroke 5.5
  - inner radius 7, stroke 5.5
  - each arc painted with one horizontal linear gradient running x=30 to x=78: Ember `#FF5A3C` → Amber `#FFB42E` → Mint `#2EE6A6` → Azure `#3D9BFF` → Violet `#8B5CFF` → Rose `#FF4FB6`. The middle arc's gradient is offset one stop to the right and the inner two stops, so the colours appear to spiral.
  - the legs of the outer arc extend straight down 6dp (to y=66), which turns the rainbow into an arch/"A" silhouette. Middle and inner arcs have no legs.
  - **the Dot:** a filled circle, radius 4.5, centred (54, 71), colour Paper `#F6F3EC`.
- **Monochrome layer (themed icons):** same geometry, single colour, strokes 6 to survive tinting; inner arc dropped (two arcs + legs + dot).
- **Notification / status glyph (24dp, 1 colour):** one arc (radius 8, stroke 2.5, with 3dp legs) over a dot of radius 2. While a run is active the status icon is the same glyph with the arc drawn at 270° (a progress cue, static asset swap, not animated).
- **QS tile glyph:** the status glyph. Tile label "Archon", subtitle shows "Ready" or the pill text during a run.
- **Wordmark:** "archon" lowercase in Bricolage Grotesque ExtraBold, width 87, the "o" replaced by the Dot (solid circle at x-height). The dot is the only spectrum-capable element of the wordmark and is tinted only during splash.

### 2.4 Type (all OFL, bundled as variable fonts, about 450 KB total)
| Role | Font | Weights / axes | Use |
|---|---|---|---|
| Display / wordmark | **Bricolage Grotesque** (variable: wght, wdth, opsz) | 600, 800; opsz 96 for headers | Tray titles, hub headers, onboarding, big numbers, applet headings. Its ink-trap quirks at large optical size give the brand its face |
| UI | **Figtree** (variable wght) | 400 body, 500 labels, 600 buttons, 700 emphasis | All body, lists, chat text, pill |
| Mono | **Martian Mono** (variable wght, wdth) | 400, 600; width 87 | Step counters ("3 of 8"), model ids, code, tool logs, tickers, timestamps |
- Scale (sp): 34 / 26 / 20 / 16 / 14 / 12 / 11. Display tracking −2%. Mono always tabular, so the pill counter never jitters.
- Signature typographic move: **counters are mono, sentences are sans**. "3 of 8" + "Opening Gmail" is the brand lockup in miniature.

### 2.5 Colour system
**Neutrals**
| Token | Dark | Light |
|---|---|---|
| `ink` (base) | `#0B0B12` | `#F6F3EC` (Paper) |
| `surface1` | `#14141D` | `#FFFFFF` |
| `surface2` | `#1D1D29` | `#EEEAE0` |
| `stroke` | `#FFFFFF` 10% | `#0B0B12` 10% |
| `text` | `#F2F0EA` | `#14141D` |
| `textDim` | `#A5A3B3` | `#5E5C6B` |
| `textFaint` | `#6B697A` | `#9C9AA6` |

**Spectrum (the only saturated colours, identical in both themes):** Ember `#FF5A3C`, Amber `#FFB42E`, Mint `#2EE6A6`, Azure `#3D9BFF`, Violet `#8B5CFF`, Rose `#FF4FB6`.

**Semantic:** accent/primary = Violet (light theme uses `#6A3FF0` for contrast); success = Mint; waiting = Amber; error = Ember; info = Azure. Each phase of the agent owns one spectrum colour (see 6.3), so status colour and brand colour are the same system.

### 2.6 Material, shape, elevation
- **Glass ("Smoked glass"):** panels over the user's screen are `ink` at 72% over the blurred snapshot, 1dp inner stroke of white 10%, and a 1dp top highlight of white 18% that fades by 40% of the width. Light theme: Paper at 78%, stroke ink 8%. In the hub (no screen behind) surfaces are opaque; glass is reserved for overlay surfaces so it always means "this is floating over your stuff".
- **Shape language:** superellipse ("squircle") corners everywhere. Radii: 28 (trays, sheets), 20 (cards), 14 (chips, inputs), full (pill, dots). Message bubbles are asymmetric: 20/20/20/6 with the small corner pointing at the speaker. Nothing is a sharp rectangle; nothing is a perfect circle except dots.
- **Elevation = glow, not shadow.** Dark theme uses no drop shadows. A raised element gets a soft outer halo in its phase colour at 12 to 20% (e.g. the needs-you tray glows amber). Light theme uses one soft ink shadow (y 8, blur 24, 10%).
- **Iconography:** custom 24dp set, 2dp stroke, round caps and joins, every icon built from arcs and dots where possible (history = arc with a dot at its end; settings = three dots on three arcs; actions = dot with a motion arc; applets = 2×2 squircles with one dot; memory = dot inside an arc). Phosphor (MIT) as the fallback for the long tail, restyled to 2dp round.

---

## 3. Information architecture

Two worlds: **the Overlay** (accessibility-overlay windows, where 95% of use happens) and **the Hub** (a normal Activity for management).

### 3.1 Overlay surfaces
| Surface | Window | Touch | Contents |
|---|---|---|---|
| **Stage** (chat mode) | full screen, focusable | all | Blurred snapshot backdrop; chat thread; **Shelf**; composer; top bar with History and Settings buttons |
| **Halo** (edge glow) | full screen | `NOT_TOUCHABLE` always | The animated screen-edge arc. Also draws ghost touches |
| **Bead** (task pill) | wrap-content, about 220×44dp | only itself | "3 of 8 · Opening Gmail". Draggable to any edge; remembers position |
| **Bloom** (task list) | wrap-content bubble anchored to Bead | itself; tap outside closes | Live checklist, Stop, Pause, "Back to chat" |
| **Tray** (result / needs-you) | bottom sheet, wrap-content height, max 60% | itself; rest of screen stays usable | Answer, applets, Keep bar; or the ask |
| **Drawer** (history) | slides over Stage from the left | all | Search, pinned, folders, recents |

**Stage layout, top to bottom**
- Top bar: History (left), conversation title (tap to rename), model chip "Sonnet · Med" (tap = quick model/thinking switcher bubble), Settings (right), close.
- Context chip under the bar: icon + name of the app Archon was summoned over ("Over Chrome · nytimes.com"). Tap to exclude screen context from this message.
- Thread. Assistant messages show a collapsed "run strip" (apps touched as icons + step count) that expands into the task list and receipt.
- **Shelf:** one horizontally scrolling row above the composer: pinned Actions and Applets as chips, preceded by up to 2 context suggestions for the current app ("Summarise this page", "Reply to this"). Empty thread = Shelf is centred and larger (this is the "home screen" of Archon).
- Composer: text field, mic (the Dot; hold or tap), attach (screenshot region, file, photo), send.

### 3.2 Hub (launcher icon, or Settings button on the Stage)
The Hub *is* Settings. Five tabs in a floating **Jelly Dock**:
1. **Actions** — list of saved actions (name, schedule, last-run status dot, run button). Detail = editor: name/emoji, **Instructions** (the prompt, full-height editor with version history), Inputs, Schedule, Lane, Output, attached Applet, allowed apps, model override, run history.
2. **Applets** — grid of live thumbnails. Detail: full-screen run, theme switcher, attached action, "used by" list, data/state size, network hosts it calls, revisions, Edit with AI, duplicate, export, delete.
3. **Mind** — Memories and Rules. Segments: *About me* (facts), *Preferences*, *Rules*. Filter by scope: Everywhere / per App / per Action / Topic. Plus **Apps**: per-app policy list (Free / Ask first / Off-limits) with that app's rules inline.
4. **Models** — provider cards (key status, default model, base URL), default model + thinking level, quick model (for titles/summaries), vision toggle, per-provider "Test".
5. **System** — Summon (assistant role, tile, accessibility button), Voice, Appearance & motion (theme, glow intensity, summon effect, reduce motion, show touches), Safety (confirm risky, pause on touch, max steps), Dev tools (search engine, workspace browser, Pyodide status), Privacy & data (export, retention, wipe), About.

History is also reachable from the Hub top bar (same Drawer component, full-screen).

### 3.3 Navigation map
- Side key / tile / accessibility button → **Prism Burst** → Stage.
- Stage send → (needs screen?) → Stage slips away → Halo + Bead → Tray.
- Bead tap → Bloom. Bead long-press → Stop. Bead double-tap → back to Stage (run continues if it does not need the screen, pauses if it does).
- Tray: swipe down = dismiss (run saved to history); swipe up or "Reply" = Stage with that conversation; Keep bar = promote.
- Summon while a run is active → Stage opens *on that run's conversation* with the live task list at the bottom; typing sends a mid-run steer.
- Notification tap → Stage on that conversation. Notification actions: Stop, Pause.

---

## 4. Key flows

**F1. First-run (4 cards, under 90 seconds)**
1. *Hello.* Wordmark draws itself (arcs stroke in, dot drops and bounces). "Hold. Ask. Handled." → Start.
2. *Give it a brain.* One paste field. Archon detects the provider from the key prefix (`sk-ant-`, `sk-proj-`/`sk-`, `AIza`, `xai-`, `gsk_`, `sk-or-`…), validates with a 1-token call, shows a green Mint dot and picks a sensible default model. "Other provider" opens the full list incl. custom base URL.
3. *Give it hands.* Explains accessibility in two bullets (what it reads, that nothing leaves the phone except to your chosen model), deep-links to the setting, detects return and auto-advances.
4. *Give it a button.* Deep-link to default digital assistant. Then: "Now hold the side key." The first real summon plays the full Prism Burst and lands on the Stage with three starter chips. Notification and mic permissions are requested lazily at first use.

**F2. Summon → voice ask → agent uses apps → result**
1. Long-press side key. Snapshot is captured *before* any Archon window attaches. Prism Burst (480 ms) from the side-key edge; snapshot cross-fades to blurred; Stage rises.
2. If `listenOnSummon`, the Dot is already listening: the composer shows a live transcript and a voice arc that bends with amplitude. Silence 1.2 s or tap = send.
3. Agent replies with a plan (task list streams into the thread). First tool needing the screen calls `enterPhoneMode`: **Slip** (thread and composer fall off the bottom with squash), blur dissolves, Halo switches from *thinking* to *acting*, Bead condenses from the send button's position.
4. Bead shows "2 of 6 · Searching Maps". Each agent tap draws a ghost touch. If a tap target is under the Bead, the Bead hops away first.
5. Finish: Halo plays *done*, Bead inflates into the **Tray**: title line, markdown answer, any applet inline, run strip, and the Keep bar. Short answers are spoken if `voiceReplies`.

**F3. Scheduled background action**
1. AlarmManager fires (exact alarm; WorkManager fallback with constraints). A foreground service starts with the ongoing notification.
2. *Quiet lane* (web/code/fetch only): runs immediately, even with the screen off. Notification body is the task list: "✓ Fetch quotes  ▸ Summarise news  ○ Build card", with determinate progress. On Android 16+ it is a promoted Live Update, so the status-bar chip reads "2/3".
3. *Screen lane* (must drive apps): if the phone is locked or in active use, a heads-up asks "Check inbox needs your screen for about 40 s — Run now · Later". Unlocked and idle for 20 s = runs automatically with Halo + Bead.
4. Result notification: title = action name, body = first two lines, expandable; actions "Open" (Tray over current screen) and "Reply". If an applet is attached its data is refreshed silently and the Shelf chip shows a fresh dot.

**F4. Needs-you handoff**
- *Login / captcha / payment (HANDOFF):* Halo goes amber and pools at the bottom edge. Bead becomes a compact needs-you Tray (two lines + one button): "Sign in to Robinhood, then tap **Done**". The whole screen is the user's. Archon never reads or types passwords; fields flagged as password are redacted from the tree. Tap Done = Archon re-reads the screen and continues. If backgrounded, the same ask is a high-priority notification.
- *Risky confirm (CONFIRM):* tray shows exactly what will happen in a quoted preview card ("Send to **Dana**: 'Running 10 late'"), buttons **Do it** / **Edit** / **Cancel**, and a checkbox line "Don't ask again for messages in WhatsApp" (creates a scoped rule). Auto-cancels after 2 minutes with the run parked as resumable.
- *User grabs the wheel:* any touch outside the Bead during *acting* = immediate pause. Bead reads "Paused · tap to resume". No dialog.

**F5. Continue an old chat**
Summon → History → Drawer (search field focused on pull-down). Tap a conversation = thread loads, backdrop stays the *current* screen. A banner says "Last run stopped at step 4 of 7 — Resume" if it was interrupted. New message carries a compacted summary + last N turns. Long-press a row = bubble menu: Pin, Rename, Move to folder, Duplicate, Export (Markdown), Archive, Delete. Multi-select via two-finger tap. Search covers titles, message text, action names and apps touched ("in:gmail").

**F6. Create a stock applet and attach it to an action**
1. "How's my portfolio doing?" → agent reads the brokerage app (screen lane) or uses `Archon.data` (quiet lane), answers in the Tray.
2. Because the answer is numeric and time-based, the agent builds an applet (Arc UI: tabs for 1D/1W/1M/1Y, line/candle/area switch, holdings list). It renders live in the Tray, skeleton first.
3. Keep bar shows one proposal: "**Keep this card** and refresh it every weekday at 9:30?" → Keep. That creates the Applet, an Action ("Portfolio check", inputs: tickers) and links them. A bubble confirms with schedule chips to adjust.
4. The applet appears on the Shelf. Tapping it later opens it instantly from cached data, then refreshes in place.

**F7. Edit an action's prompt**
Hub → Actions → "Portfolio check" → Instructions. Plain-text editor in Figtree with `{input}` tokens rendered as chips. Bottom bar: **Test run** (runs now, result in a tray over the editor), **Improve with AI** (rewrites; shown as a diff to accept), **History** (previous versions, restore). Save = jelly confirmation on the dock icon. The same editor is reachable by long-pressing an action's Shelf chip → Edit.

**F8. Add a rule for a specific app**
Three doors, same result:
- *In the moment:* summon over Spotify → "always pick my Liked Songs here" → Archon answers with a Learned chip: "Rule for Spotify: start from Liked Songs. **Undo**".
- *By correction:* after a run, "no, use the work account" → proposal chip "Remember for Gmail?".
- *By hand:* Hub → Mind → Apps → Spotify → Add rule (text, hard/soft, optional "when…" trigger).

---

## 5. Agent behaviour model

**Loop:** observe (tree first, screenshot only when the tree is thin or the model asks) → plan → act → verify → report.

- **Visible planning:** the first model turn must call `set_plan` with 2 to 8 user-language steps before any screen tool. Steps have a kind (think / screen / web / code / ask) that picks the bullet glyph. Plans may be revised; revised steps animate in place rather than resetting the list. One-step asks ("set a 10 minute timer") skip the list; the Bead just shows the action.
- **Two lanes:** *Screen lane* is exclusive (one run at a time, FIFO queue, visible as "+1" on the Bead). *Quiet lane* runs web/code work concurrently and never touches the display. The engine picks the lane per tool via `needsScreen`; a run can move between lanes, and the UI mode follows.
- **Prefer the cheap path:** intents and deep links (`set_alarm`, `open_url`, share) before taps; web/API before driving a browser; cached applet data before a new run.
- **Risk tiers on every tool call:** SAFE (read, scroll, navigate), CAUTION (type into fields, toggle settings), DANGER (send, post, pay, delete, install, grant permission). DANGER requires CONFIRM unless a rule pre-approves it. Payments and credential entry are always HANDOFF, never pre-approvable.
- **Per-app policy:** *Free*, *Ask first* (confirm before the first action in that app per run), *Off-limits* (agent may not open it; banking apps are suggested as Ask first on first encounter).
- **How memories and rules are applied:** the system prompt carries (a) all GLOBAL facts/preferences, capped and ranked by `useCount` and recency; (b) rules for the *foreground app* injected each time the foreground package changes, as a short tool-result note; (c) the action's own rules when running an action; (d) TOPIC rules whose trigger matches the request (cheap keyword match, then the model decides). Hard rules are phrased as constraints; soft ones as preferences. Each applied rule increments `useCount`, and the run receipt lists "Rules used".
- **How they are learned:** the agent has a `remember` tool. With `autoLearn = SUGGEST` (default) every learned item surfaces as a **Learned chip** with Undo and is stored as SUGGESTED until seen once. Triggers: explicit ("always/never/from now on"), corrections after a run, and repeated confirm answers (third identical "Do it" for the same app+verb proposes a pre-approval rule).
- **Proposals:** the agent may attach at most one proposal to a result: SAVE_ACTION (it noticed the request is repeatable or time-bound), SAVE_APPLET (it built a card worth keeping), ADD_RULE, or SCHEDULE. Proposals render in the Keep bar; declined proposal types are suppressed for similar requests.
- **Failure:** two failed attempts at a step = the agent says what blocked it and offers a choice; it never loops silently. Step budget (`maxSteps`) shows as a thin arc filling around the Bead's counter.
- **Receipt:** every run stores apps touched, duration, steps, tokens and estimated cost, rules used, and anything irreversible it did. Shown collapsed under each result.

---

## 6. Visual language and motion

### 6.1 Springs (Compose `spring(dampingRatio, stiffness)`)
| Name | Ratio / stiffness | Feel | Used by |
|---|---|---|---|
| **Jelly** | 0.42 / 380 | Big wobble, 2 overshoots | Modals, Bloom, dock icons, toggles |
| **Bounce** | 0.58 / 520 | One overshoot | Trays, chips, Bead morphs |
| **Snap** | 0.82 / 900 | Fast, no wobble | Text, lists, dismissals |
| **Drift** | tween 2400 ms, sine | Ambient | Halo breathing, voice arc idle |

### 6.2 Named animations
- **Prism Burst** (summon, 480 ms): three concentric spectrum arcs expand from the physical side-key position (right edge, about 30% down; tile/launcher summons originate from bottom centre). Each ring is a 28dp stroke with chromatic offset; the screen under the wavefront gets a 6dp radial displacement and brief +8% brightness, so the ripple seems to pass *through* the content. The rings do not fade out: they hit the screen bounds and **become the Halo**. Implemented as one AGSL shader on API 33+; on 30 to 32 three stroked gradient circles with scale/alpha.
- **Slip** (chat → phone, 320 ms): bubbles fall with 20 ms stagger and slight rotation, composer squashes to the Dot, the Dot travels to the Bead position and stretches (Bounce). Blur cross-fades to live screen in 200 ms.
- **Bloom** (Bead → task list): the Bead's rounded rect inflates with Jelly; rows spring in from the Bead's centre line with 30 ms stagger. Closing is Snap.
- **Tick:** a finishing step's bullet dot squashes, turns Mint, and emits one tiny arc. The counter digit rolls (mono, vertical slide).
- **Settle** (Tray in): rises with Bounce, top edge overshoots 10dp and its corner radius flexes 28→36→28.
- **Bubble Pop** (menus/modals): scale from 0.6 at the touch point with Jelly; backdrop dims 20%; dismiss shrinks toward its origin in 140 ms.
- **Squish** (every pressable): scale 0.94 on down (Snap), release overshoots to 1.03 (Jelly). Long-press targets "charge" with a ring arc.
- **Jelly Dock:** the selected tab's icon stretches vertically 1.25× then settles; a spectrum dot slides under it with gooey trailing (two circles with a metaball threshold drawn in one Canvas layer).
- **Ghost Touch:** a 14dp dot in the current phase colour lands (scale 1.6→1), holds 120 ms, releases a single thin arc. Swipes draw a tapering comet. Drawn in the Halo window, so it never intercepts.
- **Hop:** when a gesture target intersects the Bead, it jumps to the nearest free edge slot with an arc path before the tap is dispatched.
- **Ink Stream:** streamed assistant text fades in per word (60 ms, 4dp rise); no cursor block.
- **Drawer Peel:** history drawer rotates in 6° around the left edge with Bounce; rows cascade.

### 6.3 Halo states (edge glow)
A 10dp core stroke + 36dp soft bloom following the display's actual corner radius, rendered as a sweep-gradient ring. `glowIntensity` scales alpha.
| Phase | Colour | Motion | Extra |
|---|---|---|---|
| **Thinking** | Violet → Azure, low saturation, 55% | Slow breathing (Drift), gradient rotates 12°/s | Bead shows three dots orbiting on an arc |
| **Acting** | Full spectrum, 100% | Gradient rotates 90°/s; a brighter "comet" runs the perimeter and bulges toward the side nearest each touch | Ghost touches |
| **Waiting (needs you)** | Amber | Steady; light pools along the bottom edge behind the tray, slow 1.6 s pulse; top edges dim to 20% | Tray halo amber |
| **Paused** | White 30% | Frozen, no rotation | Bead "Paused" |
| **Error** | Ember | Two quick shudders (4dp inward jolt, 90 ms each), then holds dim for 2 s and fades | Tray with retry |
| **Done** | Spectrum → Mint | One clockwise sweep in 420 ms, flash to white 15%, then the whole ring drains into the Bead/Tray | Then no glow at all |

### 6.4 Haptics
Summon: rising double tick. Enter phone mode: soft thud. Step done: light tick (max 1 per 400 ms). Needs you: two medium pulses. Done: "heartbeat" (light + heavy). Error: three short buzzes. Squish: `CLOCK_TICK` on release only. All gated by `haptics`.

### 6.5 Reduce motion (system setting or `reduceMotion`)
Prism Burst → 200 ms full-edge fade-in. Springs → Snap with no overshoot. Halo → static 2-colour gradient, state shown by colour only. No displacement, no stagger, no rotation. Ghost touch stays (it is information) but without the arc. Bead text changes cross-fade.

### 6.6 Creative touches per surface
- **Stage:** the blurred backdrop keeps a faint, sharp "porthole" strip of the real status bar so the user never loses the clock. Empty state = the big Dot and the Shelf, nothing else.
- **Composer:** the send button *is* the Dot. Idle = Paper; listening = it breathes and a voice arc grows over it; sending = it launches upward and becomes the Bead.
- **Bead:** the counter sits in a small ring arc that fills with step budget. Drag it and it stretches like taffy; fling to dismiss shows Stop target.
- **Tray:** title in Bricolage, first line of the answer large. Keep bar is three dots that unfold into labelled chips on first appearance.
- **Drawer:** folders are colour-dot tabs along the left spine; pinned chats sit on a "shelf" row at the top; drag a row onto a dot to move it.
- **Hub:** every tab header is a huge Bricolage word with the tab's arc-and-dot icon drawn at 96dp behind it at 6% opacity.
- **Notification:** small icon arc-and-dot, colourised with the phase colour; title is literally the pill text.

---

## 7. Applet system — **Arc UI**

Applets are single HTML documents rendered in a WebView loaded from `https://appassets.androidplatform.net/` with `arc.css` + `arc.js` (about 60 KB gzipped, bundled, versioned) injected. No external scripts. Network only through the bridge.

### 7.1 Components (custom elements, attribute-driven)
- **Layout:** `arc-app` (root: theme, accent, density, padding), `arc-stack` (vertical, `gap`), `arc-row` (`gap`, `align`, `wrap`), `arc-grid` (`cols`, `min` for auto-fit), `arc-split` (`ratio`), `arc-spacer`, `arc-divider` (an arc, not a line), `arc-scroll` (`x|y`, snap), `arc-carousel`, `arc-tabs`/`arc-tab`, `arc-sheet` (bottom sheet), `arc-modal` (bubble), `arc-accordion`.
- **Content:** `arc-card` (`tone`, `glow`, `pressable`), `arc-title`, `arc-text` (`dim`, `size`), `arc-num` (animated number: `value`, `format` = currency/percent/compact, `delta` colouring), `arc-stat` (label + num + delta + optional spark), `arc-badge`, `arc-chip`, `arc-avatar`, `arc-icon` (bundled set of 120), `arc-img`, `arc-list`/`arc-item` (leading, title, sub, trailing, swipe actions), `arc-table` (sortable, sticky header), `arc-timeline`, `arc-news` (headline card with source, age, image), `arc-md` (markdown), `arc-code`, `arc-empty`, `arc-skeleton`.
- **Input:** `arc-button` (`kind` = solid/soft/ghost, `loading`), `arc-segment` (segmented switcher), `arc-toggle`, `arc-slider`, `arc-stepper`, `arc-input`, `arc-select`, `arc-check`, `arc-date`, `arc-search`, `arc-fab`.
- **Feedback:** `arc-progress` (bar/ring/arc), `arc-toast`, `arc-banner`, `arc-confetti`.
- **Charts** (`arc-chart`, one canvas renderer): `type` = line, area, bar, stacked, candle, spark, donut, gauge, radar, heat, scatter. Attributes: `data` (bound key), `x`, `y` (one or several series), `range` controls, `crosshair`, `zoom`, `annotate`, `smooth`, `fill`, `baseline`. Changing `type` or data **morphs** between shapes (points tween; candles collapse to a line; bars grow from baseline). Companion `arc-legend` and `arc-range` (1D/1W/1M/1Y/All segment wired to a chart with one attribute).

### 7.2 Themes (set with `theme` on `arc-app`; each restyles shape, type, surface, motion)
| Theme | Personality | Look |
|---|---|---|
| **aurora** (default) | The Archon brand: confident, luminous | Smoked glass on ink, spectrum accents, Bricolage headings, Bounce motion |
| **paper** | Editorial, calm, trustworthy | Warm off-white, hairline rules, big serif-like display numerals, ink accent, minimal motion |
| **terminal** | Nerdy, dense, exact | Pure black, Martian Mono everywhere, phosphor green or amber, 2dp corners, typed-in reveals, stepped easing |
| **clay** | Friendly, toy-like | Pastel puffy surfaces with inner highlights, 28dp radii, Jelly motion, fat strokes |
| **neon** | Night-city, energetic | Near-black, outlined cards with glowing 1dp strokes, magenta/cyan, flicker-in, glow trails on charts |
| **swiss** | Rational, bold | White/black/one red, tight grid, huge left-aligned type, no radius, slide-and-mask motion |
All follow system dark/light where meaningful (`mode="auto|dark|light"`), accept `accent` (any spectrum name or hex) and `density` (cozy/compact). Tokens are exposed as CSS variables (`--arc-bg`, `--arc-surface`, `--arc-text`, `--arc-accent`, `--arc-radius`, `--arc-spring`).

### 7.3 Animation primitives
- Attribute: `in="rise|pop|jelly|fade|blur|slide-l|slide-r|flip|draw|type"`, `delay`, `stagger` on any container, `out`.
- `Arc.spring(el, props, {stiffness, damping})`, `Arc.tween(el, props, {ms, ease})`, `Arc.timeline([...])`.
- `Arc.flip(fn)` — run a DOM change and animate every moved element (FLIP layout transition).
- `Arc.morph(a, b)` shared-element transition; `press` squish on by default for pressables; `Arc.count(el, to)`; `Arc.shake(el)`, `Arc.pulse(el)`, `Arc.confetti()`; `scroll-reveal`, `parallax="0.2"`.
- All use transform/opacity only and stop when the applet is off-screen. Honours reduce-motion automatically.

### 7.4 Reactivity and bridge
- `Arc.store({…})` creates reactive state; `bind="key"` / `text="expr"` / `show="expr"` / `each="item in items"` / `on-tap="fn"` attributes wire UI to it. Store keys listed in `persist` sync to `Archon.state`.
- **Bridge (`Archon.*`, all async):**
  - `fetch(url, {method, headers, body})` → `{ok, status, headers, text(), json()}` native-proxied, no CORS, hosts must be declared.
  - `data.quote(symbols)`, `data.history(symbol, {range, interval})`, `data.news(query, {limit})`, `data.search(query)`, `data.weather(place)` (LATER).
  - `state.get(key)`, `state.set(key, value)`, `state.all()` — persistent per applet, 512 KB.
  - `ask(prompt, {json})` — one-shot model call, optional JSON-shaped reply.
  - `run(text)` — hand a request to the agent (always user-confirmed).
  - `params` — inputs passed by the attached action; `onRefresh(fn)` — called when its action re-runs or the user pulls to refresh.
  - `resize(height)`, `toast(text)`, `haptic(kind)`, `open(urlOrPackage)`, `copy(text)`, `share(text)`, `theme` (current), `log(...)`.

### 7.5 Authoring guide (the text given to the AI, verbatim)

> **Building an Archon applet.** Output one HTML fragment: an `<arc-app>` root, optional `<script>` last. Never include `<html>`, external scripts, fonts, or CSS frameworks; `arc.css` and `arc.js` are preloaded.
> 1. **Start from components.** Use `arc-*` elements; write custom CSS only for what no component covers, using `var(--arc-*)` tokens. Never hard-code colours or fonts.
> 2. **Pick a theme on purpose:** `aurora` default; `paper` for reading; `terminal` for dense data/logs; `clay` for playful or personal; `neon` for media/gaming; `swiss` for bold dashboards. Set `accent` when a colour means something.
> 3. **State:** `const s = Arc.store({range:'1M', type:'line', rows:[]}, {persist:['range','type']})`. Bind with `bind`, `text`, `show`, `each`, `on-tap`. Don't touch the DOM by hand.
> 4. **Data:** only via `Archon.fetch` or `Archon.data.*`. Declare hosts: `<arc-app hosts="api.example.com">`. Load inside `Archon.onRefresh(async () => {...})` and call it once at start. Show `<arc-skeleton>` while loading and `<arc-empty>` on failure; never leave a blank card. Cache the last good payload with `Archon.state.set`.
> 5. **Charts:** `<arc-chart type="line" data="rows" x="t" y="close" crosshair>` plus `<arc-range bind="range">` and an `<arc-segment bind="type" options="line,area,candle">`. Change the bound value; the chart morphs by itself.
> 6. **Motion:** give the root `stagger="40"` and children `in="rise"`. One hero animation per applet. Wrap layout changes in `Arc.flip(() => ...)`. Numbers go in `<arc-num>` so they count.
> 7. **Size:** design for 360dp wide, any height; call `Archon.resize()` only if content height changes after load. Touch targets ≥ 44dp. No horizontal page scroll; use `arc-scroll x` or `arc-carousel`.
> 8. **Inputs:** read `Archon.params` for values supplied by the action (tickers, city). Provide sensible defaults so the applet works standalone.
> 9. **AI inside:** `Archon.ask(prompt, {json:true})` for small summaries or classifications; debounce it, cache it, show a skeleton meanwhile. Use `Archon.run(text)` for anything that needs the phone.
> 10. **Keep it under 250 lines.** One purpose per applet. Give it a `name`, an emoji, and a one-line `description` when saving.

---

## 8. AI dev environment (quiet lane tools)
- `web_search` (DuckDuckGo HTML by default; Brave/Tavily with key) → titles, URLs, snippets.
- `fetch_page` → readable Markdown (readability extraction), with `max_chars` and `find`.
- `http_request` → raw method/headers/body, JSON pretty-trimmed.
- `run_python` → Pyodide in one headless WebView; runtime downloaded on first use (not in the APK), cached; `micropip` for pure-Python wheels; workspace mounted at `/work`; 30 s default timeout.
- `run_js` → same headless WebView, isolated context, bridge-proxied fetch.
- `files` → list/read/write/delete inside the per-install workspace; conversation-scoped scratch folder plus a shared `keep/` folder. Browsable in Hub → System → Dev tools.
- The headless WebView is created lazily and destroyed after 60 s idle.

---

## 9. Battery and performance rules
1. **Tree first, pixels second.** Screenshots only when the tree has few labelled nodes, the model requests one, or a verify step fails. Downscale to 768px long edge, WebP 70.
2. **Diff the tree.** Send only changed subtrees after the first observation in an app; old observations collapse to one line (keeps prompt cache warm).
3. **Event-driven waits.** Wait for `WINDOW_CONTENT_CHANGED` settle (debounced 250 ms, capped 3 s) instead of fixed sleeps or polling.
4. **Halo budget.** One Canvas, one shader, no recomposition per frame (animate a single float via `withFrameNanos`). 60 fps only during Prism Burst and transitions; 30 fps while acting; 12 fps while thinking; **0 fps** when waiting, paused or screen off. Bloom is a pre-blurred gradient, not a live blur.
5. **Blur once.** The backdrop is a static snapshot, downscaled 1/6 and blurred a single time off the main thread; blur/unblur is a cross-fade between two bitmaps. No live `RenderEffect` on the overlay.
6. **Clean captures.** API 34+: `takeScreenshotOfWindow` on the target app window (our overlays are never in the model's image). Below: Halo and Bead set alpha 0 for the capture frame.
7. **Windows on demand.** Halo and Bead windows exist only during a run; the accessibility service keeps no overlay attached at idle and handles only the event types it needs, with a 0-work fast path when no run is active.
8. **No background polling.** Schedules use AlarmManager; scheduled quiet runs batch within a 5-minute window; network-required actions wait for connectivity via WorkManager constraints. No wake lock beyond the foreground service's run.
9. **WebViews are pooled, max 2 live** (one visible applet, one headless). Off-screen applets are replaced by a cached thumbnail.
10. **Streaming UI** coalesces token updates to one recomposition per 50 ms. History lists are paged; conversations stored one file each with a separate lightweight index.
11. **Cost guardrails:** prompt caching on providers that support it, a cheap `quickModel` for titles/summaries/`Archon.ask`, step cap, and per-run token readout in the receipt.

---

## 10. Data-model changes (against the drafts)

**ConversationMeta** — add: `source` (who started it: overlay/assistant/routine/applet); `appPackage` + `appLabel` (app it was summoned over, for search and the context chip); `summary` (rolling compaction used when continuing); `resumable` (last run was interrupted) + `resumeStep`; `unread` (finished in background, not yet seen); `tags`; `draft` (unsent composer text); `lastModel`.

**Folder** — add `color` (spectrum name, for the Drawer spine dots); `parentId` reserved (LATER nesting).

**TaskStep** — add `kind` (THINK/SCREEN/WEB/CODE/ASK); `appPackage` (icon in the list); `startedAt`, `endedAt`.

**ActionLog** — add `appPackage`; `risk` (SAFE/CAUTION/DANGER); `irreversible` (for the receipt); `x`,`y` optional (ghost-touch replay, LATER).

**ChatMessage** — add `thinking` (collapsed reasoning summary); `proposals` (list of Proposal: `id`, `kind` SAVE_ACTION/SAVE_APPLET/ADD_RULE/SCHEDULE, `title`, `payloadJson`, `status` OPEN/ACCEPTED/DECLINED); `receipt` (RunReceipt: `durationMs`, `stepCount`, `tokensIn`, `tokensOut`, `costEstimate`, `appsTouched`, `ruleIds`, `lane`); `screenApp` (label of the app visible when sent); `learnedIds` (memories created by this turn, for Undo). Keep `needsUser`.

**Memory** — add `status` (ACTIVE/SUGGESTED/PAUSED; replaces the meaning of `enabled`, which can stay as derived); `hard` (must-follow vs prefer); `trigger` (free-text "when…" condition); `useCount`, `lastUsedAt` (ranking + pruning); `sourceConversationId`; `updatedAt`. **MemoryScope** add `TOPIC` (applies when `trigger` matches, any app).

**New: AppPolicy** — `packageName`, `label`, `policy` (FREE/ASK_FIRST/OFF_LIMITS), `preApprovedVerbs` (e.g. "send"), `note`. Stored in Settings as `appPolicies`.

**Schedule** — add `nextRunAt` (computed, shown in UI); `requireCharging`, `requireUnmetered`; `ifBusy` (ASK/WAIT_IDLE/SKIP: what a screen-lane run does when the phone is in use); `quietHours` respected flag. LATER: `trigger` (NOTIFICATION_FROM_APP, ON_UNLOCK, ON_CHARGE).

**Routine** (shown to users as **Action**) — replace `background: Boolean` with `lane` (AUTO/SCREEN/QUIET); replace `appletId` with `appletIds` (first is primary); add `inputs` (list of ActionInput: `key`, `label`, `default`, `askEachRun`); `output` (TRAY/NOTIFICATION/APPLET_ONLY/SILENT; subsumes `notifyResult`); `onShelf` + `shelfOrder`; `allowedApps` (packages it may touch; empty = any); `confirmPolicy` (INHERIT/ALWAYS_ASK/PRE_APPROVED); `modelOverride`, `thinkingOverride`; `versions` (list of `instructions`, `at`, `byAi`); `runCount`, `lastStatus`, `lastDurationMs`; `description` (one line for lists and for the model when choosing actions); `createdByAi`.

**Applet** — rename `routineId` → `refreshRoutineId`; add `theme`, `accent`; `size` (CHIP/CARD/TALL/FULL; `heightDp` stays as the measured hint); `hosts` (allowed network hosts); `dataJson` (last fetched payload, separate from user `stateJson`); `refreshedAt`; `revisions` (previous `html` + `at`, capped at 5); `libVersion` (Arc UI version it was written for); `paramsJson` (default inputs); `thumbnailPath`; `onShelf`; `sourceConversationId`; `useCount`.

**Settings** — add `theme` (SYSTEM/DARK/LIGHT); `summonEffect` (FULL/SUBTLE/OFF); `showTouches`; `pauseOnTouch`; `beadPosition`; `sounds`; `sttEngine`, `ttsVoice`; `quickModel` (provider + model for cheap calls); `autoLearn` (OFF/SUGGEST/AUTO); `appPolicies`; `defaultAppletTheme`; `shelf` (ordered ids of pinned actions/applets); `screenshotPolicy` (AUTO/ALWAYS/NEVER; refines `vision`); `historyRetentionDays`; `dataKeys` references (optional finance/news provider keys live in SecretStore). `ThinkingLevel` already has OFF/LOW/MEDIUM/HIGH/MAX; no change. `ProviderConfig` add `lastValidatedAt`, `thinkingOverride`.

**AgentContracts**
- `AgentPhase` add `PAUSED` (user took the wheel) — it has its own Halo state.
- `UiMode` add `TRAY` (result or ask visible, screen usable) so the overlay state is explicit instead of inferred from phase.
- `UserPrompt` add `risk`; `preview` (quoted content of what will be sent/paid/deleted); `appPackage`; `rememberLabel` (text of the "don't ask again" option, null = not offered); `secret` (never offer voice/readback); `expiresAt`.
- `AgentUiState` add `runId`; `lane`; `queued` (count waiting for the screen lane); `activeApp` (label + package); `lastTouch` (x, y, kind, timestamp for Ghost Touch and Hop); `proposals`; `learned` (ids for the Learned chip); `stepBudget` (maxSteps, for the Bead ring); `pausedByUser`. Hold these per run in a registry keyed by `runId`; the overlay observes the foreground one.
- `RunSource` add `TILE`, `SHARE`.
- `ScreenHost` add: show a ghost touch at a point; "avoid this rect" (Bead hop) returning when clear; hide-for-capture; `enterTrayMode` in place of the fire-and-forget `showResultTray` so the engine can await it.
- `Tool` add `risk` and `lane` (derivable from `needsScreen`); `ToolContext` add: propose (attach a Proposal), policy lookup for a package, applied-rule reporting.
- `ToolOutput` add `proposals` and `learnedIds`.

---

## 11. Build list

**CORE (build now)**
1. Providers, keys (SecretStore), model + thinking picker, key-prefix auto-detect.
2. Assistant role, QS tile, accessibility button, launcher → Hub.
3. Overlay stack: Stage with blurred snapshot, Halo (all six states), Bead, Bloom, Tray (result + needs-you), Slip transition, Prism Burst.
4. Agent loop with visible plan, risk tiers, CONFIRM/INPUT/HANDOFF, pause-on-touch, Ghost Touch, Bead Hop.
5. Two lanes + foreground-service notification with live task list (Live Update on Android 16+).
6. History: Drawer with search, folders, pin, rename, move, archive, delete, export, resume.
7. Mind: memories, rules (global/app/action/topic), Learned chip with Undo, per-app policy.
8. Actions: editor with instructions, inputs, schedule, lane, output, test run, version history; Shelf.
9. Applets: Arc UI v1 (layout, content, input, charts line/area/bar/candle/spark/donut, themes aurora/paper/terminal, core animation attributes, `Arc.store`, bridge), applet manager, attach-to-action, Keep bar proposals.
10. Dev tools: search, fetch_page, http_request, run_js, files, run_python (lazy Pyodide).
11. Brand kit: icon, glyphs, fonts, colour tokens, spring set, haptics, reduce-motion paths.
12. Voice in (on-device recogniser) and optional spoken replies.

**LATER**
- Themes clay/neon/swiss; charts radar/heat/scatter/gauge; `Arc.morph`.
- **Teach by showing:** record a demonstration (accessibility events) and have the AI turn it into an Action.
- Event triggers (notification from an app, on unlock, on charge, location).
- Home-screen widgets (Glance) that mirror an applet snapshot; lock-screen result cards.
- Applet/Action sharing as a single file or link; community gallery.
- Spend caps and monthly usage chart; per-action model routing suggestions.
- Conversation branching; nested folders; ghost-touch replay of a past run.
- Wake-word and earbuds push-to-talk summon.

---

## 12. Why this wins
- **One metaphor, zero decoration.** Arc and dot explain the icon, the ripple, the glow, the pill, the send button and the applet library. A user who has seen the summon once understands every other surface.
- **Trust is designed in, not bolted on:** visible touches, instant pause, quoted previews, per-app policy, receipts.
- **The promotion loop** (result → Keep → Action/Applet/Rule → Shelf → one tap next time) turns one-off chats into a personal toolkit without the user ever visiting a settings screen.
