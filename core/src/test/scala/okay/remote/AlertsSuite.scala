package okay.remote

class AlertsSuite extends munit.FunSuite:
  private val swap = Rule("swap", "s", Cond("swap_used_gb", true, 6), 10000, None, "swap")
  private def at(t: Long, kv: (String, Double)*) = (t * 1000, kv.toMap)

  test("fires after the condition held for its time, once; clears when it stops") {
    val s = Seq(at(0, "swap_used_gb" -> 7), at(5, "swap_used_gb" -> 7), at(10, "swap_used_gb" -> 8),
      at(13, "swap_used_gb" -> 9), at(16, "swap_used_gb" -> 2))
    val (st, out) = Alerts.step(Vector(swap), Alerts.State(), s)
    assertEquals(out.map(f => (f.rule, f.firing, f.at)), Vector(("swap", true, 10000L), ("swap", false, 16000L)))
    assert(st.firing.isEmpty)
  }

  test("a break starts the time again") {
    val s = Seq(at(0, "swap_used_gb" -> 7), at(6, "swap_used_gb" -> 1), at(8, "swap_used_gb" -> 7), at(15, "swap_used_gb" -> 7))
    assertEquals(Alerts.step(Vector(swap), Alerts.State(), s)._2, Vector.empty)
  }

  test("a sample without the series changes nothing; the state carries between calls") {
    val (st, _) = Alerts.step(Vector(swap), Alerts.State(), Seq(at(0, "swap_used_gb" -> 7), at(4, "other" -> 1)))
    val (_, out) = Alerts.step(Vector(swap), st, Seq(at(10, "swap_used_gb" -> 7)))
    assertEquals(out.map(_.firing), Vector(true))
  }

  test("`when`: stalled only while a request runs") {
    val r = Alerts.default.find(_.name == "stalled").get.copy(forMs = 1000)
    val idle = Seq(at(0, "llm_decode_tps" -> 0, "llm_running" -> 0), at(5, "llm_decode_tps" -> 0, "llm_running" -> 0))
    assertEquals(Alerts.step(Vector(r), Alerts.State(), idle)._2, Vector.empty)
    val busy = Seq(at(0, "llm_decode_tps" -> 0, "llm_running" -> 1), at(5, "llm_decode_tps" -> 0, "llm_running" -> 1))
    assertEquals(Alerts.step(Vector(r), Alerts.State(), busy)._2.map(_.firing), Vector(true))
  }

  test("a file's rules; a bad op is refused whole") {
    val ok = """{"rules":[{"name":"hot","series":"cpu_user","op":">","value":90,"for":30,"text":"CPU is busy"}]}"""
    assertEquals(Alerts.parse(ok).map(_.map(r => (r.name, r.forMs, r.cond.above))), Right(Vector(("hot", 30000L, true))))
    assert(Alerts.parse(ok.replace("\">\"", "\"=\"")).isLeft)
    assert(Alerts.parse("nope").isLeft)
  }
