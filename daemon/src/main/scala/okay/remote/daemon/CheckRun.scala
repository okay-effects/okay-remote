package okay.remote.daemon

import okay.effects.json.{Descent, Json}
import okay.remote.Check
import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.{Files, Path, StandardCopyOption}
import scala.collection.mutable
import scala.jdk.CollectionConverters.*

/** A CHECK RUN SO THAT A PERSON SEES IT (specs/remote.md, "The checks"): the command as it is — its output, its exit
 * code — and beside it a file the daemon shows. Without a command, a check told by hand: it waits, or it ended. */
object CheckRun:
  val help: String =
    """okay-remote check [options] "What is checked, in plain words" -- command …
      |okay-remote check --state waiting|paused|passed|failed|done|stopped [options] "What is checked" 
      |
      |  --by WHO         who runs it (a session's name)
      |  --project NAME   the project; else the directory's name
      |  --about TEXT     why it is run, what a good result is
      |  --of N           how many steps there are; each line of the output is one
      |  --step REGEX     the lines that are steps, if not all are
      |  --tally REGEX    the lines counted by what the regex (its first group) finds in them; the counts are the
      |                   result, seen while it runs: --tally '^(right|WRONG|none)'
      |  --measure        an exit code of 0 is not "passed": the result is for a person to judge
      |  --result TEXT    with --state: what came of it""".stripMargin

  final case class Asked(title: String, command: List[String] = Nil, options: Map[String, String] = Map.empty,
      measure: Boolean = false)
  private val valued = Set("--by", "--project", "--about", "--of", "--step", "--tally", "--state", "--result")

  def parse(args: List[String]): Either[String, Asked] =
    val (mine, rest) = args.span(_ != "--")
    @annotation.tailrec
    def go(as: List[String], a: Asked): Either[String, Asked] = as match
      case Nil => Right(a)
      case "--measure" :: more => go(more, a.copy(measure = true))
      case o :: v :: more if valued(o) => go(more, a.copy(options = a.options + (o.drop(2) -> v)))
      case o :: _ if o.startsWith("--") => Left(s"$o: no such option, or its value is missing")
      case t :: more if a.title.isEmpty => go(more, a.copy(title = t.trim))
      case t :: _ => Left(s"two names: '${a.title}' and '$t'")
    for
      a <- go(mine, Asked(""))
      _ <- Either.cond(a.title.nonEmpty, (), "say what is checked")
      _ <- Either.cond(a.options.get("state").forall(Check.told), (), s"--state is one of ${Check.told.mkString(", ")}")
      _ <- Either.cond(a.options.get("of").forall(_.toIntOption.exists(_ > 0)), (), "--of is a number")
      _ <- List("step", "tally").filter(o => a.options.get(o).exists(r => scala.util.Try(r.r).isFailure)).headOption
        .toLeft(()).left.map(o => s"--$o is no regex")
      command = rest.drop(1)
      _ <- Either.cond(command.nonEmpty != a.options.contains("state"), (), "either a command after --, or --state")
    yield a.copy(command = command)

  def main(args: List[String]): Int = parse(args) match
    case Left(why) => System.err.println(s"$why\n\n$help"); 2
    case Right(a) => run(a, Path.of(System.getProperty("user.home"), ".okay-remote", "checks"))

  def run(a: Asked, dir: Path): Int =
    Files.createDirectories(dir)
    val now = System.currentTimeMillis()
    val first = Check(f"$now%013d-${ProcessHandle.current.pid}", a.title, a.options.getOrElse("project",
      Path.of("").toAbsolutePath.getFileName.toString), a.options.getOrElse("by", ""), a.options.getOrElse("about", ""),
      a.options.getOrElse("state", "running"), 0, a.options.get("of").fold(0)(_.toInt),
      a.options.getOrElse("result", ""), now, 0, now)
    if a.command.isEmpty then
      write(dir, if first.waits then first else first.copy(ended = now))
      0
    else follow(a, first, dir)

  private def follow(a: Asked, first: Check, dir: Path): Int =
    val step = a.options.get("step").map(_.r)
    val tally = a.options.get("tally").map(_.r)
    val tallied = mutable.LinkedHashMap.empty[String, Int]
    // what the result is read from: every line that counts tests, and the last ones
    val (counted, last) = (mutable.Buffer.empty[String], mutable.Queue.empty[String])
    var steps = 0
    var over = false
    def state(s: String) = first.synchronized {
      val end = s != "running"
      val lines = if counted.nonEmpty then counted.toVector else last.toVector
      // a line of an output that goes on says nothing to a person: its counts do
      val result = if tallied.nonEmpty then tallied.toVector.sortBy(-_._2).map((w, n) => s"$w $n").mkString(", ")
        else if end then Check.result(lines) else ""
      first.copy(state = s, done = steps, beat = System.currentTimeMillis(), result = result,
        ended = if end then System.currentTimeMillis() else 0) }
    def put(s: String): Unit = first.synchronized { if !over then { over = s != "running"; write(dir, state(s)) } }
    put("running")
    val p = try ProcessBuilder(a.command.asJava).redirectErrorStream(true)
        .redirectInput(ProcessBuilder.Redirect.INHERIT).start()
      catch case e: java.io.IOException =>
        last += s"it could not be started: ${e.getMessage}"
        put("failed")
        System.err.println(last.last)
        return 127
    // stopped from outside: said, and what it started is stopped with it
    Runtime.getRuntime.addShutdownHook(Thread(() => { put("stopped")
      p.descendants.forEach(d => { val _ = d.destroy() }); p.destroy() }))
    val beat = Thread(() => while p.isAlive do { Thread.sleep(3000); if p.isAlive then put("running") })
    beat.setDaemon(true)
    beat.start()
    val out = java.io.BufferedReader(java.io.InputStreamReader(p.getInputStream, UTF_8))
    Iterator.continually(out.readLine()).takeWhile(_ != null).foreach { l =>
      println(l)
      first.synchronized {
        if step.forall(_.findFirstIn(l).nonEmpty) then steps += 1
        tally.flatMap(_.findFirstMatchIn(l)).map(m => if m.groupCount > 0 then m.group(1) else m.matched)
          .foreach(w => tallied(w) = tallied.getOrElse(w, 0) + 1)
        if l.contains("ed: Total ") then counted += l
        last += l
        if last.size > 20 then { val _ = last.dequeue() } } }
    val code = p.waitFor()
    // ended by a signal (128 and its number): somebody stopped it, it did not fail
    put(if Set(130, 137, 143)(code) then "stopped" else if code != 0 then "failed" else if a.measure then "done" else "passed")
    code

  /** whole or not at all: the daemon reads meanwhile */
  private def write(dir: Path, c: Check): Unit =
    val beside = dir.resolve(s".${c.id}.new")
    Files.writeString(beside, Json.print(c.toJson))
    val _ = Files.move(beside, dir.resolve(s"${c.id}.json"), StandardCopyOption.ATOMIC_MOVE)

  def read(p: Path): Option[Check] = Descent.parse(Files.readString(p)).toOption.flatMap(Check.fromJson)
