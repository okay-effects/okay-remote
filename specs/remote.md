# okay-remote (spec)

Your coding agents, on your machine, from your phone. A daemon on the machine runs the agent — Claude Code, with
Claude or with a local model through rozum — in your projects; a page on the phone (a PWA) starts a task, shows the
run as a conversation, and answers what the policy asks. Every action of the agent is decided by an okay-guard policy
before it is done.

## Why

Claude Code's own remote needs claude.ai and Anthropic's servers; a local model behind `ANTHROPIC_BASE_URL` cannot use
it. okay-remote needs neither: the agent and the model are the machine's, the page is ours.

## The parts

```text
phone (PWA) ──HTTP+SSE──▶ the daemon (JVM) ──spawns──▶ claude -p (stream-json), in a project
                               ▲                         │  (or: rozum launch --model … -- claude …)
                               └── PreToolUse hook ◀─────┘  every tool call, decided by the policy
```

- **The daemon** (`daemon/`, `okay-remote.jar`): the projects, the sessions, the policy, the page. The remote's logic is
  programs over its effects (`core/World`: `Files`, `Processes`, `Pages`, okay-scala's `Clock`, `Random`, `Log`,
  `Async`), run on the JVM by ports over okay-guard's `JvmOs` (`OnJvm`), in tests by `MemoryWorld`. Binds 127.0.0.1;
  `--lan` binds every address so a phone on the same network (or Tailscale) reaches it. A token on every request; the
  page keeps it.
- **A session**: one `claude -p --input-format stream-json --output-format stream-json --verbose` process in the
  project's directory, kept while the session is open: a follow-up is one more line to it. Its lines become **steps**
  (`core/Steps`): what the agent says, each tool call, its result, the end of a turn (time, cost). Steps are kept in
  `~/.okay-remote/sessions/<id>.jsonl`, so a page opened later sees the whole run. `--resume <claude's session id>`
  carries a session over a restart of the daemon.
