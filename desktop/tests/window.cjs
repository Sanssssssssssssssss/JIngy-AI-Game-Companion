// Local window integration. The launcher supplies a single-use address on stdin.
const assert = require("node:assert/strict");
const fs = require("node:fs");
const { chromium } = require(process.env.PW || "playwright");
const url = fs.readFileSync(0, "utf8").trim();
const origin = new URL(url).origin;
const preview = !process.argv.includes("--live");
const out = process.env.DESKTOP_SHOTS;
const seen = [];
async function run() {
  const browser = await chromium.launch({ headless:true, args:["--mute-audio"] });
  try {
    const page = await browser.newPage({ viewport:{width:1100,height:695} });
    const blocked = [], failures = [];
    await page.route("**/*", route => {
      if (new URL(route.request().url()).origin === origin) return route.continue();
      blocked.push("external request");
      return route.abort();
    });
    page.on("pageerror", () => failures.push("javascript"));
    page.on("response", response => {
      const path = new URL(response.url()).pathname;
      if (response.status() >= 400) failures.push([path, response.status()]);
      if (path.startsWith("/api/")) seen.push([path.slice(5), response.status()]);
    });
    // No data visible before claiming the window. Validate isolation after claim too.
    for (const file of ["persona.txt","../files","api/start","desktop/launch.py","pocket.html"]) {
      assert.equal((await page.request.get(origin+"/"+file)).status(),404);
    }
    const preflight = (where, secret) => page.request.post(origin+"/api/open", {
      headers:{Origin:where,"X-JIngy":secret}, data:{}
    });
    assert.equal((await preflight("https://example.org",url.split("#")[1])).status(),403);
    assert.equal((await preflight(origin,"wrong")).status(),403);
    await page.goto(url);
    await page.waitForFunction(()=>document.querySelector("#title").textContent==="闲聊",null,{timeout:8000});
    assert.equal(await page.evaluate(()=>location.hash.length),0);
    assert.equal((await preflight(origin,url.split("#")[1])).status(),403);
    const start = await page.evaluate(()=>jingy.start());
    assert.equal(start.configured,!preview);
    assert.deepEqual(start.history,[]);
    assert.equal(await page.evaluate(()=>!!window.JIngySession),true);
    if(out) await page.screenshot({path:out+"/start.png"});
    await page.click("#game");
    await page.fill("#nameGame","小岛");
    await page.press("#nameGame","Enter");
    await page.waitForFunction(()=>document.querySelector("#title").textContent==="小岛");
    if (preview) {
      assert.equal(await page.isDisabled("#send"),true);
      await page.click("#choice");
      await page.click("#looks [data-skin=fox]");
      await page.click("#wardrobe");
      await page.click("#place");
      await page.click("#rooms [data-room=bay]");
      await page.waitForFunction(async()=>(await jingy.start()).room==="bay");
      assert.equal((await page.evaluate(()=>jingy.start())).skin,"fox");
      const state = await page.evaluate(()=>jingy.select("闲聊"));
      assert.equal(state.room, "bay");
      assert.ok(state.titles.includes("小岛"));
    } else {
      // A synthetic card with no representation of the actual desktop.
      const send = async text => {
        const t = Date.now();
        const reply = page.waitForResponse(r=>r.url()===origin+"/api/ask",{timeout:32000});
        const ack = page.waitForResponse(r=>r.url()===origin+"/api/shown",{timeout:35500});
        await page.fill("#words",text);
        await page.press("#words","Enter");
        const response = await reply;
        assert.equal(response.status(),200);
        const {line, projected} = await response.json();
        const ms=Date.now()-t;
        assert.equal((await ack).status(),200);
        assert.ok(line.length);
        await page.waitForFunction(()=>document.querySelector("#stage").dataset.beat==="rest");
        process.stdout.write(JSON.stringify({ms,projected,line})+"\n");
        return line;
      };
      const one=await send("我给岛上的小螃蟹取名叫汤圆。");
      const two=await send("我刚给谁取了什么名字来着？");
      if(out) await page.screenshot({path:out+"/text.png"});
      const state=await page.evaluate(()=>jingy.start());
      assert.deepEqual(state.history.map(h=>h.answer),[one,two]);
      assert.deepEqual((await page.evaluate(()=>jingy.select("闲聊"))).history,[]);
      const active=await page.evaluate(()=>jingy.select("小岛"));
      assert.deepEqual(active.history,state.history);
      const t = Date.now();
      const result = await page.evaluate(async()=>{
        const c=document.createElement("canvas");
        c.width=700;c.height=410;
        const ctx=c.getContext("2d");
        ctx.fillStyle="#fff";ctx.fillRect(0,0,c.width,c.height);
        ctx.fillStyle="red";ctx.beginPath();ctx.arc(193,196,92,0,Math.PI*2);ctx.fill();
        ctx.fillStyle="blue";ctx.fillRect(408,104,184,184);
        const answer=await jingy.ask(3,"左边和右边分别是什么？",c.toDataURL("image/jpeg",.77).split(",")[1]);
        await jingy.cancel(3);
        return {line:answer.line, projected:answer.projected};
      });
      process.stdout.write(JSON.stringify({ms:Date.now()-t,...result})+"\n");
      assert.deepEqual((await page.evaluate(()=>jingy.start())).history,state.history);
    }
    assert.deepEqual(blocked,[]);
    assert.deepEqual(failures,[]);
    console.log("PASS", preview?"preview":"live", "projection receipts", seen.filter(e=>e[0]==="projection").length);
    await page.goto("about:blank");
    await page.waitForTimeout(350);
  } finally { await browser.close(); }
}
run().catch(error=>{
  // Playwright exceptions can contain the private launch address.
  console.error("FAIL",error.name,JSON.stringify(seen),String(error.stack).split("\n").filter(s=>s.includes("window.cjs:")).map(s=>s.match(/window\.cjs:\d+:\d+/)?.[0]).join(" "));
  process.exitCode=1;
});
