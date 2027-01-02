package okay.remote

import okay.effects.json.Json

/** A CHECK SOMEBODY RUNS ON THIS MACHINE (specs/remote.md, "The checks"): tests, a book's questions, a comparison —
 * named for a person, with how far it is and what came of it. One file a run, written by `okay-remote check`.
 * `state`: running, waiting, paused, passed, failed, done (a measure: its result is for a person to judge), stopped;
 * `beat`: when whoever runs it last wrote; `before`: the result of the run of this name before it */
final case class Check(id: String, title: String, project: String = "", by: String = "", about: String = "",
    state: String = "running", done: Int = 0, of: Int = 0, result: String = "", started: Long = 0, ended: Long = 0,
    beat: Long = 0, before: String = ""):
  def toJson: Json = Json.Obj(Vector("id" -> Json.Str(id), "title" -> Json.Str(title), "project" -> Json.Str(project),
    "by" -> Json.Str(by), "about" -> Json.Str(about), "state" -> Json.Str(state), "done" -> Json.num(done),
    "of" -> Json.num(of), "result" -> Json.Str(result), "started" -> Json.num(started), "ended" -> Json.num(ended),
    "beat" -> Json.num(beat), "before" -> Json.Str(before)))
  def goes: Boolean = state == "running"
  def waits: Boolean = state == "waiting" || state == "paused"

object Check:
  import J.*
  /** what one that is not run by a command may be said to be */
  val told: Set[String] = Set("waiting", "paused", "passed", "failed", "done", "stopped")
  private val states = told + "running"
  /** it runs, and has not written for so long: whoever ran it is gone */
  val silent = 60000L

  def fromJson(j: Json): Option[Check] =
    for
      id <- str(j, "id")
      title <- str(j, "title") if title.nonEmpty
      state <- str(j, "state") if states(state)
    yield Check(id, title, str(j, "project").getOrElse(""), str(j, "by").getOrElse(""), str(j, "about").getOrElse(""),
      state, long(j, "done").toInt, long(j, "of").toInt, str(j, "result").getOrElse(""), long(j, "started"),
      long(j, "ended"), long(j, "beat"), str(j, "before").getOrElse(""))

  /** THE LAST RUN OF EACH NAME in a project, with what the one before it came to; what goes on first, then what waits,
   * then what ended, the newest first. One that fell silent is not said to run: how it ended nobody wrote */
  def shown(all: Vector[Check], now: Long): Vector[Check] =
    def order(c: Check) = if c.goes then 0 else if c.waits then 1 else 2
    all.groupBy(c => (c.project, c.title)).values.map { runs =>
      val last +: earlier = runs.sortBy(-_.started): @unchecked
      val said = last.copy(before = earlier.find(r => r.ended > 0 && r.result.nonEmpty).fold("")(_.result))
      if said.goes && now - said.beat > silent then said.copy(state = "lost", ended = said.beat) else said
    }.toVector.sortBy(c => (order(c), -math.max(c.started, c.ended)))

  private val colours = "\u001b\\[[0-9;]*[A-Za-z]".r
  private val sbt = """Passed: Total (\d+), Failed (\d+), Errors (\d+), Passed (\d+)""".r.unanchored
  private val sbtFailed = """Failed: Total (\d+), Failed (\d+), Errors (\d+), Passed (\d+)""".r.unanchored
  /** WHAT A COMMAND'S OUTPUT CAME TO, in a line: its tests counted, if it says them as sbt does; else its last words */
  def result(lines: Vector[String]): String =
    val plain = lines.map(l => colours.replaceAllIn(l, "").trim).filter(_.nonEmpty)
    val suites = plain.collect {
      case sbt(_, f, e, p) => (p.toInt, f.toInt + e.toInt)
      case sbtFailed(_, f, e, p) => (p.toInt, f.toInt + e.toInt) }
    if suites.isEmpty then plain.lastOption.getOrElse("").take(200)
    else
      val (passed, failed) = (suites.map(_._1).sum, suites.map(_._2).sum)
      s"$passed tests passed" + (if failed > 0 then s", $failed failed" else "")
