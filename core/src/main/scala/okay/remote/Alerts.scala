package okay.remote

import okay.effects.json.Json

/** ALERTS (specs/remote.md, "Be told"): rules over a source's samples, as data. A rule fires when its condition has
 * held for `forMs` without a break, and clears when it stops; the text told is the rule's own, never the source's.
 * The file is `~/.okay-remote/alerts.json`; with none, the defaults below */
final case class Cond(series: String, above: Boolean, value: Double):
  def holds(x: Double): Boolean = if above then x > value else x < value

final case class Rule(name: String, source: String, cond: Cond, forMs: Long, when: Option[Cond], text: String)

/** a rule fired (`firing`) or cleared, at a sample's time */
final case class Fired(rule: String, source: String, firing: Boolean, at: Long, text: String)

object Alerts:
  val default: Vector[Rule] = Vector(
    Rule("swap", "okay-mlx", Cond("swap_used_gb", true, 12), 300000, None, "swap above 12 GB for five minutes"),
    Rule("pressure", "okay-mlx", Cond("pressure", true, 3), 120000, None, "memory pressure is critical"),
    Rule("stalled", "okay-mlx", Cond("llm_decode_tps", false, 0.5), 1200000,
      Some(Cond("llm_running", true, 0.5)), "a request runs, no tokens for twenty minutes"))

  private def cond(j: Json): Cond =
    val op = j("op").string
    require(op == ">" || op == "<", s"an op is > or <, not $op")
    Cond(j("series").string, op == ">", j("value").double)

  def parse(text: String): Either[String, Vector[Rule]] =
    try
      val rules = Json.fromText(text)("rules").list.toVector.map { r =>
        val rule = Rule(r("name").string, r.field("source").map(_.string).getOrElse("okay-mlx"), cond(r),
          (r.field("for").map(_.double).getOrElse(0.0) * 1000).toLong, r.field("when").map(cond),
          r.field("text").map(_.string).getOrElse(r("name").string))
        require(rule.name.nonEmpty && rule.name.length <= 40, "a rule has a short name")
        require(rule.text.length <= 100, s"${rule.name}: a text of at most 100 characters")
        rule
      }
      require(rules.map(_.name).distinct.size == rules.size, "two rules of one name")
      Right(rules)
    catch case e: Exception => Left(e.getMessage)

  /** where each rule is: when its condition began to hold (if it does), and whether it is firing */
  final case class State(since: Map[String, Long] = Map.empty, firing: Set[String] = Set.empty)

  /** the rules over samples in time order (`at`, named values); a sample that lacks a series changes nothing */
  def step(rules: Vector[Rule], state: State, samples: Seq[(Long, Map[String, Double])]): (State, Vector[Fired]) =
    samples.foldLeft((state, Vector.empty[Fired])) { case ((st, out), (at, v)) =>
      rules.foldLeft((st, out)) { case ((s, o), r) =>
        val now = for x <- v.get(r.cond.series); held = r.cond.holds(x) && r.when.forall(w => v.get(w.series).exists(w.holds))
          yield held
        now match
          case None => (s, o)
          case Some(true) =>
            val since = s.since.getOrElse(r.name, at)
            val s1 = s.copy(since = s.since.updated(r.name, since))
            if !s1.firing(r.name) && at - since >= r.forMs then
              (s1.copy(firing = s1.firing + r.name), o :+ Fired(r.name, r.source, true, at, r.text))
            else (s1, o)
          case Some(false) =>
            val s1 = s.copy(since = s.since - r.name)
            if s1.firing(r.name) then (s1.copy(firing = s1.firing - r.name), o :+ Fired(r.name, r.source, false, at, r.text))
            else (s1, o)
      }
    }
