package okay.remote

import okay.effects.json.{Descent, Json}
import okay.guard.{Action, Chain, Decision, Entry, Gate, Judged, Judging, Ledger, Outcome, Verdict}
import okay.guard.acp.{AcpClient, AgentKind, Agents, Event, Host, Line}
import okay.guard.policy.{Act, History, Outcome as Ended}
import okay.scala3.*
import okay.scala3.std.{Async, Clock, Level, Log, Random}
import scala.collection.mutable
import scala.concurrent.{Future, Promise}
import scala.util.{Failure, Success}

/** THE AUDIT JOURNAL, as okay-guard keeps it (its `Ledger`'s records, chained): a record written; a policy's text kept
 * once by its hash */
trait Audit:
  def record(r: Json): Unit
  def policy(hash: String, text: String): Unit
object Audit:
  val none: Audit = new Audit:
    def record(r: Json): Unit = ()
    def policy(hash: String, text: String): Unit = ()

/** an agent's process: a line to it, its lines, its end (okay-guard-acp's `Line`) */
trait Agent extends Line

/** PATHS AS THE PROJECTS ARE: kept real-pathed, and macOS's own links — /tmp, /var, /etc — are /private/… */
object Paths:
  def real(path: String): String =
    if Seq("/tmp", "/var", "/etc").exists(r => path == r || path.startsWith(r + "/")) then "/private" + path else path

/** A CALL AUDITED: the act, the word decided then, the verdict now (with what came before it), and why */
final case class Audited(act: Act, then_ : String, now: String, why: String)

/** THE MODELS A SESSION MAY RUN ON: Claude's, the local ones through rozum, and okay-llm's gateway (okay-mlx) */
object Models:
  /** what a session may run on here: Claude Code with Claude or a local model, and the ACP agents installed */
  def here[R[_]](using In[Processes, R]): List[(String, String)] ! R =
    val wanted = ("claude" :: "okay-agent" :: Agents.all.flatMap(_.needs)).distinct
    wanted.foldLeft(pure[Map[String, Boolean], R](Map.empty))((acc, n) =>
      acc.flatMap(m => Processes.onPath[R](n).map(b => m + (n -> b)))).flatMap(has =>
      (if has("claude") || has("opencode") || has("okay-agent") then okayMlx[R]
        else pure[List[(String, String)], R](Nil)).map(gw =>
        (if has("claude") then all ++ gw else Nil) ++
          Agents.all.filter(_.needs.forall(has)).map(a => s"acp:${a.id}" -> a.label) ++
          (if has("opencode") then gw.map((id, label) => s"acp:opencode@$id" ->
            label.replace("Local · ", "opencode · ")) else Nil) ++
          (if has("okay-agent") then gw.map((id, label) => s"acp:okay-agent@$id" ->
            label.replace("Local · ", "okay-agent · ")) else Nil)))

  /** an ACP agent a session runs, and what its process adds to the environment: one of okay-guard's, or opencode
   * on okay-llm's gateway (`acp:opencode@okay:<repo>`) — the okay-mlx provider and that model given it inline */
  def acp(model: String, session: String = ""): Option[(AgentKind, Map[String, String])] =
    if model.startsWith("acp:okay-agent@okay:") then
      Some(okayAgent -> Map("OKAY_AGENT_MODEL" -> model.stripPrefix("acp:okay-agent@okay:"),
        "OKAY_AGENT_URL" -> s"$gateway/v1"))
    else if model.startsWith("acp:opencode@okay:") then
      val repo = model.stripPrefix("acp:opencode@okay:")
      Agents.of("acp:opencode").map(_ -> Map("OPENCODE_CONFIG_CONTENT" -> opencodeOn(Some(repo), session)))
    else if model == "acp:opencode" then Agents.of(model).map(_ -> Map("OPENCODE_CONFIG_CONTENT" -> opencodeOn(None, session)))
    else Agents.of(model).map(_ -> Map.empty)

  /** okay-agent (okay-effects/okay-agent) as an ACP agent: its files and commands all through the client, so the
   * gate weighs each; an MCP tool that may change something asked through request_permission */
  val okayAgent: AgentKind = AgentKind("okay-agent", "okay-agent", List("okay-agent", "acp"), List("okay-agent"),
    "files and commands through the client; MCP tools that change things asked")

  /** opencode asks for every tool — through ACP's request_permission, so the gate decides each: left to itself it
   * runs its shell without asking (seen: a command run, the gate never told) */
  private val opencodeAsks = Json.obj("*" -> Json.Str("ask"), "edit" -> Json.Str("ask"), "bash" -> Json.Str("ask"),
    "webfetch" -> Json.Str("ask"), "external_directory" -> Json.Str("ask"))

  /** opencode's config given it inline: every tool asked; on okay-llm's gateway, its provider (OpenAI's API, the
   * gateway's URL) and `repo` the model */
  def opencodeOn(repo: Option[String], session: String = ""): String = Json.print(Json.Obj(Vector("permission" -> opencodeAsks) ++
    repo.toVector.flatMap(r => Vector(
      "provider" -> Json.obj("okay-mlx" -> Json.obj(
        "npm" -> Json.Str("@ai-sdk/openai-compatible"), "name" -> Json.Str("okay-mlx (local MLX)"),
        "options" -> Json.Obj(Vector("baseURL" -> Json.Str(s"$gateway/v1"), "apiKey" -> Json.Str("local")) ++
          (if session.isEmpty then Vector.empty else Vector("headers" -> Json.obj(sessionHeader -> Json.Str(session))))),
        "models" -> Json.obj(r -> Json.obj("name" -> Json.Str(r), "tool_call" -> Json.Bool(true))))),
      "model" -> Json.Str(s"okay-mlx/$r")))))

  /** the models okay-llm's gateway has (its `/v1/models`, the one loaded first): one at a time in memory, the one a
   * session names loaded in place of the other; none when no gateway answers */
  def okayMlx[R[_]](using In[Processes, R]): List[(String, String)] ! R =
    Processes.run[R](List("curl", "-s", "-m", "2", s"$gateway/v1/models"), "/", 100000).map((code, out) =>
      if code != 0 then Nil
      else
        scala.util.Try(Json.fromText(out)("data").list.map(_("id").string).toList).getOrElse(Nil).zipWithIndex
          .map((id, i) =>
            s"okay:$id" -> s"Local · ${id.split('/').last} (okay-mlx${if i == 0 then ", loaded" else ""})"))
  /** what goes through the policy for a session on it */
  def through(model: String): String =
    acp(model).fold("every tool call (Claude Code's hook)")(_._1.through)
  /** okay-llm's gateway (`okay-mlx serve 8090`): a session's model named in each request (Claude Code's `--model`),
   * the gateway loading it in place of the one it has */
  /** the header that names the session to the gateway, which shows it beside the client (`session` in its status) */
  val sessionHeader = "x-okay-session"
  val gateway = "http://127.0.0.1:8090"
  val all: List[(String, String)] = List(
    "claude:sonnet" -> "Claude Sonnet", "claude:opus" -> "Claude Opus", "claude:haiku" -> "Claude Haiku",
    "local:mlx-community:Qwen3.6-35B-A3B-4bit" -> "Local · Qwen3.6 35B (rozum)",
    "local:mlx-community:Qwen3.5-4B-MLX-4bit" -> "Local · Qwen3.5 4B (rozum)")
  def local(model: String): Boolean = model.startsWith("local:") || model.startsWith("okay:")

  /** the command of a session's agent and what it adds to the environment: Claude Code, steered by lines of JSON,
   * every tool call through the hook; in rozum's jail where it can be (specs/remote.md, "Safety, in layers") */
  def command(model: String, settings: String, resume: String, jail: Jail, session: String = ""): (List[String], Map[String, String]) =
    val claude = List("claude", "-p", "--input-format", "stream-json", "--output-format", "stream-json", "--verbose",
      "--permission-mode", "default", "--settings", settings) ++
      (if resume.nonEmpty then List("--resume", resume) else Nil)
    if model.startsWith("local:") then
      (List("rozum", "launch", "--offline", "--model", model.stripPrefix("local:"), "--") ++ claude, Map.empty)
    else if model.startsWith("okay:") then
      // Claude Code on okay-llm's gateway, the model named: in rozum's jail where there is one, its network that
      // port alone (its proxy passes the model's name through; its own name for the small requests switches none)
      val repo = model.stripPrefix("okay:")
      val withModel = if repo.startsWith("http") then claude else claude ++ List("--model", repo)
      val env = Map("ANTHROPIC_BASE_URL" -> gateway, "ANTHROPIC_API_KEY" -> "local") ++
        (if session.isEmpty then Map.empty else Map("ANTHROPIC_CUSTOM_HEADERS" -> s"$sessionHeader: $session"))
      if jail.rozum then (List("rozum", "launch", "--gateway-url", gateway, "--") ++ withModel, env)
      else (withModel, env)
    else
      val withModel = claude ++ List("--model", model.stripPrefix("claude:"))
      jail.claudeToken match
        case Some(token) if jail.rozum => (List("rozum", "launch", "--no-model", "--") ++ withModel,
            Map("CLAUDE_CODE_OAUTH_TOKEN" -> token, "ROZUM_SANDBOX_NETWORK" -> "full"))
        case _ => (withModel, Map.empty)

