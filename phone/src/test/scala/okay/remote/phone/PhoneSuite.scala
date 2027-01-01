package okay.remote.phone

import okay.effects.json.Json
import okay.faces.mobile.{Device, Sealing}
import okay.remote.{J, Session, Step}
import okay.serverless.relay.{Envelope, Hashes, Pairing}

/** THE PHONE ON THE JVM: the page's program on the mobile face, its phone a `Device.Memory` whose sockets reach a
 * room in this process — a daemon there, sealing as the real one does */
class PhoneSuite extends munit.FunSuite:
  val pairing = Pairing(Array.tabulate[Byte](32)(i => (i * 7 + 1).toByte), "okay-remote")
  val link = s"https://relay.example/#s=${pairing.text}"
  val key = Hashes.base64url(pairing.enc)

  /** THE ROOM: what the guest sent, the daemon's answers to it; nothing delivered until `pump` — a socket's words come
   * after its opening, on the next turn */
  final class Room:
    var dialled = List.empty[String]
    private var toGuest: String => Unit = _ => ()
    private val queue = scala.collection.mutable.Queue.empty[String]
    val got = scala.collection.mutable.ListBuffer.empty[(String, Json)]
    private val seen = Envelope.Seen()
    private var n = 0
    var answer: Json => Json = _ => Json.Obj.empty
    val sockets: (String, String => Unit) => Option[String => Unit] = (url, to) =>
      dialled :+= url
      toGuest = to
      Some(frame => Sealing.unseal(key, pairing.aad, frame).foreach(text =>
        Envelope.open(text, "guest", System.currentTimeMillis(), seen).foreach { (kind, j) =>
          got += kind -> j
          kind match
            case "hello" => event("hello", Json.obj("projects" -> Json.Arr(Vector(Json.Str("/work/demo"))),
                "sessions" -> Json.Arr(Vector(Session("s1", "/work/demo", "claude", "Fix the bug", running = true)
                  .toJson))))
            case "act" => host("answer", "id" -> J.get(j, "id").getOrElse(Json.Null), "ok" -> Json.Bool(true),
                "body" -> answer(J.get(j, "body").getOrElse(Json.Obj.empty)))
            case _ => ()
        }))
    def say(text: String): Unit = queue += text
    def event(name: String, data: Json): Unit = host("event", "name" -> Json.Str(name), "data" -> data)
    private def host(kind: String, fields: (String, Json)*): Unit =
      n += 1
      say(Sealing.seal(key, pairing.aad, Envelope.wrap("host", System.currentTimeMillis(), f"host-nonce-$n%04d", kind,
        fields*)))
    def pump(): Unit = while queue.nonEmpty do toGuest(queue.dequeue())

  /** a button of the page by its key, pressed; the page after it */
  def pressed(d: okay.faces.mobile.MobileDialogue, key: String): String =
    d.act(Json.print(Json.obj("action" -> Json.Str("ref"), "form" -> Json.obj("key" -> Json.Str(key)))))
    d.open()

  def phone(room: Room) = new Device.Memory(sockets = room.sockets)

  test("paired: the room dialled by the pairing, the daemon's hello its sessions, an act answered"):
    val room = Room()
    val memory = phone(room)
    memory.hidden("okay-remote.relay") = pairing.text
    memory.hidden("okay-remote.relay-origin") = "https://relay.example"
    val d = RemoteApp.over(memory)
    var moved = 0
    d.onMoved(() => moved += 1)
    assert(d.open().contains("connecting"), d.open())
    assertEquals(room.dialled, List(s"wss://relay.example/r/${pairing.room}/guest?auth=${pairing.auth}"))
    room.say("online")
    room.pump()
    assertEquals(room.got.map(_._1).toList, List("hello"))
    room.pump()
    // the Monitor is the first screen, the sessions one tap away
    assert(d.open().contains("place-monitor"), d.open())
    val listed = pressed(d, "places/sessions")
    assert(listed.contains("Fix the bug") && listed.contains("connected"), listed)
    assert(moved > 0)
    // the session opened: an act through the room, its answer the session's steps
    room.answer = body => if J.str(body, "type").contains("open") then
      Json.obj("steps" -> Json.Arr(Vector(Step.toJson(Step.Said("Found it: an off-by-one.")))))
    else Json.Obj.empty
    val ref = "\"(open-s1/[^\"]*)\"".r.findFirstMatchIn(listed).map(_.group(1)).getOrElse(fail(listed))
    d.act(Json.print(Json.obj("action" -> Json.Str("ref"), "form" -> Json.obj("key" -> Json.Str(ref)))))
    room.pump()
    assert(room.got.exists((k, j) => k == "act" && J.get(j, "body").flatMap(J.str(_, "type")).contains("open")))
    room.pump()
    assert(d.open().contains("Found it: an off-by-one."), d.open())

  test("frames not sealed by the pairing are dropped; the room going offline is shown"):
    val room = Room()
    val memory = phone(room)
    memory.hidden("okay-remote.relay") = pairing.text
    val d = RemoteApp.over(memory)
    assert(room.dialled.head.startsWith("wss://okay-remote.okay-effects.workers.dev/r/"))
    room.say("online")
    room.pump()
    val other = Pairing(Array.fill[Byte](32)(9), "okay-remote")
    room.say(Sealing.seal(Hashes.base64url(other.enc), other.aad, Envelope.wrap("host", System.currentTimeMillis(),
      "forged-nonce", "event", "name" -> Json.Str("forgot"), "data" -> Json.Str("s1"))))
    room.pump()
    assert(pressed(d, "places/sessions").contains("Fix the bug"))
    room.say("offline")
    room.pump()
    assert(d.open().contains("the machine is not reached"), d.open())

  test("not paired: the page says how; a pasted link pairs, kept in the keychain, and the room dialled"):
    val room = Room()
    val memory = phone(room)
    val d = RemoteApp.over(memory)
    val first = d.open()
    assert(first.contains("not paired"), first)
    assert(room.dialled.isEmpty)
    assert(first.contains("\"name\":\"pair\""), first)
    val field = "or-paste-a-pairing-link"
    assert(first.contains(s"\"$field\""), first)
    d.act(Json.print(Json.obj("action" -> Json.Str("pair"), "form" -> Json.obj(field -> Json.Str(link)))))
    assertEquals(memory.hidden.get("okay-remote.relay"), Some(pairing.text))
    assertEquals(memory.hidden.get("okay-remote.relay-origin"), Some("https://relay.example"))
    assertEquals(room.dialled, List(s"wss://relay.example/r/${pairing.room}/guest?auth=${pairing.auth}"))
    assert(d.open().contains("connecting"), d.open())

  test("not paired: the camera reads the pairing's QR code"):
    val room = Room()
    val memory = new Device.Memory(sockets = room.sockets, scanned = Some(link))
    val d = RemoteApp.over(memory)
    assert(d.open().contains("Scan the QR code"), d.open())
    d.act("""{"action": "scan-the-qr-code"}""")
    assertEquals(memory.hidden.get("okay-remote.relay"), Some(pairing.text))
    assertEquals(room.dialled.size, 1)

  test("a QR code that is not a pairing: said so, nothing kept"):
    val room = Room()
    val memory = new Device.Memory(sockets = room.sockets, scanned = Some("https://example.com/"))
    val d = RemoteApp.over(memory)
    assert(d.act("""{"action": "scan-the-qr-code"}""").contains("That is not a pairing link"))
    assert(memory.hidden.isEmpty)

  test("the calculators: each with its use; opened, tried on values, and a word on it sent to be approved"):
    val room = Room()
    val usage = """{"uses":4,"answered":3,"program":1,"refused":0,"whole":4,"part":0,"asked":0,"millis":4100,"last":1,
      "days":[0,4],"clients":[{"client":"opencode","uses":4}]}"""
    val calculators = s"""{"messages":{"looked":9,"nothing":5,"answer":3,"findings":1,"nothing_millis":900,
      "answer_millis":4000,"findings_millis":20000,"since":1,"days":[0,9],"clients":[]},"calculators":[
      {"name":"travel-distance","kind":"made","about":"how far","state":"waiting","definition":"d = v * t; v: speed",
       "usage":$usage,"made":{"inputs":[{"name":"v"},{"name":"t"}],"cases":[{"question":"How far?",
       "values":{"v":"10 m/s","t":"3 s"},"gives":"30 m"}]}},
      {"name":"beam","kind":"solver","about":"a beam","state":"on","usage":${usage.replace("4,", "0,")}}]}"""
    val acts = scala.collection.mutable.ListBuffer.empty[Json]
    room.answer = body =>
      acts += body
      J.str(body, "type") match
        case Some("monitor.list") => Json.fromText("""{"sources":[{"name":"okay-mlx","calculators":true}]}""")
        case Some("calc.list") => Json.fromText(calculators)
        case Some("calc.try") => Json.fromText("""{"gives":"30 m"}""")
        case _ => Json.fromText("""{"state":"waiting","call":"c1"}""")
    val memory = phone(room)
    memory.hidden("okay-remote.relay") = pairing.text
    val d = RemoteApp.over(memory)
    d.open()
    room.say("online")
    room.pump()
    // an answer may bring the next question: both ways until all is said
    def settled(): Unit = (1 to 3).foreach { _ => room.pump(); d.open() }
    def press(label: String): Unit =
      val shown = d.open()
      val ref = ("\"key\":\"([^\"]*)\",\"label\":\"" + label).r.findFirstMatchIn(shown).fold(fail(shown))(_.group(1))
      d.act(Json.print(Json.obj("action" -> Json.Str("ref"), "form" -> Json.obj("key" -> Json.Str(ref)))))
      settled()
    press("Calc")
    assert(d.open().contains("4 uses, 3 with a result"), d.open())
    press("travel-distance")
    assert(d.open().contains("d = v * t") && d.open().contains("v = 10 m/s; t = 3 s"), d.open())
    d.act("""{"action": "try", "form": {"try-it-on-values": "v = 10 m/s; t = 3 s"}}""")
    settled()
    assert(d.open().contains("= 30 m"), d.open())
    assertEquals(acts.last("values").render, """{"v":"10 m/s","t":"3 s"}""")
    press("The formula is right")
    assertEquals((acts.last("type").string, acts.last("op").string), ("calc.do", "confirm"))
    assert(d.open().contains("Waiting for your approval"), d.open())

  test("the lessons: what waits is shown whole, and a word on it is sent to be approved in its place"):
    val room = Room()
    val acts = scala.collection.mutable.ListBuffer.empty[Json]
    room.answer = body =>
      acts += body
      J.str(body, "type") match
        case Some("monitor.list") => Json.fromText("""{"sources":[{"name":"okay-mlx","lessons":true}]}""")
        case Some("lessons.list") => Json.fromText("""{"lessons":[
          {"id":"L4","rule":"Read before you write","told":false,"constraints":"[1]",
           "added":"2026-12-28","why":"3 errors"},
          {"id":"L1","rule":"Test first","told":true,"constraints":"","added":"","why":""}]}""")
        case Some("learn.state") => Json.fromText("""{"running":null,"nightly":true,"runs":[{"kind":"measure",
          "status":"done","started":1,"finished":2,"output":"L1 before: 3 of 9"}]}""")
        case _ => Json.fromText("""{"state":"waiting","call":"c1"}""")
    val memory = phone(room)
    memory.hidden("okay-remote.relay") = pairing.text
    val d = RemoteApp.over(memory)
    d.open()
    room.say("online")
    room.pump()
    def settled(): Unit = (1 to 3).foreach { _ => room.pump(); d.open() }
    def press(label: String): Unit =
      val shown = d.open()
      val ref = ("\"key\":\"([^\"]*)\",\"label\":\"" + label).r.findFirstMatchIn(shown).fold(fail(shown))(_.group(1))
      d.act(Json.print(Json.obj("action" -> Json.Str("ref"), "form" -> Json.obj("key" -> Json.Str(ref)))))
      settled()
    press("Learn")
    val shown = d.open()
    assert(Seq("Not told: 1", "L4: Read before you write", "Forbids the model to write: [1]", "3 errors",
      "Told to agents: 1", "L1: Test first").forall(shown.contains), shown)
    press("Tell every agent")
    assertEquals((acts.last("type").string, acts.last("id").string, acts.last("op").string),
      ("lessons.do", "L4", "approve"))
    assert(d.open().contains("Waiting for your approval"), d.open())
    assert(shown.contains("By night too"), shown)
    press("Show")
    assert(d.open().contains("L1 before: 3 of 9"), d.open())
    press("Write lessons")
    assertEquals((acts.last("type").string, acts.last("op").string), ("learn.do", "compose"))

  test("the Monitor: what waits for a word says whom it is about and what stays as it is"):
    val room = Room()
    room.answer = _ => Json.fromText("""{"sources":[]}""")
    val memory = phone(room)
    memory.hidden("okay-remote.relay") = pairing.text
    val d = RemoteApp.over(memory)
    d.open()
    room.say("online")
    room.pump()
    def waits(call: String, tool: String, input: String): String =
      room.event("waiting", Json.fromText(
        s"""{"call":"$call","session":"monitor","tool":"$tool","input":{"source":"okay-mlx"$input}}"""))
      (1 to 3).foreach { _ => room.pump(); d.open() }
      d.open()
    val stop = waits("c1", "monitor_stop", ""","client":"Python-urllib@loops"""")
    assert(stop.contains("Stop the requests of Python-urllib@loops? The model stays loaded, the others go on."), stop)
    val priority = waits("c2", "monitor_priority", ""","client":"claude@s1","priority":"5"""")
    assert(priority.contains("Give claude · demo: Fix the bug priority 5?"), priority)
    assert(waits("c3", "monitor_cancel", "").contains("Stop every running request of okay-mlx?"))
