# Designer C — review of A, B, C

Judged on best-looking + best UX + buildable in Compose by a small team. I voted against my own proposal wherever another was stronger. The three converged heavily (overlay-first, arch mark, ripple from the side key settling into the glow, Figtree, squircles, Keep/Proposal loop), so most votes are about which version is sharper.

## 1. Scores and votes

| Area | A | B | C | Vote | Why |
|---|---|---|---|---|---|
| Brand concept & name story | 8 | 9 | 8 | **B** | Arc + dot is one system that explains icon, glow, pill, send button and ghost touch. Add A's magistrate story and A's rule "spectrum means the AI is alive". My soap-film rims break that rule. |
| Tagline | 9 | 8 | 8 | **A** | "Hold. Ask. Done." is the flow in three words. "Handled" is softer; mine ("Let go") is ambiguous. Keep "Your phone, handled." as secondary. |
| App icon | 9 | 6 | 7 | **A** | Arch + pill reads as a letter A and contains the product's signature element. B's three rainbow arcs risk reading as Wi-Fi/rainbow at 48 dp. Mine is asymmetric and reads as "n." |
| Fonts | 8 | 9 | 7 | **B** | Bricolage + Figtree + Martian Mono; "counters mono, sentences sans" is a real lockup. Fraunces (mine) belongs only in the Paper applet theme. |
| Colour system | 9 | 8 | 8 | **A** | Most complete tokens, pill stays dark in both schemes, one violet accent, optional accent palettes. |
| Shape / glass / elevation | 9 | 8 | 7 | **A** | Arched shoulders (32 top / 20 bottom) are distinctive and free to build; noise tile stops banding. Take B's "glass only on overlay surfaces". |
| Summon ripple + edge glow | 9 | 9 | 8 | **B** | Best state table: amber pools behind the tray, glow drains into the tray, 0 fps when waiting. Must add A's blur wiping in behind the ring front. |
| Overlay chat UX | 9 | 8 | 8 | **A** | Three detents, local context chips with no model call, removable "This screen" thumbnail chip, per-conversation model chip. |
| Pill + task list | 8 | 9 | 9 | **B** | Hop before tapping under the pill, step-budget arc, mono counter. Add my Nudge field and A's Ticker Roll + "Applied: 2 rules" chip. |
| Trays | 8 | 8 | 9 | **C** | Three variants incl. Stuck, verb buttons, "Not watching" during handoff, receipt line. Add B's quoted preview + Edit, A's quick replies and Done bar. |
| History | 9 | 8 | 9 | **A** | Most complete management (filters, status badges, multi-select bar, folder menu). Add my Unfinished section and "This app" filter. |
| Settings / IA | 8 | 9 | 7 | **B** | Hub *is* Settings: five tabs (Actions, Applets, Mind, Models, System) satisfies the brief literally. Add A's Health checklist and one-line state summaries. |
| Memory & rules | 8 | 9 | 8 | **B** | Hard/soft rules, Learned chip with Undo, third identical confirm proposes pre-approval. Add A's Suggested inbox and my Trails. |
| Actions model | 9 | 9 | 7 | **A** | Inputs, constraints, grace window, countdown pill, notify-on-change, recipe hint. Take B's prompt version history and `ifBusy`. |
| Promotion loop | 9 | 9 | 8 | **A** | One Proposal primitive with drafts and a static "Save as Action" fallback. Enforce B's "at most one proposal per result". |
| Trust & safety | 8 | 9 | 9 | **B** | Risk tiers, Ask-first/Off-limits apps, password-field redaction, receipts; payments never pre-approvable. |
| Applet UI kit | 9 | 9 | 7 | **A** | `ak-chart types= ranges= source="stock:AAPL"` gives switchers for free — least code for the model to get wrong. Action → applet data push, host-owned frame, patch updates. Take B's `Arc.store` + `persist` and `hosts` attribute. My first-line-comment manifest is hacky. |
| Motion language | 8 | 9 | 8 | **B** | Four named spring tokens (Jelly / Bounce / Snap / Drift) are a system the team can actually apply; A's and my lists are catalogues. Keep A's composer-becomes-pill Slipaway (all three had it). |
| Battery / perf | 8 | 9 | 8 | **B** | Window-scoped screenshots on API 34+, event-driven waits, 50 ms stream coalescing, Pyodide downloaded on first use. |