/** what the machine has for the jail: rozum, and a token for Claude that needs no keychain */
final case class Jail(rozum: Boolean = false, claudeToken: Option[String] = None):
  def claudeJailed: Boolean = rozum && claudeToken.nonEmpty

/**
 * THE REMOTE: the projects, the sessions, each session's agent and its steps, the policy deciding every tool call,
 * the calls that wait for a person. Its work is programs over its `World` — the machine's files and processes, the
 * pages, the time, randomness, the log — run in a place by `World.run` (the JVM's ports in `daemon/`, a test's in
 * memory); its own memory is this object's. The page's acts in (`act`), the agent's hook in (`hook`), every answer
 * given when its program ends.
 */
final class Remote(ports: World.Ports, port: () => Int, judgeOf: String => Either[String, Judge],
                   audit: Audit = Audit.none):
  import J.*
  type W[X] = World[X]
  private given scala.concurrent.ExecutionContext = ports.ec

  /** a program of the remote run in its place; what it ends with to `done` */
  def go[A](p: A ! W)(done: A => Unit = (_: A) => ()): Unit = World.run(ports)(p).onComplete {
    case Success(a) => done(a)
    case Failure(e) => val _ = ports.log(Log.Entry(Level.Error, s"okay-remote: ${Option(e.getMessage).getOrElse(e)}"))
  }
  /** a program run for what it does: nothing waits for its end */
  private def fire(p: Unit ! W): Unit = go(p)(_ => ())
  private def unit: Unit ! W = pure(())
  private def each[A, B](xs: Iterable[A])(f: A => B ! W): List[B] ! W =
    xs.foldLeft(pure[List[B], W](Nil))((acc, a) => acc.flatMap(l => f(a).map(_ :: l))).map(_.reverse)
  private def all(ps: Iterable[Unit ! W]): Unit ! W = ps.foldLeft(unit)((a, b) => a.flatMap(_ => b))
  private def hex(bytes: Int): String ! W =
    each(0 until (bytes + 7) / 8)(_ => Random.long[W]).map(_.map(n => f"$n%016x").mkString.take(bytes * 2))

  // ---- ITS MEMORY

  var base: String = ""
  private def file(s: String) = s"$base/$s"
  private val sessions = mutable.LinkedHashMap.empty[String, Session]
  private val kept = mutable.Map.empty[String, Vector[Step]]
  /** the last link of each session's chain: its sequence number and hash */
  private val heads = mutable.Map.empty[String, (Long, String)]
  private final case class Live(agent: Agent, key: String, acp: Option[AcpClient] = None)
  private val live = mutable.Map.empty[String, Live]
  private final case class Wait(session: String, id: String, tool: String, input: Json, why: String,
    answer: Verdict => Unit)
  private val waits = mutable.LinkedHashMap.empty[String, Wait]
  private var judge: Either[String, Judge] = Left("not read yet")
  private var policyNow: String = Defaults.policy
  /** when each session's turn began: its end's time is the remote's own */
  private val turns = mutable.Map.empty[String, Long]
  /** when a session's words as they come were last told the pages */
  private val typed = mutable.Map.empty[String, Long]
  var jail: Jail = Jail()
  val askFor: Int = 10 * 60 * 1000

  /** a session's project and model, by its id (what a notification may say of it) */
  def about(id: String): Option[(String, String)] = sessions.get(id).map(x => (x.project, x.model))
  def policy: String = policyNow

  /** started: its home, the policy, the jail there is, the sessions kept */
  def start(done: () => Unit = () => ()): Unit = go(starting)(_ => done())
  def starting: Unit ! W =
    for
      home <- Files.home[W]
      _ = base = s"$home/.okay-remote"
      text <- Files.read[W](file("policy.policy"))
      _ = { policyNow = text.getOrElse(Defaults.policy); judge = judgeOf(policyNow) }
      _ <- judge.fold(e => Log.warn[W](s"okay-remote: the policy does not compile, every call is refused: $e"),
        _ => unit)
      _ = keepPolicy()
      rozum <- Processes.onPath[W]("rozum")
      token <- Files.read[W](file("claude-token"))
      _ = jail = Jail(rozum, token.map(_.trim).filter(_.nonEmpty))
      names <- Files.entries[W](file("sessions"))
      texts <- each(names.filter(_.endsWith(".json")))(n => Files.read[W](file(s"sessions/$n")))
    yield texts.flatten.flatMap(t => Descent.parse(t).toOption).flatMap(Session.fromJson).sortBy(_.updated)
      .foreach(s => sessions(s.id) = s.copy(running = false, busy = false, waiting = 0))

  // ---- THE PROJECTS: the directories with `.git` under the roots (`~/.okay-remote/roots`, a line each)

  def roots: List[String] ! W = Files.read[W](file("roots")).flatMap(r =>
    r.map(_.linesIterator.map(_.trim).filter(_.nonEmpty).toList).filter(_.nonEmpty) match
      case Some(rs) => pure(rs)
      case None => Files.home[W].map(h => List(s"$h/work")))
  def projects: List[String] ! W =
    def under(d: String, depth: Int): List[String] ! W = Files.entries[W](d).flatMap(names =>
      if names.contains(".git") then pure(List(d))
      else if depth == 0 then pure(Nil)
      else each(names.filterNot(_.startsWith(".")).sorted)(n => under(s"$d/$n", depth - 1)).map(_.flatten))
    roots.flatMap(rs => each(rs)(r => Files.real[W](r).flatMap(under(_, 2)))).map(_.flatten.distinct)

  // ---- WHAT THE PAGE ASKS

  def snapshot: Json ! W =
    for
      ps <- projects
      ms <- Models.here[W]
    yield Json.Obj(Vector(
      "projects" -> Json.Arr(ps.map(Json.Str(_)).toVector),
      "sessions" -> Json.Arr(sessions.values.toVector.reverse.map(s => summary(s).toJson)),
      "models" -> Json.Arr(ms.map((k, l) => Json.obj("id" -> Json.Str(k), "label" -> Json.Str(l),
        "through" -> Json.Str(Models.through(k)))).toVector),
      "policy" -> Json.Str(policyNow), "policyError" -> Json.Str(judge.left.getOrElse("")),
      "jail" -> Json.obj("rozum" -> Json.Bool(jail.rozum), "claude" -> Json.Bool(jail.claudeJailed))))

  /** an act of the page, answered when its program ends */
  def act(body: Json)(answer: Either[String, Json] => Unit): Unit = go(acting(body))(answer)

  // THE MONITOR (specs/remote.md): the sources of `monitors.json` (okay-mlx's gateway with none), read over loopback
  private val monitorBytes = 2000000
  private def sources: Either[String, Vector[Source]] ! W =
    Files.read[W](file("monitors.json")).map {
      case None => Right(Vector(Monitors.default))
      case Some(text) => Monitors.parse(text).left.map(e => s"monitors.json: $e") }

  /** an action of a source (Cancel, Unload): an okay-guard `Action` — service `monitor`, operation `monitor_<name>`, the
   * source its argument — decided by the policy like a tool call (the default policy asks); asked, the phone's card
   * waits under the session `monitor`, and the act answers `waiting` at once; allowed, or once approved, the post is
   * made and the pages told (`monitor`: ok, text). Refused or timed out: nothing is posted */
  private val monitorAsked = mutable.Map.empty[String, Promise[Unit]]
  private def monitorDo(name: String, action: String): Either[String, Json] ! W =
    sources.flatMap {
      case Left(e) => pure(Left(e))
      case Right(all) => all.find(_.name == name).flatMap(src => src.actions.get(action).map(src -> _)) match
        case None => pure(Left("no such action"))
        case Some((src, path)) =>
          guarded("monitor", action, Seq("source" -> src.name), Loopback.post[W](src.base + path)) { (id, r) =>
            Json.obj("call" -> Json.Str(id), "source" -> Json.Str(src.name), "name" -> Json.Str(action),
              "ok" -> Json.Bool(r.isRight), "text" -> Json.Str(r.fold(e => e, _.take(200)))) }
    }

  /** a session of a source (a client of the gateway) held, released, given a priority or stopped: an action by the policy
   * (`monitor_pause`, `monitor_resume`, `monitor_priority`, `monitor_stop`), the source's own `session` path posted a
   * body made here from a fixed few fields — the client a plain name, the priority a small number */
  private def monitorSession(body: Json): Either[String, Json] ! W =
    val client = str(body, "client").getOrElse("")
    val op = str(body, "op").getOrElse("")
    val value = str(body, "value").getOrElse("").filter(c => c.isDigit || c == '-').take(3).toIntOption.getOrElse(0).max(-9).min(9)
    val fields: Option[Seq[(String, Json)]] = op match
      case "pause" => Some(Seq("paused" -> Json.Bool(true)))
      case "resume" => Some(Seq("paused" -> Json.Bool(false)))
      case "priority" => Some(Seq("priority" -> Json.num(value)))
      case "stop" => Some(Seq("cancel" -> Json.Bool(true)))
      case _ => None
    if fields.isEmpty || client.isEmpty || client.length > 80 || !client.forall(c => c.isLetterOrDigit || "-_@.?".contains(c)) then
      pure(Left("no such session action"))
    else sources.flatMap {
      case Left(e) => pure(Left(e))
      case Right(all) => all.find(_.name == str(body, "source").getOrElse("")).filter(_.session.nonEmpty) match
        case None => pure(Left("no such source"))
        case Some(src) =>
          val post = Json.print(Json.Obj(("client" -> Json.Str(client)) +: fields.get.toVector))
          guarded("monitor", op, Seq("source" -> src.name, "client" -> client) ++
            (if op == "priority" then Seq("priority" -> value.toString) else Nil),
            Loopback.post[W](src.base + src.session, 5000, post)) { (id, r) =>
            Json.obj("call" -> Json.Str(id), "source" -> Json.Str(src.name), "name" -> Json.Str(s"$op $client"),
              "ok" -> Json.Bool(r.isRight), "text" -> Json.Str(r.fold(e => e, _.take(200)))) }
    }

  // THE CALCULATORS of the abilities (specs/remote.md, "The calculators"): read, tried and made through the source;
  // a person's word on one written to the files the source reads, for the source takes no request that gives it

  /** the source, and one of its calculators as it tells it now */
  private def calculator(body: Json): Either[String, (Source, Json)] ! W =
    calculatorsOf(body).flatMap {
      case Left(e) => pure(Left(e))
      case Right(src) => read(src.name, _.calculators, "").map(_.flatMap(j => J.arr(j, "calculators")
        .find(c => str(c, "name").exists(str(body, "name").contains)).map(src -> _).toRight("no such calculator"))) }
  private def calculatorsOf(body: Json): Either[String, Source] ! W = sources.map(_.flatMap(
    _.find(s => str(body, "source").contains(s.name) && s.calculators.nonEmpty).toRight("no such source")))

  /** one tried on values: nothing is changed, so nobody is asked */
  private def calcTry(body: Json): Either[String, Json] ! W = calculator(body).flatMap {
    case Left(e) => pure(Left(e))
    case Right((src, c)) =>
      val values = J.get(body, "values").collect { case Json.Obj(fs) => Json.Obj(fs.collect {
        case (k, Json.Str(v)) if k.length <= 40 && v.length <= 80 => k -> Json.Str(v) }) }.getOrElse(Json.Obj.empty)
      Loopback.post[W](src.base + src.calculators, 10000, Json.print(Json.obj("action" -> Json.Str("try"),
        "name" -> J.get(c, "name").getOrElse(Json.Null), "values" -> values)))
        .map(_.flatMap(said => Descent.parse(said).left.map(_ => s"${src.name}: not JSON"))) }

  private def calcTold(source: String, name: String)(id: String, r: Either[String, String]): Json =
    Json.obj("call" -> Json.Str(id), "source" -> Json.Str(source), "name" -> Json.Str(name),
      "ok" -> Json.Bool(r.isRight), "text" -> Json.Str(r.merge.take(1000)))

  /** one made by the model for a question: minutes of its work, so by the policy */
  private def calcMake(body: Json): Either[String, Json] ! W = calculatorsOf(body).flatMap {
    case Left(e) => pure(Left(e))
    case Right(_) if str(body, "question").forall(_.isBlank) => pure(Left("a question of the kind is wanted"))
    case Right(src) =>
      val question = str(body, "question").getOrElse("").take(2000)
      val answer = str(body, "answer").map(_.trim.take(200)).filter(_.nonEmpty)
      val post = Json.print(Json.Obj(Vector("action" -> Json.Str("make"), "question" -> Json.Str(question)) ++
        answer.map("answer" -> Json.Str(_))))
      guarded("calc", "make", Seq("source" -> src.name, "question" -> question),
        Loopback.post[W](src.base + src.calculators, 600000, post).map(_.map(said =>
          Descent.parse(said).toOption.flatMap(str(_, "said")).getOrElse(said))))(calcTold(src.name, "make")) }

  /** a person's word on one, an action by the policy: `confirm`, `suspend`, `restore`, `remove` of one that was made,
   * `confirm` of a relation, `on` and `off` of a built-in one. What is confirmed is the definition the card shows: one
   * changed since is another, and waits again */
  private def calcDo(body: Json): Either[String, Json] ! W = calculator(body).flatMap {
    case Left(e) => pure(Left(e))
    case Right((src, _)) if src.taught.isEmpty => pure(Left(s"${src.name} has no folder of what was taught"))
    case Right((src, c)) =>
      val (name, kind, op) = (str(c, "name").getOrElse(""), str(c, "kind").getOrElse(""), str(body, "op").getOrElse(""))
      val definition = str(c, "definition").getOrElse("")
      def made(act: String => Either[String, String] ! W) =
        Option.when(kind == "made" && name.matches("[a-z0-9-]+"))(act)
      val does: Option[String => Either[String, String] ! W] = (kind, op) match
        case ("made", "confirm") if definition.nonEmpty =>
          made(rewritten(name, Vector("confirmed" -> Json.Str(definition))))
        case (_, "suspend") => made(rewritten(name, Vector("suspended" -> Json.Str("by a person, from the phone"))))
        case (_, "restore") => made(rewritten(name, Vector.empty))
        case (_, "remove") => made(dir => Files.read[W](s"$dir/calculators/$name.json").flatMap {
          case None => pure(Left("its file is gone"))
          case Some(text) => Files.save[W](s"$dir/calculators/removed/$name.json", text)
            .flatMap(_ => Files.remove[W](s"$dir/calculators/$name.json")).map(_ => Right("")) })
        case ("relation", "confirm") => Some(listed("unconfirmed.txt", _.filterNot(_ == name)))
        case ("solver" | "domain", "on") => Some(listed("off.txt", _.filterNot(_ == name)))
        case ("solver" | "domain", "off") => Some(listed("off.txt", _.filterNot(_ == name) :+ name))
        case _ => None
      does match
        case None => pure(Left("no such action"))
        case Some(act) => guarded("calc", op, Seq("source" -> src.name, "name" -> name) ++
          Option.when(op == "confirm" && definition.nonEmpty)("definition" -> definition),
          Files.home[W].flatMap(h => act(s"$h/${src.taught}")))(calcTold(src.name, s"$op $name")) }

  /** a made calculator's file with a person's word in it: `confirmed`, `suspended` or neither */
  private def rewritten(name: String, word: Vector[(String, Json)])(dir: String): Either[String, String] ! W =
    val file = s"$dir/calculators/$name.json"
    Files.read[W](file).flatMap(_.flatMap(Descent.parse(_).toOption) match
      case Some(Json.Obj(fields)) => Files.save[W](file, Json.print(Json.Obj(
          fields.filterNot((k, _) => k == "confirmed" || k == "suspended") ++ word))).map(_ => Right(""))
      case _ => pure(Left("its file cannot be read")))
  private def listed(file: String, change: Vector[String] => Vector[String])(dir: String): Either[String, String] ! W =
    Files.read[W](s"$dir/$file").flatMap(now => Files.save[W](s"$dir/$file",
      change(now.getOrElse("").linesIterator.map(_.trim).filter(_.nonEmpty).toVector).map(_ + "\n").mkString))
      .map(_ => Right(""))

  // THE CHECKS (specs/remote.md, "The checks"): each run a file of its own, written by `okay-remote check`
  private def checksList: Either[String, Json] ! W =
    val dir = file("checks")
    for
      names <- Files.entries[W](dir)
      // a name begins with the time it was begun at
      texts <- each(names.filter(n => n.endsWith(".json") && !n.startsWith(".")).sorted.takeRight(300))(n =>
        Files.read[W](s"$dir/$n"))
      now <- Clock.now[W]
    yield Right(Json.obj("checks" -> Json.Arr(Check.shown(texts.toVector.flatten.flatMap(t =>
      Descent.parse(t).toOption.flatMap(Check.fromJson)), now).map(_.toJson))))

  // THE LESSONS (specs/remote.md, "The lessons"): read from their file, a person's word written there
  private def lessonsOf(body: Json): Either[String, (Source, String, String)] ! W = sources.flatMap(_.flatMap(
    _.find(s => str(body, "source").contains(s.name) && s.lessons.nonEmpty).toRight("no such source")) match
      case Left(e) => pure(Left(e))
      case Right(src) => Files.home[W].map(h => s"$h/${src.lessons}").flatMap(path => Files.read[W](path).map(text =>
        Right((src, path, text.getOrElse(Lessons.none))))))
  private def lessonsList(body: Json): Either[String, Json] ! W =
    lessonsOf(body).map(_.flatMap((_, _, text) => Lessons.shown(text)))

  /** `approve` or `retire` one, by the policy. What is approved is what the card shows: the file is read again after
   * the word, and a lesson that is another by then is left as it is */
  private def lessonsDo(body: Json): Either[String, Json] ! W = lessonsOf(body).flatMap {
    case Left(e) => pure(Left(e))
    case Right((src, path, text)) =>
      val (id, op) = (str(body, "id").getOrElse(""), str(body, "op").getOrElse(""))
      Lessons.waiting(text, id, op) match
        case Left(e) => pure(Left(e))
        case Right(seen) =>
          val perform = Files.read[W](path).flatMap(now => Clock.now[W].flatMap(at =>
            Lessons.after(now.getOrElse(Lessons.none), seen, op, at) match
              case Left(e) => pure(Left(e))
              case Right((store, sheet)) => Files.replace[W](path, store)
                .flatMap(_ => Files.replace[W](path.stripSuffix(".json") + ".md", sheet)).map(_ => Right(""))))
          guarded("lessons", op, Seq("source" -> src.name, "id" -> id, "rule" -> seen.rule) ++
            Option.when(seen.constraints.nonEmpty)("constraints" -> seen.constraints), perform)(
            (call, r) => Json.obj("call" -> Json.Str(call), "source" -> Json.Str(src.name), "id" -> Json.Str(id),
              "op" -> Json.Str(op), "ok" -> Json.Bool(r.isRight), "text" -> Json.Str(r.merge.take(1000)))) }

  /** the learning run at the source: one of its actions, by the policy */
  private def learnDo(body: Json): Either[String, Json] ! W = sources.flatMap(_.flatMap(
    _.find(s => str(body, "source").contains(s.name) && s.learn.nonEmpty).toRight("no such source")) match
      case Left(e) => pure(Left(e))
      case Right(src) =>
        val op = str(body, "op").getOrElse("")
        val rule = str(body, "rule").fold("")(_.replaceAll("\\s+", " ").trim)
        def says(action: String, more: (String, Json)*) =
          Some(Json.obj((("action" -> Json.Str(action)) +: more)*))
        val post = op match
          case "report" | "compose" | "measure" | "weed" | "stop" => says(op)
          case "night_on" | "night_off" => says("nightly", "on" -> Json.Bool(op == "night_on"))
          case "teach" if rule.length >= 15 && rule.length <= 300 => says(op, "rule" -> Json.Str(rule))
          case _ => None
        post match
          case None => pure(Left(
            if op == "teach" then "a rule is one sentence, 15 to 300 characters" else "no such action"))
          case Some(asked) => guarded("learn", op,
            Seq("source" -> src.name) ++ Option.when(op == "teach")("rule" -> rule),
            Loopback.post[W](src.base + src.learn, 10000, Json.print(asked)).map(_.flatMap(said =>
              Descent.parse(said).left.map(_ => "not JSON").flatMap(j =>
                str(j, "wrong").toLeft(str(j, "said").getOrElse(""))))))((call, r) => Json.obj(
                  "call" -> Json.Str(call), "source" -> Json.Str(src.name), "op" -> Json.Str(op),
                  "ok" -> Json.Bool(r.isRight), "text" -> Json.Str(r.merge.take(1000)))))

  /** an action of a service (the Monitor's, the Loop's, the calculators', the lessons'): an okay-guard `Action` —
   * service, operation `<service>_<name>`, its arguments — decided by the policy like a tool call (the default asks); the
   * phone's card waits under the pseudo-session `<service>`, the act answers `waiting` at once; allowed, or once approved, `perform` runs and the pages are told `<service>`
   * (what `told` makes of the result). Refused or timed out: nothing is done */
  private def guarded(service: String, name: String, arguments: Seq[(String, String)], perform: Either[String, String] ! W)(
      told: (String, Either[String, String]) => Json): Either[String, Json] ! W =
    hex(8).flatMap { id =>
          val act = Action(Json.Str(id), s"${service}_$name", Json.Obj(arguments.toVector.map((k, v) => k -> Json.Str(v))), service, "person",
            Json.obj())
          val first = Promise[Either[String, Json]]()
          val asked = Promise[Unit]()
          acting(id) = act; callers(id) = service; monitorAsked(id) = asked
          asked.future.foreach(_ => first.trySuccess(Right(Json.obj("state" -> Json.Str("waiting"),
            "call" -> Json.Str(id)))))(ports.ec)
          judging(act) {
            case Outcome.Go(_) =>
              fire(perform.flatMap { r =>
                acting.remove(id); monitorAsked.remove(id); callers.remove(id)
                judging.done(act, r.map(Json.Str(_)).left.map(_.take(400)), None)
                first.trySuccess(Right(Json.obj("state" -> Json.Str("done"), "ok" -> Json.Bool(r.isRight))))
                Pages.tell[W](service, told(id, r))
              })
            case Outcome.Stop(why) => acting.remove(id); monitorAsked.remove(id); callers.remove(id); first.trySuccess(Left(why)); ()
            case Outcome.Pending(_, why) =>
              acting.remove(id); monitorAsked.remove(id); callers.remove(id); first.trySuccess(Left(why)); ()
          }
          Async.fromFuture[Either[String, Json], W](first.future)
    }


  // ---- THE LOOP (specs/remote.md, "okay-loop from the phone"): okay-loop's board of a project, read as the command says
  // it, and its run started or stopped by an action the policy decides (the default asks)
  private val loops = mutable.Map.empty[String, Agent]
  /** the projects that have a board (LOOP.md) */
  private def loopProjects: Either[String, Json] ! W =
    projects.flatMap(ps => each(ps)(p => Files.entries[W](p).map(ns => Option.when(ns.contains("LOOP.md"))(p)))).map(found =>
      Right(Json.obj("projects" -> Json.Arr(found.flatten.toVector.map(Json.Str(_))))))
  private def loopProject(body: Json): Either[String, String] ! W =
    val p = str(body, "project").getOrElse("")
    projects.map(ps => if ps.contains(p) then Right(p) else Left("no such project"))
  /** okay-loop's own folder of a project (its `LedgerFile.of`) */
  private def loopHome(p: String): String ! W = Files.home[W].map(h =>
    s"$h/.okay-loop/${p.split('/').last}-${Integer.toHexString(p.hashCode)}")
  /** whether a run goes there, whoever started it: `run.json` names its process, and that one is okay-loop's. A run
   * killed outright leaves the file behind, and its number may be another program's by now */
  private def loopGoes(p: String): Boolean ! W =
    if loops.contains(p) then pure(true)
    else loopHome(p).flatMap(h => Files.read[W](s"$h/run.json")).map(_.flatMap(Descent.parse(_).toOption)
      .map(J.long(_, "pid")).filter(_ > 0)).flatMap {
        case None => pure(false)
        case Some(pid) => Processes.run[W](List("ps", "-o", "command=", "-p", pid.toString), p, 4000)
          .map((code, out) => code == 0 && out.contains("okay-loop"))
      }
  private def loopRead(body: Json, command: String): Either[String, Json] ! W =
    loopProject(body).flatMap {
      case Left(e) => pure(Left(e))
      case Right(p) =>
        for
          said <- Processes.run[W](List("okay-loop", command), p, 200000)
          goes <- loopGoes(p)
        yield if said._1 == 0 then Right(Json.obj("text" -> Json.Str(said._2), "running" -> Json.Bool(goes)))
          else Left(s"okay-loop $command: ${said._2.take(300)}")
    }
  /** WHAT THE RUN DOES, STEP BY STEP (okay-loop's feed.jsonl, a line a step): those after the line `from` of the run
   * `run`; of another run, or asked first, its last ones. `next`: the line to ask from; `quiet`: ms since the last */
  private def loopLive(body: Json): Either[String, Json] ! W =
    loopProject(body).flatMap {
      case Left(e) => pure(Left(e))
      case Right(p) =>
        for
          home <- loopHome(p)
          text <- Files.read[W](s"$home/feed.jsonl")
          now <- Files.read[W](s"$home/now.json")
          goes <- loopGoes(p)
          at <- Clock.now[W]
        yield
          // a line half written has no end yet: it is read the next time
          val lines = text.fold(Vector.empty[String])(t => t.take(t.lastIndexOf('\n') + 1).linesIterator.toVector)
          def read(l: String) = Descent.parse(l).toOption
          val run = lines.headOption.flatMap(read).fold(0L)(J.long(_, "since"))
          val asked = str(body, "from").filter(_ => str(body, "run").contains(run.toString)).flatMap(_.toIntOption)
          val from = math.max(asked.filter(n => n >= 0 && n <= lines.size).getOrElse(0), lines.size - 400)
          val last = lines.lastOption.flatMap(read).fold(0L)(J.long(_, "at"))
          Right(Json.obj("run" -> Json.num(run), "from" -> Json.num(from), "next" -> Json.num(lines.size),
            "steps" -> Json.Arr(lines.drop(from).flatMap(read)), "running" -> Json.Bool(goes),
            "quiet" -> Json.num(if last == 0 then 0 else math.max(0L, at - last)),
            "now" -> now.filter(_ => goes).flatMap(read).getOrElse(Json.Null)))
    }
  /** the night run's log (`~/.okay-loop/night.log`, what okay-loop night wrote): its end, read-only */
  private def loopNight: Either[String, Json] ! W =
    Files.home[W].flatMap(h => Files.read[W](s"$h/.okay-loop/night.log")).map {
      case None => Right(Json.obj("text" -> Json.Str("No night run has been logged yet (okay-loop night, from 23:30)."),
        "running" -> Json.Bool(false)))
      case Some(t) => Right(Json.obj("text" -> Json.Str(t.takeRight(4000)), "running" -> Json.Bool(false))) }
  private def loopRun(body: Json): Either[String, Json] ! W =
    loopProject(body).flatMap {
      case Left(e) => pure(Left(e))
      case Right(p) => loopGoes(p).flatMap {
        case true => pure(Left("the loop already runs there"))
        case false => loopStart(p)
      }
    }
  private def loopStart(p: String): Either[String, Json] ! W =
    guarded("loop", "run", Seq("project" -> p),
      Processes.spawn[W](List("okay-loop", "run"), p, Map.empty).map { agent =>
        loops(p) = agent
        agent.ended { _ =>
          loops.remove(p)
          go(Pages.tell[W]("loop", Json.obj("project" -> Json.Str(p), "state" -> Json.Str("ended"))))()
        }
        Right("started") })((id, r) => Json.obj("call" -> Json.Str(id), "project" -> Json.Str(p), "state" -> Json.Str(
        if r.isRight then "started" else "failed"), "text" -> Json.Str(r.fold(e => e, identity))))
  /** the branches okay-loop made (named loop/…) in a project: name, what is on it past HEAD, its last subject */
  private def loopBranches(p: String): List[(String, Int, String)] ! W =
    Processes.run[W](List("git", "for-each-ref", "--format=%(refname:short)\t%(subject)", "refs/heads/loop/"), p, 100000)
      .flatMap((code, out) =>
        if code != 0 then pure(Nil)
        else each(out.linesIterator.map(_.split('\t').toList).collect { case b :: rest => b -> rest.mkString }.toList) { (b, sub) =>
          Processes.run[W](List("git", "rev-list", "--count", s"HEAD..$b"), p, 1000).map((c, n) =>
            (b, if c == 0 then n.trim.toIntOption.getOrElse(0) else 0, sub))
        })
  private def loopBranch(body: Json): Either[String, (String, String)] ! W =
    loopProject(body).flatMap {
      case Left(e) => pure(Left(e))
      case Right(p) => loopBranches(p).map(bs => str(body, "branch").filter(b => bs.exists(_._1 == b)).map(p -> _)
          .toRight("no such branch"))
    }
  private def loopBranchList(body: Json): Either[String, Json] ! W =
    loopProject(body).flatMap {
      case Left(e) => pure(Left(e))
      case Right(p) => loopBranches(p).map(bs => Right(Json.obj("branches" -> Json.Arr(bs.toVector.map((b, n, sub) =>
          Json.obj("branch" -> Json.Str(b), "ahead" -> Json.num(n), "subject" -> Json.Str(sub)))))))
    }
  /** what a branch adds to HEAD: its stat, and its diff (cut) */
  private def loopDiff(body: Json): Either[String, Json] ! W =
    loopBranch(body).flatMap {
      case Left(e) => pure(Left(e))
      case Right((p, b)) =>
        for
          stat <- Processes.run[W](List("git", "diff", "--stat", s"HEAD...$b"), p, 20000)
          diff <- Processes.run[W](List("git", "diff", s"HEAD...$b"), p, 60000)
        yield Right(Json.obj("stat" -> Json.Str(stat._2), "diff" -> Json.Str(diff._2)))
    }
  /** merging a branch into the project's checked-out branch: an action the policy decides; a conflict is undone */
  private def loopMerge(body: Json): Either[String, Json] ! W =
    loopBranch(body).flatMap {
      case Left(e) => pure(Left(e))
      case Right((p, b)) => guarded("loop", "merge", Seq("project" -> p, "branch" -> b),
        Processes.run[W](List("git", "merge", "--no-ff", "--no-edit", b), p, 20000).flatMap((code, out) =>
          if code == 0 then pure[Either[String, String], W](Right(out.trim.take(300)))
          else Processes.run[W](List("git", "merge", "--abort"), p, 2000).map(_ =>
            Left(s"not merged, and undone: ${out.trim.take(300)}"))))((id, r) =>
        Json.obj("call" -> Json.Str(id), "project" -> Json.Str(p), "state" -> Json.Str(if r.isRight then "merged" else "failed"),
          "text" -> Json.Str(r.fold(e => e, identity)), "branch" -> Json.Str(b)))
    }
  private def loopStop(body: Json): Either[String, Json] ! W =
    loopProject(body).flatMap {
      case Left(e) => pure(Left(e))
      case Right(p) => loopGoes(p).flatMap {
        case false => pure(Left("no loop runs there"))
        case true => loopEnd(p)
      }
    }
  private def loopEnd(p: String): Either[String, Json] ! W =
    // nothing of it before the policy's word, or the person's. One started elsewhere is stopped by okay-loop itself:
    // its agent and its sessions with it
    val stopped: Either[String, String] ! W = unit.flatMap(_ => loops.remove(p) match
      case Some(a) => a.kill(); pure(Right("stopped"))
      case None => Processes.run[W](List("okay-loop", "stop"), p, 4000).map((code, out) =>
        if code == 0 then Right("stopped") else Left(out.trim.take(300))))
    guarded("loop", "stop", Seq("project" -> p), stopped)((id, r) =>
      Json.obj("call" -> Json.Str(id), "project" -> Json.Str(p),
        "state" -> Json.Str(if r.isRight then "stopped" else "failed"), "text" -> Json.Str(r.fold(e => e, identity))))

  // ---- ALERTS (specs/remote.md, "Be told"): the daemon calls `watchOnce` every few seconds; a rule fired or cleared is
  // told to the pages (`alert`) and kept (the last fifty, `monitor.alerts`); the first read only learns the state
  private val alertSeen = mutable.Map.empty[String, Long]
  private var alertState = Alerts.State()
  private val alertLog = mutable.Buffer.empty[Fired]
  private def alertRules: Either[String, Vector[Rule]] ! W =
    Files.read[W](file("alerts.json")).map {
      case None => Right(Alerts.default)
      case Some(text) => Alerts.parse(text).left.map(e => s"alerts.json: $e") }
  def watchOnce: Unit ! W =
    sources.flatMap {
      case Left(_) => unit
      case Right(all) => alertRules.flatMap {
        case Left(e) => Log.warn[W](s"okay-remote: $e")
        case Right(rules) => each(all.filter(s => s.history.nonEmpty && rules.exists(_.source == s.name))) { src =>
            val since = alertSeen.get(src.name)
            Loopback.get[W](src.base + src.history + since.fold("")(a => s"?since=$a")).flatMap {
              case Left(_) => unit
              case Right(body) => Descent.parse(body).toOption match
                case None => unit
                case Some(j) =>
                  val samples = arr(j, "samples").collect { case o: Json.Obj =>
                    long(o, "at") -> o.fields.collect { case (k, Json.Num(d)) if k != "at" => k -> d.toDouble }.toMap }
                    .filter((at, _) => since.forall(at > _)).sortBy(_._1)
                  samples.lastOption.foreach((at, _) => alertSeen(src.name) = at)
                  val mine = rules.filter(_.source == src.name)
                  val (st, fired) = Alerts.step(mine, alertState, samples)
                  alertState = st
                  if since.isEmpty then unit
                  else each(fired.toList) { f =>
                    alertLog += f; if alertLog.size > 50 then alertLog.remove(0)
                    Pages.tell[W]("alert", Json.obj("rule" -> Json.Str(f.rule), "source" -> Json.Str(f.source),
                      "firing" -> Json.Bool(f.firing), "at" -> Json.num(f.at.toDouble), "text" -> Json.Str(f.text)))
                  }.map(_ => ())
            }
          }.map(_ => ())
      }
    }

  /** a source's read: the JSON it says as it is, or why not (a source that does not answer in 5 s is an error) */
  private def read(name: String, path: Source => String, query: String): Either[String, Json] ! W =
    sources.flatMap {
      case Left(e) => pure(Left(e))
      case Right(all) => all.find(_.name == name) match
        case None => pure(Left("no such source"))
        case Some(src) if path(src).isEmpty => pure(Left(s"${src.name} offers no such read"))
        case Some(src) => Loopback.get[W](src.base + path(src) + query).map {
          case Left(e) => Left(s"${src.name}: $e")
          case Right(body) if body.length > monitorBytes => Left(s"${src.name}: an answer too long")
          case Right(body) => Descent.parse(body).left.map(_ => s"${src.name}: not JSON") }
    }

  /** `after`: ms to wait first (at most 10 s) — the page asks again as each answer arrives, a loop with no timer of its
   * own */
  private def later(body: Json): Unit ! W =
    val after = str(body, "after").getOrElse("").filter(_.isDigit).take(5).toIntOption.getOrElse(0).min(10000)
    if after > 0 then Clock.sleep[W](after.toLong) else unit

  def acting(body: Json): Either[String, Json] ! W =
    def s(k: String) = str(body, k).getOrElse("")
    str(body, "type").getOrElse("") match
      case "hello" => snapshot.map(Right(_))
      case "diff" => diff(s("session"))
      case "always" => always(s("call"))
      case "open" => sessions.get(s("session")) match
          case None => pure(Left("no such session"))
          case Some(x) => loaded(x.id).map(_ => Right(Json.Obj(Vector(
              "session" -> summary(x).toJson,
              "steps" -> Json.Arr(kept(x.id).map(Step.toJson)),
              "waiting" -> Json.Arr(waits.values.filter(_.session == x.id).map(waitJson).toVector)))))
      case "monitor.list" => sources.map(_.map(Monitors.json))
      case "monitor.history" =>
        // `since` is a number or nothing: what the phone sends is never put in a URL as it came
        val since = s("since").filter(_.isDigit).take(15)
        later(body).flatMap(_ => read(s("source"), _.history, if since.isEmpty then "" else s"?since=$since"))
      case "monitor.status" => read(s("source"), _.status, "")
      case "monitor.alerts" => pure(Right(Json.obj("alerts" -> Json.Arr(alertLog.toVector.reverse.map(f => Json.obj(
        "rule" -> Json.Str(f.rule), "source" -> Json.Str(f.source), "firing" -> Json.Bool(f.firing),
        "at" -> Json.num(f.at.toDouble), "text" -> Json.Str(f.text)))))))
      case "monitor.do" => monitorDo(s("source"), s("name"))
      case "monitor.session" => monitorSession(body)
      case "calc.list" => read(s("source"), _.calculators, "")
      case "calc.try" => calcTry(body)
      case "calc.make" => calcMake(body)
      case "calc.do" => calcDo(body)
      case "lessons.list" => lessonsList(body)
      case "learn.state" => later(body).flatMap(_ => read(s("source"), _.learn, ""))
      case "learn.do" => learnDo(body)
      case "lessons.do" => lessonsDo(body)
      case "checks.list" => later(body).flatMap(_ => checksList)
      case "loop.status" => loopRead(body, "status")
      case "loop.live" => later(body).flatMap(_ => loopLive(body))
      case "loop.cost" => loopRead(body, "cost")
      case "loop.night" => loopNight
      case "loop.projects" => loopProjects
      case "loop.run" => loopRun(body)
      case "loop.stop" => loopStop(body)
      case "loop.branches" => loopBranchList(body)
      case "loop.diff" => loopDiff(body)
      case "loop.merge" => loopMerge(body)
      case "new" =>
        for
          ps <- projects
          offered <- Models.here[W]
          id <- hex(6)
          now <- Clock.now[W]
          out <- if !ps.contains(s("project")) then pure(Left("not a project here"))
            else if offered.isEmpty then pure(Left("no coding agent is installed here"))
            else if s("task").trim.isEmpty then pure(Left("say what to do"))
            else
              val model = if offered.exists(_._1 == s("model")) then s("model") else offered.head._1
              val line = s("task").trim.linesIterator.next()
              val title = if line.length <= 80 then line
                else line.take(79).reverse.dropWhile(_ != ' ').reverse.trim + " …"
              sessions(id) = Session(id, s("project"), model, title, created = now, updated = now)
              kept(id) = Vector.empty
              heads(id) = (0L, Chain.start)
              say(id, s("task")).map(_.map(_ => summary(sessions(id)).toJson))
        yield out
      case "say" => say(s("session"), s("text")).map(_.map(_ => Json.Obj.empty))
      case "stop" => live.remove(s("session")) match
          case None => pure(Left("not running"))
          case Some(l) => l.acp.foreach(_.cancel()); l.agent.kill(); pure(Right(Json.Obj.empty))
      case "verdict" => verdict(s("call"), bool(body, "approve"), s("why"))
      case "policy" => judgeOf(s("text")) match
          case Left(e) => pure(Left(e))
          case Right(j) => setPolicy(s("text"), j).map(_ => Right(Json.Obj.empty))
      case "forget" => sessions.get(s("session")) match
          case None => pure(Left("no such session"))
          case Some(x) =>
            live.remove(x.id).foreach(_.agent.kill())
            sessions.remove(x.id); kept.remove(x.id); heads.remove(x.id)
            all(List(Files.remove[W](file(s"sessions/${x.id}.json")), Files.remove[W](file(s"sessions/${x.id}.jsonl")),
              Pages.tell[W]("forgot", Json.Str(x.id)))).map(_ => Right(Json.Obj.empty))
      case other => pure(Left(s"no act $other"))

  private def setPolicy(text: String, j: Judge): Unit ! W =
    policyNow = text; judge = Right(j); keepPolicy()
    Files.keep[W](file("policy.policy"), text).flatMap(_ => Pages.tell[W]("policy", Json.Str(text)))

  private def verdict(call: String, approve: Boolean, why: String): Either[String, Json] ! W =
    waits.remove(call) match
      case None => pure(Left("nothing waits for that"))
      case Some(w) =>
        w.answer(if approve then Verdict.Approve(acting.get(call).fold(w.input)(_.arguments))
          else Verdict.Refuse(if why.nonEmpty then why else "refused on the phone"))
        changed(w.session).map(_ => Right(Json.Obj.empty))

  /** ALWAYS ALLOW: a rule made of a waiting call, added to the policy if, added, it allows this call — then the call
   * approved. An `ask` still wins over an `allow`: then nothing is added, and the answer says which rule asks */
  private def always(call: String): Either[String, Json] ! W =
    waits.get(call) match
      case None => pure(Left("nothing waits for that"))
      case Some(w) =>
        val text = Rules.added(policyNow, w.tool, w.input)
        judgeOf(text) match
          case Left(e) => pure(Left(s"the rule did not compile: $e"))
          case Right(j) =>
            val decided = Promise[(String, String)]()
            j.decide(call, w.tool, w.input, sessions.get(w.session).fold("")(_.project))((v, why) =>
              val _ = decided.trySuccess((v, why)))
            Async.fromFuture[(String, String), W](decided.future).flatMap { (v, why) =>
              if v != "allow" then pure(Left(s"a rule still ${if v == "deny" then "denies" else "asks for"} it" +
                (if why.nonEmpty then s": $why" else "") + " — change the policy to allow it"))
              else setPolicy(text, j).flatMap(_ => verdict(call, true, "always allowed"))
                .map(_.map(_ => Json.obj("policy" -> Json.Str(text))))
            }

  /** CHANGES: the project's `git status` and `git diff` (staged and not), as git says them */
  private def diff(id: String): Either[String, Json] ! W =
    sessions.get(id) match
      case None => pure(Left("no such session"))
      case Some(x) =>
        Processes.run[W](List("git", "status", "--short"), x.project).flatMap { (c1, status) =>
          if c1 != 0 then pure(Left(s"git status: ${status.take(300)}"))
          else Processes.run[W](List("git", "diff", "HEAD", "--no-color", "--no-ext-diff"), x.project)
            .flatMap { (c2, d) =>
              // a repository with no commit yet has no HEAD: the working tree's diff then
              Processes.run[W](List("git", "diff", "--no-color", "--no-ext-diff"), x.project).map((_, unborn) =>
                Right(Json.obj("status" -> Json.Str(status), "diff" -> Json.Str(if c2 == 0 then d else unborn))))
            }
        }

  /** a person's words to a session: to its agent, started (or started again, resumed) if it is not running */
  private def say(id: String, text: String): Either[String, Unit] ! W =
    if text.trim.isEmpty then pure(Left("say something"))
    else sessions.get(id) match
      case None => pure(Left("no such session"))
      case Some(x) =>
        for
          _ <- loaded(id)
          _ <- if live.contains(id) then unit else run(x)
          _ <- record(id, Step.You(text))
          now <- Clock.now[W]
          _ = turns(id) = now
          _ = live.get(id).foreach(l => l.acp match
            case Some(a) => a.prompt(text)
            case None => l.agent.send(Json.print(Json.Obj(Vector("type" -> Json.Str("user"),
                "message" -> Json.obj("role" -> Json.Str("user"), "content" -> Json.Str(text)))))))
          _ = sessions(id) = sessions(id).copy(busy = true, updated = now)
          _ <- changed(id)
        yield Right(())

  private def run(x: Session): Unit ! W = Models.acp(x.model, x.id) match
    case Some((kind, env)) => runAcp(x, kind, env)
    case None => runClaude(x)

  /** an agent over ACP: started in the project, its files and commands through the gate, its updates the steps */
  private def runAcp(x: Session, kind: AgentKind, env: Map[String, String]): Unit ! W =
    // the agent's commands, run here: in rozum's jail where there is one (writes in the project only, no secrets)
    def command(cmd: String, dir: String): Agent ! W =
      val sh = List("/bin/sh", "-c", cmd + " 2>&1")
      Processes.spawn[W](if jail.rozum then List("rozum", "launch", "--no-model", "--") ++ sh else sh, dir)
    // okay-guard's ACP adapter: on this machine (its files, its commands), through this gate, its events the steps
    val host = new Host:
      def read(path: String)(done: Option[String] => Unit): Unit = go(Files.read[W](path))(done)
      def write(path: String, text: String)(done: () => Unit): Unit = go(Files.save[W](path, text))(_ => done())
      def run(cmd: String, dir: String)(started: Line => Unit): Unit = go(command(cmd, dir))(started)
    for
      agent <- Processes.spawn[W](kind.command, x.project, env)
      key <- hex(16)
    yield
      val acp = AcpClient(host, agent, kind, x.project, x.agent,
        (call, tool, input) => answer => gate(x.id, call, tool, input)((v, why) => answer(v == "allow", why)),
        {
          case Event.Began(s, a) => fire(stepped(x.id, Step.Began(s, a)))
          case Event.Said(t) => fire(stepped(x.id, Step.Said(t)))
          // the words as they come: told the pages, not kept (the Said after keeps them), ten a second at most
          case Event.Saying(t) => fire(Clock.now[W].flatMap(now =>
              if now - typed.getOrElse(x.id, 0L) < 100 then unit
              else { typed(x.id) = now; Pages.tell[W]("typing", Json.obj("session" -> Json.Str(x.id),
                "text" -> Json.Str(t))) }))
          case Event.Tool(i, n, in) => fire(stepped(x.id, Step.Tool(i, n, in)))
          case Event.Result(i, t, e) => fire(stepped(x.id, Step.Result(i, t, e)))
          case Event.Ended(ok, r) => fire(Clock.now[W].flatMap(now =>
              stepped(x.id, Step.Ended(ok, r, turns.get(x.id).fold(0L)(now - _), 0, 0))))
          case Event.Stopped(why) => fire(stepped(x.id, Step.Stopped(why)))
        })
      live(x.id) = Live(agent, key, Some(acp))
      sessions(x.id) = x.copy(running = true)
      ended(x.id, agent)
      acp.start()

  /** a step of a session's agent: kept, told; its start names the agent's session (to go on with later); a result
   * closes its call's record in the journal */
  private def stepped(id: String, st: Step): Unit ! W =
    st match
      case Step.Result(call, text, error) => acting.remove(call).foreach(a =>
          judging.done(a, if error then Left(text.take(400)) else Right(Json.Str(text)), None))
      case _ => ()
    val before: Unit ! W = st match
      case Step.Began(a, _) if a.nonEmpty && sessions.get(id).exists(_.agent != a) =>
        sessions(id) = sessions(id).copy(agent = a); save(id)
      case Step.Ended(_, _, _, _, _) => sessions.get(id).foreach(x => sessions(id) = x.copy(busy = false))
        changed(id)
      case _ => unit
    before.flatMap(_ => if sessions.contains(id) then record(id, st) else unit)

  private def ended(id: String, agent: Agent): Unit =
    agent.ended { why =>
      if live.get(id).exists(_.agent eq agent) then live.remove(id)
      waits.filter(_._2.session == id).keys.toList.foreach(k =>
        waits.remove(k).foreach(_.answer(Verdict.Refuse("the agent ended"))))
      if sessions.contains(id) then
        sessions(id) = sessions(id).copy(running = false, busy = false)
        fire(record(id, Step.Stopped(why)).flatMap(_ => changed(id)))
    }

  private def runClaude(x: Session): Unit ! W =
    hex(16).flatMap { key =>
      // every tool call through the hook; the daemon gone, the call is not done (exit 2: refused, the agent told)
      val hook = s"curl -sf --max-time ${askFor / 1000 + 60} -X POST -H content-type:application/json " +
        s"--data-binary @- http://127.0.0.1:${port()}/hook/${x.id}?k=$key || " +
        "{ echo 'okay-remote is not reachable: the call is not done' >&2; exit 2; }"
      val settings = Json.print(Json.obj("hooks" -> Json.obj("PreToolUse" -> Json.arr(Json.obj(
        "matcher" -> Json.Str("*"), "hooks" -> Json.arr(Json.obj("type" -> Json.Str("command"),
          "command" -> Json.Str(hook), "timeout" -> Json.num(askFor / 1000 + 60))))))))
      val (command, env) = Models.command(x.model, settings, x.agent, jail, x.id)
      Processes.spawn[W](command, x.project, env).map { agent =>
        live(x.id) = Live(agent, key)
        sessions(x.id) = x.copy(running = true)
        agent.lines(l => Step.ofAgent(l).foreach(st => st match
          case Step.Ended(ok, t, _, cost, n) => fire(Clock.now[W].flatMap(now =>
              stepped(x.id, Step.Ended(ok, t, turns.get(x.id).fold(0L)(now - _), cost, n))))
          case other => fire(stepped(x.id, other))))
        ended(x.id, agent)
      }
    }

  // ---- THE HOOK: a tool call the agent is about to make, decided

  /** Claude Code's PreToolUse hook's input: the answer is the hook's output (JSON), or a status and why */
  def hook(id: String, key: String, body: Json)(answer: Either[(Int, String), Json] => Unit): Unit =
    if !live.get(id).exists(l => Secret.same(l.key, key)) then answer(Left((403, "not this session's")))
    else go(hex(8)) { fresh =>
      val call = str(body, "tool_use_id").getOrElse(fresh)
      val tool = str(body, "tool_name").getOrElse("?")
      val input = get(body, "tool_input").getOrElse(Json.Obj.empty)
      def out(verdict: String, why: String) = answer(Right(Json.obj("hookSpecificOutput" -> Json.Obj(Vector(
        "hookEventName" -> Json.Str("PreToolUse"), "permissionDecision" -> Json.Str(verdict),
        "permissionDecisionReason" -> Json.Str(if why.nonEmpty then why else s"okay-remote: $verdict"))))))
      gate(id, call, tool, input)(out)
    }

  /** THE GATE (okay-guard's `Judging`): a call of the agent made an okay-guard `Action` — its tool the operation, the
   * agent's kind the service, its input and `cwd` the arguments — and decided by okay-guard's own program: the
   * policy,
   * a person asked if it asks (the phone; refused when the time is up), each step a journal entry. The answer: `allow`,
   * or `deny` and why; the action's record closed when its result comes (`stepped`) */
  def gate(id: String, call: String, tool: String, input: Json)(answer: (String, String) => Unit): Unit =
    val project = sessions.get(id).fold("")(_.project)
    val dir = if project.endsWith("/") then project else project + "/"
    // a file's path as the project's is (real): an agent writing /tmp/… for a project in /private/tmp/… is in it
    def realPath(k: String, v: Json) = v match
      case Json.Str(s) if k == "file_path" || k == "path" => k -> Json.Str(Paths.real(s))
      case _ => k -> v
    val args = input match
      case o: Json.Obj => Json.Obj(o.fields.filterNot(_._1 == "cwd").map(realPath) :+ ("cwd" -> Json.Str(dir)))
      case _ => Json.obj("cwd" -> Json.Str(dir))
    val service = sessions.get(id).fold("")(x => Models.acp(x.model).fold("claude")(_._1.id))
    val action = Action(Json.Str(call), tool, args, service, "agent",
      Json.obj("session" -> Json.Str(id), "project" -> Json.Str(project)))
    acting(call) = action
    callers(call) = id
    judging(action) {
      case Outcome.Go(_) => answer("allow", "")
      case Outcome.Stop(why) => acting.remove(call); answer("deny", why)
      case Outcome.Pending(_, why) => acting.remove(call); answer("deny", why)
    }

  /** THE HISTORY BEHIND A CALL (okay-guard's rules over history): its session's calls so far, each with how it ended
   * — refused, failed, ran, or still running — and the call itself the focus, not run yet. An agent may tell a call
   * twice (first empty, then with its input): one act, where it came first, with its last input */
  private def historyOf(call: okay.guard.Call): Option[History[Act]] =
    val key = call.id match { case Json.Str(s) => s; case o => Json.print(o) }
    callers.get(key).map(session => History(actsOf(session).filterNot(_._1 == key).map(_._2),
      Act(call.operation, call.arguments, Ended.Pending)))

  /** a session's calls as acts, in order, by their call's id: each with how it ended (refused, failed, ran, or
   * still running) — its paths real, as the gate judged them */
  private def actsOf(session: String): Vector[(String, Act)] =
    val steps = kept.getOrElse(session, Vector.empty)
    val failed = steps.collect { case Step.Result(c, _, e) => c -> e }.toMap
    val refused = steps.collect { case Step.Decided(c, v, _) if Set("deny", "refused", "timed out")(v) => c }.toSet
    val inputs = steps.collect { case Step.Tool(c, _, in) => c -> in }.toMap
    def real(in: Json) = in match
      case o: Json.Obj => Json.Obj(o.fields.map {
        case (k @ ("file_path" | "path" | "notebook_path"), Json.Str(v)) => k -> Json.Str(Paths.real(v))
        case f => f
      })
      case other => other
    steps.collect { case Step.Tool(c, name, _) => (c, name) }.distinctBy(_._1).map { (c, name) =>
      val outcome = if refused(c) then Ended.Refused else failed.get(c) match
        case Some(true) => Ended.Failed
        case Some(false) => Ended.Ok
        case None => Ended.Pending
      c -> Act(name, real(inputs(c)), outcome)
    }

  /** THE AUDIT OF A SESSION (okay-guard's rules over history): its calls decided again by the policy now, each with
   * the history before it — `extend` over the session's history; each with the decision then (its steps' last word),
   * the verdict now, and why */
  def audit(only: Option[String]): List[(String, Vector[Audited])] ! W =
    val ids = only.fold(sessions.keys.toList.sorted)(List(_)).filter(sessions.contains)
    each(ids)(id => loaded(id).flatMap { _ =>
      val project = sessions.get(id).fold("")(_.project)
      val steps = kept.getOrElse(id, Vector.empty)
      val then_ = steps.collect { case Step.Decided(c, v, _) => c -> v }.toMap
      val acts = actsOf(id)
      // each point decided in order (a policy's state goes on from one to the next), each answer awaited
      val points = History.of(acts.map(_._2)).fold(Vector.empty[History[Act]])(_.duplicate.all)
      def decided(at: History[Act]): (String, String) ! W = judge match
        case Left(e) => pure((s"deny", s"the policy does not compile: $e"))
        case Right(j) =>
          val got = Promise[(String, String)]()
          j.decide("audit", at.focus.tool, at.focus.args, project,
            Some(History(at.past, at.focus.copy(outcome = Ended.Pending))))((v, why) => { got.trySuccess((v, why)); () })
          Async.fromFuture[(String, String), W](got.future)
      each(points)(decided).map(verdicts => id -> acts.zip(verdicts).map { case ((c, a), (now, why)) =>
        Audited(a, then_.getOrElse(c, ""), now, why) })
    })

  /** the actions that went, by call: closed in the journal when their result comes */
  private val acting = mutable.Map.empty[String, Action]
  /** whose session each call is */
  private val callers = mutable.Map.empty[String, String]

  /** what okay-guard's program asks of this place: the policy, the person (the phone), the clock, the journal */
  private val place: Gate = new Gate:
    def rules(call: okay.guard.Call): List[okay.guard.Rule] = Nil
    def now: Long = ports.time()
    override def decide(call: okay.guard.Call, answer: Judged => Unit): Unit = judge match
      case Right(j) => j.guard.decide(call, answer, historyOf(call))
      case Left(e) => answer(Judged(Decision.Block(-1, s"the policy does not compile: $e")))
    override def approved(call: okay.guard.Call): Unit = judge.foreach(_.guard.approved(call))
    def ask(call: okay.guard.Call, reason: String, answer: Verdict => Unit): Unit =
      val key = call.id match { case Json.Str(s) => s; case o => Json.print(o) }
      val id = callers.getOrElse(key, "")
      val input = call.arguments match
        case o: Json.Obj => Json.Obj(o.fields.filterNot(_._1 == "cwd"))
        case other => other
      val w = Wait(id, key, call.operation, input, first(reason), answer)
      waits(key) = w
      monitorAsked.remove(key).foreach(_.trySuccess(()))
      fire(Pages.tell[W]("waiting", waitJson(w)).flatMap(_ => changed(id)))
      // no answer in time: refused
      fire(Clock.sleep[W](askFor).flatMap(_ => waits.remove(key) match
        case Some(w) => w.answer(Verdict.TimedOut); changed(id)
        case None => unit))
    def recorded(e: Entry): Unit =
      ledger(e)
      val key = e.id.collect { case Json.Str(s) => s }.getOrElse("")
      callers.get(key).foreach { id =>
        (e.kind, e.method) match
          case (Entry.Kind.Decided, v @ ("pass" | "block" | "ask")) =>
            val word = v match { case "pass" => "allow"; case "block" => "deny"; case _ => "ask" }
            fire(record(id, Step.Decided(key, word, if word == "allow" then "" else first(e.note))))
          case (Entry.Kind.Verdict, v) => fire(record(id, Step.Decided(key, v, first(e.note))))
          case _ => ()
      }
  private val judging = new Judging(place)(okay.effects.machine.Machine)
  /** a rule's word, without the rules that did not apply */
  private def first(why: String): String =
    why.split("; ").headOption.getOrElse(why).replaceFirst("^rule \\d+: ", "")

  // ---- THE JOURNAL (okay-guard's): one record an action, with its decision's proof and the policy it was made by
  private def policyHash: String = "sha256:" + okay.guard.Sha256.hex(policyNow)
  private def keepPolicy(): Unit = audit.policy(policyHash, policyNow)
  private val ledger = new Ledger(call => okay.guard.Context(
    call.context match { case o: Json.Obj => o.get("session").collect { case Json.Str(s) => s }.getOrElse("");
      case _ => "" }, call.service, None, Json.obj("hash" -> Json.Str(policyHash))), audit.record)

  /** each session's record checked: its chain unbroken, or where it breaks */
  def verify: List[(String, Either[String, Int])] ! W =
    each(sessions.keys.toList.sorted)(id => Files.read[W](file(s"sessions/$id.jsonl")).map(text =>
      id -> Chain.verify(text.toList.flatMap(_.linesIterator).flatMap(l => Descent.parse(l).toOption))))

  // ---- KEEPING AND TELLING

  private def waitJson(w: Wait): Json = Json.Obj(Vector("session" -> Json.Str(w.session), "call" -> Json.Str(w.id),
    "tool" -> Json.Str(w.tool), "input" -> w.input, "why" -> Json.Str(w.why)))

  private def summary(x: Session): Session = x.copy(running = live.contains(x.id),
    waiting = waits.values.count(_.session == x.id))

  /** a session's steps and the head of its chain, read from its file if they are not in memory yet */
  private def loaded(id: String): Unit ! W =
    if kept.contains(id) && heads.contains(id) then unit
    else Files.read[W](file(s"sessions/$id.jsonl")).map { text =>
      val records = text.toVector.flatMap(_.linesIterator).flatMap(l => Descent.parse(l).toOption)
      if !kept.contains(id) then kept(id) = records.flatMap(Step.fromJson)
      if !heads.contains(id) then heads(id) = records.lastOption.fold((0L, Chain.start))(j =>
        (Chain.seqOf(j), Chain.hashOf(j)))
    }

  private def record(id: String, st: Step): Unit ! W =
    loaded(id).flatMap { _ =>
      kept(id) = kept(id) :+ st
      val (seq, prev) = heads(id)
      val linked = Chain.link(seq + 1, prev, Step.toJson(st))
      heads(id) = (seq + 1, Chain.hashOf(linked))
      Files.append[W](file(s"sessions/$id.jsonl"), Json.print(linked) + "\n")
        .flatMap(_ => Pages.tell[W]("step", Json.obj("session" -> Json.Str(id), "step" -> Step.toJson(st))))
    }

  private def save(id: String): Unit ! W =
    sessions.get(id).fold(unit)(x => Files.keep[W](file(s"sessions/$id.json"), Json.print(x.toJson)))

  private def changed(id: String): Unit ! W =
    save(id).flatMap(_ => sessions.get(id).fold(unit)(x => Pages.tell[W]("session", summary(x).toJson)))

/** comparing secrets in a time that does not tell how much of them matched */
object Secret:
  def same(a: String, b: String): Boolean =
    a.length == b.length && a.zip(b).foldLeft(0)((acc, p) => acc | (p._1 ^ p._2)) == 0
