# Designer B — review of proposals A, B, C

The three proposals converged heavily (arch mark, spectrum-only-when-alive, ripple settles into edge glow, Shelf, ghost touch, pause on touch, per-app policy, one proposal primitive). That convergence is the real result; the votes below are about whose execution of each shared idea is best. I voted against my own proposal wherever it was weaker.

## 1. Scores and votes

| Area | A | B | C | Vote | Why |
|---|---|---|---|---|---|
| Brand concept & name story | 8 | 8 | 9 | **C** | "Key dot → bloom → arch around the screen: the icon is a diagram of the summon" is the tightest story. Add A's magistrate line ("acts on your behalf, accountably") as the name story. |
| Tagline | 8 | 8.5 | 6.5 | **B** | "Hold. Ask. Handled." A and C already use "Your phone, handled" as their secondary, so this merges all three. C's "Let go" is ambiguous. |
| App icon | 9 | 6 | 7.5 | **A** | Arch + pill reads as a letter A, survives 24dp, and both parts are real product objects. My three arcs read as a Wi-Fi/rainbow glyph. C's off-centre dot unbalances the safe circle. |
| Fonts | 7.5 | 8 | 9 | **C** | Fraunces (SOFT/WONK) + Figtree + Martian Mono. A soft serif is the one choice that makes Archon unlike every other AI app; Bricolage is the expected pick (two of us made it). |
| Colour system | 9 | 7.5 | 8 | **A** | Most complete token table (pill surface, user bubble, light-mode semantic variants, alternate accents). Hues are near-identical across all three. |
| Shape / glass / elevation | 8.5 | 7 | 8.5 | **A** | Arched shoulders (32 top / 20 bottom) are ownable and free to build; noise tile against banding is a real fix. Take C's iridescent rim for "alive" surfaces only. |
| Summon ripple + glow states | 9 | 8.5 | 8.5 | **A** | Best-specified: blur revealed behind the ring front, origin calibrator, PAUSED state, capture blink. |
| Overlay chat UX | 8.5 | 7.5 | 8.5 | **A** | Three detents + screen chip + local context chips is the most usable. Rename the screen chip to C's Eye toggle. |
| Pill + task list | 8 | 8 | 9 | **C** | Bead row, app icon, Nudge field, hold-ring Stop, dodge. |
| Trays | 8.5 | 7.5 | 9 | **C** | Three variants (Result / Your turn / Stuck), verb buttons, "Not watching", receipt line. |
| History | 9 | 7 | 8.5 | **A** | Fullest management set (status badges, filters, swipe, multi-select, folder menus). |
| Settings / IA | 8.5 | 8 | 8.5 | **C** | Quick-settings bubble in the overlay + a real Activity for everything else is the lowest-risk structure. Fill it with A's section contents. |
| Memory & rules | 8 | 8 | 9 | **C** | App Card from the context chip, Trails, token cap + `recall`, explicit precedence. |
| Actions model | 9 | 8 | 8 | **A** | Inputs, constraints, notify-on-change, countdown pill, grace window, background model. |
| Promotion loop | 9 | 8 | 8.5 | **A** | One Proposal primitive, applets as drafts until kept, always-available "Save as Action". Add the B/C limit of one AI suggestion per result. |
| Trust & safety | 8 | 8.5 | 9 | **C** | Engine-enforced Leash, Hands-off apps disable the Eye, verify-after-irreversible, payment class never pre-approvable. |
| Applet UI kit | 8.5 | 8 | 9 | **C** | Broadest catalog, themes with motion personalities, crash capture ("let Archon fix it"), best authoring guide with a worked skeleton. |
| Motion language | 9 | 8 | 8.5 | **A** | Most complete named set with numbers a developer can type in. |
| Battery / perf | 8.5 | 8.5 | 9 | **C** | Zero event types at idle, 60 fps burst only after an agent action, baseline profile, step-budget warning. |

Tally: A 9, C 9, B 1. My honest read: B's contribution is in the must-steal list, not in area wins.

## 2. Must-steal list

**From A**
- Composer *is* the pill: it detaches on Slipaway and lands back on Return.
- `ak-chart types="…" ranges="…"` auto-rendering its own switchers, and `source="stock:AAPL"`. Fewer tokens and fewer AI mistakes than hand-wired bindings.
- `update_applet` as a patch, not a rewrite; host-owned applet frame and loader that themes cannot override.
- Health checklist with fix buttons; one-line current-state summaries under each settings title.
- Quick replies in the result tray; inline Reply and Do it / Don't in notifications.
- Countdown pill before a scheduled screen run ("Starting Check inbox · Cancel").
- Notify "only when changed" (`lastResultHash`).
- Summon budget: first ripple frame within 80 ms, panel interactive within 400 ms.

