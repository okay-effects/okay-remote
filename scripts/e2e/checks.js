// THE CHECKS ON A PHONE'S SCREEN: the daemon (the jar) in a home of its own, checks run by the jar's own command; one
// runs and is counted while it is looked at, ends, and is said to have. Screenshots in /tmp/or-checks-*.png. `sbt fatJar`
// first.
const { spawn, spawnSync } = require("child_process"); const fs = require("fs");
const home = fs.mkdtempSync("/tmp/okay-remote-e2e-checks-");
const jar = `${__dirname}/../../dist/okay-remote.jar`;
const args = a => [`-Duser.home=${home}`, "-jar", jar, ...a];
const check = (...a) => spawnSync("java", args(["check", ...a]), { encoding: "utf8" });
const daemon = spawn("java", args(["--port", "7794"]), { stdio: ["ignore", "ignore", "inherit"] });
let failed = 0;
const ok = (what, yes) => { console.log(`${yes ? "✓" : "✗"} ${what}`); if (!yes) failed++; };
(async () => {
  const b = await require("./cdp")(9344);
  const done = code => { b.close(); daemon.kill(); process.exit(code); };
  const until = async f => { for (let i = 0; i < 30; i++) { if (await f()) return true; await b.sleep(500); } return false; };
  const shows = t => until(async () => (await b.text()).includes(t));
  try {
    check("--project", "okay-prolog", "--by", "Books", "--measure", "Физика: 250 вопросов", "--", "echo", "right 238");
    const bad = check("--project", "okay-mlx", "--by", "Gateway", "Tests of the gateway", "--", "sh", "-c",
      "echo '[error] Failed: Total 9, Failed 2, Errors 0, Passed 7'; exit 1");
    ok("the exit code and the output are the command's", bad.status === 1 && bad.stdout.includes("Total 9"));
    check("--project", "okay-mlx", "--state", "paused", "--result", "3 of 8 tasks", "Two ways to think compared");
    await b.sleep(1500);
    await b.go(`http://127.0.0.1:7794/?t=${fs.readFileSync(`${home}/.okay-remote/token`, "utf8").trim()}`);
    await shows("connected");
    await b.click("Checks");
    ok("a failed one, its tests counted", await shows("7 tests passed, 2 failed"));
    ok("a paused one", await shows("paused · since"));
    const runs = spawn("java", args(["check", "--project", "okay-prolog", "--by", "Books", "--of", "9", "--step", "^q",
      "--tally", "^q",
      "--measure", "Физика: 250 вопросов", "--", "sh", "-c",
      "for i in 1 2 3 4 5 6 7 8 9; do echo q$i; sleep 1; done; echo right 9"]), { stdio: "ignore" });
    ok("it runs, and is counted without a touch", await until(async () => / [3-8] of 9/.test(await b.text())));
    ok("what the run before came to", (await b.text()).includes("before: right 238"));
    ok("its counts are seen while it runs", / q [3-8]/.test((await b.text()).replace(/\n/g, " ")));
    await b.shot("/tmp/or-checks-run.png");
    ok("it ends by itself", await shows("q 9") && await shows("done · 9 of 9"));
    await b.shot("/tmp/or-checks-end.png");
    runs.kill();
    if (failed) console.log((await b.text()).slice(0, 900));
    done(failed ? 1 : 0);
  } catch (e) { console.log("FAIL", e); done(1); }
})();
