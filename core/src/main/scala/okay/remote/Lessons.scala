package okay.remote

import okay.effects.json.{Descent, Json}

/** THE LESSONS' FILE (okay-mlx's `Lessons`; specs/remote.md, "The lessons"): what is told to agents and what waits, a
 * person's word on one written as the gateway's own terminal command writes it, and the sheet made of those told.
 * Fields not known here are kept as they are */
object Lessons:
  /** a lesson as a person sees it: the word given is on these very words and constraints */
  final case class Seen(id: String, rule: String, constraints: String)

  val none = """{"lessons":[]}"""
  private val person = "ApprovedByPerson"

  private def str(j: Json, k: String): String = j.field(k).collect { case Json.Str(s) => s }.getOrElse("")
  private def list(j: Json, k: String): Vector[Json] =
    j.field(k).collect { case Json.Arr(xs) => xs.toVector }.getOrElse(Vector.empty)
  /** a lesson of an old file has no status: it is applied */
  private def status(l: Json): String = Some(str(l, "status")).filter(_.nonEmpty).getOrElse("Active")

  /** as okay-mlx's `Lessons.told`: every one for any project, nobody asked first */
  private def told(l: Json): Boolean = str(l, "scope") == "global" && Set("Active", "Proposed")(status(l))
  /** nothing left to approve: told, and what it forbids the model to write, if anything, in force */
  private def whole(l: Json): Boolean = told(l) && (status(l) == "Active" || list(l, "constraints").isEmpty)
  private def seen(l: Json): Seen =
    val cs = list(l, "constraints")
    Seen(str(l, "id"), str(l, "rule"), if cs.isEmpty then "" else Json.print(Json.Arr(cs)))
  private def live(l: Json): Boolean = Set("Active", "Proposed", "NeedsReview")(status(l))

  /** a file that cannot be read is said, never taken for an empty one: it would be written over */
  private def parsed(text: String): Either[String, Json] = Descent.parse(text).toOption
    .filter(_.field("lessons").exists { case Json.Arr(_) => true; case _ => false })
    .toRight("the lessons' file cannot be read")

  /** those told and those that wait, what waits first */
  def shown(text: String): Either[String, Json] = parsed(text).map { j =>
    val (yes, no) = list(j, "lessons").filter(live).partition(whole)
    Json.obj("lessons" -> Json.Arr((no ++ yes).map { l =>
      val source = l.field("source").getOrElse(Json.Null)
      Json.obj("id" -> Json.Str(str(l, "id")), "rule" -> Json.Str(str(l, "rule")), "told" -> Json.Bool(whole(l)),
        "constraints" -> Json.Str(seen(l).constraints), "added" -> Json.Str(str(l, "added").take(10)),
        "why" -> Json.Str(Vector("why", "note", "by").map(str(source, _)).find(_.nonEmpty).getOrElse("").take(400)))
    })) }

  /** the lesson an action is about, when it is one of its kind */
  def waiting(text: String, id: String, op: String): Either[String, Seen] = parsed(text).flatMap { j =>
    if op != "approve" && op != "retire" then Left("no such action")
    else list(j, "lessons").find(l => str(l, "id") == id && live(l) && !(op == "approve" && whole(l))).map(seen)
      .toRight("no such lesson") }

  /** the file and the sheet after a person's word on the lesson they saw */
  def after(text: String, was: Seen, op: String, at: Long): Either[String, (String, String)] =
    waiting(text, was.id, op).flatMap { now =>
      if now != was then Left("the lesson was changed since: look at it again")
      else parsed(text).map { j =>
        val (event, fields) = if op == "approve"
          then (Json.obj("kind" -> Json.Str(person), "note" -> Json.Str(was.rule), "date" -> Json.Str(iso(at))),
            Vector("status" -> Json.Str("Active"), "scope" -> Json.Str("global")))
          else (Json.obj("kind" -> Json.Str("Retired"), "note" -> Json.Str("by a person, from the phone"),
            "date" -> Json.Str(iso(at))), Vector("status" -> Json.Str("Retired")))
        val all = list(j, "lessons").map(l => if seen(l) != was then l
          else changed(l, fields :+ ("events" -> Json.Arr(list(l, "events") :+ event))))
        (Json.print(changed(j, Vector("lessons" -> Json.Arr(all)))), sheet(all)) } }

  private def changed(j: Json, to: Vector[(String, Json)]): Json = j match
    case Json.Obj(fs) =>
      val by = to.toMap
      Json.Obj(fs.toVector.map((k, v) => k -> by.getOrElse(k, v)) ++ to.filterNot((k, _) => fs.exists(_._1 == k)))
    case other => other

  /** the text agents are told, letter for letter the gateway's own (okay-mlx `Lessons.sheet`): it stands at the head of
   * prompts that are cached */
  private def sheet(all: Vector[Json]): String = all.filter(told) match
    case Vector() => ""
    case ls => ls.map(l => s"- ${str(l, "rule").replaceAll("\\s+", " ").trim}").mkString(
      "# Lessons from earlier sessions\n\nLearned on this machine from what went wrong. Advice: what the user or the " +
        "project says goes first.\n\n",
      "\n", "\n")

  /** the time as `2026-12-28T20:21:18Z`: this code runs in a browser too, where there is no java.time */
  private[remote] def iso(ms: Long): String =
    val secs = Math.floorDiv(ms, 1000L)
    val z = Math.floorDiv(secs, 86400L) + 719468
    val era = Math.floorDiv(z, 146097L)
    val doe = z - era * 146097
    val yoe = (doe - doe / 1460 + doe / 36524 - doe / 146096) / 365
    val doy = doe - (365 * yoe + yoe / 4 - yoe / 100)
    val mp = (5 * doy + 2) / 153
    val month = if mp < 10 then mp + 3 else mp - 9
    val year = yoe + era * 400 + (if month <= 2 then 1 else 0)
    val s = Math.floorMod(secs, 86400L)
    f"$year%04d-$month%02d-${doy - (153 * mp + 2) / 5 + 1}%02dT${s / 3600}%02d:${s / 60 % 60}%02d:${s % 60}%02dZ"
