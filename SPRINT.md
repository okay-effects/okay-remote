# SPRINT (okay-remote: working from the phone)

Decided 2026-12-09 (the owner chose all four). Order: 1, 2, 3, 4. Each item ends with its tests and a line in
specs/remote.md. Rules: commit+push each step; the phone only names things (no addresses); every action by the policy.

## 1. A live session, enough to work from the phone
- [x] Session screen: Again (the last words sent again; 2026-12-09); the busy/ready state was already in the head.
- [x] New task: the project and agent of the last session offered first (2026-12-09). [ ] from a project card.
- [ ] Voice input: the browser's speech recognition fills the Next field (web page only; the iOS app has its own).
- [ ] Spec: "Done when" a task is sent, watched, approved, and read back from the phone alone.

## 2. Be told
- [x] Alerts as data (2026-12-09, core Alerts + Remote.watchOnce; the daemon reads every 10 s): `alerts.json` rules over the Monitor's samples (swap_used_gb > 6 for 60 s, pressure critical,
      model unloaded, no tokens for 5 min while running) and over sessions (waiting for you, finished, stopped).
- [x] Delivered by the Telegram path that exists (the rule's own text only). NOTE: no chat is linked on this Mac yet — link on the page, Phone.
- [~] The Monitor screen shows what fires now (live events); the history list is not shown yet.

## 3. Agents and the model, together
- [x] The Monitor's "what runs now" row names the session behind a request: x-okay-session (Claude Code custom header, opencode provider headers) → the gateway's client `opencode@<id>` → the page shows project and task (2026-12-09; okay-mlx 381fa0a, live after the next gateway update; okay-agent not yet).
      Context held per session: not yet.
      gateway sees = the session id), with tokens a second and the context it holds.
- [x] Per session: Hold (the next heavy request waits), Priority (the waiters' order), Stop — actions by the policy (2026-12-09; okay-mlx a2e33fc, live after the gateway update). [ ] Switch model.
- [ ] okay-mlx side: the client label in /admin/status (check what exists first).

## 4. okay-loop from the phone
- [x] A Loop screen (2026-12-09): the board and cost as the command says them, per project.
- [x] Start / stop the loop — acts decided by the policy. [ ] park a task, the night report.
- [x] Review a task's branch: Branches, Diff, Merge (an action that asks; a conflict is undone) — 2026-12-09.

## Decided later (2026-12-09)
- Night report: the Loop screen's Night button shows the tail of ~/.okay-loop/night.log (read-only; `loop.night`).
  FINDING: the night launchd job `io.github.okay-effects.okay-loop-night` is DISABLED (launchctl print-disabled) and its
  log of 2026-12-08 is the JVM option error `--sun-misc-unsafe-memory-access=allow` (its PATH has no sdkman java). Not
  changed: the owner disabled it. Fix when it is wanted: put ~/.sdkman/candidates/java/current/bin first in its PATH.
- Voice input: not built — the phone keyboard's own dictation fills the Next field (a page part for it would add nothing).
- Switch model of a session: not built — a session's model is its agent's; New starts one on another model.

## UX pass (2026-12-09)
- [x] A screen opens at its top (the page kept the scroll of the one before; Dom `follow` pulled the Monitor to its bottom as
      samples came): `follow` off in okay-ui's Dom, a session followed by the page itself (web Main.follow).
- [x] New: what the agents go through said once, not thirty lines. Sessions: what needs you or goes on first, the stopped
      few, "Show N older". Monitor: names for people (Mem free, GB), no -0.00. Loop: only projects that have a LOOP.md.
- [ ] Phone: the QR code is the first thing on an already paired phone; Telegram first, the code folded.
- [x] Checks (2027-01-02): every check run on this machine, mine and every session's, by name, with how far and what came of it.
- [ ] Bottom bar: nine places at 12 px, "Sessions" is tight; fewer or smaller.