**Tally: A 9 · B 9 · C 1.** Recommendation: B's identity system and trust/motion/perf rules, wearing A's icon, colour tokens, arched shapes, chat sheet, history, Proposal loop and kit.

## 2. Must-steal list

- **A:** "spectrum = AI is alive" rule; blur revealed behind the ripple front; local context chips; Health checklist with fix buttons; 5 s countdown pill before a scheduled screen run; grace window for run-at-unlock; `Archon.input` data push from Action to Applet; applet drafts until kept; host-owned applet frame; onboarding as one scene where each step lights a segment of the arch; background model.
- **B:** key-prefix provider auto-detect on paste; Bead Hop; step-budget arc; sharp status-bar "porthole" in the blurred backdrop; hard vs soft rules; Learned chip with Undo; password-field redaction; prompt version history with AI rewrite shown as a diff; `in:gmail` search; summon during a run opens that run and typing steers it.
- **C:** Nudge field in the task list; "Not watching" label in handoff; Stuck tray; long-press-to-stop with a filling ring (no accidental stops); Unfinished section + "This app" filter in History; app-scoped Trails (A's recipes are per-Action only), visible and auto-expiring; Context chip opening an App Card (policy + rules for the app underneath); applet crash → "let Archon fix it"; the pill's bead row reused in notification and history rows.

## 3. Cut, defer, or engineering risk

**Real Android risks (decide before building)**
1. **Pause-on-touch.** The glow window is not touchable, so we cannot see user touches directly. The only cheap signal is outside-touch events on the pill window, and the agent's own injected gestures look the same. Needs a prototype; ship explicit Pause first, as A hedged.
2. **Snapshot vs. ripple timing.** "Capture before any window attaches" and "first ripple frame in 80 ms" conflict, since a screenshot takes roughly 100–300 ms. Start a plain ring immediately and add blur/refraction when the bitmap lands; on API 34+ capture the app window only.
3. **WebView inside an accessibility overlay.** No Activity context: native `<select>` popups, text-selection toolbars, file choosers and some dialogs fail or crash. The kit must draw its own select/date/sheet components (all three kits do) and block native ones. Floating applets (A) multiply this risk — LATER.
4. **Background starts.** Exact alarms are denied by default on Android 14+, and `dataSync` foreground services are time-limited on 15. Use inexact/windowed alarms (A) and consider running the loop inside the already-bound accessibility service with a plain ongoing notification.
5. **Screenshot rate limit** on the accessibility API: the loop must be tree-first by design, not by preference.
6. **Side key.** On Samsung and some Pixels the user must also remap the side key to the assistant; this needs onboarding copy and the Health checklist.
7. **IME in a focusable overlay.** Insets must be handled by hand; three detents plus keyboard needs early testing.

**Cut or move to LATER**
- Metaball Split/Merge and gooey dock (mine, B's): replace with staggered Pop.
- Screen refraction/displacement under the ripple: API 33+ garnish only, never a dependency.
- B's concurrent two-lane runs: CORE is one run plus a queue; quiet-lane concurrency later.
- B's tree diffing: high bug surface; keep "collapse old observations" only.
- Android 16 Live Update: nice-to-have behind a version check.
- My per-surface iridescent rims, Jelly-scroll skew, and Fraunces as the brand face: cut.
- B's two-finger-tap multi-select: undiscoverable; use long-press.
- Seven kit themes: ship four (Aurora, Paper, Terminal, plus one playful — Clay or Bubblegum).
- Bundling Pyodide in the APK (A, mine): download on first use (B).
- Auto-saving anything personal: follow A ("suggest, never silently learn"). Only non-personal Trails/recipes auto-save, visibly, with expiry.
- Deterministic recipe replay, teach-by-demonstration, watchers, home-screen widgets: LATER, as all three agree.
