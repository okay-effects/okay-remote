// THE MONITOR ON A PHONE'S SCREEN: the daemon (the jar) in a home of its own, a gateway that is a fake of this script;
// Stop of a client asks with the client's name, Refuse posts nothing, Approve posts the client. No model, no real
// gateway. Screenshots in /tmp/or-monitor-*.png. `sbt fatJar` first.
const { spawn } = require("child_process"); const fs = require("fs");
const home = "/tmp/okay-remote-e2e-monitor";
fs.rmSync(home, { recursive: true, force: true });
fs.mkdirSync(`${home}/.okay-remote`, { recursive: true });
const posted = [], client = "Python-urllib@loops";
const status = { loaded: { model: "a/Qwen4" }, waiters: [], controls: [],
  generations: [{ client, tokens: 0, per_second: 0, prefill_done: 22864, prefill_total: 49860 }] };
const gateway = require("http").createServer((q, r) => {
  let body = ""; q.on("data", d => body += d); q.on("end", () => {
    if (q.method === "POST") posted.push(`${q.url} ${body}`);
    r.end(JSON.stringify(q.url.startsWith("/history") ? { samples: [] } : q.method === "POST" ? { stopped: 1 } : status)); });
}).listen(7793, "127.0.0.1");
fs.writeFileSync(`${home}/.okay-remote/monitors.json`, JSON.stringify({ sources: [{ name: "okay-mlx",
  base: "http://127.0.0.1:7793", history: "/history", status: "/status", session: "/session",
  actions: { cancel: "/cancel", unload: "/unload" }, charts: [] }] }));
const daemon = spawn("java", [`-Duser.home=${home}`, "-jar", `${__dirname}/../../dist/okay-remote.jar`, "--port",
  "7792"], { stdio: ["ignore", "ignore", "inherit"] });
let failed = 0;
const check = (what, ok) => { console.log(`${ok ? "✓" : "✗"} ${what}`); if (!ok) failed++; };
(async () => {
  const b = await require("./cdp")(9342);
  const done = code => { b.close(); daemon.kill(); gateway.close(); process.exit(code); };
  const until = async f => { for (let i = 0; i < 20; i++) { if (await f()) return true; await b.sleep(500); } return false; };
  try {
    await b.sleep(2000);
    await b.go(`http://127.0.0.1:7792/?t=${fs.readFileSync(`${home}/.okay-remote/token`, "utf8").trim()}`);
    check("the client is shown", await until(async () => (await b.text()).includes(`${client} · running`)));
    const edge = await b.js(`(()=>{const x=[...document.querySelectorAll('.okay-mark-client .okay-ref')];
      return x.length===4 && x.every(e=>parseFloat(getComputedStyle(e).borderTopWidth)>0 && e.offsetHeight>=44)})()`);
    check("four buttons that look like buttons, a finger high", edge);
    await b.shot("/tmp/or-monitor-client.png");
    const asks = `Stop the requests of ${client}?`;
    await b.click("Stop"); check("the card names the client", await until(async () => (await b.text()).includes(asks)));
    await b.shot("/tmp/or-monitor-asks.png");
    await b.click("Refuse"); check("refused: gone", await until(async () => !(await b.text()).includes(asks)));
    check("refused: nothing posted", posted.length === 0);
    await b.click("Stop"); await until(async () => (await b.text()).includes(asks)); await b.click("Approve");
    check("approved: the client's requests stopped, no more", await until(async () => posted.length === 1) &&
      posted[0] === `/session {"client":"${client}","cancel":true}`);
    if (failed) console.log(posted, (await b.text()).slice(0, 600));
    done(failed ? 1 : 0);
  } catch (e) { console.log("FAIL", e); done(1); }
})();
