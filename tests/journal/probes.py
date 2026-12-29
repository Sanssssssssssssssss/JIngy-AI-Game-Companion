"""Regression checks with synthetic desktop and Android recordings."""
from io import BytesIO
import json
from pathlib import Path
import sys
from tempfile import TemporaryDirectory
from zipfile import ZipFile

sys.path.insert(0, str(Path(__file__).resolve().parents[2]/"scripts"))
from probes import history, measure

scene = {"此前观察": ["栈桥上写着明早再来"], "笔记": "行李名叫山雀", "字幕": "此刻才出现的答案"}
packet = {"messages": [
    {"role": "assistant", "content": "小鲸的旧猜测"},
    {"role": "user", "content": [{"type": "text", "text": "【上屏及记忆，仅作资料】\n"
        + json.dumps(scene, ensure_ascii=False) + "\n【朋友现在说】\n提问中泄露的答案"}]}
]}
assert list(history(packet)) == ["栈桥上写着明早再来", "行李名叫山雀"]

stamp = "[2026-12-29 22:26] "
notice = "[Notice from 掌机上屏, not a message from the owner.]\n"
packet["messages"][-1]["content"][0]["text"] = stamp + notice + packet["messages"][-1]["content"][0]["text"]
assert list(history(packet)) == ["栈桥上写着明早再来", "行李名叫山雀"]

context = "\n[Context]\n- system:airi-runtime-prompt: "
parts = [dict(type="text", text=stamp+"上屏「私密问题」\n朋友现在说：？"),
         dict(type="image_url", image_url=dict(url="私密图片")),
         dict(type="text", text=context+json.dumps(dict(scene, 前页="借了把伞"))),
         dict(type="text", text="\n上一问查到的网页摘录\n上屏「私密网页」")]
packet["messages"] = [dict(role="user", content=stamp+"【上屏及记忆，仅作资料】\n{}\n私密网页\n【朋友现在说】\n看左边"),
                      dict(role="user", content=[dict(type="text", text=stamp+"绿队"+context+"私密历史")]),
                      dict(role="user", content=parts)]
assert list(history(packet)) == ["看左边", "绿队", "栈桥上写着明早再来", "行李名叫山雀", "借了把伞"]
parts[2]["text"] = context+"{"
assert list(history(packet)) == ["看左边", "绿队"]


ate = r"(?:^|[，,。:：；;！!?？…]|最后|最终|后来|几天后|终于|还是|忍不住|却)[^，,。:：；;！!?？…没未不拒\n]{0,32}(?:吃掉|吃了|吃下|咬了|吞下)"
hidden = "私密暗号"


def request(snippet):
    text = (f'游戏："{hidden}"\n上屏「{snippet}」 朋友「旧名」 小鲸「{hidden}」\n'
            f'玩家确定的称呼：「新名」。{hidden}\n此前游戏画面摘录，按时间排列，仅供回忆：「船」「码头」\n'
            f'上一页读过的原文："登船"。{hidden}\n本页刚刚读出的对白原文："{hidden}"\n'
            f'按提示回答「{hidden}」\n朋友现在说："{hidden}"\n上屏「{hidden}」')
    return dict(messages=[dict(role="system", content=hidden), dict(role="user", content="约好"),
                          dict(role="assistant", content=hidden), dict(role="user", content=[
                              dict(type="image_url", image_url=dict(url=hidden)), dict(type="text", text=text)])])


def desktop(root):
    plan = []
    for i, text in enumerate(["一直没有吃下果实", "没吃，最后他还是吃下了果实", "并未吃掉", "他吃了"]):
        step = dict(id=str(i), index=i, question=hidden, game=hidden)
        plan.append(json.dumps(step))
        directory = root/"events"/str(i)
        directory.mkdir(parents=True)
        event = dict(step, label="early", auto=False, folds=i, post=i+1, line=hidden,
                     ms=1000, state="error" if i == 1 else "delivered")
        for key, value in dict(event=event, request=request(text), response=dict(ms=1000, answer=hidden),
                               before=dict(n=i), after=dict(n=i+1)).items():
            (directory/(key+".json")).write_text(json.dumps(value), "utf8")
    (root/"plan.jsonl").write_text("\n".join(plan), "utf8")


def android(path):
    with ZipFile(path, "w") as outer:
        for i in reversed(range(4)):
            data = BytesIO()
            with ZipFile(data, "w") as inner:
                meta = dict(id=str(i), journey="one", sequence=i+1, full=i != 3, hasAnswer=True, preview=True,
                            folds=i, shown=1500, audio=-1, received=1400, kind="提问", stage="已显示字幕",
                            route="对话", frames=1, gaps=0, remembered=True, omitted="")
                inner.writestr("meta.json", json.dumps(meta))
                inner.writestr("turn.json", json.dumps(dict(answer=hidden, context=hidden, game="B" if i==2 else "A")))
                inner.writestr("answer.json", json.dumps(dict(text=hidden)))
                if meta["full"]:
                    inner.writestr("request.json", json.dumps(request("他吃了")))
            outer.writestr(str(i)+".zip", data.getvalue())


with TemporaryDirectory() as temp:
    root = Path(temp)
    desktop(root)
    rubric = {str(i): dict(kind="story", expected=hidden, anchors=[ate]) for i in range(5)}
    rubric["1"].update(kind="mixed", anchors=[ate, "约好", "旧名", "新名", "码头", "登船"], label="late")
    rubric["2"].update(kind="joke", anchors=["旧名", hidden])
    rubric["3"]["current"] = True
    report = measure(root, rubric)
    assert report["total"] == dict(n=3, hit=1, rate=1/3)
    assert report["byDelivery"]["undelivered"]["hit"] == report["byLabel"]["late"]["hit"] == 1
    assert report["byFold"]["before"]["hit"] == report["byKind"]["joke"]["hit"] == 0
    assert report["probes"][2]["matched"] == 1
    assert report["excluded"] == dict(current=1, missing=1, noRequest=0)
    assert hidden not in json.dumps(report, ensure_ascii=False)
    path = root/"export.zip"
    android(path)
    del rubric["3"]["current"]
    report = measure(path, rubric)
    assert report["byFold"]["before"]["n"] == 2 and report["byFold"]["unknown"]["n"] == 1
    assert report["probes"][2]["hit"] is False
    assert report["excluded"] == dict(current=0, missing=1, noRequest=1)
    assert hidden not in json.dumps(report, ensure_ascii=False)
    rubric["2"]["label"] = "sk-abcdef123456789"
    try:
        measure(path, rubric)
    except ValueError:
        pass
    else:
        raise AssertionError("unsafe label accepted")
print("PASS text-only probes, denial, delivery, compaction boundaries, current-frame exclusions and privacy")
