# Archon — Product & Interaction Design Spec (Proposal A)

Status: v1 for implementation. No code here; names of screens, components, states and fields are normative.
Naming: the UI says **Action** for a saved task; the code calls it `Routine`. A single tap/type by the agent is a **step** (`ActionLog`). The visible plan is the **task list** (`TaskStep`).

## 1. Product principles

1. **Over, not instead.** Archon is a layer on the user's screen, never a destination app. Every surface is an overlay that leaves the user where they were.
2. **Step aside to work.** While the agent drives the phone, we show only the edge glow and one pill. Nothing else intercepts touches.
3. **Show the plan, ask before the irreversible.** The user can always see what is happening, pause it, and veto sends/payments/deletes.
4. **Everything good becomes reusable.** A finished chat can become an Action; a result can become an Applet; a correction can become a Rule. One tap each, always user-confirmed.
5. **Suggest, never silently learn.** The AI proposes memories, rules, actions and schedules; only the user makes them real.
6. **Delight costs zero idle power.** Flashy motion runs only during transitions and active work; idle Archon has no windows, no timers, no wakelocks.

## 2. The core idea: the Loop

Four objects reinforce each other. This is the product's spine; build every surface around it.

| Object | What it is | Feeds |
|---|---|---|
| **Chat** (conversation) | A run with its task list, steps and result | "Save as Action" distils it into an Action; corrections in it become Rules |
| **Action** | Saved prompt + optional schedule, inputs, linked Applet, scoped Rules | Each run is a history entry; pushes fresh data into its Applet |
| **Applet** | AI-built mini UI (WebView) with persistent state | Its Refresh button runs its Action; "Edit with AI" opens a chat bound to it |
| **Memory / Rule** | Facts, preferences, and rules scoped Global / App / Action | Injected into every relevant run; shown as "Applied" chips in the task list |

One approval primitive carries all of it: the **Proposal card** (section 5.4).

## 3. Information architecture

### 3.1 Window layers (all `TYPE_ACCESSIBILITY_OVERLAY`, owned by the service)

