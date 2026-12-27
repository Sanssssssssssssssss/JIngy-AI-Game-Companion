"""Rebuild benchmark evidence in a fresh directory. Offline by default."""
import argparse
import json
import os
from pathlib import Path
import subprocess
import sys

root=Path(__file__).resolve().parents[1]
p=argparse.ArgumentParser(description=__doc__)
p.add_argument("out",type=Path)
p.add_argument("--live-guides",action="store_true",help="Also query public walkthroughs using built-in test terms")
p.add_argument("--journey",type=Path,help="Optional private local export. Its dialogue will be replayed by the stage.")
p.add_argument("--tokenizer",type=Path,nargs=2,metavar=("LLAMA_TOKENIZE","GGUF"),
               help="Count synthetic request text with a local llama.cpp vocabulary")
args=p.parse_args()
if not os.getenv("JSON_JAR") or not os.getenv("ANDROID_HOME"):
    p.error("Set JSON_JAR and ANDROID_HOME before running")
out=args.out.resolve()
out.mkdir(parents=True,exist_ok=False)
env=dict(os.environ,PYTHON=sys.executable,PYTHONUTF8="1",PYTHONDONTWRITEBYTECODE="1")
env.update(TEMP=str(out),TMP=str(out),TMPDIR=str(out))
node=env.get("NODE","node")
py=sys.executable
results={}


def run(name,*command):
    with (out/(name+".log")).open("wb") as stream:
        r=subprocess.run(command,env=env,cwd=root,stdout=stream,stderr=subprocess.STDOUT)
    results[name]="passed" if not r.returncode else "failed"
    print(name,results[name],flush=True)
    (out/"summary.json").write_text(json.dumps(results,indent=2),"utf8")
    return not r.returncode


run("core",py,"scripts/check.py")
run("airi",node,"--test","tests/airi.test.cjs")
run("direction",node,"--test","tests/direction.test.cjs")
run("emotion-transfer",node,"tests/direction/audit.cjs","tests/direction/roles.json")
run("speech-clock",node,"tests/direction/clock.cjs")
run("player",py,"tests/watchlistener/run.py")
run("audience",py,"tests/watchfeed/run.py")
env["WATCH_TEST_OUT"]=str(out/"watch-stage")
run("watch-stage",node,"tests/watchlistener/stage.cjs")
run("watch-campaign",py,"tests/campaign/campaign.py","--offline","--out",out/"campaign.jsonl")
for group in ("transfer","sources"):
    run("watch-"+group,py,"tests/campaign/campaign.py","--offline","--scenes",f"tests/campaign/{group}.json","--out",out/(group+".jsonl"))
memory=run("memory",py,"tests/session/run.py","--trace-dir",out/"traces")
if memory and args.tokenizer:
    run("tokens",py,"tests/session/tokens.py",out/"traces/windows",*(path.resolve() for path in args.tokenizer))
run("archive",py,"tests/journal/run.py",Path(env["JSON_JAR"]).resolve(),out)
run("metrics",py,"tests/journal/metrics.py")
run("probes",py,"tests/journal/probes.py")
run("guides",py,"tests/guides/run.py","--output",out/"guides.json")
if args.live_guides:
    run("online",py,"tests/guides/run.py","--live","--output",out/"online.json")
replay=[]
if args.journey and run("journey",py,"scripts/journey.py",args.journey.resolve(),"--replay",out/"heard.jsonl"):
    replay=["--turns",out/"heard.jsonl"]
run("acting",node,"tests/performance.cjs","--output",out/"acting.json",*replay)
if "failed" in results.values():
    raise SystemExit(1)
