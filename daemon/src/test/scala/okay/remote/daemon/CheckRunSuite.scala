package okay.remote.daemon

import okay.remote.Check
import java.nio.file.{Files, Path}
import scala.jdk.CollectionConverters.*

class CheckRunSuite extends munit.FunSuite:
  private def ran(args: String*): (Int, List[Check]) =
    val dir = Files.createTempDirectory("checks")
    val code = CheckRun.run(CheckRun.parse(args.toList).fold(fail(_), identity), dir)
    (code, Files.list(dir).iterator.asScala.toList.flatMap(CheckRun.read))

  test("a command run: its exit code is given on, its steps counted, its last words kept") {
    val (code, List(c)) = ran("--project", "p", "--of", "3", "--step", "^q", "Three questions", "--", "sh", "-c",
      "echo q1; echo other; echo q2; echo 'right 2'"): @unchecked
    assertEquals((code, c.title, c.project, c.state, c.done, c.of, c.result),
      (0, "Three questions", "p", "passed", 2, 3, "right 2"))
    assert(c.ended >= c.started)
    val (bad, List(d)) = ran("It fails", "--", "sh", "-c", "echo no; exit 7"): @unchecked
    assertEquals((bad, d.state, d.result), (7, "failed", "no"))
    assertEquals(ran("--measure", "A measure", "--", "true")._2.map(_.state), List("done"))
    val (_, List(s)) = ran("Stopped", "--", "sh", "-c", "kill -TERM $$"): @unchecked
    assertEquals(s.state, "stopped")
    val (_, List(t)) = ran("--tally", "^(right|none) ", "Counted", "--", "sh", "-c",
      "echo right a; echo none b; echo right c; echo the end"): @unchecked
    assertEquals(t.result, "right 2, none 1")
    val (none, List(e)) = ran("Not there", "--", "no-such-command-at-all"): @unchecked
    assertEquals((none, e.state), (127, "failed"))
  }

  test("told by hand: it waits, or it ended") {
    val (_, List(c)) = ran("--state", "paused", "--result", "26 of 250 asked", "Physics"): @unchecked
    assertEquals((c.state, c.result, c.ended), ("paused", "26 of 250 asked", 0L))
    assert(ran("--state", "passed", "x")._2.head.ended > 0)
  }

  test("what cannot be meant is refused") {
    for as <- List(List(), List("--", "ls"), List("a"), List("a", "b", "--", "ls"), List("--odd", "1", "a", "--", "ls"),
      List("--state", "odd", "a"), List("--state", "done", "a", "--", "ls"), List("--of", "x", "a", "--", "ls"),
      List("--step", "(", "a", "--", "ls"), List("--tally", "(", "a", "--", "ls"))
    do assert(CheckRun.parse(as).isLeft, as)
  }
