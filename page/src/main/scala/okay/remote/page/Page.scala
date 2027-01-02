package okay.remote.page

import okay.business.scala3.*
import okay.effects.json.Json
import okay.remote.{Check, J, Peaks, Session, Step}

/**
 * THE PAGE AS AN OKAY-UI PROGRAM: its state a fold of the daemon's events; each state a `Screen` — the sessions, a
 * session as a conversation (your words, the agent's, its tool calls as cards with the policy's mark, a call waiting
 * for you with Approve and Refuse), a new task, the policy. A button pressed is a message; a message the next state
 * and the acts it asks of the daemon (`Live`).
 */
object Page:
  private def live[X, R[_]](asked: Live[X])(using In[Live, R]): X ! R = perform[Live](asked)

  final case class Info(projects: List[String] = Nil, sessions: Vector[Session] = Vector.empty,
    models: List[(String, String)] = Nil, through: Map[String, String] = Map.empty, policy: String = "",
    policyError: String = "",
    addresses: List[String] = Nil, pair: String = "", rozum: Boolean = false, claudeJailed: Boolean = false,
    bot: String = "", linked: Boolean = false, tgSent: Boolean = false, tgProblem: String = "",
    tgSuggest: String = "")

  /** THE MONITOR: the sources the daemon offers, the samples of the one shown (time, named values), what runs now, and
   * the loop that reads them — each answer asks the next read (the history with a wait, the status), so nothing here
   * needs a timer; the loop ends when the screen is left */
  final case class Mon(sources: Vector[Json] = Vector.empty, source: String = "",
    samples: Vector[(Long, Map[String, Double])] = Vector.empty, status: Option[Json] = None,
    looping: Boolean = false, window: Int = 300, poll: Option[Ask] = None, problem: Option[String] = None,
    /** what fired and has not cleared (rule, text) — the alerts told live, specs/remote.md "Be told" */
    firing: Vector[(String, String)] = Vector.empty):
    def current: Option[Json] = sources.find(x => J.str(x, "name").contains(source)).orElse(sources.headOption)
    def last: Long = samples.lastOption.fold(0L)(_._1)

  /** THE CALCULATORS: what the source tells of them, the one opened, which are shown, what the last try gave, the next
   * read when something changed them */
  final case class Calc(said: Option[Json] = None, open: String = "", show: String = "all", tried: String = "",
    poll: Option[Ask] = None)

  /** THE LESSONS: what the source tells of them, the learning run there (or why it is not told), the run whose words
   * are shown, the next reads when something changed them; `turn`: of the loops that read, the last begun goes on */
  final case class Learned(said: Option[List[Json]] = None, runs: Option[Either[String, Json]] = None,
      shown: String = "", poll: List[Ask] = Nil, turn: Int = 0):
    def read(asks: Int => List[Ask]): Learned = copy(turn = turn + 1, poll = asks(turn + 1))

  /** THE CHECKS: what was told of them last; `turn`: of the loops that read, the last begun goes on */
  final case class Checked(all: Option[Vector[Check]] = None, poll: Option[Ask] = None, turn: Int = 0,
    older: Boolean = false)

  /** WHAT THE LOOP'S RUN DOES, step by step: the run shown, the line to ask from, the steps read (`first`: the line of
   * the first of them), what it works on now, and how long it has been silent, ms */
  final case class LiveS(run: Long = 0, next: Int = 0, first: Int = 0, steps: Vector[Step] = Vector.empty,
    now: String = "", quiet: Long = 0, read: Boolean = false)

  /** THE LOOP: the project shown, what okay-loop says of its board (status or cost), whether its run goes */
  final case class LoopS(project: String = "", kind: String = "live", text: String = "", running: Boolean = false,
    asking: Boolean = false, live: LiveS = LiveS(), poll: Option[Ask] = None, turn: Int = 0,
    branches: Vector[(String, Int, String)] = Vector.empty, diff: Option[(String, String)] = None,
    projects: Option[Vector[String]] = None)

  final case class State(info: Info = Info(), place: String = "monitor", open: Option[String] = None,
    steps: Map[String, Vector[Step]] = Map.empty, waiting: Vector[Json] = Vector.empty, live: Option[Boolean] = None,
    problem: Option[String] = None, unfolded: Set[String] = Set.empty, address: String = "", saved: Boolean = false,
    unpaired: Boolean = false, scanner: Boolean = false, changes: Option[(String, String)] = None,
    note: Option[String] = None,
    tgLink: Option[String] = None, typing: Map[String, String] = Map.empty,
    mon: Mon = Mon(),
    older: Boolean = false,
    loop: LoopS = LoopS(), calc: Calc = Calc(), learned: Learned = Learned(), checked: Checked = Checked(),
    acts: Int = 0, pending: Map[String, (State, Either[String, Json]) => State] = Map.empty):
    def session: Option[Session] = open.flatMap(id => info.sessions.find(_.id == id))
    def waitsFor(call: String): Option[Json] = waiting.find(w => J.str(w, "call").contains(call))

  enum Msg:
    case Came(events: List[(String, Json)])
    case Go(place: String)
    case Open(id: String)
    case Start(project: String, model: String, task: String)
    case Say(text: String)
    case Stop
    case Forget
    case Verdict(call: String, approve: Boolean)
    case PolicySave(text: String)
    case Fold(key: String)
    case Tick
    /** a rule made of the call, so that calls like it go at once */
    case Always(call: String)
    case Changes
    case Unpair
    case TelegramLink
    case TelegramVerify(chat: String)
    case TelegramConfirm(code: String)
    case TelegramUnlink
    case CopyPairing
    case Pair(link: String)
    case Scan
    case Window(points: Int)
    case Do(name: String)
    case Sess(client: String, op: String, value: Int)
    case CalcOpen(name: String)
    case CalcShow(which: String)
    case CalcTry(name: String, values: String)
    case CalcDo(name: String, op: String)
    case CalcMake(question: String, answer: String)
    case LessonDo(id: String, op: String)
    case LearnDo(op: String, rule: String)
    case LearnShow(kind: String)
    case LoopPick(project: String)
    case LoopRead(kind: String)
    case LoopLive
    case LoopRun
    case LoopStop
    case LoopBranches
    case LoopNight
    case Older
    case ChecksOlder
    case LoopDiff(branch: String)
    case LoopMerge(branch: String)

  enum Ask:
    case Act(body: Json, after: (State, Either[String, Json]) => State)
    /** the pairing given up here */
    case Forget
    case Copy
    case Paste(link: String)
    case Scan

  // ---- THE PROGRAM

  /** THE PROGRAM, over any row with the screens and the daemon: the page's (with its browser's `Async`), the phone's */
  def main[R[_]](using In[Ui, R], In[Live, R]): Unit ! R =
    for
      events <- live[Events[List[(String, Json)]], R](Live.Listen())
      address <- live[String, R](Live.Address())
      _ <- loop[R](State(address = address), events)
    yield ()

  /** a screen, a message, the next state; an act SENT, not waited for: its answer comes among the events, as
   * `answer`, and is applied then (`pending`) — so the program waits for nothing but the person and the daemon */
  def loop[R[_]](s: State, events: Events[List[(String, Json)]])(using In[Ui, R], In[Live, R]): Unit ! R =
    show[Msg, R](render(s).until(events.map(Msg.Came(_)))).flatMap { m =>
      val (next, asks) = step(s, m)
      asks.foldLeft(pure[State, R](next))((p, ask) => p.flatMap(st => ask match
        case Ask.Act(body, after) =>
          val id = s"a${st.acts + 1}"
          live[Unit, R](Live.Act(id, body)).map(_ => st.copy(acts = st.acts + 1, pending = st.pending + (id -> after)))
        case Ask.Forget => live[Unit, R](Live.Unpair()).map(_ => st)
        case Ask.Copy => live[Boolean, R](Live.CopyPairing()).map(ok => st.copy(note = Some(if ok then "Copied. " +
            "Paste it in okay-remote in Telegram (or another browser) to pair it too." else "Nothing to copy here.")))
        case Ask.Paste(link) => paste[R](st, link)
        case Ask.Scan => live[Option[String], R](Live.Scan()).flatMap {
            case None => pure[State, R](st.copy(problem = Some("No QR code was read.")))
            case Some(link) => paste[R](st, link)
          }))
        .flatMap(loop[R](_, events))
    }

  /** a pairing link given: kept, and the daemon reached by it — a page reloads, a phone goes on */
  private def paste[R[_]](st: State, link: String)(using In[Live, R]): State ! R =
    live[Boolean, R](Live.Pair(link)).map(ok =>
      if ok then st.copy(unpaired = false, live = None, problem = None)
      else st.copy(problem = Some("That is not a pairing link: it has #s= and 43 letters.")))

  private def act(kind: String, fields: (String, Json)*)(after: (State, Either[String, Json]) => State): Ask =
    Ask.Act(Json.Obj(("type" -> Json.Str(kind)) +: fields.toVector), after)
  private def failed(s: State, r: Either[String, Json]): State = r.fold(e => s.copy(problem = Some(e)), _ => s)

  def step(s: State, m: Msg): (State, List[Ask]) = m match
    case Msg.Came(events) =>
      val next = events.foldLeft(s)(came)
      val asks = next.mon.poll.toList ++ next.calc.poll ++ next.learned.poll ++ next.checked.poll ++ next.loop.poll
      val quiet = next.copy(mon = next.mon.copy(poll = None), calc = next.calc.copy(poll = None),
        learned = next.learned.copy(poll = Nil), checked = next.checked.copy(poll = None),
        loop = next.loop.copy(poll = None))
      // the Monitor is the first screen: its reads begin when the daemon is reached
      val start = next.place == "monitor" && !next.mon.looping && next.live.contains(true)
      if !start then (quiet, asks)
      else (quiet.copy(mon = quiet.mon.copy(looping = true, problem = None)), asks :+ act("monitor.list")(listed))
    case Msg.Go("monitor") =>
      val base = s.copy(place = "monitor", problem = None, saved = false, note = None)
      if s.mon.looping then (base, Nil)
      else (base.copy(mon = s.mon.copy(looping = true, problem = None)), List(act("monitor.list")(listed)))
    case Msg.Go("checks") =>
      val turn = s.checked.turn + 1
      (s.copy(place = "checks", problem = None, note = None, checked = s.checked.copy(turn = turn)),
        List(checksList(0, turn)))
    case Msg.ChecksOlder => (s.copy(checked = s.checked.copy(older = !s.checked.older)), Nil)
    case Msg.Go("calculators") => ofSource(s, "calculators")((st, mon) =>
      st.copy(calc = st.calc.copy(poll = Some(calcList(mon)))))
    case Msg.Go("lessons") => ofSource(s, "lessons")((st, mon) =>
      st.copy(learned = st.learned.read(turn => List(lessonsList(mon), learnState(mon, 0, turn)))))
    case Msg.LearnDo(op, rule) => (s.copy(problem = None, note = None), List(monAct("learn.do", s.mon,
        "op" -> Json.Str(op), "rule" -> Json.Str(rule))(asked)))
    case Msg.LearnShow(k) => (s.copy(learned = s.learned.copy(shown = if s.learned.shown == k then "" else k)), Nil)
    case Msg.LessonDo(id, op) => (s.copy(problem = None, note = None), List(monAct("lessons.do", s.mon,
        "id" -> Json.Str(id), "op" -> Json.Str(op))(asked)))
    case Msg.CalcOpen(n) => (s.copy(calc = s.calc.copy(open = if s.calc.open == n then "" else n, tried = "")), Nil)
    case Msg.CalcShow(w) => (s.copy(calc = s.calc.copy(show = w)), Nil)
    case Msg.CalcTry(n, text) =>
      val values = Json.Obj(text.split("[;\n]").toVector.map(_.split("=", 2)).collect {
        case Array(k, v) => k.trim -> Json.Str(v.trim) })
      (s.copy(problem = None), List(monAct("calc.try", s.mon, "name" -> Json.Str(n), "values" -> values)((st, r) =>
        r match
          case Left(e) => st.copy(problem = Some(e))
          case Right(j) => st.copy(calc = st.calc.copy(tried = J.str(j, "gives").map("= " + _)
              .orElse(J.str(j, "wrong")).getOrElse(""))))))
    case Msg.CalcDo(n, op) => (s.copy(problem = None, note = None), List(monAct("calc.do", s.mon,
        "name" -> Json.Str(n), "op" -> Json.Str(op))(asked)))
    case Msg.CalcMake(q, a) => (s.copy(problem = None, note = None), List(monAct("calc.make", s.mon,
        "question" -> Json.Str(q), "answer" -> Json.Str(a))(asked)))
    case Msg.LoopPick(p) => liveLoop(s.copy(loop = s.loop.copy(project = p, text = "", running = false, live = LiveS()),
        problem = None, note = None))
    case Msg.LoopLive => liveLoop(s)
    case Msg.LoopRead(kind) => readLoop(s, kind)
    case Msg.LoopRun => loopDo(s, "loop.run")
    case Msg.LoopStop => loopDo(s, "loop.stop")
    case Msg.LoopBranches => loopBranches(s)
    case Msg.Older => (s.copy(older = !s.older), Nil)
    case Msg.LoopNight => (s.copy(loop = s.loop.copy(kind = "night", asking = true, text = "", diff = None)), List(act("loop.night")((st, r) => r match
        case Left(e) => st.copy(problem = Some(e), loop = st.loop.copy(asking = false))
        case Right(j) => st.copy(loop = st.loop.copy(text = J.str(j, "text").getOrElse(""), asking = false)))))
    case Msg.LoopDiff(b) => loopDiff(s, b)
    case Msg.LoopMerge(b) => loopMerge(s, b)
    case Msg.Sess(c, op, v) => (s.copy(problem = None, note = None), List(monAct("monitor.session", s.mon, "client" -> Json.Str(c),
        "op" -> Json.Str(op), "value" -> Json.Str(v.toString))((st, r) => r match
          case Left(e) => st.copy(problem = Some(e))
          case Right(j) => st.copy(note = Some(if J.str(j, "state").contains("waiting") then "Waiting for your approval below."
              else "Done.")))))
    case Msg.Window(n) => (s.copy(mon = s.mon.copy(window = n)), Nil)
    case Msg.Do(name) => (s.copy(problem = None, note = None), List(act("monitor.do", "source" -> Json.Str(s.mon.source),
        "name" -> Json.Str(name))((st, r) => r match
          case Left(e) => st.copy(problem = Some(e))
          case Right(j) => st.copy(note = Some(if J.str(j, "state").contains("waiting") then
              "Waiting for your approval below." else "Done.")))))
    case Msg.Go("loop") =>
      (s.copy(place = "loop", problem = None, note = None), List(act("loop.projects")((st, r) => r match
        case Left(e) => st.copy(problem = Some(e))
        case Right(j) => st.copy(loop = st.loop.copy(projects = Some(J.arr(j, "projects").collect { case Json.Str(p) => p }))))))
    case Msg.Go(p) => (s.copy(place = p, problem = None, saved = false, note = None), Nil)
    case Msg.Always(call) => (s.copy(problem = None), List(act("always", "call" -> Json.Str(call))((st, r) => r match
        case Left(e) => st.copy(problem = Some(s"Not always allowed: $e"))
        case Right(_) => st.copy(waiting = st.waiting.filterNot(w => J.str(w, "call").contains(call)),
            note = Some("Allowed, and a rule added to the policy: calls like it now go at once.")))))
    case Msg.Changes => s.open.fold((s, Nil))(id => (s.copy(place = "changes", problem = None),
        List(act("diff", "session" -> Json.Str(id))((st, r) => r match
          case Left(e) => st.copy(problem = Some(e))
          case Right(j) =>
            st.copy(changes = Some((J.str(j, "status").getOrElse(""), J.str(j, "diff").getOrElse(""))))))))
    case Msg.Unpair => (s.copy(unpaired = true, live = Some(false)), List(Ask.Forget))
    case Msg.CopyPairing => (s.copy(problem = None), List(Ask.Copy))
    case Msg.Pair(link) => (s.copy(problem = None), List(Ask.Paste(link)))
    case Msg.Scan => (s.copy(problem = None), List(Ask.Scan))
    case Msg.TelegramLink => (s.copy(problem = None), List(act("telegram-link")((st, r) => r match
        case Left(e) => st.copy(problem = Some(e))
        case Right(j) => st.copy(tgLink = J.str(j, "url")))))
    case Msg.TelegramUnlink => (s.copy(tgLink = None), List(act("telegram-unlink")(failed)))
    case Msg.TelegramVerify(c) => (s.copy(problem = None), List(act("telegram-verify", "chat" -> Json.Str(c))(failed)))
    case Msg.TelegramConfirm(c) => (s.copy(problem = None), List(act("telegram-confirm", "code" -> Json.Str(c))(failed)))
    case Msg.Tick => (s, Nil)
    case Msg.Fold(k) => (s.copy(unfolded = if s.unfolded(k) then s.unfolded - k else s.unfolded + k), Nil)
    case Msg.Open(id) => (s.copy(place = "session", open = Some(id), problem = None, note = None),
        List(act("open", "session" -> Json.Str(id))((st, r) => r match
          case Left(e) => st.copy(problem = Some(e))
          case Right(j) => st.copy(steps = st.steps + (id -> J.arr(j, "steps").flatMap(Step.fromJson)),
              waiting = st.waiting.filterNot(w => J.str(w, "session").contains(id)) ++ J.arr(j, "waiting")))))
    case Msg.Start(project, model, task) => (s.copy(problem = None), List(act("new", "project" -> Json.Str(project),
        "model" -> Json.Str(model), "task" -> Json.Str(task))((st, r) => r match
          case Left(e) => st.copy(problem = Some(e))
          case Right(j) => Session.fromJson(j).fold(st)(x => upsert(st, x).copy(place = "session", open = Some(x.id),
              steps = st.steps.updatedWith(x.id)(_.orElse(Some(Vector.empty))))))))
    case Msg.Say(text) => s.open.fold((s, Nil))(id =>
        (s.copy(problem = None), List(act("say", "session" -> Json.Str(id), "text" -> Json.Str(text))(failed))))
    case Msg.Stop => s.open.fold((s, Nil))(id => (s, List(act("stop", "session" -> Json.Str(id))(failed))))
    case Msg.Forget => s.open.fold((s, Nil))(id =>
        (s.copy(place = "sessions", open = None), List(act("forget", "session" -> Json.Str(id))(failed))))
    case Msg.Verdict(call, approve) =>
      (s.copy(waiting = s.waiting.filterNot(w => J.str(w, "call").contains(call))),
        List(act("verdict", "call" -> Json.Str(call), "approve" -> Json.Bool(approve))(failed)))
    case Msg.PolicySave(text) => (s.copy(problem = None, saved = false),
        List(act("policy", "text" -> Json.Str(text))((st, r) => r match
          case Left(e) => st.copy(problem = Some(s"Not saved: $e"))
          case Right(_) => st.copy(info = st.info.copy(policy = text, policyError = ""), saved = true))))

  /** a screen of what only some sources have: the first that has it, or the Monitor's own when it does */
  private def ofSource(s: State, what: String)(then_ : (State, Mon) => State): (State, List[Ask]) =
    (s.copy(place = what, problem = None, note = None), List(act("monitor.list")((st, r) => r match
      case Left(e) => st.copy(problem = Some(e))
      case Right(j) =>
        val sources = J.arr(j, "sources")
        val names = sources.filter(J.bool(_, what)).flatMap(J.str(_, "name"))
        names.find(_ == st.mon.source).orElse(names.headOption).fold(
          st.copy(problem = Some(s"No source here has $what.")))(name =>
          val mon = st.mon.copy(sources = sources, source = name)
          then_(st.copy(mon = mon), mon)))))

  private def lessonsList(m: Mon): Ask = monAct("lessons.list", m)((st, r) => r match
    case Left(e) => st.copy(problem = Some(e))
    case Right(j) => st.copy(learned = st.learned.copy(said = Some(J.arr(j, "lessons").toList))))

  private def runs(j: Json): Boolean = J.str(j, "running").nonEmpty
  /** while something runs and the screen is open, asked again as it answers; ended, the lessons are read anew */
  private def learnState(m: Mon, wait: Int, turn: Int): Ask = monAct("learn.state", m,
      "after" -> Json.Str(wait.toString))((st, r) => if st.learned.turn != turn then st else
    val ended = st.learned.runs.exists(_.exists(runs)) && !r.exists(runs)
    val next = if st.place == "lessons" && r.exists(runs) then List(learnState(m, 2000, turn))
      else if ended then List(lessonsList(m)) else Nil
    st.copy(learned = st.learned.copy(runs = Some(r), poll = st.learned.poll ++ next)))

  /** asked again as it answers, while the screen is open */
  private def checksList(wait: Int, turn: Int): Ask = act("checks.list", "after" -> Json.Str(wait.toString))((st, r) =>
    if st.checked.turn != turn then st else r match
      case Left(e) => st.copy(problem = Some(e))
      case Right(j) => st.copy(checked = st.checked.copy(all = Some(J.arr(j, "checks").flatMap(Check.fromJson)),
        poll = Option.when(st.place == "checks")(checksList(3000, turn)))))

  // ---- THE CALCULATORS

  private def calcList(m: Mon): Ask = monAct("calc.list", m)((st, r) => r match
    case Left(e) => st.copy(problem = Some(e))
    case Right(j) => st.copy(calc = st.calc.copy(said = Some(j))))
  /** an action asked for: it waits for a person's word, or is done */
  private def asked(st: State, r: Either[String, Json]): State = r match
    case Left(e) => st.copy(problem = Some(e))
    case Right(j) => st.copy(note = Some(
        if J.str(j, "state").contains("waiting") then "Waiting for your approval below." else "Done."))
  private def calcTold(j: Json): String =
    val text = J.str(j, "text").getOrElse("")
    J.str(j, "name").getOrElse("") + (if J.bool(j, "ok") then ": done." else ": failed.") +
      (if text.isEmpty then "" else s"\n$text")

  // ---- THE MONITOR'S LOOP

  private def monAct(kind: String, m: Mon, fields: (String, Json)*)(after: (State, Either[String, Json]) => State): Ask =
    act(kind, ("source" -> Json.Str(m.source)) +: fields*)(after)
  private def historyAsk(m: Mon, wait: Int): Ask = monAct("monitor.history", m, "since" -> Json.Str(m.last.toString),
    "after" -> Json.Str(wait.toString))(history)
  private def statusAsk(m: Mon): Ask = monAct("monitor.status", m)(statused)
  private def ended(st: State, e: String): State = st.copy(mon = st.mon.copy(looping = false, problem = Some(e)))

  private def listed(st: State, r: Either[String, Json]): State = r match
    case Left(e) => ended(st, e)
    case Right(j) =>
      val sources = J.arr(j, "sources")
      val source = sources.flatMap(J.str(_, "name")).find(_ == st.mon.source).orElse(sources.flatMap(J.str(_, "name"))
        .headOption).getOrElse("")
      val m = st.mon.copy(sources = sources, source = source)
      st.copy(mon = if source.isEmpty then m.copy(looping = false, problem = Some("No source is configured.")) else
        m.copy(poll = Some(historyAsk(m, 0))))

  private def history(st: State, r: Either[String, Json]): State = r match
    case Left(e) => ended(st, e)
    case Right(j) =>
      val got = J.arr(j, "samples").collect { case o: Json.Obj => J.long(o, "at") ->
        o.fields.collect { case (k, Json.Num(n)) if k != "at" => k -> n.toDouble }.toMap }
      val m = st.mon.copy(samples = (st.mon.samples ++ got).takeRight(1200), problem = None)
      st.copy(mon = if st.place == "monitor" then m.copy(poll = Some(statusAsk(m))) else m.copy(looping = false))

  private def statused(st: State, r: Either[String, Json]): State = r match
    case Left(e) => ended(st, e)
    case Right(j) =>
      val m = st.mon.copy(status = Some(j))
      st.copy(mon = if st.place == "monitor" then m.copy(poll = Some(historyAsk(m, 3000))) else m.copy(looping = false))

  private def upsert(s: State, x: Session): State =
    val others = s.info.sessions.filterNot(_.id == x.id)
    s.copy(info = s.info.copy(sessions = (x +: others).sortBy(-_.updated)))

  /** an event of the daemon, into the state */
  def came(s: State, e: (String, Json)): State = e match
    // an act's answer: what it was sent for, applied now
    case ("answer", j) => J.str(j, "id").flatMap(s.pending.get) match
        case None => s
        case Some(after) =>
          val r = if J.bool(j, "ok") then Right(J.get(j, "body").getOrElse(Json.Obj.empty))
            else Left(J.get(j, "body").flatMap(J.str(_, "error")).getOrElse("refused"))
          after(s.copy(pending = s.pending - J.str(j, "id").getOrElse("")), r)
    case ("live", Json.Bool(b)) => s.copy(live = Some(b))
    case ("unpaired", _) => s.copy(unpaired = true)
    case ("scanner", Json.Bool(b)) => s.copy(scanner = b)
    case ("telegram", j) =>
      s.copy(info = s.info.copy(bot = J.str(j, "bot").getOrElse(""), linked = J.bool(j, "linked"),
        tgSent = J.bool(j, "sent"), tgProblem = J.str(j, "problem").getOrElse(""),
        tgSuggest = J.str(j, "suggest").getOrElse("")),
        tgLink = if J.bool(j, "linked") then None else s.tgLink)
    case ("hello", j) => s.copy(live = Some(true), info = Info(
        J.arr(j, "projects").toList.collect { case Json.Str(p) => p },
        J.arr(j, "sessions").flatMap(Session.fromJson),
        J.arr(j, "models").toList.flatMap(m => for i <- J.str(m, "id"); l <- J.str(m, "label") yield i -> l),
        J.arr(j, "models").toList.flatMap(m => for i <- J.str(m, "id"); t <- J.str(m, "through") yield i -> t).toMap,
        J.str(j, "policy").getOrElse(""), J.str(j, "policyError").getOrElse(""),
        J.arr(j, "addresses").toList.collect { case Json.Str(a) => a }, J.str(j, "pair").getOrElse(""),
        J.get(j, "jail").exists(J.bool(_, "rozum")), J.get(j, "jail").exists(J.bool(_, "claude")),
        J.get(j, "telegram").flatMap(J.str(_, "bot")).getOrElse(""), J.get(j, "telegram").exists(J.bool(_, "linked")),
        J.get(j, "telegram").exists(J.bool(_, "sent")), J.get(j, "telegram").flatMap(J.str(_, "problem")).getOrElse(""),
        J.get(j, "telegram").flatMap(J.str(_, "suggest")).getOrElse("")))
    case ("session", j) => Session.fromJson(j).fold(s)(upsert(s, _))
    // the agent's words as they come: shown until its next step (its words whole, or a call) replaces them
    case ("typing", j) => (J.str(j, "session"), J.str(j, "text")) match
        case (Some(id), Some(t)) => s.copy(typing = s.typing.updated(id, t))
        case _ => s
    case ("step", j) =>
      (J.str(j, "session"), J.get(j, "step").flatMap(Step.fromJson)) match
        case (Some(id), Some(st)) =>
          val done = st match
            case Step.Decided(call, v, _) if v != "ask" && v != "allow" && v != "deny" =>
              s.waiting.filterNot(w => J.str(w, "call").contains(call))
            case _ => s.waiting
          s.copy(waiting = done, steps = if s.steps.contains(id) then s.steps.updated(id, s.steps(id) :+ st)
            else s.steps, typing = s.typing - id)
        case _ => s
    case ("waiting", j) =>
      if s.waiting.exists(w => J.str(w, "call") == J.str(j, "call")) then s else s.copy(waiting = s.waiting :+ j)
    // a loop started, stopped or ended: its state, said
    case ("loop", j) =>
      val state = J.str(j, "state").getOrElse("")
      val mine = J.str(j, "project").contains(s.loop.project)
      val l = if !mine then s.loop else if state == "merged" then s.loop.copy(branches = s.loop.branches.map {
          case (b, _, sub) if J.str(j, "branch").contains(b) => (b, 0, sub)
          case other => other })
        else if state == "started" || state == "stopped" || state == "ended" then s.loop.copy(running = state == "started")
        else s.loop
      s.copy(loop = l, note = Some(s"loop · ${J.str(j, "project").map(short).getOrElse("")}: $state" +
        (if state == "failed" then s" — ${J.str(j, "text").getOrElse("")}" else "")))
    case ("alert", j) =>
      val rule = J.str(j, "rule").getOrElse("")
      val left = s.mon.firing.filterNot(_._1 == rule)
      s.copy(mon = s.mon.copy(firing = if J.bool(j, "firing") then left :+ (rule -> J.str(j, "text").getOrElse(rule)) else left))
    // an action of a source done (after the phone approved it, or at once): said
    case ("monitor", j) => s.copy(note = Some(s"${J.str(j, "source").getOrElse("")}: ${J.str(j, "name").getOrElse("")} " +
        (if J.bool(j, "ok") then "done." else s"failed: ${J.str(j, "text").getOrElse("")}")))
    // one of the calculators changed: said, and all read again
    case ("calc", j) => s.copy(note = Some(calcTold(j)), calc = s.calc.copy(poll = Some(calcList(s.mon))))
    case ("lessons", j) =>
      val id = J.str(j, "id").getOrElse("")
      s.copy(learned = s.learned.copy(poll = List(lessonsList(s.mon))), note = Some(
        if !J.bool(j, "ok") then s"$id: ${J.str(j, "text").getOrElse("failed")}"
        else if J.str(j, "op").contains("approve") then s"$id is told to agents from their next session on."
        else s"$id is told to nobody."))
    case ("learn", j) =>
      val op = J.str(j, "op").getOrElse("")
      val run = Set("report", "compose", "measure", "weed")(op)
      s.copy(learned = s.learned.copy(shown = if run then op else s.learned.shown).read(turn =>
          learnState(s.mon, 0, turn) :: (if op == "teach" then List(lessonsList(s.mon)) else Nil)),
        note = Some((if J.bool(j, "ok") then "Learning: " else "Learning, failed: ") + J.str(j, "text").getOrElse("")))
    case ("policy", Json.Str(p)) => s.copy(info = s.info.copy(policy = p, policyError = ""))
    case ("forgot", Json.Str(id)) => s.copy(info = s.info.copy(sessions = s.info.sessions.filterNot(_.id == id)),
        steps = s.steps - id, open = s.open.filterNot(_ == id), place = if s.open.contains(id) then "sessions"
        else s.place)
    case _ => s

  // ---- THE SCREENS

  val places: List[(String, String)] =
    List("monitor" -> "Monitor", "checks" -> "Checks", "sessions" -> "Sessions", "new" -> "New", "loop" -> "Loop",
      "calculators" -> "Calc", "lessons" -> "Learn", "policy" -> "Policy", "phone" -> "Phone")

  def render(s: State): Screen[Msg] =
    if s.unpaired then unpaired(s) else rendered(s)

  def unpaired(s: State): Screen[Msg] =
    val paste = Form.one(Field.text("Or paste a pairing link"))
    Screen[Msg]("okay-remote", List(
    Part.block("top")(Part.block("brand")(Part.text("okay-remote")), Part.block("live-off")(Part.text("not paired"))),
    Part.block("pairing")(Part.text("Pair this phone with your computer"),
      Part.text("On your computer: java -jar okay-remote.jar --relay, open the address it prints, then Phone. " +
        "Scan its QR code with this phone's camera. The code holds a secret that never leaves your devices: the " +
        "relay " +
        "passes your sessions sealed end to end, and cannot read them."),
      Part.block("small")(Part.text("In Telegram, or another browser: on a phone already paired, Phone → Copy the " +
        "pairing link, and paste it here.")), paste)) ++ s.problem.toList.map(Part.problem),
    (if s.scanner then List(Button("Scan the QR code", Style.Primary)(Msg.Scan: Msg)) else Nil) :+
      Button.submit("Pair", paste)(Msg.Pair(_): Msg))

  def rendered(s: State): Screen[Msg] =
    // what waits is counted where it is answered: an action's card is on its own screen, a call's in its session
    val own = Map("monitor" -> "monitor", "loop" -> "loop", "calc" -> "calculators", "lessons" -> "lessons",
      "learn" -> "lessons")
    val waits = s.waiting.groupBy(w => J.str(w, "session").flatMap(own.get).getOrElse("sessions")).map((p, ws) =>
      p -> ws.size)
    val nav = places.map((p, label) => Button(label + waits.get(p).fold("")(n => s" · $n"),
      if s.place == p || (p == "sessions" && s.place == "session") then Style.Primary
      else if waits.contains(p) then Style.Danger else Style.Plain)(Msg.Go(p): Msg).at("places"))
    val (state, word) = s.live match
      case Some(true) => ("on", "connected")
      case Some(false) => ("off", "the machine is not reached")
      case None => ("wait", "connecting")
    val follows = s.place == "loop" && s.loop.kind == "live" && s.loop.live.steps.nonEmpty
    val head = List(Part.block(s"place-${s.place}${if follows then "-live" else ""}")(),
      Part.block("top")(Part.block("brand")(Part.text("okay-remote")), Part.block(s"live-$state")(Part.text(word))),
      Part.block("places")(Part.slot("places")))
    val problem = s.problem.toList.map(Part.problem) ++ s.note.toList.map(Part.info)
    val (parts, buttons) = s.place match
      case "session" => s.session.fold(sessions(s))(session(s, _))
      case "new" => fresh(s)
      case "policy" => policy(s)
      case "monitor" => monitor(s)
      case "loop" => loop(s)
      case "checks" => checks(s)
      case "calculators" => calculators(s)
      case "lessons" => lessons(s)
      case "phone" => phone(s)
      case "changes" => s.session.fold(sessions(s))(changes(s, _))
      case _ => sessions(s)
    Screen[Msg]("okay-remote", head ++ problem ++ parts, nav ++ buttons)

  private def short(project: String): String = project.split('/').lastOption.getOrElse(project)
  private def modelLabel(s: State, m: String): String = s.info.models.find(_._1 == m).map(_._2).getOrElse(m)
  private def ago(ms: Long): String =
    val secs = (System.currentTimeMillis() - ms) / 1000
    if secs < 60 then "now" else if secs < 3600 then s"${secs / 60} min ago"
    else if secs < 86400 then s"${secs / 3600} h ago" else s"${secs / 86400} d ago"

  def sessions(s: State): (List[Part], List[Button[Msg]]) =
    if s.info.sessions.isEmpty then
      (List(Part.block("empty")(Part.text("No sessions yet. Start one: a project, a model, a task.")),
        Part.slot("first")), List(Button("A new task", Style.Primary)(Msg.Go("new"): Msg).at("first")))
    else
      def stateOf(x: Session): (String, String, Int) =
        val waits = s.waiting.count(w => J.str(w, "session").contains(x.id))
        if waits > 0 then ("wait", s"waiting for you · $waits", 0)
        else if x.busy then ("busy", "working", 1) else if x.running then ("idle", "ready", 2)
        else ("off", "stopped", 3)
      def row(x: Session): Part =
        val (mark, word, _) = stateOf(x)
        Part.block(s"row-$mark")(Part.slot(s"open-${x.id}"),
          Part.block("row-small")(Part.text(s"${short(x.project)} · ${modelLabel(s, x.model)} · $word · ${ago(x.updated)}")))
      // what needs you or goes on first; what stopped after, the newest few, the rest one tap away
      val (live, stopped) = s.info.sessions.toList.partition(x => stateOf(x)._3 < 3)
      val shownStopped = if s.older then stopped else stopped.take(5)
      val shown = live.sortBy(stateOf(_)._3) ++ shownStopped
      val more = stopped.size - shownStopped.size
      val head = if live.nonEmpty && shownStopped.nonEmpty then List(Part.block("small")(Part.text("Now"))) else Nil
      val rows = live.sortBy(stateOf(_)._3).map(row) ++
        (if live.nonEmpty && stopped.nonEmpty then List(Part.block("small")(Part.text("Earlier"))) else Nil) ++
        shownStopped.map(row) ++ (if more > 0 || s.older && stopped.size > 5 then List(Part.slot("older")) else Nil)
      (head.take(0) ++ rows, shown.map(x => Button(x.title)(Msg.Open(x.id): Msg).at(s"open-${x.id}")) ++
        (if more > 0 then List(Button(s"Show $more older")(Msg.Older: Msg).at("older"))
        else if s.older && stopped.size > 5 then List(Button("Show fewer")(Msg.Older: Msg).at("older")) else Nil))

  private def lasted(ms: Long): String =
    val secs = math.max(0, ms) / 1000
    if secs < 60 then s"$secs s" else if secs < 3600 then s"${secs / 60} min"
    else s"${secs / 3600} h ${secs / 60 % 60} min"

  /** THE CHECKS, mine and everyone's: what runs now and how far it is, what waits, what ended and what came of it */
  def checks(s: State): (List[Part], List[Button[Msg]]) = s.checked.all match
    case None => (List(Part.block("small")(Part.text("Reading…"))), Nil)
    case Some(all) if all.isEmpty => (List(Part.block("empty")(Part.text("No checks yet. One is shown here when it " +
      "is run so: okay-remote check \"What is checked\" -- command"))), Nil)
    case Some(all) =>
      val now = System.currentTimeMillis()
      def row(c: Check): Part =
        val (mark, word) = c.state match
          case "running" => ("busy", "running")
          case "waiting" => ("wait", "waits for its turn")
          case "paused" => ("wait", "paused")
          case "passed" => ("idle", "passed")
          case "failed" => ("block", "failed")
          case "done" => ("idle", "done")
          case "lost" => ("block", "cut off: nobody wrote how it ended")
          case other => ("off", other)
        val far = if c.of > 0 && c.state != "passed" then s" · ${c.done} of ${c.of}" else ""
        val left = if !c.goes || c.done < 5 || c.of <= c.done then ""
          else s", about ${lasted((now - c.started) * (c.of - c.done) / c.done)} left"
        val time = if c.goes then s" · ${lasted(now - c.started)}$left"
          else if c.waits then s" · since ${ago(c.started)}"
          else s" · ${ago(c.ended)}" +
            (if c.ended - c.started > 1000 then s", took ${lasted(c.ended - c.started)}" else "")
        val whose = List(c.project, c.by).filter(_.nonEmpty).mkString(" · ")
        def line(mark: String, text: String) = if text.isEmpty then Nil else List(Part.block(mark)(Part.text(text)))
        Part.block(s"row-$mark")(List(Part.block("check-title")(Part.text(c.title)),
          Part.block("check-state")(Part.text(s"$word$far$time"))) ++ line("check-result", c.result) ++
          line("row-small", if c.before.isEmpty || c.before == c.result then "" else s"before: ${c.before}") ++
          line("row-small", c.about) ++ line("row-small", whose)*)
      def part(name: String, cs: Vector[Check]) =
        if cs.isEmpty then Nil else Part.block("small")(Part.text(name)) :: cs.map(row).toList
      val (open, ended) = all.partition(c => c.goes || c.waits)
      val (fresh, old) = ended.partition(c => now - c.ended < 2 * 86400000L)
      val parts = part("Now", open.filter(_.goes)) ++ part("Waiting", open.filter(_.waits)) ++ part("Ended", fresh) ++
        (if s.checked.older then part("Older", old) else Nil) ++ (if old.isEmpty then Nil else List(Part.slot("older")))
      (parts, if old.isEmpty then Nil else List(Button(if s.checked.older then "Show fewer"
        else s"Show ${old.size} older")(Msg.ChecksOlder: Msg).at("older")))

  /** a tool call in a line: what matters of its input */
  private def gist(tool: String, input: Json): String =
    val keys = List("command", "goal", "file_path", "notebook_path", "pattern", "path", "url", "query", "description",
      "prompt")
    keys.flatMap(J.str(input, _)).headOption.map(_.linesIterator.next()).getOrElse(Json.print(input)).take(160)

  def session(s: State, x: Session): (List[Part], List[Button[Msg]]) =
    val (items, more) = flow(s, s.steps.getOrElse(x.id, Vector.empty), "", 0, "Claude Code · ", false,
      x.model.startsWith("local:") || x.model.contains("okay:"))
    sessionOf(s, x, items, more)

  /** STEPS AS A PERSON READS THEM: what was asked, said, called, and what came of it. `key` and `first` name what may
   * be unfolded (a place in the steps stays its own when older ones are dropped); `runs`: a call with no result yet
   * still goes; `free`: a local model costs nothing, whatever the agent says by its maker's prices */
  private def flow(s: State, all: Vector[Step], key: String, first: Int, agent: String, runs: Boolean,
      free: Boolean): (List[Part], List[Button[Msg]]) =
    val decided = all.collect { case Step.Decided(id, v, why) => id -> (v, why) }.toMap
    // an agent may tell a call twice (first empty, then with its input): one card, where it came first
    val inputs = all.collect { case Step.Tool(id, _, in) => id -> in }.toMap
    val firstAt = all.zipWithIndex.collect { case (Step.Tool(id, _, _), i) => id -> i }
      .groupMapReduce(_._1)(_._2)(_ min _)
    val results = all.collect { case Step.Result(id, t, e) => id -> (t, e) }.toMap
    val buttons = List.newBuilder[Button[Msg]]
    def folded(at: String, text: String, limit: Int): List[Part] =
      val k = key + at
      if text.length <= limit then List(Part.text(text))
      else
        buttons += Button(if s.unfolded(k) then "Fold" else "Show all")(Msg.Fold(k): Msg).at(s"fold-$k")
        List(Part.text(if s.unfolded(k) then text else text.take(limit) + " …"),
          Part.block("unfold")(Part.slot(s"fold-$k")))
    // the loop's agent says it is done; whether it is, the checks after it say
    val (done, undone) =
      if key.nonEmpty then ("The agent finished", "The agent failed") else ("Done", "Not done")
    val items = all.zipWithIndex.toList.map((x, i) => (x, i + first)).flatMap {
      case (Step.You(t), i) => List(Part.block("you")(folded(s"you-$i", t, 1200)*))
      case (Step.Began(_, model), _) => List(Part.block("small")(Part.text(agent + model)))
      case (Step.Thought(t), i) => List(Part.block("small")(folded(s"thought-$i", s"Thinks: $t", 200)*))
      case (Step.Noted(t), i) => List(Part.block("small")(folded(s"noted-$i", t, 600)*))
      case (Step.Said(t), i) => List(Part.block("agent")(folded(s"said-$i", t, 1200)*))
      case (Step.Tool(id, _, _), i) if firstAt.get(id).exists(_ + first != i) => Nil
      case (Step.Tool(id, name, _), _) =>
        val input = inputs.getOrElse(id, Json.Obj.empty)
        val waits = s.waitsFor(id).nonEmpty
        val (mark, word) = if waits then ("wait", "waiting for you") else decided.get(id) match
          case Some(("deny", why)) => ("block", s"denied${if why.nonEmpty then s": $why" else ""}")
          case Some(("refused", _)) => ("block", "refused by you")
          case Some(("timed out", _)) => ("block", "no answer in time")
          case Some(("approved", _)) => ("pass", "approved by you")
          case Some(("ask", why)) => ("wait", s"asked${if why.nonEmpty then s": $why" else ""}")
          case Some(("allow", _)) => ("pass", "allowed")
          case _ if runs && !results.contains(id) => ("wait", "running…")
          case _ => ("none", "")
        val result = results.get(id).toList.flatMap((t, e) =>
          List(Part.block(if e then "result-error" else "result")(folded(s"r-$id", t, 300)*)))
        if waits then
          buttons += Button("Approve", Style.Primary)(Msg.Verdict(id, true): Msg).at(s"w-$id")
          buttons += Button("Always allow")(Msg.Always(id): Msg).at(s"w-$id")
          buttons += Button("Refuse", Style.Danger)(Msg.Verdict(id, false): Msg).at(s"w-$id")
        List(Part.block(s"call-$mark")((List(Part.block("call-head")(Part.text(name)),
          Part.block("call-gist")(Part.text(gist(name, input)))) ++
          (if word.nonEmpty then List(Part.block("call-word")(Part.text(word))) else Nil) ++
          changed(input).map(d => Part.block("diff")(folded(s"d-$id", d, 400)*)).toList ++
          (if waits then List(Part.slot(s"w-$id")) else Nil) ++ result)*))
      case (Step.Result(_, _, _), _) => Nil
      case (Step.Decided(_, _, _), _) => Nil
      case (Step.Ended(ok, t, ms, cost, turns), i) =>
        val line = s"${if ok then done else undone} · ${ms / 1000} s" +
          (if turns > 0 then s" · $turns turns" else "") +
          // a local model costs nothing: Claude Code's sum is by Claude's prices
          (if free || cost <= 0 then "" else if cost >= 0.01 then f" · $$$cost%.2f"
          else f" · $$$cost%.3f")
        List(Part.block(if ok then "end" else "end-failed")((Part.block("small")(Part.text(line)) ::
          (if !ok && t.nonEmpty then folded(s"end-$i", t, 300) else Nil))*))
      case (Step.Stopped(why), _) => List(Part.block("small")(Part.text(s"The agent stopped ($why).")))
    }
    (items, buttons.result())

  /** an edit's old lines and new ones, as a diff has them; an agent of any make (`old_string`, `oldString`) */
  private def changed(input: Json): Option[String] =
    def of(names: String*) = names.flatMap(J.str(input, _)).headOption
    def marked(mark: String, t: String) = t.linesIterator.map(mark + _).mkString("\n")
    for a <- of("old_string", "oldString"); b <- of("new_string", "newString") yield
      List(marked("-", a), marked("+", b)).filter(_.nonEmpty).mkString("\n")

  private def sessionOf(s: State, x: Session, items: List[Part], more: List[Button[Msg]])
      : (List[Part], List[Button[Msg]]) =
    val all = s.steps.getOrElse(x.id, Vector.empty)
    val head = Part.block("session-head")(Part.text(x.title),
      Part.block("small")(Part.text(s"${short(x.project)} · ${modelLabel(s, x.model)}" +
        (if x.busy then " · working" else if x.running then " · ready" else " · stopped"))))
    val next = Form.one(Field.longText(if x.running then "Next" else "Next (the agent starts again)"))
    // the last words again: a task that ended badly, or a stopped agent, is one tap from going on
    val again = all.collect { case Step.You(t) => t }.lastOption.filter(_ => !x.busy)
      .map(t => Button("Again")(Msg.Say(t): Msg).at("composer")).toList
    val acts = List(Button.submit("Send", next)(Msg.Say(_): Msg).at("composer"),
      Button("Changes")(Msg.Changes: Msg).at("composer")) ++
      again ++
      (if x.running then List(Button("Stop", Style.Danger)(Msg.Stop: Msg).at("composer"))
      else List(Button("Forget", Style.Danger)(Msg.Forget: Msg).at("composer")))
    val typing = s.typing.get(x.id).toList.map(t => Part.block("agent")(Part.text(t + " …")))
    (head :: items ++ typing ++ List(Part.block("composer")(next, Part.slot("composer"))), more ++ acts)

  /** CHANGES: what the agent changed in the project, as git says it */
  def changes(s: State, x: Session): (List[Part], List[Button[Msg]]) =
    val back = Button("Back to the session", Style.Primary)(Msg.Open(x.id): Msg).at("changes")
    val again = Button("Read again")(Msg.Changes: Msg).at("changes")
    val body = s.changes match
      case None => List(Part.block("small")(Part.text("Asking git…")))
      case Some((status, diff)) =>
        List(Part.block("small")(Part.text(s"${short(x.project)} · git status")),
          Part.block("result")(Part.text(if status.trim.isEmpty then "nothing changed" else status))) ++
          (if diff.trim.isEmpty then Nil else List(Part.block("diff")(Part.text(diff))))
    (Part.block("session-head")(Part.text(x.title)) :: Part.slot("changes") :: body, List(back, again))

  def fresh(s: State): (List[Part], List[Button[Msg]]) =
    if s.info.projects.isEmpty then (List(Part.info("No projects found: a directory with .git under the roots " +
      "(~/.okay-remote/roots, a line each; ~/work if there is none).")), Nil)
    else
      // the project and the agent of the last session are the ones offered first: a next task is a word away
      val last = s.info.sessions.headOption
      val project = Field.choice("Project", s.info.projects.map(p => short(p) -> p)*)
      val agent = Field.choice("Agent", s.info.models.map((i, l) => l -> i)*)
      val form = Form((last.filter(x => s.info.projects.contains(x.project)).fold(project)(x => project.initially(x.project)),
        last.filter(x => s.info.models.exists(_._1 == x.model)).fold(agent)(x => agent.initially(x.model)),
        Field.longText("Task")))
      // what each agent goes through, said once for the agents that are alike (a list of thirty lines of one sentence is noise)
      val agents = s.info.models.groupBy((i, _) => s.info.through.getOrElse(i, "")).toList.sortBy(-_._2.size).map { (how, ms) =>
        if ms.size == s.info.models.size then s"Every agent: $how."
        else s"${if ms.size <= 3 then ms.map(_._2).mkString(", ") else s"${ms.size} agents"}: $how." }
      val how = ("Every call goes through the policy." +: agents.filterNot(_.startsWith("Every agent"))).mkString("\n")
      (List(Part.block("new")(form), Part.block("small")(Part.text(how))),
        List(Button.submit("Start", form)((p, m, t) => Msg.Start(p, m, t): Msg)))

  /** THE MONITOR SCREEN: what runs now, the charts of the source (each a `Part.series`), the numbers in a table (now,
   * lowest, mean, highest in the window), the source's actions, and a waiting card of an action for you to answer */
  /** a series' name for a person: `mem_free_gb` → "Mem free, GB"; units from the ending, a few said by hand */
  private def pretty(n: String): String =
    val named = Map("gpu_pct" -> "GPU, %", "llm_decode_tps" -> "Decode, tok/s",
      "llm_prefill_tps" -> "Read, tok/s", "pageouts_s" -> "Page-outs, /s",
      "llm_prefill_pct" -> "Prefill, %", "cpu_user" -> "CPU user, %", "cpu_sys" -> "CPU system, %", "cpu_idle" -> "CPU idle, %",
      "mlx_active_gb" -> "MLX active, GB", "cache_mem_gb" -> "Prefix cache, GB", "llm_running" -> "Requests running",
      "llm_waiting" -> "Requests waiting", "load1" -> "Load (1 min)", "pressure" -> "Memory pressure")
    named.getOrElse(n, {
      val (base, unit) = if n.endsWith("_gb") then (n.dropRight(3), ", GB") else if n.endsWith("_pct") then (n.dropRight(4), ", %")
        else (n, "")
      val words = base.replace('_', ' ')
      words.capitalize + unit })

  private final case class Row(name: String, now: String, low: String, mean: String, high: String)

  /** a gateway client, `opencode@<session>` when okay-remote started the agent: named by the session's project and task */
  private def who(s: State, client: String): String = client.split('@').toList match
    case List(product, id) => s.info.sessions.find(_.id == id).fold(client)(x =>
      s"$product · ${short(x.project)}: ${x.title.take(30)}")
    case _ => client

  /** WHAT AN APPROVAL OF THE MONITOR WOULD DO, said whole: to whom, and what stays as it is */
  private def monitorAsks(s: State, w: Json): String =
    val in = J.get(w, "input").getOrElse(Json.Obj.empty)
    val source = J.str(in, "source").getOrElse("")
    val op = J.str(w, "tool").getOrElse("").stripPrefix("monitor_")
    (op, J.str(in, "client").map(who(s, _))) match
      case ("stop", Some(c)) => s"Stop the requests of $c? The model stays loaded, the others go on."
      case ("pause", Some(c)) => s"Hold $c? Its next heavy request will wait until you resume it."
      case ("resume", Some(c)) => s"Let $c go on?"
      case ("priority", Some(c)) => s"Give $c priority ${J.str(in, "priority").getOrElse("")}?"
      case ("cancel", _) => s"Stop every running request of $source? The model stays loaded."
      case ("unload", _) => s"Unload the model of $source from memory?"
      case (other, c) => s"${other.capitalize} ${c.getOrElse(source)}?"

  def monitor(s: State): (List[Part], List[Button[Msg]]) =
    val m = s.mon
    val buttons = List.newBuilder[Button[Msg]]
    val window = m.samples.takeRight(m.window)
    def points(name: String) = window.map((at, v) => at.toDouble -> v.getOrElse(name, 0.0))
    def fmt(d: Double) =
      if d.abs < 0.005 then "0" else if d.abs >= 100 || d == d.floor then f"$d%.0f"
      else if d.abs >= 10 then f"$d%.1f" else f"$d%.2f"
    val charts = m.current.toList.flatMap(src => J.arr(src, "charts")).map { c =>
      val names = J.arr(c, "series").collect { case Json.Str(n) => n }
      Part.series(J.str(c, "title").getOrElse(""), J.str(c, "unit").getOrElse(""), J.num(c, "max"))(
        names.map { n =>
          val ps = points(n)
          val name = pretty(n).takeWhile(_ != ',')
          if !c.field("peaks").contains(Json.Bool(true)) then name -> ps
          else // the legend says a name and the value now: the last peak goes with the name
            val v = ps.map(_._2)
            Peaks.last(v).fold(name)(p => s"$name · last peak ${fmt(p)} · now") -> ps.map(_._1).zip(Peaks.of(v)) }*)
    }
    val rows = m.current.toList.flatMap(src => J.arr(src, "charts")).flatMap(c => J.arr(c, "series"))
      .collect { case Json.Str(n) => n }.distinct.filter(n => window.exists(_._2.contains(n))).map { n =>
        val v = points(n).map(_._2)
        Row(pretty(n), fmt(v.last), fmt(v.min), fmt(v.sum / v.size), fmt(v.max)) }
    val table = Table(rows)(Column.text("")(_.name), Column.text("now")(_.now), Column.text("min")(_.low),
      Column.text("avg")(_.mean), Column.text("max")(_.high)).keyedBy(_.name).whenEmpty("No samples yet.")
    val running = m.status.toList.flatMap { st =>
      val generations = J.arr(st, "generations").map { g =>
        val total = J.long(g, "prefill_total")
        val done = J.long(g, "prefill_done")
        who(s, J.str(g, "client").getOrElse("?")) -> (if total > 0 && done < total then s"prefill $done / $total"
          else s"${J.long(g, "tokens")} tokens · ${J.num(g, "per_second")}/s")
      }
      val model = J.get(st, "loaded").flatMap(J.str(_, "model")).getOrElse("nothing loaded")
      List(Part.details(("model" -> model.split('/').last) +: (if generations.isEmpty then List("requests" -> "idle")
        else generations)*))
    }
    // the clients the source knows (running, waiting, held, given a priority): held and given a priority from here
    val sessions = if !m.current.exists(c => J.bool(c, "session")) then Nil else m.status.toList.flatMap { st =>
      val controls = J.arr(st, "controls").flatMap(c => J.str(c, "client").map(_ -> (J.bool(c, "paused"), J.long(c, "priority").toInt)))
        .toMap
      val clients = (J.arr(st, "generations").flatMap(J.str(_, "client")) ++ J.arr(st, "waiters").flatMap(J.str(_, "client")) ++
        controls.keys).filter(_.contains('@')).distinct
      clients.zipWithIndex.flatMap { (c, i) =>
        val (held, prio) = controls.getOrElse(c, (false, 0))
        val running = J.arr(st, "generations").exists(g => J.str(g, "client").contains(c))
        val waits = J.arr(st, "waiters").exists(g => J.str(g, "client").contains(c))
        val word = (if running then "running" else if waits then "waiting for room" else "idle") +
          (if held then " · held" else "") + (if prio != 0 then s" · priority $prio" else "")
        buttons += (if held then Button("Resume", Style.Primary)(Msg.Sess(c, "resume", 0): Msg).at(s"c-$i")
          else Button("Hold")(Msg.Sess(c, "pause", 0): Msg).at(s"c-$i"))
        buttons += Button("Priority +")(Msg.Sess(c, "priority", prio + 1): Msg).at(s"c-$i")
        buttons += Button("Priority −")(Msg.Sess(c, "priority", prio - 1): Msg).at(s"c-$i")
        if running then buttons += Button("Stop", Style.Danger)(Msg.Sess(c, "stop", 0): Msg).at(s"c-$i")
        // not a `row-`: there a button is a title and looks like text
        List(Part.block("client")(Part.text(s"${who(s, c)} · $word"), Part.slot(s"c-$i")))
      }
    }
    val actions = m.current.toList.flatMap(src => J.arr(src, "actions")).collect { case Json.Str(a) => a }
    actions.foreach(a => buttons += Button(a.capitalize, if a == "cancel" then Style.Danger else Style.Plain)(
      Msg.Do(a): Msg).at("actions"))
    List(5 -> 100, 15 -> 300, 60 -> 1200).foreach((minutes, n) => buttons += Button(s"$minutes min",
      if m.window == n then Style.Primary else Style.Plain)(Msg.Window(n): Msg).at("window"))
    val waits = s.waiting.filter(w => J.str(w, "session").contains("monitor")).map { w =>
      val call = J.str(w, "call").getOrElse("")
      buttons += Button("Approve", Style.Primary)(Msg.Verdict(call, true): Msg).at(s"w-$call")
      buttons += Button("Refuse", Style.Danger)(Msg.Verdict(call, false): Msg).at(s"w-$call")
      Part.block("call-wait")(Part.text(monitorAsks(s, w)), Part.slot(s"w-$call"))
    }
    val alerts = m.firing.map((_, text) => Part.block("end-failed")(Part.text(text)))
    // the first screen must not hide what waits for you in the sessions
    val elsewhere = s.waiting.count(w =>
      !J.str(w, "session").exists(Set("monitor", "loop", "calc", "lessons", "learn")))
    val calls = if elsewhere == 0 then Nil else
      buttons += Button("Open the sessions", Style.Primary)(Msg.Go("sessions"): Msg).at("calls")
      List(Part.block("call-wait")(Part.text(if elsewhere == 1 then "A call waits for you in a session" else s"$elsewhere calls wait for you in sessions"),
        Part.slot("calls")))
    (m.problem.toList.map(Part.problem) ++ calls ++ alerts ++ waits ++ running ++ sessions ++
      List(Part.slot("actions"), Part.block("small")(Part.text(s"${m.source}: the last ${window.size} samples, " +
        "three seconds apart")), Part.slot("window")) ++ charts ++ List(Part.section("Numbers")(table)), buttons.result())

  private def seconds(ms: Long): String = if ms < 10000 then f"${ms / 1000.0}%.1f s" else s"${ms / 1000} s"

  /** the learning's runs: what each does, when it was done and what it said, its button; by night or not */
  private def learning(s: State, buttons: Button[Msg] => Unit): List[Part] =
    val kinds = List(("report", "Find mistakes", "What went wrong in the agents' sessions of 16 days."),
      ("compose", "Write lessons", "The model writes a lesson for each mistake that repeats; agents are told at once."),
      ("measure", "Measure", "Whether mistakes became fewer since agents are told."),
      ("weed", "Withdraw the useless", "Measures, and withdraws lessons that did not help. Yours are left."))
    def ask(label: String, op: String, at: String, style: Style = Style.Plain): Unit =
      buttons(Button(label, style)(Msg.LearnDo(op, ""): Msg).at(at))
    val cards = s.waiting.toList.filter(w => J.str(w, "session").contains("learn")).map { w =>
      val op = J.str(w, "tool").getOrElse("").stripPrefix("learn_")
      val rule = J.get(w, "input").flatMap(J.str(_, "rule")).fold("")(":\n" + _)
      val call = J.str(w, "call").getOrElse("")
      buttons(Button("Approve", Style.Primary)(Msg.Verdict(call, true): Msg).at(s"w-$call"))
      buttons(Button("Refuse", Style.Danger)(Msg.Verdict(call, false): Msg).at(s"w-$call"))
      val word = Map("stop" -> "Stop what runs", "night_on" -> "Learn every night", "night_off" -> "No more by night",
        "teach" -> "Tell every agent").getOrElse(op, kinds.find(_._1 == op).fold(op)(_._2))
      Part.block("call-wait")(Part.text(word + rule), Part.slot(s"w-$call")) }
    val body = s.learned.runs match
      case None => List(Part.block("small")(Part.text("Reading…")))
      case Some(Left(e)) => List(Part.block("small")(Part.text(
        s"Not to be run from here ($e): the gateway may be older.")))
      case Some(Right(j)) =>
        val now = J.str(j, "running")
        val rows = kinds.flatMap { (kind, label, about) =>
          val last = J.arr(j, "runs").find(J.str(_, "kind").contains(kind))
          val out = last.flatMap(J.str(_, "output")).getOrElse("")
          val state = last.fold("not run yet")(r => J.str(r, "status").getOrElse("") match
            case "running" => "running…"
            case "interrupted" => "interrupted: the gateway restarted"
            case w => s"$w · ${ago(J.long(r, "finished"))}")
          if now.contains(kind) then ask("Stop", "stop", s"r-$kind", Style.Danger)
          else if now.isEmpty then ask(label, kind, s"r-$kind")
          if out.nonEmpty then
            buttons(Button(if s.learned.shown == kind then "Hide" else "Show")(Msg.LearnShow(kind): Msg).at(s"r-$kind"))
          List(Part.block(if now.contains(kind) then "row-wait" else "row-idle")(Part.text(about),
            Part.block("row-small")(Part.text(state))), Part.slot(s"r-$kind")) ++
            Option.when(s.learned.shown == kind && out.nonEmpty)(Part.code(out)) }
        val night = J.bool(j, "nightly")
        ask(if night then "Not by night" else "Every night", if night then "night_off" else "night_on", "night")
        rows ++ List(Part.block("small")(Part.text(if night then
          "By night too: the useless withdrawn, then new ones written, when nobody uses the model."
          else "By night: off.")), Part.slot("night"))
    val form = Form.one(Field.text("A rule of your own, one sentence"))
    val own = if !s.learned.runs.exists(_.isRight) then Nil else
      buttons(Button.submit("Tell every agent this", form)(r => Msg.LearnDo("teach", r): Msg).at("teach"))
      List(form, Part.slot("teach"))
    cards ++ List(Part.section("Learning from what went wrong")(body*)) ++ own

  /** THE LESSONS SCREEN: what waits for a person, then what agents are told; each whole, for its words are what is
   * approved. An action's card stands in the place of the lesson's buttons */
  def lessons(s: State): (List[Part], List[Button[Msg]]) =
    val buttons = List.newBuilder[Button[Msg]]
    def forbids(j: Json) = J.str(j, "constraints").filter(_.nonEmpty).map(c => s"Forbids the model to write: $c")
    def card(w: Json): Part =
      val in = J.get(w, "input").getOrElse(Json.Obj.empty)
      val call = J.str(w, "call").getOrElse("")
      buttons += Button("Approve", Style.Primary)(Msg.Verdict(call, true): Msg).at(s"w-$call")
      buttons += Button("Refuse", Style.Danger)(Msg.Verdict(call, false): Msg).at(s"w-$call")
      val does = if J.str(w, "tool").contains("lessons_approve") then "Tell every agent" else "Tell nobody"
      Part.block("call-wait")(Part.text(s"$does (${J.str(in, "id").getOrElse("")}):\n" +
        (J.str(in, "rule").toList ++ forbids(in)).mkString("\n")), Part.slot(s"w-$call"))
    val cards = s.waiting.toList.filter(w => J.str(w, "session").contains("lessons"))
    def about(w: Json) = J.get(w, "input").flatMap(J.str(_, "id")).getOrElse("")
    val all = s.learned.said.getOrElse(Nil)
    val ids = all.flatMap(J.str(_, "id")).toSet
    val (told, waits) = all.partition(J.bool(_, "told"))
    def row(l: Json): List[Part] =
      val id = J.str(l, "id").getOrElse("")
      val yes = J.bool(l, "told")
      val from = List(J.str(l, "added"), J.str(l, "why")).flatten.filter(_.nonEmpty).mkString(" · ")
      val asked = cards.filter(about(_) == id)
      if asked.isEmpty then
        if !yes then buttons += Button("Tell every agent", Style.Primary)(Msg.LessonDo(id, "approve"): Msg).at(s"l-$id")
        buttons += Button(if yes then "Stop telling it" else "Drop it")(Msg.LessonDo(id, "retire"): Msg).at(s"l-$id")
      Part.block(if yes then "row-idle" else "row-wait")(Part.text(
        (s"$id: ${J.str(l, "rule").getOrElse("")}" :: forbids(l).toList).mkString("\n")),
        Part.block("row-small")(Part.text(from))) ::
        (if asked.isEmpty then List(Part.slot(s"l-$id")) else asked.map(card))
    val lists = if s.learned.said.isEmpty then List(Part.block("small")(Part.text("Reading…"))) else (
      if waits.isEmpty then Nil else List(Part.section(s"Not told: ${waits.size}")(waits.flatMap(row)*))) ++ List(
      Part.section(s"Told to agents: ${told.size}")(
        (if told.isEmpty then List(Part.block("small")(Part.text("None yet."))) else told.flatMap(row))*))
    (Part.block("small")(Part.text("What went wrong before, as rules every agent reads at the start of a session. " +
      "New ones are told without asking you: stop those that are wrong.")) ::
      cards.filterNot(w => ids(about(w))).map(card) ++ learning(s, buttons += _) ++ lists, buttons.result())

  /** the calculators' actions that wait, each with its two buttons and what it is about */
  private def calcWaits(ws: List[Json], buttons: Button[Msg] => Unit): List[Part] =
    ws.map { w =>
      val in = J.get(w, "input").getOrElse(Json.Obj.empty)
      val what = J.str(in, "name").getOrElse("one for: " + J.str(in, "question").getOrElse("")) +
        J.str(in, "definition").fold("")("\n" + _.split("; ").mkString("\n"))
      val call = J.str(w, "call").getOrElse("")
      buttons(Button("Approve", Style.Primary)(Msg.Verdict(call, true): Msg).at(s"w-$call"))
      buttons(Button("Refuse", Style.Danger)(Msg.Verdict(call, false): Msg).at(s"w-$call"))
      Part.block("call-wait")(Part.text(J.str(w, "tool").getOrElse("").stripPrefix("calc_").capitalize + " " + what),
        Part.slot(s"w-$call"))
    }

  /** THE CALCULATORS SCREEN: what came of the messages, each calculator with its state and use, and, opened, its
   * formula, a try on values and what a person does with it — every one of these an action you approve */
  def calculators(s: State): (List[Part], List[Button[Msg]]) =
    val buttons = List.newBuilder[Button[Msg]]
    // what waits about the calculator that is open is in its place, where the button was pressed; the rest at the top
    val (here, others) = s.waiting.toList.filter(w => J.str(w, "session").contains("calc"))
      .partition(w => s.calc.open.nonEmpty && J.get(w, "input").flatMap(J.str(_, "name")).contains(s.calc.open))
    val waiting = calcWaits(others, buttons += _)
    s.calc.said match
      case None => (waiting :+ Part.block("small")(Part.text("Reading…")), buttons.result())
      case Some(said) =>
        val all = J.arr(said, "calculators").toList
        val shows = List[(String, String, Json => Boolean)](("all", "All", _ => true),
          ("waiting", "Waiting", c => J.str(c, "state").contains("waiting")),
          ("made", "Made", c => J.str(c, "kind").exists(Set("made", "relation"))),
          ("unused", "Never used", c => usage(c, "uses") == 0))
        shows.foreach((id, label, is) => buttons += Button(s"$label ${all.count(is)}",
          if s.calc.show == id then Style.Primary else Style.Plain)(Msg.CalcShow(id): Msg).at("show"))
        val shown = all.filter(shows.find(_._1 == s.calc.show).fold((_: Json) => true)(_._3))
          .sortBy(c => (!J.str(c, "state").contains("waiting"), -usage(c, "uses"), J.str(c, "name").getOrElse("")))
        val rows = shown.flatMap { c =>
          val name = J.str(c, "name").getOrElse("")
          buttons += Button(name)(Msg.CalcOpen(name): Msg).at(s"c-$name")
          val used = if usage(c, "uses") == 0 then "never used" else s"${usage(c, "uses")} uses, " +
            s"${usage(c, "answered")} with a result · ${seconds(usage(c, "millis"))} · ${ago(usage(c, "last"))}"
          val state = J.str(c, "state").getOrElse("")
          Part.block(if state == "waiting" then "row-wait" else if state == "suspended" || state == "off" then "row-off"
            else "row-idle")(Part.slot(s"c-$name"),
              Part.block("row-small")(Part.text(s"${stateWord(state)} · $used"))) ::
            (if s.calc.open == name then opened(s, c, name, buttons += _) ++ calcWaits(here, buttons += _) else Nil)
        }
        // asked for, not always there: the page puts the cursor in a screen's first field, wherever it is
        buttons += Button("Make one…")(Msg.CalcOpen(making): Msg).at("show")
        val make = if s.calc.open != making then Nil else
          val form = Form((Field.longText("A question of the kind, with all its values"),
            Field.text("Its right answer, if you know it")))
          buttons += Button.submit("Have it made", form)((q, a) => Msg.CalcMake(q, a): Msg).at("make")
          List(Part.section("A new one")(
            Part.text("The model writes the formula, code checks it, and it waits for you."), form, Part.slot("make")))
        val hidden = if shown.exists(J.str(_, "name").contains(s.calc.open)) then Nil else calcWaits(here, buttons += _)
        (waiting ++ hidden ++ messages(said) ++ List(Part.slot("show")) ++ make ++ rows, buttons.result())

  /** what is open when a new one is asked for: no calculator's name */
  private val making = "+"
  private def usage(c: Json, key: String): Long = J.get(c, "usage").fold(0L)(J.long(_, key))
  private def stateWord(state: String): String = state match
    case "waiting" => "waits for you"
    case "confirmed" => "confirmed"
    case "suspended" => "not used"
    case "off" => "switched off"
    case _ => "built in"

  /** uses a day, the last of them today */
  private def daily(title: String, counts: Vector[Json]): Part =
    val day = 86400000.0
    val today = System.currentTimeMillis().toDouble
    Part.series(title, "", 0)("uses" -> counts.zipWithIndex.collect { case (Json.Num(n), i) =>
      (today - (counts.size - 1 - i) * day) -> n.toDouble })

  private def messages(said: Json): List[Part] = J.get(said, "messages").toList.flatMap { m =>
    def n(key: String) = J.long(m, key)
    if n("looked") == 0 then List(Part.block("small")(Part.text("No messages counted yet.")))
    else List(Part.details("messages looked at" -> n("looked").toString,
      "answered exactly" -> s"${n("answer")} · ${seconds(n("answer_millis"))}",
      "values computed for the model" -> s"${n("findings")} · ${seconds(n("findings_millis"))}",
      "nothing to compute" -> s"${n("nothing")} · ${seconds(n("nothing_millis"))}"),
      daily("Messages a day", J.arr(m, "days"))) }

  private def opened(s: State, c: Json, name: String, button: Button[Msg] => Unit): List[Part] =
    def text(key: String) = J.str(c, key).getOrElse("")
    val (kind, state) = (text("kind"), text("state"))
    def does(label: String, op: String, style: Style = Style.Plain): Unit =
      button(Button(label, style)(Msg.CalcDo(name, op): Msg).at(s"do-$name"))
    val made = J.get(c, "made").toList.flatMap { m =>
      val inputs = J.arr(m, "inputs").flatMap(J.str(_, "name"))
      val cases = J.arr(m, "cases").toList
      def values(x: Json) = inputs.flatMap(i => J.get(x, "values").flatMap(J.str(_, i)).map(v => s"$i = $v"))
        .mkString("; ")
      val form = Form.one(Field.text("Try it on values").initially(
        cases.headOption.fold(inputs.map(_ + " = ").mkString("; "))(values)))
      button(Button.submit("Try", form)(v => Msg.CalcTry(name, v): Msg).at(s"try-$name"))
      List(Part.block("result")(Part.text(text("definition").split("; ").mkString("\n")))) ++
        cases.map(x => Part.block("small")(Part.text(s"${J.str(x, "question").getOrElse("")}\n${values(x)}" +
          J.str(x, "gives").fold("")(" → " + _)))) ++
        J.str(m, "suspended").map(why => Part.block("small")(Part.text(s"Not used: $why"))) ++
        List(form, Part.slot(s"try-$name")) ++
        Option.when(s.calc.tried.nonEmpty)(Part.info(s.calc.tried))
    }
    kind match
      case "made" =>
        if state != "confirmed" then does("The formula is right", "confirm", Style.Primary)
        if state == "suspended" then does("Use again, unconfirmed", "restore") else does("Do not use", "suspend")
        does("Remove", "remove", Style.Danger)
      case "relation" => does("The examples are right", "confirm", Style.Primary)
      case "solver" | "domain" =>
        if state == "off" then does("Switch on", "on", Style.Primary) else does("Switch off", "off")
      case _ => ()
    val counts = if usage(c, "uses") == 0 then Nil else List(
      Part.details("for a whole message" -> usage(c, "whole").toString, "for a part" -> usage(c, "part").toString,
        "asked by the model" -> usage(c, "asked").toString, "a program instead" -> usage(c, "program").toString,
        "nothing computed" -> usage(c, "refused").toString,
        "asked from" -> J.get(c, "usage").toVector.flatMap(J.arr(_, "clients")).map(x =>
          s"${J.str(x, "client").getOrElse("")} ${J.long(x, "uses")}").mkString(", ")),
      daily("Uses a day", J.get(c, "usage").fold(Vector.empty)(J.arr(_, "days"))))
    Part.text(text("about")) :: made ++ counts ++ List(Part.slot(s"do-$name"))

  // ---- THE LOOP: okay-loop's board of a project as the command says it; its run started or stopped, by the policy
  private def liveLoop(s: State): (State, List[Ask]) =
    if s.loop.project.isEmpty then (s, Nil)
    else
      val turn = s.loop.turn + 1
      val t = s.copy(loop = s.loop.copy(kind = "live", turn = turn, text = "", diff = None))
      (t, List(liveAsk(t.loop, 0)))
  /** the steps after those read; asked again while this screen is looked at, by the last that asked */
  private def liveAsk(l: LoopS, wait: Int): Ask = act("loop.live", "project" -> Json.Str(l.project),
    "run" -> Json.Str(l.live.run.toString), "from" -> Json.Str(l.live.next.toString),
    "after" -> Json.Str(wait.toString))(
    (st, r) => if st.loop.turn != l.turn || st.loop.kind != "live" || st.place != "loop" then st else r match
      case Left(e) => st.copy(problem = Some(e))
      case Right(j) =>
        val was = st.loop.live
        val (run, from) = (J.long(j, "run"), J.long(j, "from").toInt)
        val came = J.arr(j, "steps").flatMap(Step.fromJson)
        val on = run == was.run && from == was.next
        // the page keeps the last thousand: a night's run has many more
        val steps = if on then was.steps ++ came else came
        val first = (if on then was.first else from) + math.max(0, steps.size - 1000)
        val now = J.get(j, "now").flatMap(n => J.str(n, "task").map(t => t + J.str(n, "role").fold("")(" — " + _) +
          J.str(n, "model").fold("")(m => s", ${m.split('/').last}"))).getOrElse("")
        val next = st.loop.copy(running = J.bool(j, "running"), live = LiveS(run, J.long(j, "next").toInt, first,
          steps.takeRight(1000), now, J.long(j, "quiet"), read = true))
        st.copy(loop = next.copy(poll = Some(liveAsk(next, if next.running then 2000 else 8000)))))
  private def readLoop(s: State, kind: String): (State, List[Ask]) =
    if s.loop.project.isEmpty then (s, Nil)
    else (s.copy(loop = s.loop.copy(kind = kind, asking = true)), List(act(s"loop.$kind",
      "project" -> Json.Str(s.loop.project))((st, r) => r match
        case Left(e) => st.copy(problem = Some(e), loop = st.loop.copy(asking = false))
        case Right(j) => st.copy(loop = st.loop.copy(text = J.str(j, "text").getOrElse(""), running = J.bool(j, "running"),
            asking = false)))))
  private def loopBranches(s: State): (State, List[Ask]) =
    val got = (st: State, r: Either[String, Json]) => r match
      case Left(e) => st.copy(problem = Some(e), loop = st.loop.copy(asking = false))
      case Right(j) =>
        val bs = J.arr(j, "branches").map(b => (J.str(b, "branch").getOrElse(""), J.long(b, "ahead").toInt,
          J.str(b, "subject").getOrElse("")))
        st.copy(loop = st.loop.copy(asking = false, branches = bs))
    (s.copy(loop = s.loop.copy(kind = "branches", asking = true, diff = None)),
      List(act("loop.branches", "project" -> Json.Str(s.loop.project))(got)))
  private def loopDiff(s: State, b: String): (State, List[Ask]) =
    val got = (st: State, r: Either[String, Json]) => r match
      case Left(e) => st.copy(problem = Some(e))
      case Right(j) => st.copy(loop = st.loop.copy(diff = Some(b -> (J.str(j, "stat").getOrElse("") + "\n" +
          J.str(j, "diff").getOrElse("")))))
    (s, List(act("loop.diff", "project" -> Json.Str(s.loop.project), "branch" -> Json.Str(b))(got)))
  private def loopMerge(s: State, b: String): (State, List[Ask]) =
    val got = (st: State, r: Either[String, Json]) => r match
      case Left(e) => st.copy(problem = Some(e))
      case Right(j) => st.copy(note = Some(if J.str(j, "state").contains("waiting") then "Waiting for your approval below."
        else "Done."))
    (s.copy(problem = None, note = None),
      List(act("loop.merge", "project" -> Json.Str(s.loop.project), "branch" -> Json.Str(b))(got)))
  private def loopDo(s: State, kind: String): (State, List[Ask]) =
    (s.copy(problem = None, note = None), List(act(kind, "project" -> Json.Str(s.loop.project))((st, r) => r match
      case Left(e) => st.copy(problem = Some(e))
      case Right(j) => st.copy(note = Some(if J.str(j, "state").contains("waiting") then "Waiting for your approval below."
          else "Done.")))))

  def loop(s: State): (List[Part], List[Button[Msg]]) =
    val l = s.loop
    val boards = l.projects.getOrElse(Vector.empty)
    val pick = Field.choice("Project", boards.map(p => short(p) -> p)*)
    val form = Form.one(if boards.contains(l.project) then pick.initially(l.project) else pick)
    val buttons = List.newBuilder[Button[Msg]]
    buttons += Button.submit("Open", form)(Msg.LoopPick(_): Msg).at("project")
    if l.project.nonEmpty then
      buttons += Button("Live", if l.kind == "live" then Style.Primary else Style.Plain)(Msg.LoopLive: Msg).at("acts")
      buttons += Button("Board", if l.kind == "status" then Style.Primary else Style.Plain)(Msg.LoopRead("status"): Msg).at("acts")
      buttons += Button("Cost", if l.kind == "cost" then Style.Primary else Style.Plain)(Msg.LoopRead("cost"): Msg).at("acts")
      buttons += Button("Night", if l.kind == "night" then Style.Primary else Style.Plain)(Msg.LoopNight: Msg).at("acts")
      buttons += Button("Branches", if l.kind == "branches" then Style.Primary else Style.Plain)(Msg.LoopBranches: Msg).at("acts")
      buttons += (if l.running then Button("Stop the loop", Style.Danger)(Msg.LoopStop: Msg).at("acts")
        else Button("Run the loop", Style.Primary)(Msg.LoopRun: Msg).at("acts"))
    val waits = s.waiting.toList.filter(w => J.str(w, "session").contains("loop")).map { w =>
      val call = J.str(w, "call").getOrElse("")
      buttons += Button("Approve", Style.Primary)(Msg.Verdict(call, true): Msg).at(s"w-$call")
      buttons += Button("Refuse", Style.Danger)(Msg.Verdict(call, false): Msg).at(s"w-$call")
      Part.block("call-wait")(Part.text(J.str(w, "tool").getOrElse("").stripPrefix("loop_").capitalize + " " +
        J.get(w, "input").flatMap(J.str(_, "project")).map(short).getOrElse("") + " — waiting for you"), Part.slot(s"w-$call"))
    }
    val shown = if l.projects.exists(_.isEmpty) then List(Part.block("small")(Part.text("No project has a LOOP.md yet.")))
      else if l.project.isEmpty then List(Part.block("small")(Part.text("Choose a project with a board.")))
      else List(Part.block("small")(Part.text(s"${short(l.project)} · " + (if l.running then "the loop runs" else "no loop runs") +
        (if l.asking then " · reading…" else "")))) ++
        (if l.text.isEmpty then Nil else List(Part.block("result")(Part.text(l.text))))

    val branches = if l.kind != "branches" then Nil else if l.branches.isEmpty then List(Part.block("small")(Part.text("No loop branches.")))
      else l.branches.toList.flatMap { (b, ahead, sub) =>
        buttons += Button("Diff")(Msg.LoopDiff(b): Msg).at(s"b-$b")
        if ahead > 0 then buttons += Button("Merge", Style.Danger)(Msg.LoopMerge(b): Msg).at(s"b-$b")
        List(Part.block("row-small")(Part.text(s"$b · ${if ahead > 0 then s"$ahead ahead" else "merged"} · $sub"), Part.slot(s"b-$b")))
      } ++ l.diff.toList.flatMap((b, d) => List(Part.block("small")(Part.text(b)), Part.block("diff")(Part.text(d.take(20000)))))
    val live = if l.kind != "live" || l.project.isEmpty || !l.live.read then Nil
      else if l.live.run == 0 then List(Part.block("small")(Part.text("No run has been here yet, or okay-loop is " +
        "older than this screen.")))
      else
        val (items, more) = flow(s, l.live.steps, s"loop-${l.live.run}-", l.live.first, "", l.running, false)
        buttons ++= more
        val now = if !l.running then "The run is over. What it did:" else
          (if l.live.now.isEmpty then "Begins…" else l.live.now) +
            (if l.live.quiet < 20000 then "" else s" · silent for ${lasted(l.live.quiet)}")
        val before = if l.live.first <= 1 then Nil
          else List(Part.block("small")(Part.text("The steps before these are not shown.")))
        before ++ items :+ Part.block("small")(Part.text(now))
    (waits ++ List(Part.block("new")(form), Part.slot("project"), Part.slot("acts")) ++ shown ++ live ++ branches,
      buttons.result())

  def policy(s: State): (List[Part], List[Button[Msg]]) =
    val form = Form.one(Field.longText("The policy").initially(s.info.policy))
    val notes = (if s.info.policyError.nonEmpty then List(Part.problem(s"It does not compile, so every call is " +
      s"refused: ${s.info.policyError}")) else Nil) ++ (if s.saved then List(Part.info("Saved: it decides the " +
      "next call.")) else Nil)
    val sandbox = "The sandbox: " + (if !s.info.rozum then "none — install rozum to run the agents jailed (writes " +
      "only in the project, secrets unreadable)" else "rozum — local models in it; Claude " +
      (if s.info.claudeJailed then "in it too" else "outside it (a token from `claude setup-token` in " +
        "~/.okay-remote/claude-token jails it too)"))
    (List(Part.block("small")(Part.text("Every tool call of every session is decided by this policy, in " +
      "okay-guard's language: allow, ask (your phone), or deny. cwd is the project's directory.")),
      Part.block("small")(Part.text(sandbox))) ++ notes ++ List(Part.block("policy")(form)),
      List(Button.submit("Save", form)(Msg.PolicySave(_): Msg)))

  /** TELEGRAM: told when something waits — linked by a link the bot takes, or unlinked */
  def telegram(s: State): (List[Part], List[Button[Msg]]) =
    if s.info.bot.isEmpty then (Nil, Nil)
    else if s.info.linked then (List(Part.block("telegram")(Part.text("Telegram: linked — @" + s.info.bot +
      " tells you when a call waits and when an agent is done (only that, never what)."), Part.slot("tg"))),
      List(Button("Unlink Telegram", Style.Danger)(Msg.TelegramUnlink: Msg).at("tg")))
    else
      val problem = if s.info.tgProblem.nonEmpty then List(Part.problem(s.info.tgProblem)) else Nil
      if s.info.tgSent then
        val form = Form.one(Field.text("The code @" + s.info.bot + " sent you"))
        val parts = (Part.text("Telegram: type the code the bot just sent to your chat.") :: problem) :+ form
        (List(Part.block("telegram")(parts*)), List(Button.submit("Link", form)(Msg.TelegramConfirm(_): Msg)))
      else
        val form = Form.one(Field.text("Your Telegram chat id").initially(s.info.tgSuggest))
        val parts = (Part.text("Telegram: be told when a call waits, with the page closed — by @" + s.info.bot +
          ". It sends a code to your chat; type it here.") :: problem) :+ form
        (List(Part.block("telegram")(parts*)),
          List(Button.submit("Send me a code", form)(Msg.TelegramVerify(_): Msg)))

  def phone(s: State): (List[Part], List[Button[Msg]]) =
    val token = s.address.split("\\?t=").drop(1).headOption.getOrElse("")
    val port = s.address.split("://").drop(1).headOption.flatMap(_.split('/').headOption).flatMap(_.split(':')
      .drop(1).headOption).getOrElse("7788")
    val lan = s.info.addresses.map(a => s"http://$a:$port/?t=$token")
    val warning = Part.block("small")(Part.text("Whoever has this code runs agents on this machine: show it to " +
      "no one " +
      "else. To shut every paired phone out: okay-remote --pair-again."))
    val (tgParts, tgButtons) = telegram(s)
    if s.address.isEmpty then
      // through the relay: this phone is paired
      (List(Part.info("This phone is paired: your sessions reach it through the relay, sealed end to end."),
        Part.slot("unpair")) ++ tgParts, List(Button("Copy the pairing link")(Msg.CopyPairing: Msg).at("unpair"),
        Button("Unpair this phone", Style.Danger)(Msg.Unpair: Msg).at("unpair")) ++ tgButtons)
    else if s.info.pair.nonEmpty then
      (List(Part.block("small")(Part.text("Scan it with your phone: it works from anywhere, through the relay, " +
        "sealed end to end.")), Part.block("qr")(Part.qr(s.info.pair, "pair your phone"))) ++
        lan.map(u => Part.block("small")(Part.text(s"On the same network: $u"))) ++ (warning :: tgParts), tgButtons)
    else if lan.nonEmpty then
      (lan.map(u => Part.block("qr")(Part.qr(u, "this page on your phone"), Part.block("address")(Part.text(u)))) :+
        warning, Nil)
    else (List(Part.info("To work from your phone, start okay-remote with --relay (from anywhere, through the " +
      "relay, sealed end to end) or --lan (on the same network); a QR code shows here then.")), Nil)
