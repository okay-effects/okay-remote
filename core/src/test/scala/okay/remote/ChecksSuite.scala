package okay.remote

import okay.effects.json.Json
import scala.concurrent.ExecutionContext

/** THE CHECKS (specs/remote.md, "The checks"): read from their files, whoever wrote them */
class ChecksSuite extends munit.FunSuite:
  given ExecutionContext = ExecutionContext.parasitic
  private val audit: Audit = new Audit:
    def record(r: Json): Unit = ()
    def policy(hash: String, text: String): Unit = ()
  private val dir = "/h/.okay-remote/checks"

  test("the files read: the last run of each name; half a file and a stranger's are passed over") {
    val files = Map("0000000000100-1.json" -> Check("1", "Physics", result = "238 of 250", started = 100, ended = 200,
        state = "done"),
      "0000000000900-2.json" -> Check("2", "Physics", started = 900, beat = 990))
      .map((n, c) => n -> Json.print(c.toJson)) ++ Map(".0000000000950-3.new" -> "{\"id\":", "notes.txt" -> "x", "0000000000960-4.json" -> "{\"id\":")
    val m = MemoryWorld({ case `dir` => files.keys.toList; case _ => Nil })
    files.foreach((n, t) => m.files(s"$dir/$n") = t)
    val r = Remote(m.ports, () => 7788, Judge(_), audit)
    r.start()
    var out: Either[String, Json] = Left("not answered")
    r.act(Json.obj("type" -> Json.Str("checks.list")))(out = _)
    val got = J.arr(out.fold(fail(_), identity), "checks").flatMap(Check.fromJson)
    assertEquals(got.map(c => (c.id, c.state, c.before)), Vector(("2", "running", "238 of 250")))
  }
