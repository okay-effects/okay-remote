// THE LOOP SEEN LIVE ON A PHONE'S SCREEN: the daemon (the jar) in a home of its own, a project there, and a run told as
// okay-loop tells it, by a process that is none of the daemon's. Steps come without a touch, a check is seen while it
// runs, the run ends. Screenshots in /tmp/or-loop-*.png. `sbt fatJar` first.
const { spawn, spawnSync } = require("child_process"); const fs = require("fs");
const home = fs.realpathSync(fs.mkdtempSync("/tmp/okay-remote-e2e-loop-"));
const project = `${home}/work/app`;
fs.mkdirSync(project, { recursive: true });
spawnSync("git", ["init", "-q", project]);
fs.writeFileSync(`${project}/LOOP.md`, "## Mend it\ncheck: true\n");
// the folder okay-loop keeps of a project: its name and String.hashCode of its path
const hash = ([...project].reduce((h, c) => (Math.imul(31, h) + c.charCodeAt(0)) | 0, 0) >>> 0).toString(16);
const at = `${home}/.okay-loop/app-${hash}`; fs.mkdirSync(at, { recursive: true });
const feed = s => fs.appendFileSync(`${at}/feed.jsonl`, JSON.stringify({ ...s, at: Date.now() }) + "\n");
const jar = `${__dirname}/../../dist/okay-remote.jar`;
const daemon = spawn("java", [`-Duser.home=${home}`, "-jar", jar, "--port", "7795"],
  { stdio: ["ignore", "ignore", "inherit"] });
const run = spawn("sh", ["-c", "sleep 90; : okay-loop run"], { stdio: "ignore" });
let failed = 0;
const ok = (what, yes) => { console.log(`${yes ? "✓" : "✗"} ${what}`); if (!yes) failed++; };
(async () => {
  const b = await require("./cdp")(9345);
  const done = code => { b.close(); daemon.kill(); run.kill(); process.exit(code); };
  const until = async f => {
    for (let i = 0; i < 30; i++) { if (await f()) return true; await b.sleep(400); }
    return false;
  };
  const shows = t => until(async () => (await b.text()).includes(t));
  try {
    fs.writeFileSync(`${at}/run.json`, JSON.stringify({ pid: run.pid, since: Date.now() }));
    fs.writeFileSync(`${at}/now.json`, JSON.stringify({ task: "Mend it", model: "okay-mlx/x/Qwen4", role: "worker" }));
    feed({ k: "run", since: Date.now() });
    feed({ k: "you", text: "Mend it (worker)\n\nthe whole task" });
    feed({ k: "began", agent: "s", model: "okay-mlx/x/Qwen4" });
    await b.sleep(1500);
    await b.go(`http://127.0.0.1:7795/?t=${fs.readFileSync(`${home}/.okay-remote/token`, "utf8").trim()}`);
    await shows("connected");
    await b.click("Loop"); await shows("Open"); await b.click("Open");
    ok("what was asked, and of whom", await shows("the whole task") && await shows("Mend it — worker, Qwen4"));
    ok("a run of another's making goes", await shows("the loop runs") && await shows("Stop the loop"));
    feed({ k: "thought", text: "Where is it used?" });
    feed({ k: "tool", id: "a", name: "code_ask", input: { root: "/w", goal: "tests_for(\"A.f\", T)" } });
    feed({ k: "result", id: "a", text: "T = 'ASuite'", error: false });
    feed({ k: "tool", id: "b", name: "edit",
      input: { path: "src/A.scala", oldString: "val x = 1", newString: "val x = 2" } });
    feed({ k: "result", id: "b", text: "Edited src/A.scala", error: false });
    ok("new steps come without a touch", await shows("ASuite"));
    ok("the question is seen, not its folder", await shows("tests_for(\"A.f\", T)"));
    ok("an edit by its lines", await shows("-val x = 1") && await shows("+val x = 2"));
    feed({ k: "ended", ok: true, text: "", ms: 12000, cost: 0, turns: 0 });
    feed({ k: "tool", id: "check-1", name: "Check", input: { command: "sbt test" } });
    ok("a check is seen while it runs", await shows("running…"));
    await b.shot("/tmp/or-loop-run.png");
    feed({ k: "result", id: "check-1", text: "DID NOT PASS (exit 1)", error: true });
    ok("what it judged", await shows("DID NOT PASS") && !(await b.text()).includes("running…"));
    const text = await b.text();
    ok("each step once", text.split("ASuite").length === 2);
    run.kill();
    feed({ k: "noted", text: "Mend it: parked" });
    ok("the run is over, its steps stay", await until(async () => (await b.text()).includes("The run is over")) &&
      (await b.text()).includes("ASuite"));
    await b.shot("/tmp/or-loop-end.png");
    if (failed) console.log((await b.text()).slice(0, 1500));
    done(failed ? 1 : 0);
  } catch (e) { console.log("FAIL", e); done(1); }
})();
