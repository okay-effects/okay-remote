package okay.remote

import okay.effects.json.Json
import scala.concurrent.ExecutionContext

/** THE LOOP (specs/remote.md, "okay-loop from the phone"): the board read, a run started and stopped by the policy */
class LoopSuite extends munit.FunSuite:
  given ExecutionContext = ExecutionContext.parasitic
  private val audit: Audit = new Audit:
    def record(r: Json): Unit = ()
    def policy(hash: String, text: String): Unit = ()
  private val dirs: String => List[String] = {
    case "/h/work" => List("a")
    case "/h/work/a" => List(".git")
    case _ => Nil
  }
  private def made() =
    val m = MemoryWorld(dirs, _ => true)
    val r = Remote(m.ports, () => 7788, Judge(_), audit)
    r.start()
    (m, r, m.told)
  extension (r: Remote)
    def act1(j: Json): Either[String, Json] =
      var out: Either[String, Json] = Left("not answered")
      r.act(j)(out = _)
      out

  private val J = okay.remote.J

  test("the loop: the board read as okay-loop says it; a run asked of the phone, started once approved, stopped likewise") {
    val (m, r, told) = made()
    def act(fields: (String, String)*) = r.act1(Json.Obj(fields.toVector.map((k, v) =>
      k -> (if k == "approve" then Json.Bool(v == "true") else Json.Str(v)))))
    m.runAnswer = c => if c == List("okay-loop", "status") then (0, "done  a task — commit 1\n") else (1, "no")
    assertEquals(J.str(act("type" -> "loop.status", "project" -> "/h/work/a").toOption.get, "text"),
      Some("done  a task — commit 1\n"))
    assertEquals(act("type" -> "loop.status", "project" -> "/etc"), Left("no such project"))
    val Right(asked) = act("type" -> "loop.run", "project" -> "/h/work/a"): @unchecked
    assertEquals(J.str(asked, "state"), Some("waiting"))
    assertEquals(m.spawned.filter(_._1 == List("okay-loop", "run")), Nil, "started before anyone approved")
    val card = told.collect { case ("waiting", j) => j }.last
    assertEquals((J.str(card, "session"), J.str(card, "tool")), (Some("loop"), Some("loop_run")))
    act("type" -> "verdict", "call" -> J.str(asked, "call").get, "approve" -> "true")
    assertEquals(m.spawned.filter(_._1 == List("okay-loop", "run")), List((List("okay-loop", "run"), "/h/work/a")))
    assertEquals(act("type" -> "loop.run", "project" -> "/h/work/a"), Left("the loop already runs there"))
    assert(J.bool(act("type" -> "loop.status", "project" -> "/h/work/a").toOption.get, "running"))
    val Right(stop) = act("type" -> "loop.stop", "project" -> "/h/work/a"): @unchecked
    act("type" -> "verdict", "call" -> J.str(stop, "call").get, "approve" -> "true")
    assert(m.procs.exists(p => p.command == List("okay-loop", "run") && p.killed))
  }

  test("branches: listed, diffed; a merge asked of the phone and made once approved; a conflict is undone; a stranger's branch refused") {
    val (m, r, told) = made()
    def act(fields: (String, String)*) = r.act1(Json.Obj(fields.toVector.map((k, v) =>
      k -> (if k == "approve" then Json.Bool(v == "true") else Json.Str(v)))))
    val ran = scala.collection.mutable.Buffer.empty[List[String]]
    var conflict = false
    m.runAnswer = c =>
      ran += c
      c match
        case List("git", "for-each-ref", _*) => (0, "loop/a-task\tdone: a task\n")
        case List("git", "rev-list", _*) => (0, "2\n")
        case List("git", "merge", "--no-ff", _*) => if conflict then (1, "CONFLICT") else (0, "Merge made")
        case _ => (0, "x")
    val Right(bs) = act("type" -> "loop.branches", "project" -> "/h/work/a"): @unchecked
    assertEquals(bs("branches").list.map(b => (b("branch").string, b("ahead").int)), Vector(("loop/a-task", 2)))
    assert(act("type" -> "loop.diff", "project" -> "/h/work/a", "branch" -> "loop/a-task").isRight)
    assertEquals(act("type" -> "loop.merge", "project" -> "/h/work/a", "branch" -> "main; rm -rf"), Left("no such branch"))
    val Right(asked) = act("type" -> "loop.merge", "project" -> "/h/work/a", "branch" -> "loop/a-task"): @unchecked
    assert(!ran.exists(_.take(2) == List("git", "merge")), "merged before anyone approved")
    val card = told.collect { case ("waiting", j) => j }.last
    assertEquals((J.str(card, "tool"), card("input")("branch").string), (Some("loop_merge"), "loop/a-task"))
    act("type" -> "verdict", "call" -> J.str(asked, "call").get, "approve" -> "true")
    assert(ran.contains(List("git", "merge", "--no-ff", "--no-edit", "loop/a-task")))
    assertEquals(told.collect { case ("loop", j) => J.str(j, "state") }.last, Some("merged"))
    conflict = true
    val Right(again) = act("type" -> "loop.merge", "project" -> "/h/work/a", "branch" -> "loop/a-task"): @unchecked
    act("type" -> "verdict", "call" -> J.str(again, "call").get, "approve" -> "true")
    assert(ran.contains(List("git", "merge", "--abort")), "a conflict was left in the checkout")
    assertEquals(told.collect { case ("loop", j) => J.str(j, "state") }.last, Some("failed"))
  }

  test("the night log: its end, or that there is none") {
    val (m, r, _) = made()
    def night = r.act1(Json.obj("type" -> Json.Str("loop.night"))).toOption.flatMap(J.str(_, "text")).get
    assert(night.contains("No night run"))
    m.files("/h/.okay-loop/night.log") = "x" * 5000 + "the end"
    assertEquals((night.length, night.endsWith("the end")), (4000, true))
  }
