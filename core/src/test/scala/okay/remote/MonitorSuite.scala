package okay.remote

import okay.effects.json.Json
import scala.concurrent.ExecutionContext

/** THE MONITOR (specs/remote.md, "Watching a machine"): the sources a file says, only loopback; the reads, which pass
 * what the phone names through the file's sources and nothing else */
class MonitorSuite extends munit.FunSuite:
  given ExecutionContext = ExecutionContext.parasitic

  private val audit: Audit = new Audit:
    def record(r: Json): Unit = ()
    def policy(hash: String, text: String): Unit = ()
  private def made(): (MemoryWorld, Remote) =
    val m = MemoryWorld()
    val r = Remote(m.ports, () => 7788, Judge(_), audit)
    r.start()
    (m, r)
  private def act(r: Remote, fields: (String, String)*): Either[String, Json] =
    var got: Option[Either[String, Json]] = None
    r.act(Json.Obj(fields.toVector.map((k, v) => k -> (if k == "approve" then Json.Bool(v == "true") else Json.Str(v)))))(a => got = Some(a))
    got.getOrElse(fail("the act did not answer"))

  test("loopback addresses, and only those") {
    assert(Seq("http://127.0.0.1:8090", "http://localhost:9", "http://[::1]:80", "http://127.0.0.5:1").forall(Monitors.loopback))
    assert(Seq("http://192.168.1.2:8090", "https://127.0.0.1:1", "http://127.0.0.1@evil.example:80", "http://example.com",
      "http://127.0.0.1.evil.example:80", "127.0.0.1:8090").forall(b => !Monitors.loopback(b)), "a non-loopback passed")
  }

  test("a file's sources; a non-loopback base refuses the whole file") {
    val ok = """{"sources":[{"name":"gw","base":"http://127.0.0.1:8090/","history":"/h","status":"/s",
      "actions":{"cancel":"/c"},"charts":[{"title":"CPU","unit":"%","series":["a","b"],"max":100}]}]}"""
    Monitors.parse(ok) match
      case Right(Vector(s)) =>
        assertEquals((s.name, s.base, s.actions), ("gw", "http://127.0.0.1:8090", Map("cancel" -> "/c")))
        assertEquals(s.charts, Vector(Chart("CPU", "%", Vector("a", "b"), 100)))
      case other => fail(s"not parsed: $other")
    val bad = ok.replace("127.0.0.1", "10.0.0.5")
    assert(Monitors.parse(bad).left.exists(_.contains("not a loopback")), Monitors.parse(bad).toString)
    assert(Monitors.parse(ok.replace("\"/h\"", "\"/../x\"")).isLeft)
    assert(Monitors.parse("not json").isLeft)
  }

  test("monitor.list: okay-mlx's gateway when there is no file") {
    val (_, r) = made()
    val Right(j) = act(r, "type" -> "monitor.list"): @unchecked
    assertEquals(j("sources").list.map(_("name").string), Vector("okay-mlx"))
    assert(j("sources").list.head("charts").list.nonEmpty)
    assertEquals(j("sources").list.head("actions").list.map(_.string).toSet, Set("cancel", "unload"))
  }

  test("monitor.history asks the source's own address, `since` a number and nothing else") {
    val (m, r) = made()
    m.loopbackSays("http://127.0.0.1:8090/admin/history?since=123") = Right("""{"samples":[{"at":124}]}""")
    val Right(j) = act(r, "type" -> "monitor.history", "source" -> "okay-mlx", "since" -> "123"): @unchecked
    assertEquals(j("samples").list.head("at").int, 124)
    // what is not a number is not sent: `1&x=../..` becomes `1`
    m.loopbackSays("http://127.0.0.1:8090/admin/history?since=1") = Right("""{"samples":[]}""")
    assert(act(r, "type" -> "monitor.history", "source" -> "okay-mlx", "since" -> "1&x=../..").isRight)
    assertEquals(m.loopbackAsked.map(_._1).distinct.toList, List("GET"))
    assert(m.loopbackAsked.forall(_._2.startsWith("http://127.0.0.1:8090/admin/history?since=")), m.loopbackAsked.toString)
  }

  test("a source the file does not list, one that does not answer, one that does not speak JSON") {
    val (m, r) = made()
    assertEquals(act(r, "type" -> "monitor.status", "source" -> "http://evil/"), Left("no such source"))
    assertEquals(act(r, "type" -> "monitor.status", "source" -> "okay-mlx"), Left("okay-mlx: no answer"))
    m.loopbackSays("http://127.0.0.1:8090/admin/status") = Right("<html>")
    assertEquals(act(r, "type" -> "monitor.status", "source" -> "okay-mlx"), Left("okay-mlx: not JSON"))
    assert(m.loopbackAsked.forall(_._1 == "GET"))
  }

  test("monitors.json in the remote's own directory replaces the default; a bad one is an error in the answer") {
    val (m, r) = made()
    m.files("/h/.okay-remote/monitors.json") =
      """{"sources":[{"name":"other","base":"http://127.0.0.1:9000","history":"/hist","status":""}]}"""
    m.loopbackSays("http://127.0.0.1:9000/hist") = Right("""{"samples":[]}""")
    assertEquals(act(r, "type" -> "monitor.history", "source" -> "other").map(_("samples").list), Right(Vector.empty))
    assertEquals(act(r, "type" -> "monitor.status", "source" -> "other"), Left("other offers no such read"))
    m.files("/h/.okay-remote/monitors.json") = """{"sources":[{"name":"x","base":"http://8.8.8.8","history":"/h","status":"/s"}]}"""
    assert(act(r, "type" -> "monitor.list").left.exists(_.startsWith("monitors.json:")))
  }

  test("monitor.do: the policy asks, the phone's card waits under `monitor`; approved, the post is made; refused, never") {
    val (m, r) = made()
    m.loopbackSays("http://127.0.0.1:8090/admin/cancel") = Right("""{"stopped":2}""")
    val Right(asked) = act(r, "type" -> "monitor.do", "source" -> "okay-mlx", "name" -> "cancel"): @unchecked
    assertEquals(asked("state").string, "waiting")
    assert(m.loopbackAsked.isEmpty, "posted before anyone approved")
    val card = m.told.collect { case ("waiting", j) => j }.last
    assertEquals((card("session").string, card("tool").string), ("monitor", "monitor_cancel"))
    assertEquals(act(r, "type" -> "verdict", "call" -> asked("call").string, "approve" -> "true").map(_ => ()), Right(()))
    // approved: the post, and the pages told
    assertEquals(m.loopbackAsked.toList, List("POST" -> "http://127.0.0.1:8090/admin/cancel"))
    val told = m.told.collect { case ("monitor", j) => j }.last
    assertEquals((told("name").string, told("ok")), ("cancel", Json.Bool(true)))

    val Right(again) = act(r, "type" -> "monitor.do", "source" -> "okay-mlx", "name" -> "unload"): @unchecked
    assertEquals(act(r, "type" -> "verdict", "call" -> again("call").string, "approve" -> "false", "why" -> "no").map(_ => ()),
      Right(()))
    assertEquals(m.loopbackAsked.size, 1, "a refused action was posted")
  }

  test("monitor.do: an action the source does not list is no action") {
    val (_, r) = made()
    assertEquals(act(r, "type" -> "monitor.do", "source" -> "okay-mlx", "name" -> "../admin/load"), Left("no such action"))
    assertEquals(act(r, "type" -> "monitor.do", "source" -> "nowhere", "name" -> "cancel"), Left("no such action"))
  }

  test("watchOnce: the first read only learns; later a rule that held fires once, told to the pages and kept") {
    val (m, r) = made()
    val url = "http://127.0.0.1:8090/admin/history"
    def sample(at: Long, swap: Double) = s"""{"at":$at,"swap_used_gb":$swap}"""
    m.loopbackSays(url) = Right(s"""{"samples":[${sample(1000, 13)}]}""")
    m.value(r.watchOnce)
    assertEquals(m.told.filter(_._1 == "alert").size, 0)
    m.loopbackSays(s"$url?since=1000") = Right(s"""{"samples":[${sample(40000, 13)},${sample(400000, 13)}]}""")
    m.value(r.watchOnce)
    val alerts = m.told.filter(_._1 == "alert").map(_._2).toVector
    assertEquals(alerts.map(a => (a("rule").string, a("firing") == Json.Bool(true))), Vector(("swap", true)))
    assert(!alerts.head("text").string.contains("/"), "the text is the rule's own")
    m.loopbackSays(s"$url?since=400000") = Right(s"""{"samples":[${sample(403000, 1)}]}""")
    m.value(r.watchOnce)
    assertEquals(m.told.filter(_._1 == "alert").map(_._2("firing") == Json.Bool(true)).toVector, Vector(true, false))
    val Right(j) = act(r, "type" -> "monitor.alerts"): @unchecked
    assertEquals(j("alerts").list.map(_("firing") == Json.Bool(true)), Vector(false, true))
  }

  private val calculators = """{"messages":{"looked":3},"calculators":[
    {"name":"travel","kind":"made","about":"a","state":"waiting","definition":"d = v * t","usage":{"uses":2}},
    {"name":"beam","kind":"solver","about":"b","state":"on","usage":{"uses":0}},
    {"name":"family/aunt","kind":"relation","about":"c","state":"waiting","usage":{"uses":0}}]}"""

  test("the calculators: read and tried at once; a person's word waits for Approve, then is written to the files") {
    val (m, r) = made()
    val url = "http://127.0.0.1:8090/admin/calculators"
    val dir = "/h/.cache/weft/organs"
    val file = s"$dir/calculators/travel.json"
    m.loopbackSays(url) = Right(calculators)
    m.files(file) = """{"name":"travel","formula":"v * t","suspended":"wrong once"}"""
    m.files(s"$dir/unconfirmed.txt") = "family/aunt\nfamily/uncle\n"
    assertEquals(act(r, "type" -> "calc.list", "source" -> "okay-mlx").map(_("calculators").list.size), Right(3))
    def ask(name: String, op: String) =
      act(r, "type" -> "calc.do", "source" -> "okay-mlx", "name" -> name, "op" -> op)
    def approved(name: String, op: String, approve: Boolean = true) =
      val Right(asked) = ask(name, op): @unchecked
      assertEquals(asked("state").string, "waiting")
      act(r, "type" -> "verdict", "call" -> asked("call").string, "approve" -> approve.toString)
      // what is written as others' files are is kept apart by the world: read from now on
      m.files ++= m.saved
      m.saved.clear()

    val before = m.files(file)
    approved("travel", "confirm", approve = false)
    assertEquals(m.files(file), before, "written though refused")
    approved("travel", "confirm")
    val card = m.told.collect { case ("waiting", j) => j }.last
    assertEquals((card("session").string, card("tool").string, card("input")("definition").string),
      ("calc", "calc_confirm", "d = v * t"))
    assertEquals(m.files(file), """{"name":"travel","formula":"v * t","confirmed":"d = v * t"}""")
    approved("travel", "suspend")
    assertEquals(m.files(file),
      """{"name":"travel","formula":"v * t","suspended":"by a person, from the phone"}""")
    approved("travel", "remove")
    assert(!m.files.contains(file) && m.files.contains(s"$dir/calculators/removed/travel.json"))
    approved("beam", "off")
    assertEquals(m.files(s"$dir/off.txt"), "beam\n")
    approved("beam", "on")
    assertEquals(m.files(s"$dir/off.txt"), "")
    approved("family/aunt", "confirm")
    assertEquals(m.files(s"$dir/unconfirmed.txt"), "family/uncle\n")

    // what a kind has not, a calculator the source does not tell, another op: nothing
    assert(ask("beam", "remove").isLeft && ask("../x", "remove").isLeft && ask("travel", "load").isLeft)
    // the gateway was only read: no word went to it as a request
    assert(m.loopbackAsked.forall(_._1 == "GET"), m.loopbackAsked.toString)
    assert(act(r, "type" -> "calc.try", "source" -> "okay-mlx", "name" -> "travel").isRight)
    assertEquals(m.loopbackBodies.toList, List(url -> """{"action":"try","name":"travel","values":{}}"""))
  }

  test("the lessons: a person's word waits for Approve, is on the words shown, and is written to both files") {
    val (m, r) = made()
    val store = "/h/.config/okay-mlx/lessons.json"
    val sheet = "/h/.config/okay-mlx/lessons.md"
    val before = """{"lessons":[
      {"id":"L0","scope":"global","rule":"Told unasked","status":"Proposed","events":[]},
      {"id":"L1","scope":"project","rule":"Read the  file first","source":{"why":"3 errors"},
       "status":"Active","events":[]},
      {"id":"L2","scope":"project","rule":"Say it","status":"Proposed","events":[],
       "constraints":[{"kind":"x"}],"new":7},
      {"id":"L3","scope":"global","rule":"Gone","status":"Retired","events":[]}]}"""
    def list() = act(r, "type" -> "lessons.list", "source" -> "okay-mlx").map(_("lessons").list.toList.map(l =>
      (l("id").string, l("told") == Json.Bool(true))))
    def ask(id: String, op: String) =
      act(r, "type" -> "lessons.do", "source" -> "okay-mlx", "id" -> id, "op" -> op)
    def word(asked: Either[String, Json], approve: Boolean = true) =
      act(r, "type" -> "verdict", "call" -> asked.fold(fail(_), _("call").string), "approve" -> approve.toString)

    assertEquals(list(), Right(Nil))
    m.files(store) = before
    assertEquals(list(), Right(List("L1" -> false, "L2" -> false, "L0" -> true)))
    word(ask("L1", "approve"), approve = false)
    assertEquals((m.files(store), m.files.get(sheet)), (before, None), "written though refused")

    val waits = ask("L2", "approve")
    val card = m.told.collect { case ("waiting", j) => j }.last
    assertEquals((card("session").string, card("tool").string, card("input")("rule").string,
      card("input")("constraints").string), ("lessons", "lessons_approve", "Say it", """[{"kind":"x"}]"""))
    // reworded, or forbidding something else, while the card waited: not what the person saw
    for other <- Seq(before.replace("Say it", "Send it away"), before.replace("\"x\"", "\"y\"")) do
      m.files(store) = before
      val asked = ask("L2", "approve")
      m.files(store) = other
      word(asked)
      assertEquals((m.files(store), m.files.get(sheet)), (other, None), "written though changed since")
      assert(m.told.last._2("text").string.contains("changed since"), m.told.last.toString)
    m.files(store) = before
    word(waits)
    val l2 = Json.fromText(m.files(store))("lessons").list(2)
    assertEquals(l2.render, """{"id":"L2","scope":"global","rule":"Say it","status":"Active","events":[""" +
      """{"kind":"ApprovedByPerson","note":"Say it","date":"1970-01-01T00:00:01Z"}],""" +
      """"constraints":[{"kind":"x"}],"new":7}""")
    word(ask("L1", "approve"))
    val head = "# Lessons from earlier sessions\n\n" +
      "Learned on this machine from what went wrong. Advice: what the user or the project says goes first.\n\n"
    assertEquals(m.files(sheet), head + "- Told unasked\n- Read the file first\n- Say it\n")
    assertEquals(list(), Right(List("L0" -> true, "L1" -> true, "L2" -> true)))
    word(ask("L2", "retire"))
    word(ask("L0", "retire"))
    assertEquals(m.files(sheet), head + "- Read the file first\n")
    assertEquals(list(), Right(List("L1" -> true)))

    // told already, retired, not there, another op: nothing to ask; the gateway heard of none of it
    assert(ask("L1", "approve").isLeft && ask("L3", "approve").isLeft && ask("L9", "retire").isLeft
      && ask("L1", "remove").isLeft)
    assert(m.loopbackAsked.isEmpty, m.loopbackAsked.toString)
    // a file that is no store is said, and not written over
    m.files(store) = "{\"lessons\":["
    assert(list().isLeft && ask("L1", "retire").isLeft)
    assertEquals(Lessons.iso(1798489278000L), java.time.Instant.ofEpochMilli(1798489278000L).toString)
    assertEquals(Lessons.iso(1835395199000L), java.time.Instant.ofEpochMilli(1835395199000L).toString)
  }

  test("monitor.session: held, released, given a priority, stopped — by the policy, the source's own path, a body of a few fields") {
    val (m, r) = made()
    m.loopbackSays("http://127.0.0.1:8090/admin/session") = Right("""{"paused":true}""")
    val Right(asked) = act(r, "type" -> "monitor.session", "source" -> "okay-mlx", "client" -> "opencode@ab1", "op" -> "pause"): @unchecked
    assertEquals(asked("state").string, "waiting")
    assert(m.loopbackBodies.isEmpty, "posted before anyone approved")
    val card = m.told.collect { case ("waiting", j) => j }.last
    assertEquals((card("session").string, card("tool").string, card("input")("client").string), ("monitor", "monitor_pause", "opencode@ab1"))
    act(r, "type" -> "verdict", "call" -> asked("call").string, "approve" -> "true")
    assertEquals(m.loopbackBodies.toList, List("http://127.0.0.1:8090/admin/session" -> """{"client":"opencode@ab1","paused":true}"""))
    val Right(p) = act(r, "type" -> "monitor.session", "source" -> "okay-mlx", "client" -> "opencode@ab1", "op" -> "priority",
      "value" -> "5"): @unchecked
    act(r, "type" -> "verdict", "call" -> p("call").string, "approve" -> "true")
    assertEquals(m.loopbackBodies.last._2, """{"client":"opencode@ab1","priority":5}""")
    // what is not a session action, a client that is not a plain name, a source that has no sessions: nothing
    assert(act(r, "type" -> "monitor.session", "source" -> "okay-mlx", "client" -> "a\"b", "op" -> "pause").isLeft)
    assert(act(r, "type" -> "monitor.session", "source" -> "okay-mlx", "client" -> "x", "op" -> "../load").isLeft)
    assertEquals(m.loopbackBodies.size, 2)
  }

  test("a chart of peaks: a smooth curve through the highest samples, the pauses and the ends where they were") {
    val work = Vector(33.5, 87.7, 87.5, 88.4, 93.7, 86.8, 41.5, 0.0, 36.2, 77.5, 81.2, 82.1, 38.9, 37.9, 0.0, 83.8, 85.5,
      41.7, 82.1, 79.9, 38.5, 79.6, 87.0, 40.5)
    val v = Vector.fill(10)(0.0) ++ work ++ Vector.fill(20)(0.0) ++ work
    val p = Peaks.of(v)
    assertEquals(p.size, v.size)
    assert(p.zip(v).forall((a, b) => a >= b - 93.7 * 0.02 - 1e-9), p.toString)
    assertEqualsDouble(p.max, 93.7, 1e-9); assertEqualsDouble(p(14), 93.7, 1e-9)
    assertEquals(p.take(10), Vector.fill(10)(0.0)); assertEquals(p.slice(34, 54), Vector.fill(20)(0.0))
    assertEqualsDouble(p(10), 33.5, 1e-9); assertEqualsDouble(p.last, 40.5, 1e-9)
    assert(p.slice(12, 31).min > 75, p.toString) // the dips between the steps passed over
    val slower = v ++ Vector.fill(20)(0.0) ++ Vector(30.0, 50.0, 0.0, 45.0)
    assertEquals(Peaks.last(slower), Some(50.0)); assertEquals(Peaks.last(slower ++ Vector.fill(9)(0.0)), Some(50.0))
    assertEquals(Peaks.last(Vector(0.0, 0.0)), None)
    assertEquals(Peaks.of(Vector.empty), Vector.empty[Double]); assertEquals(Peaks.of(Vector(5.0)), Vector(5.0))
    assert(Monitors.default.charts.exists(_.peaks))
  }

  test("the learning: read at once, run after Approve, in a body made here") {
    val (m, r) = made()
    val url = "http://127.0.0.1:8090/admin/learn"
    m.loopbackSays(url) = Right("""{"running":null,"nightly":false,"runs":[]}""")
    assert(act(r, "type" -> "learn.state", "source" -> "okay-mlx").isRight)
    def ask(op: String, rule: String = "") =
      act(r, "type" -> "learn.do", "source" -> "okay-mlx", "op" -> op, "rule" -> rule)
    def word(asked: Either[String, Json], approve: Boolean) =
      act(r, "type" -> "verdict", "call" -> asked.fold(fail(_), _("call").string), "approve" -> approve.toString)
    m.loopbackSays(url) = Right("""{"said":"compose started"}""")
    word(ask("compose"), approve = false)
    assertEquals(m.loopbackBodies.toList, Nil)
    word(ask("compose"), approve = true)
    assertEquals(m.told.last._1 -> m.told.last._2("text").string, "learn" -> "compose started")
    word(ask("night_on"), approve = true)
    word(ask("teach", "Answer me  in Russian"), approve = true)
    assertEquals(m.loopbackBodies.map(_._2).toList, List("""{"action":"compose"}""",
      """{"action":"nightly","on":true}""", """{"action":"teach","rule":"Answer me in Russian"}"""))
    m.loopbackSays(url) = Right("""{"wrong":"compose runs already"}""")
    word(ask("measure"), approve = true)
    assertEquals(m.told.last._2("ok"), Json.Bool(false))
    assert(ask("--retire").isLeft && ask("teach", "short").isLeft && ask("").isLeft)
  }
