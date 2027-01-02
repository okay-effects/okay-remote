package okay.remote.daemon

class ArgsSuite extends munit.FunSuite:
  test("a word nobody knows is named, and no daemon starts of it") {
    def of(line: String) = Main.unknown(line.split(' ').toList.filter(_.nonEmpty))
    for ok <- List("", "--relay", "--relay https://r.example", "--relay http://127.0.0.1:8797 --pair-again",
        "--port 7793 --lan", "--no-relay", "verify", "audit", "audit s1") do assertEquals(of(ok), None, ok)
    assertEquals(List("checks", "--relay checks", "--port x", "verify now", "--rely").map(of),
      List("checks", "checks", "--port", "verify", "--rely").map(Some(_)))
  }