**From B**
- Key-prefix auto-detect on a single paste field (C has it too): onboarding in one paste.
- Two lanes: quiet-lane work runs concurrently while the screen lane is exclusive and queued.
- Waiting glow pools at the bottom edge behind the tray; Done glow drains into the tray. Light always points at where the user should look.
- Sharp status-bar "porthole" above the blurred backdrop so the clock is never lost.
- `takeScreenshotOfWindow` on API 34+ so captures never contain our overlays, with no blink at all.
- Third identical "Do it" for the same app + verb proposes a pre-approval rule.
- Hard vs soft rules, and TOPIC scope with a "when…" trigger.
- Halo frame tiers ending at 0 fps for waiting/paused; step-budget ring on the pill counter.
- Instruction version history with diffed "Improve with AI".

**From C**
- Nudge field in the task list (mid-run steer at the next turn boundary, no restart).
- "This app" history filter on by default; Unfinished section with one-tap resume.
- Thinking-level bead slider with hollow unsupported stops.
- Beads as the progress motif in pill, notification, history rows and action cards.
- Trails, kept visible and deletable in Memory.
- Applet header-comment manifest (name, emoji, height, refresh, hosts) and `Archon.ask` only on explicit tap with a daily limit.
- `@` for apps and `/` for actions in the composer.
- Battery saver automatically forces the reduce-motion set.

## 3. Cut, defer, or treat as risky

**Engineering risk (decide early with a spike)**
1. **Pause on user touch.** Our glow window is non-touchable, so it sees nothing. Realistic signals: `ACTION_OUTSIDE` on the pill window (`FLAG_WATCH_OUTSIDE_TOUCH`; coordinates are withheld on Android 12+) and a cancelled `dispatchGesture` callback. Our own injected gestures also fire these, so it needs timing-based filtering. All three proposals list it as CORE; A alone hedges. Ship it, but expect false positives and keep the setting.
2. **Hiding overlays for capture.** `takeScreenshot` is asynchronous and rate-limited (about one per second on API 30), so a one-frame alpha blink will not line up reliably and will flicker. Use `takeScreenshotOfWindow` on 34+; on 30–33 hide the pill and accept the thin glow, or crop the border.
3. **WebView inside an accessibility overlay.** Usually works with a themed service context, but IME focus, text selection handles, popups and renderer crashes are all rougher than in an Activity. Prototype inline applets in week one. A's **floating, pinch-resizable applets** multiply this risk: LATER.
4. **Scheduled runs.** Exact alarms need a permission that is denied by default on Android 14+; `dataSync` foreground services are time-limited on Android 15 and hard to start from the background. Host runs from the already-running accessibility service where possible, use `specialUse` or a short-lived service, and default to inexact alarms with a window.
5. **Side-key summon is OEM-dependent** (Samsung needs the side key remapped to the digital assistant; Pixel uses power-hold). Onboarding must detect and explain per device; the ripple origin calibrator from A/C is required, not optional.
6. **Full Settings inside the overlay (A).** Key entry works, but app pickers, file export/import, permission and role intents need an Activity anyway. Keep only a quick-settings bubble in the overlay.

**Cut or move to LATER**
- Metaball Split/Merge and gooey dock (mine and C's): needs blur + threshold on API 31+, pure garnish. Use staggered Pop.
- Refraction/displacement in the ripple: only over the static snapshot, API 33+, optional. Never over live content.
- Animated status-bar icons (A, C): not reliably supported. Static glyph.
- Per-surface seeded iridescent rims everywhere (C): restrict to trays and the pill; a sweep-gradient stroke per list row is wasted overdraw.
- Jelly scroll skew on every list (C): janky on mid-range phones. Overscroll squash only.
- Seven kit themes at launch: ship four (brand default, Paper, Terminal, one playful). Chart types beyond line/area/bar/candle/donut/spark: LATER.
- "Ask every step" autonomy level (C): unusable in practice; three levels are enough.
- Bundling Pyodide in the APK (C): 10 MB+ for a tool many users never trigger. Download on first use.
- Android 16 promoted Live Update (mine): eligibility rules are strict; plain progress notification first.
- Ghost-touch replay, conversation forking, auto-folder suggestions, spend-cap charts: LATER.
- The agent keeps working while the task list is open (C): simpler rule — it keeps working, and the list closes itself if the next target is underneath.

**One conflict to resolve:** A's principle "never silently learn" versus C's silently auto-saved Trails. Proposal: Trails may auto-save because they hold no personal data, but each shows once as a dismissible "Learned a faster path in Uber" chip and is always listed in Memory.