- **The model**: Claude (`--model opus|sonnet|haiku`), or a local one: `rozum launch --offline --model <spec> --
  claude …` (rozum's gateway, its sandbox); or okay-llm's gateway (`okay-mlx serve 8090`): the models New offers its `/v1/models` (by curl, the
  one loaded first, none when it does not answer), one in memory at a time — `--model <repo>`, the gateway loading it:
  `rozum launch --gateway-url http://127.0.0.1:8090 -- claude …` (rozum's sandbox, its network that port), Claude Code
  told `ANTHROPIC_BASE_URL` — without rozum, `claude …` so told, unjailed. `--permission-mode default` keeps rozum
  from adding `--dangerously-skip-permissions`; the hook decides either way.
- **The policy**: Claude Code's `PreToolUse` hook (given with `--settings`, matcher `*`) posts each tool call to the
  daemon (`/hook/<session>`), which decides it by an okay-guard policy (okay-policy, the language of okay-guard):
  `allow` → the call goes; `deny` → it does not, the agent told why; `ask` → the phone is asked, the hook waits
  for the answer (10 minutes, then no). The call's arguments are the tool's input, and `cwd`, the project's directory.
  The policy is `~/.okay-remote/policy.policy`, editable in the page; a default ships (`core/Defaults`).
- **The page** (`web/`, an okay-ui program, like okay-guard's studio): Projects → a session as a conversation (your
  words, the agent's, tool cards with the decision's mark, a card waiting for you with Approve and Refuse), a box for
  the next words, Stop. New: the project, the model, the task. Policy: its text. Installable (manifest, service
  worker), phone first.

## Anywhere: the relay (2026-10-28)

The phone reaches the daemon from any network, with no port open on the machine and nothing readable on the way:

```text
phone (the page, from the relay) ──wss──▶ Relay (Cloudflare Worker + a Durable Object per room, memory only)
                                                    ▲
                     the daemon ──wss (out, it dials)──┘      every frame AES-256-GCM, end to end
```

- **Pairing**: the daemon makes a secret S (32 random bytes, `~/.okay-remote/relay.json`, 0600). Its local page
  (127.0.0.1 only) shows a QR code of `<relay>/#s=<S>`: the fragment never leaves the phone. The page keeps S in the
  browser. `--pair-again` makes a new S: every paired phone is out.
- **Derived** (okay-serverless's sealed rooms, `okay-serverless-relay`, its `Pairing` under the label `okay-remote`):
  `enc = SHA-256("okay-remote/enc:" ‖ S)` the AES key; `auth = hex SHA-256("okay-remote/auth:" ‖ S)`; `room = hex
  SHA-256(auth)`. The daemon dials `/r/<room>/host`, a phone `/r/<room>/guest`, each `?auth=<auth>`; the room
  (okay-serverless's `Rooms`) lets in only an `auth` whose SHA-256 is its name. The relay never has `enc`: it passes
  frames it cannot read, keeps nothing (no storage; the sockets' roles in their attachments), one daemon per room (the
  newest), any number of phones, frames at most 2 MB.
- **A frame**: `base64url(iv ‖ AES-GCM(enc, iv, json, aad "okay-remote/1"))`; the JSON says who sent it (`from`),
  when (`t`, ms) and a nonce (`n`). A frame from the wrong side, older than 5 minutes, or seen before, is dropped —
  no reflection, no replay. Kinds: phone → `hello`, `act {id, body}`; daemon → `answer {id, ok, body}`, `event
  {name, data}`.
- The page is the same program: its `Live` over a transport — HTTP+SSE on the machine (the token), or the relay
  (the secret). The hosted relay is `https://okay-remote.okay-effects.workers.dev`; anyone can deploy their own
  (`relay/`, `--relay <url>`).

## Safety, in layers

1. **The policy decides every tool call** (the hook; fail closed). It is the boundary for every model. The decision
   is okay-guard's own program (`Judging`, specs/services.md there): each call an okay-guard `Action` (the tool its
   operation, the agent's kind its service, its input and `cwd` its arguments), decided by the policy, a person asked
   through okay-guard's `Human` (the phone), the policy told of an approval (its state changes then), each step a
   journal entry.
2. **The sandbox** (rozum's Seatbelt jail, macOS): writes only in the project and the toolchains' caches, secrets
   unreadable, network loopback only. Local models always run in it. Claude runs in it when rozum is there and
   `~/.okay-remote/claude-token` holds a token from `claude setup-token` (the jail keeps the keychain closed, so
   Claude's own login cannot be read in it); network then full (Claude's API), writes still confined.
3. **The way in**: 127.0.0.1 and a token (Host and Origin checked, constant-time compare); or the relay, end to end
   encrypted, the room's auth checked by the relay, the frames by the daemon.
4. **The record**: okay-guard's audit journal, `~/.okay-remote/journal/<day>.jsonl` — one record an action: what the
   agent asked, the decision with its proof, the person's verdict, the result — chained by SHA-256, each policy kept
   by its hash; and every step of every session, chained too. `okay-remote verify` checks both; okay-guard's own
   `okay-guard journal --home ~/.okay-remote [--verify|--csv]` reads the journal.

## Any agent: ACP (2026-10-28)

Besides Claude Code by its hook, a session may run any agent that speaks ACP (the Agent Client Protocol: JSON-RPC over
the agent's stdin and stdout) — by okay-guard's ACP adapter (`okay-guard-acp`, its `AcpClient`; okay-remote gives it a
`Host` and turns its `Event`s into steps). The daemon is the client and says it reads and writes the files and runs the
terminals; so `fs/write_text_file` (`Write`), `fs/read_text_file` (`Read`) and `terminal/create` (`Bash`) are done here,
after the gate — the same policy, by Claude Code's tool names — and the commands run in rozum's jail where there is one.
What the agent does itself it may ask first (`session/request_permission`): the gate answers by the call's kind
(`execute` → `Bash`, `edit` → `Edit`, `fetch` → `WebFetch`, …), and what was allowed so is not asked again when it comes
to be done. Each agent is started in the approval mode that asks (never its own auto-approval: a model judging). Its
updates become the steps; `session/load` goes on with a session where the agent can.

Tried end to end (`scripts/e2e/agents.js "<label>"`, a phone's screen, 2026-10-28):

| agent | how | result |
|---|---|---|
| Claude Code (ACP) | `@zed-industries/claude-code-acp` | ✓ file through the client, command through the client's terminal, asked and approved |
| Qwen Code | `qwen --acp --approval-mode default` (here on a local model through rozum) | ✓ file through the client; its shell asked through `request_permission`, approved |
| Codex | `@zed-industries/codex-acp` 0.16.0 | ✗ the adapter does not know this Codex's models ("unknown variant `max`"): Internal error. Next: Codex's own `app-server` |
| opencode | `opencode acp` — on okay-llm's gateway: New offers `opencode · <model> (okay-mlx)` for each model the gateway lists, the agent started with `OPENCODE_CONFIG_CONTENT` (the okay-mlx provider and that model: no config of its own needed) | see e2e agents.js |
| okay-agent | `okay-agent acp` (okay-effects/okay-agent) — on okay-llm's gateway: New offers `okay-agent · <model> (okay-mlx)` for each model the gateway lists, started with `OKAY_AGENT_MODEL` and `OKAY_AGENT_URL`; its files read and written through the client, its commands (a shell line, `git_commit` too) run by the client's terminal, so the gate weighs each; an MCP tool that may change something asked through `request_permission` | ✓ 2026-11-02 on Qwen3.6-35B (okay-mlx): file through the client, the command through its terminal, asked on the phone and approved, the answer 42 |
| Gemini CLI, Goose | `--experimental-acp`, `goose acp` | not installed here: not tried |

Found on the way: with its own approval mode `auto`, Qwen Code ran a command itself, asking no one — so the approval
mode is the daemon's to set, per agent. When the daemon stops, every process it started stops with it.

## What came before: rules over history (2026-11-02)

Each call is judged with its session's history (okay-guard's `History`: the session's calls from its steps — a call,
its decision, its result — each ok, failed, refused or running; the call the focus). The default policy reads it:
a command after three failed in a row is asked ("three commands failed in a row"), a push with no passing test since
the last edit says so. A policy of the owner's may use the facts of history too (okay-guard's specs/policy.md).

`okay-remote audit [session]` — the audit, `extend` over each session's history: every call decided again by the
policy now, with the calls before it as they ended; each line the word then (its steps' last: allow, approved,
refused…), the verdict now, the tool, what it was given, how it ended, why — `≠` where the policy now decides
otherwise (an approved or refused call was an ask). Read only, as `verify`. Seen on this machine's sessions: 110 calls,
none decided otherwise by the policy of today.

## The agent's words as they come (2026-11-02)

An ACP agent's message chunks (okay-guard's `Event.Saying`: the text so far) are told the pages as `typing`
(ten a second at most) and NOT kept: the page shows them in a bubble ending " …", replaced by the agent's next step
(its words whole, kept as `Said`, or a call). Through the relay too. Checked: agents.js on okay-agent — the bubble
changed 12 times in one task.

## Every session an AG-UI agent (2026-11-02)

`POST /agui?t=<token>` (or the token in `x-okay-token`): AG-UI 1.0's RunAgentInput, answered with the run's events
as SSE (okay-llm's `AgUi`, shared with okay-agent) — any AG-UI client (CopilotKit, its terminal and mobile clients)
a front end of any session, whatever agent it runs (Claude Code, opencode, okay-agent, any ACP agent).

- A new thread: a new session — `forwardedProps.project` (a project under the roots) and `.model` (an entry of New;
  none: the first), the last user message its task. The thread's next runs: the last user message said to it.
- The session's steps as events: its words a text message, a call TOOL_CALL_START/ARGS/END, its result
  TOOL_CALL_RESULT, the policy's decision CUSTOM `okay.decided`; ended: RUN_FINISHED (not ok: its reason a text
  first); stopped: RUN_ERROR. The stream closed with the run.
- A call waiting for the phone: the run ends with an interrupt (`outcome: interrupt`, id = the call, reason
  `approval`, payload `{approved, reason?}`); the next run's `resume` is its verdict — the phone may answer it too.
- Refused (RUN_ERROR, closed): no user message; a new thread with no project; what the session refuses (busy).
- The agent's words as they come (an ACP agent's chunks: okay-guard's `Event.Saying`): one message, each new piece
  (TEXT_MESSAGE_CONTENT), its rest and its end when its words come whole — not sent twice.
- From a browser's page on another origin: CORS — the preflight (`OPTIONS /agui`) answered with no token, any
  origin; the run itself needs the token (the token is the secret).
- Checked: `scripts/e2e/agui.mjs` — AG-UI's own client (it verifies the stream) on okay-agent with Qwen3.6-35B: the
  command asked by an interrupt, resumed, the file, the answer 42 (2026-11-02).


## Watching a machine: Monitor (2026-12-09)

The phone also shows how the machine and its model server are doing — live charts and a table of numbers — through
the same way in (the token on the machine, the sealed relay anywhere). The first source is okay-mlx's gateway
(`/admin/history`, `/admin/status`: the LLM's tokens a second, requests, MLX's memory; the machine's CPU, GPU, memory,
swap, page-outs, load); nothing in okay-remote knows okay-mlx's shapes.

- **A source** is a name and a loopback address in `~/.okay-remote/monitors.json`:
  `{"sources": [{"name": "okay-mlx", "base": "http://127.0.0.1:8090", "history": "/admin/history",
  "status": "/admin/status", "actions": {"cancel": "/admin/cancel", "unload": "/admin/unload"}}]}`; with no file, that
  one ships as the default. `base` must be a loopback address (127.0.0.1, ::1, localhost): a file that says otherwise
  is refused whole. The phone names a source and never an address, so the daemon fetches only what its own file lists
  (no request forgery through the page).
- **Reads**: three acts — `monitor.list` (the sources and what each offers), `monitor.history {source, since}`
  (the source's `history` with `?since=<ms>`, the JSON as is), `monitor.status {source}`. Read-only, answered like
  any act (`answer {id, ok, body}`), body at most 2 MB, a source that does not answer in 5 s is an error in the
  answer, not a hang. The page polls `monitor.history` every three seconds with the last `at` it has and keeps what
  arrives; the daemon keeps nothing (the source is the history).
- **Actions**: `monitor.do {source, name}` for a name in the source's `actions` (a POST, empty body, `force` never).
  Each is an okay-guard `Action` — service `monitor`, operation `monitor_<name>`, arguments the source — decided by the
  same policy as a tool call, and journalled like one. Reads are not judged (they change nothing); the shipped default
  policy ends in `default ask`, so Cancel and Unload wait for Approve on the phone (the same card, under the session
  `monitor`; the act answers `waiting` at once, and the pages are told `monitor` — ok, text — when the post is made); a
  policy may allow them (`call monitor_cancel(source: Text)`, `allow monitor_cancel`). Nothing else
  of the source is reachable: no other path, no other method.
- **The page**: a Monitor screen beside Projects and Policy — what runs now (a request, its prefill progress and
  tokens a second), charts of CPU and GPU, memory, swap, the LLM, a window of 5 minutes, 15 minutes or
  an hour, and a table (now, min, average, max over the window). The numbers are the source's samples as they come
  (`at` in ms, then named values); a chart is a list of named series, and the page owns no names: the charts it
  shows are the ones the source's entry in `monitors.json` lists (`"charts": [{"title": "CPU", "unit": "%", "series":
  ["cpu_user", "cpu_sys"]}]`, `"peaks": true` for a smooth curve through the highest samples (`Peaks`), the last peak told beside the value now, the table's numbers as they came; carried by `monitor.list`; okay-mlx's ship in the default), so another source needs no
  page change. Charts and the table are okay-ui parts
  (a chart: its series' points, one `Part`; the okay-ui spec, "Series"), so the page, the native iPhone app and a
  terminal show them with the same program.
- **Safety**: reads reveal what a process listing would (the machine's load, the model's name, a client's name);
  they pass the same layers (token or sealed relay), nothing is cached by the relay. An action is never one tap on
  its own: the policy asks. A source's error text is shown, never run.
- **Done when**: a phone paired through the relay shows the okay-mlx charts live, within 6 s of the machine's numbers;
  Cancel from the phone waits for Approve and, approved, stops the running requests; a monitors.json with a non-loopback
  `base` is refused; `core` tests cover the three reads and the action's decision on a fake source
  (`scripts/e2e/relay.js` adds one real read through the relay).

## Telegram: told when something waits (2026-10-28)

The phone is told — with the page closed — when a call waits for a decision, and when a turn is done, by a Telegram
bot of the relay. What is told is only that, and the project's name: never a command, a path, a word of the agent.
The decisions stay in the page (in the browser, or the same page as the bot's Mini App), sealed end to end.

- **Linking by a code** (the way the page offers; no message to the bot needed, so a bot something else reads by
  polling — rozum's — stays so): the person gives their chat id (the page offers the one this machine's rozum talks
  to); the daemon asks the room (`ctl:verify <chat>`); the bot sends that chat a six-digit code — an HMAC of the room,
  the chat and the ten minutes, by the relay's secret, nothing kept; typed on the page (`ctl:confirm <chat> <code>`),
  it binds the chat (`ctl:bound <chat> <sig> code`, then as below). A chat the bot cannot write to is said so.
- **Linking a chat**: on the machine's page, Phone → Telegram → a link `t.me/<bot>?start=<code>`. The daemon asks
  its room (`ctl:link`, a plain control line only the host may send, never passed to the phones); the room answers
  `ctl:code <code>`, a token signed by the relay (okay-serverless's `Tokens`: the room, ten minutes). Telegram's
  `/start <code>` comes to the relay's webhook (`/tg`, Telegram's secret header checked), which finds the room by the
  token and binds the chat: the room tells the daemon `ctl:bound <chat> <sig> <code>`, `sig` an HMAC of the room and
  the chat by the relay's secret. The daemon takes it only for the code it asked for, once (`ctl:refused` else), says
  `ctl:linked` (the bot then tells the chat), keeps the chat and `sig` (relay.json), and dials again with them in its
  request (`?chat=&sig=`): the room tags the host with the chat only for a valid `sig`. The relay keeps nothing, and
  no daemon can bind a chat that did not ask.
- **Telling**: the daemon sends `ctl:notify {"text"}` — at most one a minute per session and kind; with the line down,
  the newest is held — and the room sends it to the bound chat (okay-serverless's `Telegram` effect, by the Bot API)
  with a button that opens the page (a Mini App). A chat that blocked the bot is unbound (`ctl:unbound`). Unlink on
  the page forgets the chat (the daemon dials again without it).
- **The Mini App**: the page itself, from the relay. Paired once by pasting the pairing link (Phone → Copy the
  pairing link on a paired page): the secret goes by the clipboard, never through Telegram.
- The relay is an okay-serverless app (`relay/`: `Front`, `Rooms` with okay-remote's `Steward`), a Worker on
  Cloudflare. Its secrets: `TG_TOKEN` (the bot's), `TG_SECRET` (the webhook's and the signatures'); `TG_BOT` its name;
  `relay/telegram-setup.sh` sets them and the webhook, the token typed, never shown. No bot: no Telegram on the page.

## Be told of the machine: alerts (2026-12-09)

Rules over a source's samples, as data, in `~/.okay-remote/alerts.json` (none: the defaults — swap above 12 GB for five
minutes, memory pressure critical for two minutes, a request running with no tokens for twenty minutes (a long prefill
is minutes of none)):
`{"rules": [{"name", "source", "series", "op": ">" | "<", "value", "for": seconds, "when": {series, op, value},
"text"}]}`. A rule fires when its condition (and its `when`) has held for `for` without a break, and clears when it
stops. The daemon reads each source's history every ten seconds (since the last sample it saw; the first read only
learns, so what is past does not fire), tells the pages `alert {rule, source, firing, at, text}`, keeps the last fifty
(`monitor.alerts`), and tells Telegram (a minute a rule at most) the rule's own `text` — never a word of the source's.
The Monitor screen shows what fires and has not cleared. A bad file is a warning in the log and no alerts.
`core/src/test/.../AlertsSuite` (the rules) and `MonitorSuite` (`watchOnce`).

**Which session is behind a request** (2026-12-09): okay-remote starts its agents with a header `x-okay-session: <id>` on
their requests to the gateway (Claude Code: `ANTHROPIC_CUSTOM_HEADERS`; opencode: the provider's `headers`; only for
the local gateway, never to a cloud). The gateway tells the client as `product@<id>` (letters, digits, `-`, `_`, at
most 40; else ignored), and the Monitor shows the session's project and task for it.

**Sessions held and given a priority** (2026-12-09): a source with a `session` path (okay-mlx: `/admin/session`) lists its
clients on the Monitor (those that name a session, `product@<id>`: running, waiting for room, held, priority) with
**Hold** / **Resume**, **Priority +/−**, **Stop**: `monitor.session {source, client, op: pause|resume|priority|stop,
value}` — each an action by the policy (`monitor_pause`, …; the default asks: add `allow monitor_priority` to taste), the
source's own path posted a body made here of a few fields. At the gateway: *hold* = the client's next heavy request
waits (no time limit) until released — what runs goes on; *priority* (-9..9) orders the requests waiting for room
(the higher first, the older among equals), it does not preempt; *stop* ends the client's running generations. The card that waits for a
word says whom it is about and what stays as it is ("Stop the requests of …? The model stays loaded, the others go on."):
"Stop okay-mlx" read as switching the model off (2027-01-01).

## The calculators (2026-12-23)

A Calculators screen for what the gateway's **abilities** compute with (okay-weft `specs/abilities.md` §4.1, §4.2):
every calculator, built in or made by a model, its state and how it is used (how often, how it ended, how long, by which
client, by day), and what a person does with it. A source has them when its entry says `calculators` (okay-mlx:
`/admin/calculators`) and `taught`, the folder of what was taught, relative to the home (`.cache/weft/organs`).

- **Reads**: `calc.list {source}`, the source's JSON as it is. `calc.try {source, name, values}`: a made one worked out
  on values; nothing changes and no model runs, so nobody is asked.
- **Actions**, each by the policy (service `calc`, the card on this screen): `calc.make {source, question, answer?}` has
  the model make one (minutes of its work); `calc.do {source, name, op}`: `confirm`, `suspend`, `restore` (used again,
  unconfirmed), `remove` for one that was made, `confirm` for a relation, `on` and `off` for a built-in one.
- **A confirmation is a person's word**, so the gateway takes no request that gives it: any program on the machine could
  send one. The daemon writes it, after Approve, to the file the gateway reads. The card shows the definition and that
  text is what is written: one changed since is another, and waits again. `remove` keeps the file in `removed/`.
- The phone names a calculator the source tells now, and an op of its kind; a path is made here from the name, which is
  letters, digits and hyphens. A policy that allows `calc_confirm` gives the word ahead of time: leave it to ask.
- **Done when**: `MonitorSuite` covers the acts (refused: nothing written); the page's suite, the screen.

## The lessons (2026-12-28)

A Lessons screen (Learn): what the models of a source learned from what went wrong and would tell every later session (okay-mlx
`Lessons`), and a person's word on each. A source has them when its entry says `lessons`, the store's file relative to
the home (okay-mlx: `.config/okay-mlx/lessons.json`); the sheet agents read stands beside it (`lessons.md`).

**Told unasked** (the owner's decision, 2026-12-28): a lesson for any project (`global`), `Active` or `Proposed`, is
told to every agent with nobody asked first; this screen is where a person sees what came and withdraws it. The price:
a model's proposal, moved perhaps by a page of the web, reaches every agent until then. What still waits for a word: a
lesson of one project, one marked for review, and what a proposed one forbids the model to write (`constraints`).

- **Reads**: `lessons.list {source}`: from the file, so with the gateway down too. Each one that is told or waits: id,
  rule, whether it is told whole, what it forbids the model to write (`constraints`), where it came from. Retired ones
  are not shown.
- **Actions**, each by the policy (service `lessons`, the card on this screen): `lessons.do {source, id, op}` —
  `approve` one that waits: every agent, in every project, is told it from its next session on; `retire` any: told no
  more, kept for history.
- **A word given here** is written by the daemon, after Approve, to the store and the sheet. The card shows the
  whole rule and its constraints, and only they are approved: a lesson
  changed while the card waited is left as it is, and said. A policy that allows `lessons_approve` gives the word ahead
  of time: leave it to ask.
- **The learning run** (2026-12-29; okay-mlx `specs/learning-panel.md`): a source whose entry says `learn` (okay-mlx:
  `/admin/learn`) finds mistakes, has the model write lessons, measures them, withdraws those that did not help, now or
  every night. `learn.state {source, after?}` reads it (asked again as it answers while something runs); `learn.do
  {source, op, rule?}`, by the policy (service `learn`), posts one of `report`, `compose`, `measure`, `weed`, `stop`,
  `night_on`, `night_off`, `teach` (a rule of the person's own), in a body made here. A gateway without it says so in
  its place; the lessons are shown all the same.
- The store is replaced whole (`Files.replace`: written beside, moved over): the gateway reads it at each request, and
  half a file read would be all the lessons lost at its next write. What this code does not know of a lesson is kept.
- **Done when**: `MonitorSuite` covers the acts (refused, changed since, not there: nothing written); the page's suite,
  the screen.

## The checks (2027-01-02)

Several sessions work on this machine at once, and each runs checks that last from a minute to an hour: tests, a book's
questions, a comparison of models. A **Checks** screen shows them all, whoever runs them, under names a person
understands: what runs now and how far it is, what waits, what ended, what came of it and what the run before came to.

- **A run is a file**, `~/.okay-remote/checks/<time>-<pid>.json` (`Check`), written whole or not at all. The daemon only
  reads them (`checks.list`, the last 300); there is no service to be up for a check to be written.
- **`okay-remote check "What is checked" -- command …`** runs the command as it is (its output, its exit code) and
  writes the file beside it: `running` with the steps counted (`--of N`, `--step REGEX`), then `passed` or `failed`
  by the exit code. `--measure`: an exit code of 0 says only that it ran, so it is `done`, and its result is for a
  person to judge.
  The result is the tests counted over all suites, if the output counts them as sbt does, else its last line.
  `--tally '^(right|WRONG|none)'` counts the lines by what it finds in them: that result is seen while it runs.
- **`--state …`** tells of one that no command runs here: it waits, is paused, or has ended.
- One that runs writes every 3 s. Silent for a minute, it is shown as cut off, never as passed or still running.
- Shown is the last run of each name in a project; `before` is the result of the run before it. Ended more than two days
  ago: under "older". Nothing is removed by itself.

`CheckSuite`, `CheckRunSuite`, `ChecksSuite`, `scripts/e2e/checks.js`.

## The loop seen live (2027-01-02)

The Loop screen opens on **Live**: what the run in the project does, step by step, as a session's steps are shown — what
the agent was asked, says and thinks, each tool it calls with what it gave, an edit's old and new lines, the loop's own
checks while they run and what they judged, where the task stands. Whoever started the run: this screen, a terminal,
another session, the night.

- **okay-loop writes, the daemon reads.** okay-loop (its specs/concept.md, "Feed") writes a line a step to
  `~/.okay-loop/<project>-<hash>/feed.jsonl`, in the form of `Step`, its first line the run's beginning. What an agent's
  events mean is okay-loop's to know: the daemon and the page know steps.
- `loop.live {project, run, from, after}` answers the steps after the line `from` of the run `run`, the line to ask from
  next, whether a run goes, what it works on, how long it has been silent. Asked first, or of a run that is over: the
  last 400 of the one there is. The page asks again every 2 s while it is looked at (8 s when no run goes), and keeps
  the last thousand.
- **A run goes** when the daemon started it, or `run.json` names a live process that is okay-loop's. Stop works on both:
  one started elsewhere is stopped by `okay-loop stop`. Nothing is stopped before the word of the policy, or yours.
- "The agent finished" is its own word; the checks below it judge.

`LoopSuite`, `scripts/e2e/loop.js`.

## okay-loop from the phone (2026-12-09)

A Loop screen: a project (any under the roots), then what okay-loop says of its board — `loop.status` (`okay-loop status`)
and `loop.cost` — read-only, the project one the daemon lists. **Run the loop** (`loop.run`: `okay-loop run` in the project,
started once) and **Stop the loop** (`loop.stop`) are actions like the Monitor's: okay-guard `Action`s, service `loop`,
operation `loop_run` / `loop_stop`, argument the project, decided by the policy (the default asks; the card waits under
the pseudo-session `loop`); the pages are told `loop {project, state}` when it starts, stops or ends. **Branches**: `loop.branches` (the project's `loop/…` branches, commits ahead of HEAD, last subject), `loop.diff` (a
branch's stat and diff against HEAD, read-only) and **Merge** (`loop.merge`: `git merge --no-ff` of that branch into the
project's checked-out branch) — an action like the others (`loop_merge`, arguments project and branch, the policy asks);
the branch must be one the daemon lists (no other name reaches git); a conflict is undone (`git merge --abort`) and said.
`loop.night`: the tail (4000 characters) of `~/.okay-loop/night.log`, read-only; the Night button.
`LoopSuite`.

## Working with it

- **Always allow**: on a card that waits, a rule made from the call (a command exactly; a file's directory; a tool),
  added to the policy — only if, added, it really allows this call (an `ask` still wins over an `allow`: the page
  says which rule asks).
- **Changes**: a session's project's `git status` and `git diff`, on the phone.

## Later

- Several machines; approving from the Telegram message itself (it would show the command to Telegram).
