// Local window integration. The launcher supplies a single-use address on stdin.
const assert = require("node:assert/strict");
const fs = require("node:fs");
const { chromium } = require(process.env.PW || "playwright");
const url = fs.readFileSync(0, "utf8").trim();
const origin = new URL(url).origin;
const fixture = process.argv.includes("--fixture");
const preview = !fixture && !process.argv.includes("--live");
const voice = process.argv.includes("--voice");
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
    assert.equal(await page.isVisible("#mute"),!!(start.configured&&start.voice));
    if(start.configured&&start.voice)assert.equal(await page.getAttribute("#mute","aria-pressed"),"true");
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
      if(voice){
        assert.ok(start.voice);
        // Measure the real buffers queued in muted Chromium without saving any audio.
        await page.evaluate(()=>{
          window.samples=[];
          const start=AudioBufferSourceNode.prototype.start;
          AudioBufferSourceNode.prototype.start=function(...args){
            const pcm=this.buffer.getChannelData(0);
            samples.push({rate:this.buffer.sampleRate, count:pcm.length,
              signal:pcm.some(value=>Math.abs(value)>.001), at:performance.now()});
            return start.apply(this,args);
          };
        });
        await page.click("#mute");
        assert.equal(await page.getAttribute("#mute","aria-pressed"),"false");
      }
      if (fixture) await page.evaluate(() => {
        window.interim=[];
        window.addEventListener("jingy-progress", event => interim.push(event.detail.line));
      });
      // A synthetic card with no representation of the actual desktop.
      const send = async text => {
        const t = Date.now();
        const mark = voice ? await page.evaluate(()=>{
          samples.length=0;
          return performance.now();
        }) : 0;
        const reply = page.waitForResponse(r=>r.url()===origin+"/api/ask",{timeout:32000});
        const ack = page.waitForResponse(r=>r.url()===origin+"/api/shown",{timeout:35500});
        await page.fill("#words",text);
        await page.press("#words","Enter");
        const response = await reply;
        assert.equal(response.status(),200);
        const {line,transcript} = await response.json();
        const ms=Date.now()-t;
        assert.equal((await ack).status(),200);
        assert.ok(line.length);
        await page.waitForFunction(()=>document.querySelector("#stage").dataset.beat==="rest");
        if(voice){
          const pcm=await page.evaluate(()=>samples);
          assert.ok(pcm.length>1 && pcm.some(block=>block.signal));
          assert.ok(pcm.every(block=>block.rate===pcm[0].rate));
          const seconds=pcm.reduce((sum,block)=>sum+block.count,0)/pcm[0].rate;
          assert.ok(Date.now()-t >= ms+seconds*1000-250);
          console.log("voice",JSON.stringify({firstMs:Math.round(pcm[0].at-mark),
            rate:pcm[0].rate,seconds:Math.round(seconds*100)/100}));
        }
        process.stdout.write(JSON.stringify({ms,line})+"\n");
        return {line,answer:(transcript||line).replace(/\s+/g," ").trim()};
      };
      const one=await send("我给岛上的小螃蟹取名叫汤圆。");
      if (fixture) {
        assert.deepEqual(await page.evaluate(()=>interim), ["让我看看。"]);
        assert.equal(one.line,"风停了，咱们回家吧。");
        assert.equal(one.answer,"让我看看。 "+one.line);
        assert.equal(await page.textContent("#caption"),one.line);
      }
      const two=await send("我刚给谁取了什么名字来着？");
      if(out) await page.screenshot({path:out+"/text.png"});
      const state=await page.evaluate(()=>jingy.start());
      if (fixture) assert.equal(two.answer,two.line);
      assert.deepEqual(state.history.map(h=>h.answer),[one.answer,two.answer]);
      await page.click("#historyOpen");
      assert.deepEqual(await page.locator("#logDesk div p:last-child").allTextContents(),state.history.map(h=>h.answer));
      await page.click("#historyDesk button[aria-label=关闭]");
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
        return {line:answer.line};
      });
      process.stdout.write(JSON.stringify({ms:Date.now()-t,...result})+"\n");
      assert.deepEqual((await page.evaluate(()=>jingy.start())).history,state.history);
      if (fixture) {
        const errors=await page.evaluate(async()=>{
          const lines=[];
          for (const id of [4,5]) {
            try { await jingy.ask(id,"现在能听见吗？",""); }
            catch(e){lines.push(e.message);}
          }
          return lines;
        });
        assert.equal(errors.length,2);
        for (const error of errors) assert.match(error,/^这句先留着，预计 (?:明天 )?\d\d:\d\d 能接着聊。$/);
        assert.deepEqual(failures.splice(0),[["/api/ask",409],["/api/ask",409]]);
        assert.deepEqual((await page.evaluate(()=>jingy.start())).history,state.history);
      }
    }
    assert.deepEqual(blocked,[]);
    assert.equal(seen.filter(([name])=>name==="voice").length,voice?2:0);
    assert.deepEqual(failures,[]);
    const steps=seen.filter(e=>e[0]==="agentStep").length;
    if (fixture) assert.equal(steps,9); // Only the first of the two refused turns goes to AIRI.
    console.log("PASS", preview?"preview":fixture?"offline":"live", "AIRI steps", steps);
    await page.goto("about:blank");
    await page.waitForTimeout(350);
  } finally { await browser.close(); }
}
run().catch(error=>{
  // Playwright exceptions can contain the private launch address.
  console.error("FAIL",error.name,JSON.stringify(seen),String(error.stack).split("\n").filter(s=>s.includes("window.cjs:")).map(s=>s.match(/window\.cjs:\d+:\d+/)?.[0]).join(" "));
  process.exitCode=1;
});
