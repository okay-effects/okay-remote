package okay.remote

class CheckSuite extends munit.FunSuite:
  private def run(title: String, state: String, started: Long, result: String = "", ended: Long = 0) =
    Check(s"$started", title, "p", state = state, started = started, beat = started, ended = ended, result = result)

  test("the last run of a name, with what the one before came to; what goes on first, then what waits") {
    val now = 100000L
    val all = Vector(run("a", "done", 10, "238 of 250", 20), run("a", "running", 90000), run("b", "paused", 95000),
      run("c", "passed", 50, "9 tests passed", 60), run("d", "failed", 70, "1 failed", 80))
    val shown = Check.shown(all, now)
    assertEquals(shown.map(_.title), Vector("a", "b", "d", "c"))
    assertEquals(shown.head.before, "238 of 250")
  }

  test("one that fell silent is not said to run") {
    val a = Check.shown(Vector(run("a", "running", 1000)), 1000 + Check.silent + 1).head
    assertEquals((a.state, a.ended), ("lost", 1000L))
    assertEquals(Check.shown(Vector(run("a", "running", 1000)), 1000 + Check.silent).head.state, "running")
    // what waits writes nothing, and waits still
    assertEquals(Check.shown(Vector(run("a", "paused", 1000)), 9999999).head.state, "paused")
  }

  test("read back as written; what is no check is none") {
    val c = Check("1", "t", "p", "me", "why", "failed", 3, 9, "r", 1, 2, 3, "b")
    assertEquals(Check.fromJson(c.toJson), Some(c))
    assertEquals(Check.fromJson(c.copy(state = "odd").toJson), None)
    assertEquals(Check.fromJson(c.copy(title = "").toJson), None)
  }

  test("what the output came to: its tests counted over the suites, else its last words without colours") {
    assertEquals(Check.result(Vector("[info] Passed: Total 68, Failed 0, Errors 0, Passed 68", "x",
      "[info] Passed: Total 8, Failed 0, Errors 0, Passed 8", "[success] Total time: 8 s")), "76 tests passed")
    assertEquals(Check.result(Vector("[error] Failed: Total 5, Failed 1, Errors 1, Passed 3")),
      "3 tests passed, 2 failed")
    assertEquals(Check.result(Vector("one", "\u001b[32mright 238, none 2\u001b[0m", " ")), "right 238, none 2")
    assertEquals(Check.result(Vector.empty), "")
  }
