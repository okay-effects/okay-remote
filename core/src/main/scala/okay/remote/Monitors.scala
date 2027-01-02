package okay.remote

import okay.effects.json.Json

/** THE MONITOR'S SOURCES (specs/remote.md, "Watching a machine"): a name and a loopback address, where its history and
 * status are read and which actions it offers, and the charts the page draws from its samples. The file is
 * `~/.okay-remote/monitors.json`; with none, okay-mlx's gateway. A `base` that is not a loopback address refuses the
 * whole file: the phone names a source and never an address. `calculators`: where the abilities' calculators are read,
 * tried and made; `taught`: the folder of what was taught, under the home, where a person's word on one is written.
 * `lessons`: the file of the lessons learned, under the home, read and given a person's word there (`Lessons`).
 * `learn`: where the learning is run and what it said is read.
 * A chart with `peaks` is drawn as a smooth curve through its highest samples (`Peaks`) */
final case class Chart(title: String, unit: String, series: Vector[String], max: Double = 0,
    peaks: Boolean = false)

final case class Source(name: String, base: String, history: String, status: String, actions: Map[String, String],
    charts: Vector[Chart], note: String = "", session: String = "", calculators: String = "", taught: String = "",
    lessons: String = "", learn: String = "")

object Monitors:
  val default: Source = Source("okay-mlx", "http://127.0.0.1:8090", "/admin/history", "/admin/status",
    Map("cancel" -> "/admin/cancel", "unload" -> "/admin/unload"),
    Vector(
      Chart("CPU and GPU", "%", Vector("cpu_user", "cpu_sys", "gpu_pct"), 100),
      Chart("Memory", " GB", Vector("mem_active_gb", "mem_wired_gb", "mem_compressed_gb", "mem_free_gb", "mlx_active_gb")),
      Chart("Swap", " GB", Vector("swap_used_gb")),
      Chart("LLM, tokens a second (peaks)", "", Vector("llm_decode_tps"), peaks = true),
      // a chart of its own: a prompt is read at hundreds a second, an answer written at tens
      Chart("LLM, prompt tokens read a second (peaks)", "", Vector("llm_prefill_tps"), peaks = true),
      Chart("LLM, requests (peaks)", "", Vector("llm_running", "llm_waiting"), peaks = true))).copy(session = "/admin/session",
      calculators = "/admin/calculators", taught = ".cache/weft/organs", lessons = ".config/okay-mlx/lessons.json",
      learn = "/admin/learn")

  /** whether an address is the machine's own: 127.x, ::1, localhost, with a port and no credentials */
  def loopback(base: String): Boolean =
    val rest = base.stripPrefix("http://")
    rest != base && !rest.contains("@") && {
      val host = rest.takeWhile(c => c != '/' && c != '?').stripPrefix("[").reverse.dropWhile(_.isDigit)
        .stripPrefix(":").reverse.stripSuffix("]")
      host == "localhost" || host == "::1" || host.matches("127\\.\\d{1,3}\\.\\d{1,3}\\.\\d{1,3}")
    }

  /** the sources a file says, or why it is refused (whole) */
  def parse(text: String): Either[String, Vector[Source]] =
    try
      val j = Json.fromText(text)
      val sources = j("sources").list.toVector.map { s =>
        def str(k: String): String = s.field(k).map(_.string).getOrElse("")
        val base = str("base").stripSuffix("/")
        val src = Source(str("name"), base, str("history"), str("status"),
          s.field("actions").collect { case o: Json.Obj => o.fields.map((k, v) => k -> v.string).toMap }.getOrElse(Map.empty),
          s.field("charts").map(_.list.toVector.map(c => Chart(c.field("title").map(_.string).getOrElse(""),
            c.field("unit").map(_.string).getOrElse(""), c.field("series").map(_.list.toVector.map(_.string))
            .getOrElse(Vector.empty), c.field("max").map(_.double).getOrElse(0.0),
            c.field("peaks").contains(Json.Bool(true))))).getOrElse(Vector.empty),
          session = str("session"), calculators = str("calculators"), taught = str("taught"),
          lessons = str("lessons"), learn = str("learn"))
        require(src.name.nonEmpty && src.name.forall(c => c.isLetterOrDigit || c == '-' || c == '_'), "a source's name is letters")
        require(loopback(base), s"${src.name}: ${base.take(40)} is not a loopback address")
        require((Seq(src.history, src.status, src.session, src.calculators, src.learn) ++ src.actions.values)
          .filter(_.nonEmpty).forall(p => p.startsWith("/") && !p.contains("..")),
            s"${src.name}: a path starts with / and does not climb")
        require(!src.taught.startsWith("/") && !src.taught.contains(".."),
          s"${src.name}: `taught` is a folder of the home")
        require(src.lessons.isEmpty || !src.lessons.startsWith("/") && !src.lessons.contains("..")
          && src.lessons.endsWith(".json"), s"${src.name}: `lessons` is a .json file of the home")
        src
      }
      require(sources.map(_.name).distinct.size == sources.size, "two sources of one name")
      Right(sources)
    catch case e: Exception => Left(e.getMessage)

  def json(ss: Vector[Source]): Json = Json.obj("sources" -> Json.Arr(ss.map(s => Json.obj(
    "name" -> Json.Str(s.name), "history" -> Json.Bool(s.history.nonEmpty), "status" -> Json.Bool(s.status.nonEmpty),
    "actions" -> Json.Arr(s.actions.keys.toVector.sorted.map(Json.Str(_))),
    "session" -> Json.Bool(s.session.nonEmpty), "calculators" -> Json.Bool(s.calculators.nonEmpty),
    "lessons" -> Json.Bool(s.lessons.nonEmpty), "learn" -> Json.Bool(s.learn.nonEmpty),
    "charts" -> Json.Arr(s.charts.map(c => Json.obj("title" -> Json.Str(c.title), "unit" -> Json.Str(c.unit),
      "max" -> Json.num(c.max), "peaks" -> Json.Bool(c.peaks), "series" -> Json.Arr(c.series.map(Json.Str(_))))))))))