| Window | When present | Touch |
|---|---|---|
| **Backdrop** (blurred static snapshot + scrim) | Chat mode, History, Settings | Consumes; tap outside panel = dismiss |
| **Panel** (Chat / History / Settings / Applet full-screen) | Chat mode | Focusable (IME) |
| **Glow** (full-screen edge shader) | Summon, any running phase | `NOT_TOUCHABLE`, `NOT_FOCUSABLE` |
| **Pill** (wrap-content, draggable) | Phone mode | Touchable only within its bounds |
| **Tray** (bottom, wrap-content) | Run ended or needs user, while in phone mode | Touchable only within its bounds |
| **Ghost touch** (ring at agent's tap point) | 250 ms per agent gesture | `NOT_TOUCHABLE` |
| **Floating applet** (resizable card) | User pinned an applet to float | Touchable within bounds |

One regular `HomeActivity` exists for: first-run setup (permission intents need an activity), the launcher icon, and notification deep links. It hosts the *same* Compose screens as the overlay (History, Settings, Shelf); it is not a second UI.

### 3.2 Surfaces and navigation

```
Summon ─► Chat panel ─┬─ header: [History] [title ▾ model·thinking] [Settings] [×]
                      ├─ empty state: Context chips + Shelf (pinned Actions, Applets)
                      ├─ transcript (messages, task-list cards, applet cards, Proposal cards)
                      └─ composer: [+ attach] [text] [mic / send]
Chat ─(agent needs screen)─► Phone mode: Glow + Pill ─tap─► Task list card
Phone mode ─(done)─► Result tray ─tap─► Chat      ─(blocked)─► Needs-action tray
Chat ─► History (slide from left)   Chat ─► Settings (slide from right)
Applet card ─► Full-screen applet ─► Float / Edit with AI / Linked action
```

**Chat panel.** Bottom-anchored glass sheet, 3 detents: Compact (composer + last message, about 40% height), Half, Full. Drag handle; swipe down past Compact dismisses Archon. The blurred snapshot stays visible above it.
- *Header title chip* opens the **Model sheet**: provider list (only providers with keys, plus "Add key"), model list with favourites, thinking level segmented control (Off / Low / Medium / High / Max; levels the model lacks are greyed with a one-line reason). Changes apply to the next turn and are remembered per conversation.
- *Composer*: text field; mic button (hold to talk, tap to toggle; live waveform replaces the field; partial transcript shown; auto-send after 1.2 s silence, cancel by swiping left); `+` opens attach row: **This screen** (on by default as a removable chip showing a thumbnail of the snapshot and the app name), Photo, File from Workspace, Applet.
- *Empty state* (new chat): up to 4 **Context chips**, then the **Shelf**: a horizontal row of pinned Actions (tap = run, long-press = edit) and a row of pinned Applets (live, tap = open).

**Context chips** (screen-aware suggestions, no model call): built locally from foreground package, selected text, visible URL and time of day. Sources in order: Actions whose `contextApps` contain the foreground app; generic verbs for the screen type ("Summarise this page", "Reply to this", "Explain this", "Extract to table"); the last unfinished chat ("Continue: flight search"). Tapping a chip sends it.

**Pill.** Capsule, default top-centre under the status bar, draggable to any edge (position remembered). Content: animated state dot, `3 of 8 · Opening Gmail`, single-line, max 70% width. With no plan yet: `Thinking…`. Tap = expand to Task list card. Long-press = pause/resume. Drag to bottom "Stop" target = cancel run.

**Task list card** (expanded pill). Shows tasks with status glyphs (pending ring, spinning arc, check, cross, skipped dash), the running task's live step line beneath it, app icon per task, "Applied: 2 rules" chip (tap lists them), elapsed time. Buttons: **Pause**, **Stop**, **Open chat** (returns to chat mode; agent pauses). Auto-collapses after 4 s without touch.

**Result tray.** Bottom card, max 45% height, scrollable. Contents: answer (markdown), applet card if produced, Proposal chips, quick replies (2–3 AI-suggested follow-ups), buttons **Reply** (opens chat with composer focused), **Done**. Swipe down = dismiss; auto-collapses to a small "Done" pill after 20 s, which fades after 2 minutes (conversation is saved either way).

**Needs-action tray.** Same position, shorter, amber accent. One sentence of what is needed plus kind-specific controls:
- CONFIRM: detail block (for example recipient, amount, text), **Do it** / **Don't**, optional checkbox "Always allow in this Action".
- INPUT: option chips and/or text field (masked if `secret`).
- HANDOFF: "Log in to Chase, then tap Done." The tray shrinks to a pill-sized **Done · Cancel** bar so the user can use the whole screen; the agent does not read the screen while handed off if `secret` is set.

**History** (slides in from left inside the panel, Full detent). Search field (title + message text, results highlight the match); filter chips: All, Chats, Action runs, Pinned, Needs you, Archived. Sections: Pinned, Folders (collapsible, colour dot), Recent grouped by day. Row: title, preview, origin app icon, status badge (running, needs you, failed), applet/action glyphs. Gestures: tap = open and continue; swipe right = pin; swipe left = archive (undo snackbar); long-press = multi-select with bar: Move, Pin, Archive, Delete, Export. Row menu: Rename, Move to folder, Save as Action, Duplicate, Share as text, Delete. Folder header menu: Rename, Colour, Delete (keep or delete contents). Drag rows onto folders. New chats get an AI title after the first reply (cheap model).

**Settings** (slides in from right; left rail of icons on wide screens, top scroller tabs on phones).

| Section | Contents |
|---|---|
| **Models & keys** | One card per provider (Anthropic, OpenAI, Gemini, xAI, Mistral, DeepSeek, Groq, OpenRouter, Together, Custom OpenAI-compatible). Card: key field (paste, masked, "Test" with latency result), base URL (Custom/proxy), model list fetched live with favourites and manual add. Default model + thinking. **Background model** (cheaper model for scheduled Actions, titles, `Archon.ask`). |
| **Summon & voice** | Default-assistant status and fix button; QS tile; accessibility button; listen on summon; voice replies; ripple origin (side + height, with "tap where your side key is" calibrator); attach screen by default. |
| **Behaviour & safety** | Confirmation policy (Always ask / Risky only / Never); per-app policy list (Allowed / Ask first / Blocked — banking apps default to Ask first); max steps; pause when I touch the screen; spending cap per run. |
| **Memory & rules** | Tabs: All, Global, By app, By action, **Suggested** (inbox of AI proposals). Each item: text, kind, scope chip, toggle, source chat link, last used. Add button with scope picker (app picker with icons / action picker). Learning mode: Off / Suggest (default) / Auto-save facts. |
| **Actions** | List (pinned first) with next-run time, last result status, run-now button. **Action editor**: name, icon, **Instructions** (large prompt editor with "Improve with AI" and "Test run"), Inputs (named variables asked at run time), Schedule (none / once / daily / weekly / interval + constraints: Wi-Fi only, charging, min battery), Runs (background tools-only vs needs screen), Notify (always / only when changed / silent), Linked applet, Rules for this action, Model override, Run history (links into History). |
| **Applets** | Grid of live thumbnails. Applet detail: preview, name, description, theme picker (live re-theme), **Available to AI** toggle (AI may reuse/show it), linked Action, permissions (network domains, can ask AI, can run actions), Version history (restore), Edit with AI, View source, Duplicate, Export/Import (.archon-applet), Delete. Kit gallery: browse every component in every theme. |
| **Tools & workspace** | Search engine and its key; Python on/off; Workspace file browser (open, share, delete; size meter); network allowlist for applets. |
| **Look & motion** | Glow intensity, accent palette, ripple on/off, haptics, reduce motion, pill position reset. |
| **Data** | History retention, export/import everything, usage and cost by model, clear caches. |
| **Health** | Checklist of accessibility service, assistant role, notifications, mic, battery optimisation exemption, each with a fix button. |

**Applet surfaces.** Inline card in chat (height = `heightDp`, max 420); full-screen (panel Full detent, header: name, Refresh, Theme, Float, Edit with AI, menu); **Floating** (draggable, pinch-resize card that survives dismissing Archon; double-tap header to collapse to a bubble; at most 2).

**Notifications.** Channels: *Working* (ongoing, low importance), *Results*, *Needs you* (high), *Scheduled*.
- Working: title `Morning brief · 3 of 6`, body = current action; expanded = task list with glyphs; progress bar; actions **Stop**, **Open**. Updated at most once per second.
- Results: answer summary (BigText), applet snapshot image if any; actions **Open**, **Reply** (inline remote input continues the chat).
- Needs you: the prompt text; CONFIRM answers inline (**Do it** / **Don't**); HANDOFF opens the tray.

## 4. Key flows

**F1 First run.** `HomeActivity` pager, bubbly cards: (1) Welcome with a live ripple demo. (2) Add a key: provider grid, paste, Test, pick model. (3) Enable accessibility service (plain-language disclosure of what is read and that it goes only to the chosen provider). (4) Set as default assistant (role request) with a "hold your side key now" rehearsal that fires the real summon. (5) Notifications + mic. (6) Calibrate ripple origin. (7) Three starter Actions offered as toggles (Morning brief, Check inbox, Portfolio check). Skippable steps show in Health.

**F2 Summon, ask by voice, agent works, result.**
1. Side key long-press → `VoiceInteractionSession` asks the service to summon (`RunSource.ASSISTANT`).
2. Service takes one screenshot; Prism Ripple plays from the side key; the ripple front wipes in the blurred backdrop; Chat panel Bubble-Rises to Compact with chips.
3. User holds mic, speaks; transcript sends with the screen chip.
4. THINKING: glow shimmer; the plan appears as a task-list card in chat.
5. First screen tool → `enterPhoneMode()`: Slipaway (panel collapses into the Pill, backdrop unblurs). Glow switches to ACTING.
6. Pill ticks `2 of 5 · Opening Gmail`; ghost-touch rings show each tap; the glow "blinks" on each screenshot.
7. `finish` → Victory Lap on the glow, Result tray Soft-Lands. Reply returns to chat; Done removes all windows.

**F3 Scheduled/background Action.** Alarm fires → foreground service starts with the Working notification. Tools-only Actions run immediately under constraints. Actions that need the screen: if the phone is unlocked and idle, show a 5 s countdown pill `Starting Check inbox · Cancel`; if locked or in use, post "Ready: Check inbox" (Run now / Skip) and auto-run at next unlock if still within the grace window. On finish: Results notification; linked Applet receives new data; run stored as `ROUTINE_RUN`. Summoning during a background run shows it as a running chip at the top of Chat; tap opens its live task list.

**F4 Needs-user handoff.** Agent hits a login → `ask(HANDOFF)`. Glow turns amber and breathes; haptic double-tap; Needs-action tray Nudges in; after 2 s it shrinks to the Done bar. If the overlay is not showing, the Needs-you notification fires. User logs in, taps Done → glow returns to ACTING, pill resumes. No answer in 3 minutes → run parks as "Needs you" in History and can be resumed from there. Risky CONFIRM works the same but stays as a tray with the detail block.

**F5 Continue an old chat.** History → search "flights" → tap row → Chat opens with transcript, collapsed task lists, a "Continue" chip and a fresh "This screen" chip. A parked run shows **Resume from task 4**.

**F6 Applet from a stock check, saved to an Action.**
1. "How's my portfolio doing?" → agent uses `Archon.data`-equivalent tools and Python in the background; no phone mode needed.
2. Agent calls `make_applet` (Aurora theme, chart with type and range switchers). The applet card Blooms into the chat, live.
3. Under it, Proposal chips: **Keep applet**, **Save as Action "Portfolio check"**, **Schedule weekdays 9:00**.
4. Tapping Save as Action opens a pre-filled Action editor bubble (instructions distilled from the chat, applet linked, background = true). Save.
5. From then on: the Action appears on the Shelf; each run pushes data to the applet; the applet's Refresh runs the Action.

**F7 Edit an Action's prompt.** Settings → Actions → row → Instructions editor → edit → **Test run** (runs now, result in a tray above the editor) → Save. Shortcut: long-press the Action on the Shelf.

**F8 Rule for a specific app.** Three entry points: (a) Settings → Memory & rules → Add → Rule → scope App → pick WhatsApp → text. (b) In chat: "In WhatsApp never send without showing me the draft" → agent emits a Rule proposal → Confirm. (c) While the agent is in an app, Task list card → "Add rule for Gmail". Rules apply whenever that package is opened during any run.

## 5. Agent behaviour model

### 5.1 Planning
- Trivial questions answer directly with no plan. Anything with 2+ steps calls `set_plan` first (3–8 tasks, imperative, under 5 words each). Plans may be revised; revised tasks animate in place.
- Mode is chosen per tool: tools-only work stays in chat (or background); the first `needsScreen` tool triggers phone mode. The agent prefers tools (web search, HTTP, intents) over driving apps when equivalent, because it is faster and cheaper.
- Screen reading is tree-first; screenshots only when the tree is insufficient or vision is needed.

### 5.2 Confirmation
- **Always confirm** (policy "Risky only", default): send/post/submit to other people, pay/purchase/transfer, delete, change account or system settings, install, grant permissions, anything in an "Ask first" app.
- Never automated, always HANDOFF: passwords, payment credentials, captchas, biometric prompts.
- CONFIRM shows exact detail (who, what, how much). "Always allow in this Action" stores an Action-scoped rule; it never applies to payments.
- Blocked apps: the agent will not open them and says so.

### 5.3 Memory and rules
- **Retrieval**: every run gets all enabled Global items (pinned first, capped), Action-scoped items when a Routine runs, and App-scoped items injected at the moment that package comes to the foreground. Applied items are listed in the task list card.
- **Learning**: the agent proposes via `propose_memory` when it sees a stable preference, a correction ("no, the work account"), or a repeated instruction. Stopping or correcting a run triggers the prompt "Remember this for Gmail?". In mode *Suggest* nothing is active until confirmed; unconfirmed proposals wait in Settings → Suggested for 14 days. Mode *Auto-save facts* activates FACT items only; RULEs always need confirmation.
- **Recipes**: after a successful Action run, the engine stores a compact recipe (apps opened, plan titles, key element labels). Next run it is given as a hint, cutting steps and tokens. Recipe is discarded after 2 failed runs.

### 5.4 Proposals (single approval primitive)
A Proposal is a small card/chip the AI attaches to a message or result: `MEMORY`, `RULE`, `ACTION`, `SCHEDULE`, `APPLET_KEEP`, `APPLET_UPDATE`. States: pending → accepted / dismissed. Accept on simple types is one tap (with Undo snackbar); ACTION opens the pre-filled editor bubble. Applets made in chat are *drafts* (kept with the conversation) until "Keep applet" promotes them to the library. Every completed multi-step run also shows a static **Save as Action** button in the message menu, whether or not the AI proposed it.

### 5.5 Local dev environment (agent tools, no screen needed)
`web_search`, `fetch_page` (readable markdown), `http_request`, `run_python` (Pyodide in one shared headless WebView, started lazily), `run_js`, `files_*` on the Workspace (per-conversation folder plus a shared folder; visible in Settings), `stock_quote` / `stock_history` / `news` (same sources as `Archon.data`), `make_applet` / `update_applet`, `propose_*`, `ask_user`, `hand_to_user`, `set_plan`, `finish`. Chat renders tool work as collapsed one-line steps under the active task.

## 6. Visual language and motion

### 6.1 Look
- **Glass on dark**: panels are near-black glass (`#0B0C10` at 72% over the blurred snapshot), 1 dp inner highlight, 28 dp corners (pill fully round), soft 24 dp shadow. Light scheme: milk glass at 80%.
- **Backdrop**: one static screenshot, blurred (radius 24 dp on API 31+; downscaled box blur on API 30), 30% dark scrim, slight 1.04 scale for depth.
- **Spectrum**: the brand is a moving rainbow gradient (violet `#7C5CFF` → blue `#3BA7FF` → mint `#2EE6A6` → amber `#FFC247` → rose `#FF5C8A`). Used only for the glow, ripple, state dot, send button and focus rings. Text is white/grey; one accent per screen.
- **Type, full colour tokens, shapes, icon**: see section 11 (Brand & visual identity), which is normative for all surfaces.

### 6.2 Prism Ripple (summon)
- Origin: side key location (`summonOriginSide`, `summonOriginY`; default right edge, 34% from top). QS tile / launcher / accessibility button originate from bottom-centre.
- A chromatic ring (band about 96 dp, hue rotating along the ring, refraction-style distortion of the snapshot inside the band on API 33+ via shader; plain gradient ring below) expands from radius 0 to the far corner in **620 ms**, ease-out-expo. The backdrop blur is revealed *behind the ring front*. A second faint ring follows 90 ms later.
- At 180 ms the Chat panel starts Bubble Rise. At 620 ms the ring dissolves into the edge glow (handoff, 200 ms).
- Haptic: sharp tick at 0 ms, soft thud when the panel settles.

### 6.3 Edge glow by state

| State | Glow | Pill dot | Haptic |
|---|---|---|---|
| Chat idle | None (focus ring on composer only) | — | — |
| THINKING | Thin (6 dp) spectrum band, slow drift (one lap / 6 s), soft shimmer travelling the edges | Pulsing spectrum dot | — |
| ACTING | Fuller band (10–14 dp, `glowIntensity`), one lap / 3 s, a brighter comet runs toward the edge nearest each agent touch; dips to 20% for 120 ms on each screenshot ("blink") | Spinning arc | Optional light tick per task completed |
| WAITING_USER | Amber `#FFB020`, breathing 0.4↔1.0 every 2.4 s, static hue | Amber dot, steady | Double tap once |
| PAUSED | Band frozen, desaturated 60% | Pause glyph | Tick |
| ERROR | Rose `#FF4D6A` flash ×2 (160 ms each) then 3 s hold, fade | Cross | Buzz (long-short) |
| DONE | Victory Lap: one fast full-spectrum lap (900 ms) then bloom-fade (400 ms) | Check morph | Success (rising two-tap) |

### 6.4 Named animations

| Name | Where | Spec |
|---|---|---|
| **Bubble Rise** | Chat panel enter | From below, scale 0.92→1, spring damping 0.62 / stiffness 380 (about 6% overshoot) |
| **Slipaway** | Chat → phone mode | Panel squashes (scaleY 0.96, 60 ms), shrinks along an arc into the pill position (320 ms, ease-in-back); backdrop blur→0 and scrim→0 in 260 ms; windows removed at end |
| **Droplet** | Pill appear | Scale 0→1.12→1, damping 0.45; dot ignites last |
| **Ticker Roll** | Pill text change | Old line rolls up/out, new rolls in, 180 ms; numbers flip individually; pill width springs (damping 0.7) |
| **Unfurl** | Pill → task list | Container transform, corners 999→28 dp, damping 0.7 / stiffness 300; rows stagger 30 ms with 8 dp rise |
| **Check Pop** | Task done | Ring draws to check (220 ms), scale 1→1.25→1, row text dims |
| **Soft Landing** | Result tray | Rises with 8% overshoot, damping 0.6; content fades up 80 ms later |
| **Nudge** | Needs-action tray | Rises, then wobbles ±3° twice (damping 0.35), amber rim pulse |
| **Return** | Tray/pill → chat | Reverse Slipaway: pill inflates into panel, blur ramps in 240 ms |
| **Bubble Pop / Deflate** | Modals, menus, editor bubbles | In: scale 0.6→1, damping 0.5 from the touch point. Out: scale→0.85 + fade, 160 ms |
| **Jelly** | Drag (pill, rows, floating applet), overscroll | Element stretches up to 8% along velocity, settles with damping 0.4 |
| **Gummy Switch** | Toggles, segmented controls | Thumb stretches 1.3× wide in transit, snaps |
| **Bloom** | Applet/Proposal card appears in chat | Clip circle expands from centre + scale 0.9→1, 380 ms |
| **Squish** | Delete/archive | Row compresses vertically to 0 with a slight horizontal bulge, 220 ms |
| **Ghost Touch** | Agent tap/swipe | Spectrum ring 24→56 dp, fade 250 ms; swipes draw a fading trail |
| **Side slides** | History (left), Settings (right) | Panel content parallax-slides 320 ms, spring damping 0.8; back gesture reverses |

Press feedback everywhere: scale 0.96 on down, spring back (damping 0.5) on up.

### 6.5 Reduce motion and haptics
- Reduce motion (our setting or system animator scale 0): ripple becomes a 150 ms fade; all springs become 150 ms crossfades; glow becomes a static 2 dp colour-coded line (no drift, no blink); Ghost Touch remains as a static dot.
- Haptics use predefined primitives only; all off with `haptics = false`. Never vibrate in background runs.

## 7. Applet UI library — "Archon Kit"

Applets are a single HTML body; the host injects the kit (CSS + JS, versioned), the chosen theme, and the `Archon` bridge. Applets are sandboxed: no direct network (everything through `Archon.fetch` with a per-applet domain allowlist the user approves on first use), no navigation, no access to other applets' state.

### 7.1 Themes (switchable live; tokens only, same markup)

| Theme | Personality |
|---|---|
| **Aurora** (default) | Dark glass, spectrum accents, soft glows; matches Archon |
| **Paper** | Warm off-white, serif headings, ink lines, editorial calm |
| **Terminal** | Black, mono type, phosphor green/amber, scanline hint, typed-in text |
| **Bubblegum** | Pastel candy, fat rounded shapes, extra-bouncy springs |
| **Swiss** | Stark white/black, grid, one red accent, sharp corners, fast linear motion |
| **Neon Grid** | Synthwave magenta/cyan on indigo, outlined cards, glow strokes |
| **Clay** | Soft 3D clay surfaces, inner shadows, squashy presses |

Each theme defines colour tokens, radius, font pair, shadow style, chart palette, and a **motion personality** (default spring preset and stagger).

### 7.2 Components (custom elements, `ak-` prefix)

| Group | Components |
|---|---|
| Layout | `ak-app` (root, padding, scroll), `ak-stack`, `ak-row`, `ak-grid`, `ak-card`, `ak-section`, `ak-tabs`, `ak-carousel`, `ak-sheet`, `ak-divider`, `ak-spacer` |
| Display | `ak-title`, `ak-text`, `ak-stat` (big number, delta, sparkline), `ak-badge`, `ak-chip`, `ak-list` / `ak-item`, `ak-table` (sortable), `ak-avatar`, `ak-icon` (built-in set), `ak-image`, `ak-progress` (bar/ring), `ak-gauge`, `ak-timeline`, `ak-news` (headline list from `Archon.data.news`), `ak-empty`, `ak-skeleton` |
| Input | `ak-button`, `ak-segment`, `ak-toggle`, `ak-slider`, `ak-stepper`, `ak-input`, `ak-select`, `ak-checklist`, `ak-date`, `ak-search` |
| Data | `ak-chart` (types: line, area, bar, candle, pie/donut, scatter, heat; attributes `types="line,area,candle"` and `ranges="1D,1W,1M,1Y,5Y"` auto-render switchers and morph between views; crosshair scrub with haptic ticks; pinch zoom), `ak-spark`, `ak-ticker` (symbol tape), `ak-compare` (multi-series normalised) |
| Utility | `ak-timer` / `ak-countdown`, `ak-clock`, `ak-map-lite` (static map image), `ak-markdown`, `ak-ask` (prompt box wired to `Archon.ask`), `ak-refresh` (pull/press to refresh via linked Action) |

Data binding: any component accepts `bind="state.path"`; `ak-chart source="stock:AAPL"` or `source="state.series"` loads and reloads on range change by itself.

### 7.3 Animation primitives
- Entrance attribute `in="pop | rise | jelly | blur | flip | draw | type"` with `delay` and parent `stagger`.
- Springs: `Archon.anim.spring(el, props, preset)`; presets `gentle`, `snappy`, `bouncy`, `jelly`, `heavy`.
- `Archon.anim.timeline()` for sequences; `Archon.anim.flip(container)` auto-animates layout changes; `countTo` for numbers; `morph` between chart types; `ak-swap` for cross-view transitions; effects `confetti`, `pulse`, `shake`, `shimmer`, `glow`.
- All motion honours reduce-motion automatically and pauses when the applet is not visible.

### 7.4 Bridge API surface

| Call | Purpose |
|---|---|
| `Archon.fetch(url, opts)` | HTTP through native proxy (no CORS), allowlisted domains, cached per `ttl` |
| `Archon.data.quote(symbols)`, `.history(symbol, range)`, `.news(query, opts)`, `.search(query)` | Built-in stock, news, and web search data |
| `Archon.state.get / set / watch` | Persistent JSON state per applet |
| `Archon.input` and `Archon.on("data", fn)` | Latest payload pushed by the linked Action's run |
| `Archon.refresh()` | Run the linked Action (or re-fetch) and resolve with new data |
| `Archon.ask(prompt, {json})` | One-shot AI call (background model), optional JSON-shaped answer; rate-limited |
| `Archon.run(prompt or actionId)` | Start an agent run (always shows a confirm bubble) |
| `Archon.ui.toast / haptic / resize / fullscreen / theme` | Host UI helpers |
| `Archon.open(url)`, `Archon.copy(text)`, `Archon.share(text)` | Leave-the-applet helpers |
| `Archon.meta` | Applet id, theme, size, kit version, visibility events |

### 7.5 Authoring guide (given to the model verbatim with `make_applet`)

> **Building Archon applets.** Return only the HTML body. The kit, theme and `Archon` bridge are already loaded; do not add libraries, external scripts, fonts or `<style>` resets.
> 1. Start with `<ak-app theme="aurora">`. Themes: aurora, paper, terminal, bubblegum, swiss, neon, clay. Pick one that fits the content; never hard-code colours — use tokens `var(--ak-bg)`, `--ak-surface`, `--ak-text`, `--ak-muted`, `--ak-accent`, `--ak-good`, `--ak-bad`.
> 2. Compose from `ak-` components; write custom HTML only when no component fits. Layout with `ak-stack`, `ak-row`, `ak-grid`; put content in `ak-card`.
> 3. Charts: `<ak-chart source="stock:NVDA" types="line,area,candle" ranges="1D,1W,1M,1Y">` gives type and range switching for free. For your own numbers set `source="state.series"` and store `[{t, v}]`.
> 4. Data: never use `fetch` or `XMLHttpRequest`; use `Archon.fetch`, `Archon.data.*`. Data from the Action that owns this applet arrives in `Archon.input` and via `Archon.on("data")`. Always render a sensible view from `Archon.input` or saved state first, then refresh.
> 5. Keep user choices (selected range, tab, symbols) in `Archon.state` so the applet reopens as it was left.
> 6. Motion: add `in="rise"` (or pop, jelly, blur, draw) to top-level blocks and `stagger` on their parent. Use `Archon.anim.spring` for interactions. No CSS keyframe loops that run forever.
> 7. Size: design for 360 dp wide, variable height; call `Archon.ui.resize()` after content changes. It must also look right full-screen.
> 8. Show `ak-skeleton` while loading and `ak-empty` on failure with a retry button. Never show raw errors.
> 9. Use `ak-refresh` when an Action is linked. Use `Archon.ask` sparingly (user-triggered only).
> 10. Under 300 lines. To change an existing applet, call `update_applet` with a patch, not a rewrite.

## 8. Battery and performance rules

1. Idle = zero windows, zero animations, zero timers. The service only filters accessibility events while a run is active.
2. Backdrop is a single static blurred bitmap (half resolution); never live blur. Re-capture only on summon and on Return.
3. Glow: one shader/canvas pass on a hardware layer; 60 fps only during transitions (under 1 s), 30 fps in ACTING, 15 fps in THINKING/WAITING; stops entirely when the screen is off or the glow window is not visible.
4. Pill and notification update only on state change; notification at most 1/s.
5. Tree-first perception; screenshots on demand, downscaled; respect the platform screenshot rate limit; hide pill and dim glow for the capture frame so they never pollute what the model sees.
6. Keep prompt prefix stable for provider caching; only the latest tree/screenshot is kept in full.
7. WebViews are lazy. Pyodide WebView is created on first `run_python` and destroyed after 60 s idle. Inline applets render live only while on screen; off-screen ones show their thumbnail. Max 2 floating applets.
8. Scheduled Actions use inexact alarms and constraints (Wi-Fi, charging, battery floor default 20%); background runs use the background model; no schedule shorter than 15 minutes.
9. Context chips and Shelf are computed locally; no model call on summon until the user sends.
10. Summon budget: first frame of ripple within 80 ms of the key event; panel interactive within 400 ms. Speech recogniser and Compose content are pre-warmed only when the service connects, not kept hot.
11. History uses the lightweight index; messages load per conversation; search index is built incrementally.

## 9. Data model changes

### `Models.kt`

| Type | Add / change | Meaning |
|---|---|---|
| `Folder` | `color: Int?`, `collapsed: Boolean` | Folder dot colour; collapsed state in History |
| `ConversationMeta` | `status: ConversationStatus` (IDLE, RUNNING, NEEDS_USER, FAILED) | History badges, resume |
| | `originPackage`, `originLabel` | App on screen when started (row icon, context) |
| | `source: RunSource` | How it started |
| | `unread: Boolean` | Background result not yet seen |
| | `appletIds: List<String>`, `savedRoutineId: String?` | Glyphs; "already saved as Action" |
| | `provider`, `model`, `thinking` (nullable) | Per-conversation model choice |
| `ChatMessage` | `thinking: String?` | Collapsed reasoning summary |
| | `proposals: List<Proposal>` | Proposal cards on this message |
| | `quickReplies: List<String>` | Follow-up chips in tray/chat |
| | `appliedMemoryIds: List<String>` | "Applied rules" chip |
| | `prompt: SavedPrompt?` (kind, message, detail, options) replacing bare `needsUser` | Parked runs can be resumed with full prompt |
| | `contextPackage: String?`, `durationMs`, `inputTokens`, `outputTokens`, `costUsd` | Context and usage display |
| `TaskStep` | `appPackage: String?`, `startedAt`, `endedAt` | App icon and timing in task list |
| `ActionLog` | `taskId: String?`, `appPackage: String?` | Group steps under tasks |
| New `Proposal` | `id`, `type` (MEMORY, RULE, ACTION, SCHEDULE, APPLET_KEEP, APPLET_UPDATE), `title`, `payloadJson`, `status` (PENDING, ACCEPTED, DISMISSED), `resultId` | Unified approval primitive |
| `Memory` | `status: MemoryStatus` (ACTIVE, SUGGESTED) | Suggested inbox vs live |
| | `pinned: Boolean` | Always included |
| | `sourceConversationId`, `updatedAt`, `lastUsedAt`, `useCount` | Provenance, pruning, ranking |
| `Schedule` | `wifiOnly`, `chargingOnly`, `minBattery: Int`, `graceMinutes: Int`, `nextRunAt: Long?` | Constraints; unlock grace window; list display |
| `Routine` | `description: String` | One-line summary on Shelf/list |
| | `inputs: List<RoutineInput>` (key, label, default, options) | Variables asked at run time |
| | `contextApps: List<String>` | Packages where it is suggested as a chip |
| | `notifyMode` (ALWAYS, ON_CHANGE, SILENT) replacing `notifyResult` | Notification policy |
| | `confirmPolicy` (INHERIT, ALWAYS, RISKY, NEVER), `allowedConfirms: List<String>` | Per-action autonomy and "always allow" grants |
| | `provider`, `model`, `thinking` (nullable) | Model override |
| | `recipe: String?`, `recipeFailCount: Int` | Learned hint from last good run |
| | `sourceConversationId`, `runCount`, `lastStatus`, `lastDurationMs`, `lastResultHash` | Provenance, stats, ON_CHANGE detection |
| | `showOnShelf: Boolean` (can alias `pinned`) | Shelf membership |
| `Applet` | `theme: String`, `kitVersion: Int` | Kit theme and compatibility |
| | `draft: Boolean` | Not yet kept in library |
| | `availableToAi: Boolean` | AI may reuse/show it |
| | `inputJson: String`, `inputUpdatedAt: Long?` | Last payload pushed by its Action (separate from `stateJson`) |
| | `allowedDomains: List<String>`, `canAsk`, `canRun` | Permissions |
| | `versions: List<AppletVersion>` (html, at, note; keep 5) | Undo / version history |
| | `thumbnailPath: String?`, `sourceConversationId`, `lastOpenedAt` | Grid, provenance |
| | `floatX`, `floatY`, `floatW`, `floatH` (nullable) | Floating window placement |

### `Settings.kt`

| Field | Meaning |
|---|---|
| `backgroundProvider`, `backgroundModel` | Cheap model for scheduled runs, titles, `Archon.ask` |
| `confirmPolicy` (ALWAYS, RISKY, NEVER) replacing `confirmRisky` | Global confirmation level |
| `appPolicies: Map<String, AppPolicy>` (ALLOWED, ASK, BLOCKED) | Per-package policy |
| `memoryLearning` (OFF, SUGGEST, AUTO_FACTS) | Learning mode |
| `attachScreenOnSummon`, `contextChips` | Screen chip default; suggestions on/off |
| `pauseOnTouch` | Pause run when the user touches the screen |
| `summonOriginSide` (LEFT, RIGHT, BOTTOM), `summonOriginY: Float`, `ripple: Boolean` | Ripple origin and toggle |
| `accent: String`, `pillX`, `pillY` | Palette; remembered pill position |
| `appletTheme: String` | Default kit theme |
| `pythonEnabled`, `maxRunCostUsd: Float?` | Tool toggle; spend cap |
| `routineMinBattery`, `routineWifiOnly`, `quietHoursStart`, `quietHoursEnd` | Global schedule limits |
| `historyRetentionDays: Int?` | Auto-clean |
| `ProviderConfig.favorites: List<String>`, `ProviderConfig.thinking: ThinkingLevel?` | Model favourites; per-provider thinking |
| Secrets (in `SecretStore`, not here) | Search-engine keys alongside provider keys |

### `AgentContracts.kt`

| Type | Add / change | Meaning |
|---|---|---|
| `AgentPhase` | `PAUSED` | User paused or touched the screen |
| `UiMode` | `TRAY` | Result/needs-action tray is the visible surface |
| `RunSource` | `QS_TILE`, `A11Y_BUTTON`, `LAUNCHER`, `SCHEDULE` (keep `ROUTINE` for manual runs) | Ripple origin, analytics, notification rules |
| `UserPrompt` | `detail: String?`, `risk` (LOW, HIGH), `secret: Boolean`, `rememberable: Boolean`, `timeoutMs: Long?` | Confirm detail block, masked input / no screen reading, "always allow", parking |
| `AgentUiState` | `source`, `startedAt`, `currentPackage`, `currentAppLabel`, `paused`, `proposals`, `quickReplies`, `appliedMemoryIds`, `lastTouch: Offset?` | Everything the pill, task list, tray and glow need |
| `ScreenHost` | `beginCapture()` / `endCapture()` | Hide pill, dim glow around screenshots |
| | `showGhostTouch(x, y, kind)` | Ghost Touch feedback |
| | `summon(source)` | Ripple + backdrop + chat |
| | `showCountdown(routineId, seconds)` | Scheduled screen-run countdown pill |
| | `showApplet(id, mode)` (INLINE, FULL, FLOAT) | Applet surfaces |
| `ToolOutput` | `proposals: List<Proposal>`, `quickReplies` | Tools surface approvals |
| `Tool` | `risk(args): Risk` (NONE, CONFIRM, HANDOFF), `backgroundSafe: Boolean` | Engine-enforced confirmation; schedulable without screen |
| `ToolContext` | `source`, `originPackage`, `screenAvailable`, `workspaceDir`, `propose(p)`, `pushAppletInput(id, json)`, `backgroundAsk(...)` (cheap model variant of `quickAsk`) | Run context for tools |
| Engine API | `pause()`, `resume()`, `stop()`, `resumeParked(conversationId)` | Pill, notification and History controls |

## 10. Build order

**CORE 1 — the spine**
1. Models & keys, Model sheet, thinking levels, Health checklist, first-run setup.
2. Summon paths (assistant role, QS tile, accessibility button, launcher), static blurred backdrop, Chat panel with text + voice, screen chip.
3. Agent loop with task list, phone mode (Slipaway, Pill, Task list card, Ghost Touch, capture blink), Result tray, Needs-action tray, confirmation policy, pause/stop.
4. Edge glow states + Prism Ripple (with fallback) + reduce motion + haptics.
5. History (index, search, folders, pin, rename, move, archive, delete, continue, parked-run resume).

**CORE 2 — the Loop**
6. Memory & rules (scopes, injection, Suggested inbox, correction → rule prompt).
7. Proposal cards; Save as Action; Action editor; Shelf; schedules with constraints; Working/Results/Needs-you notifications; countdown pill.
8. Dev tools: search, fetch, HTTP, JS, Python, Workspace.
9. Archon Kit v1 (Aurora, Paper, Terminal, Bubblegum; layout, display, input, `ak-chart` with type/range switching, springs and entrances), bridge, inline + full-screen applets, Applets settings, Action ↔ Applet data push and Refresh, Edit with AI.
10. Context chips; named animation set; Settings remaining sections.

**LATER**
- Floating applets; remaining themes (Swiss, Neon Grid, Clay); applet export/import; kit gallery.
- Recipes upgraded to deterministic replay; pause-on-touch if not reliable in CORE.
- **Teach by demonstration**: record accessibility events while the user performs a task; the AI writes the Action.
- **Watchers**: condition-based Actions ("tell me if NVDA drops 5%"), app-open and location triggers.
- Home-screen widget showing an applet snapshot (tap opens the live applet); share-sheet target ("Ask Archon about this"); wake word; multi-Action chains; cross-device sync.

## 11. Brand & visual identity

### 11.1 Concept
- **Name story.** An *archon* was the magistrate a Greek city entrusted to act on its behalf for a term. That is the product: you stay sovereign, Archon acts for you, visibly and accountably. "Arch" also names the mark (an arch, a doorway over your screen).
- **Tagline.** "Hold. Ask. Done." Secondary line for store/onboarding: "Your phone, handled."
- **Personality.** A calm steward with a spark: competent, brief, quietly playful. Dark and still at rest; luminous only when it is doing something for you.
- **One rule that makes the brand:** *the spectrum means the AI is alive.* Rainbow colour appears only where the agent is present or acting (ripple, glow, state dot, send, ghost touch, running rows). Everything else is ink, glass and one violet accent. Never use the spectrum as decoration.
- **Voice for UI copy.** Present tense, first person singular, 2–6 words where possible, no exclamation marks, no apologies, no "AI" jargon. Say what and where: "Opening Gmail", "Need you to log in", "Done. 3 unread from Maya." Errors state cause and the next step: "Lost connection. Retry?" Confirmations name the consequence: "Send to Maya?" not "Are you sure?". Buttons are verbs: Do it, Don't, Stop, Keep, Save as Action.

### 11.2 App icon — "the Arch and the Pill"
The mark is a capital A built from two product elements: an **arch** (the doorway/overlay) and a **pill** (the task pill) as its crossbar.

Adaptive icon, 108 × 108 dp canvas, all key geometry inside the 66 dp safe circle (centre 54, 54):
- **Background layer**: solid ink `#0B0C10` with a radial gradient centred at (54, 62), radius 60: `#1B1640` at 0 → `#0B0C10` at 1.
- **Foreground layer**:
  - *Arch*: one open path, stroke 9 dp, round caps and joins, no fill. Start (35, 76) → straight up to (35, 52) → semicircular arc of radius 19 over the top through (54, 33) to (73, 52) → straight down to (73, 76). Stroke paint: linear gradient left to right along x 35→73 with stops violet `#7C5CFF` 0, blue `#3BA7FF` 0.28, mint `#2EE6A6` 0.52, amber `#FFC247` 0.76, rose `#FF5C8A` 1.
  - *Pill*: rounded rectangle 18 × 7 dp, corner radius 3.5, centred at (54, 64), fill `#FFFFFF`. It floats inside the arch without touching the legs (6 dp gap each side).
  - Optional soft glow: the arch path repeated beneath at stroke 15 dp, 18% alpha, same gradient.
- **Monochrome layer** (themed icons): the same arch and pill as a single-colour shape, no gradient, no glow.
- **Notification / status-bar icon**: 24 dp, white on transparent: arch stroke 2.25 dp from (6, 19) up to (6, 12), arc radius 6 over (12, 6), down to (18, 19); pill 6 × 2.5 dp centred at (12, 15). While a run is active, use an animated variant only where the platform allows; otherwise static.
- **QS tile glyph**: the notification glyph. Tile label "Archon", subtitle "Tap to ask"; active state while a run is in progress with subtitle = pill text.
- **In-app animated mark**: the arch line-draws from left foot to right foot (420 ms) with the gradient sweeping, then the pill Droplets in. Used for onboarding, splash-less cold start of `HomeActivity`, and as the loader (pill bounces gently under the arch).
- **Wordmark**: "archon" lowercase in Bricolage Grotesque ExtraBold, tracking −2%, white or ink; never gradient-filled.

### 11.3 Typography (all OFL, bundle as variable fonts; verify licence files at import)

| Role | Face | Weights | Used for |
|---|---|---|---|
| Display | **Bricolage Grotesque** | 600, 800 | Wordmark, onboarding headlines, sheet titles (22–28 sp), big numbers in results, empty-state lines |
| UI | **Figtree** | 400, 500, 600 | Everything else: chat text 15 sp, pill 13 sp/500, buttons 14 sp/600, labels 12 sp/500 |
| Mono | **JetBrains Mono** | 400, 500 | Code, tool logs, step lines under tasks, counters in the pill ("3 of 8") for stable width, API key fields |

Rules: sentence case everywhere; no all-caps except 11 sp section overlines with +8% tracking; line height 1.35 for body; numbers that change use tabular figures (fall back to mono digits if the UI face lacks them).

### 11.4 Colour system

| Token | Dark (default) | Light | Use |
|---|---|---|---|
| `ink` (background) | `#0B0C10` | `#F6F5F2` | Activity background, opaque fallbacks |
| `glass` | `#12131A` at 72% | `#FFFFFF` at 80% | Panels, trays over the blurred backdrop |
| `glassRaised` | `#1B1D27` at 82% | `#FFFFFF` at 92% | Cards, bubbles, menus on glass |
| `pillSurface` | `#0B0C10` at 88% | `#14151C` at 88% (pill stays dark in both) | Pill, Done bar, ghost labels |
| `hairline` | `#FFFFFF` at 10% | `#0B0C10` at 10% | 1 dp borders, dividers |
| `textPrimary` / `textSecondary` / `textMuted` | `#F4F4F7` / `#B5B7C4` / `#7C7F90` | `#14151C` / `#4B4E5C` / `#868999` | Text |
| `accent` | `#8B6CFF` | `#6A48F2` | The single non-spectrum accent: links, selected states, toggles |
| `userBubble` | `#2A2550` | `#E8E2FF` | User messages |
| `good` / `warn` / `bad` | `#2EE6A6` / `#FFB020` / `#FF4D6A` | `#0FA877` / `#C97F00` / `#D92B4B` | Done, waiting-for-you, error (same hues as glow states) |
| `spectrum` | violet `#7C5CFF`, blue `#3BA7FF`, mint `#2EE6A6`, amber `#FFC247`, rose `#FF5C8A` | same, drawn at 90% | AI-alive elements only |

Alternate accent palettes (Settings → Look): Violet (default), Ocean, Ember, Mono. They change `accent` and `userBubble` only; the spectrum is fixed because it is the brand.

### 11.5 Material, shape, elevation, icons
- **Glass recipe**: blurred snapshot → 30% scrim → glass fill → 1 dp top inner highlight (white 14% fading to 0 down the first 24 dp) → hairline border → faint static noise (2% alpha tile) to stop banding. No live blur, ever.
- **Arch shape language**: every sheet and tray has *arched shoulders* — top corners 32 dp, bottom corners 20 dp (bottom-anchored sheets: bottom corners 0). Cards 20 dp, chips and the pill fully round, inputs 16 dp. The arch + pill pairing recurs: the sheet drag handle *is* a small pill under the sheet's arch; the composer is a pill; selected tab indicators are pills.
- **Elevation is light, not shadow**: on dark, raised things get brighter glass and a 1 dp highlight; active AI things get a spectrum rim (1.5 dp gradient stroke + 12 dp outer glow at 25%). Shadows only in light scheme (y 8, blur 24, ink 12%).
- **Iconography**: custom-feeling outline set at 24 dp, 1.75 dp stroke, round caps, terminals slightly open (an unclosed gap of about 2 dp in closed shapes, echoing the open arch). Filled variant only for selected state. Use a rounded open-licence set (for example Phosphor or Lucide) as the base and redraw the dozen brand-critical glyphs (history, settings, mic, send, stop, pause, action, applet, memory, rule, key, screen chip).
- **Motif / illustration**: no characters or mascots. Empty states are single-line arch drawings (one continuous 1.75 dp stroke with a spectrum gradient at 60%) that line-draw on appear: an arch over a clock (no scheduled actions), over a grid (no applets), over a folder (empty folder), over a thread (no history).

### 11.6 Signature UI ideas (all plain Compose: Canvas, graphicsLayer, spring, AGSL on API 33+ with gradient fallback)
- **Chat**: assistant text sits directly on glass with no bubble (the assistant *is* the surface); user messages are violet pills aligned right. The send button is a spectrum disc that does a quarter-turn hue rotation on send. While streaming, a 2 dp spectrum caret leads the text.
- **Composer as the pill**: when the run enters phone mode, the composer itself is what detaches and flies up to become the task pill (Slipaway), and it lands back as the composer on Return. One object, two jobs — it explains the UI without words.
- **Pill**: ink capsule with a spectrum hairline that travels its perimeter at the glow's speed; state dot at the left is a tiny arch that draws/undraws as a spinner.
- **Task list card**: tasks hang from a thin vertical spectrum thread; completed part of the thread is lit, the rest is hairline. The running node pulses.
- **Result tray**: arched shoulders, a lit thread across the top edge that fills left to right during Victory Lap. Needs-action tray is the same shape with an amber rim and a slightly smaller arch, so it reads as "the same object, asking".
- **History**: rows are flat on glass, separated by hairlines; a running conversation shows a live spectrum thread on its left edge, needs-you shows amber, failed shows rose. Folders are arched tabs that open with Unfurl. Pinned items sit in a horizontally scrolling row of small arched cards.
- **Settings**: each section opens with a Display-face title and a one-line plain-language summary of its current state ("Asking before sends, payments and deletes"). Provider cards show a small lit dot in the provider's own hue when a key tests OK. Action and Applet editors are bubbles that Bubble Pop from the tapped row.
- **Onboarding**: one continuous scene instead of pages: the arch draws itself, each completed step lights another segment of the spectrum along the arch, and the pill drops in when setup is complete. The assistant-role step ends with a real summon rehearsal.
- **Notifications**: small icon = arch glyph; accent colour `#8B6CFF`; Working notification title uses the pill's exact text so pill and shade always match; Needs-you uses amber accent; result notifications lead with the answer, never with "Archon finished".
- **Ripple and glow tie-in**: the ripple is the arch "opening" from the side key; its ring dissolves into the edge glow, which is the same spectrum laid around the screen; when work ends the glow drains into the tray's top thread. The colour is always one continuous thing travelling through the UI, never several unrelated effects.

### 11.7 Applet themes and the brand
- **Aurora** is the brand theme (same tokens as section 11.4, Figtree + Bricolage, arch shoulders, spectrum rim on focus). It is the default so applets feel native in chat.
- The others deliberately *extend* the brand rather than match it, so an applet can have its own character, but all share four invariants supplied by the host and not overridable: the applet card's outer frame (arched shoulders, hairline, host header), the spectrum focus ring and refresh indicator, the arch-and-pill loader, and the kit's spring feel on press.
- Font pairs per theme (bundled once, shared by all applets): Aurora and Bubblegum use Bricolage + Figtree; Paper uses a serif display (for example Fraunces, OFL) + Figtree; Terminal uses JetBrains Mono throughout; Swiss uses Figtree only at heavy weights; Neon Grid uses Bricolage at 800 with outlined numerals; Clay uses Figtree at rounded-feeling medium weights.
