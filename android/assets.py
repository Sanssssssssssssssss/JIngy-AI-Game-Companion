"""Compose the app and web preview from the same public stage and local assets."""
from pathlib import Path
import re
import shutil

HERE = Path(__file__).resolve().parent
UI = HERE.parent / "duo"


def pocket(index, voice):
    stage, marker, _ = index.partition("<!-- WEB PREVIEW -->")
    if not marker:
        raise ValueError("duo/index.html is missing its WEB PREVIEW marker")
    ui = (HERE / "standalone.inc.html").read_text("utf-8")
    ui = ui.replace("/* ANDROID_KEYBOARD */", (HERE / "keyboard.js").read_text("utf-8"))
    ui = ui.replace("九幕剧场", "演出预览")
    if not voice:
        ui = ui.replace("打字，或点话筒…", "和小鲸聊两句…")
        ui = ui.replace("语音转成文字后，可以先改再发。", "")
        ui = ui.replace("想换话题就点话筒", "想换话题可以直接发下一句")
        ui = ui.replace("朗读游戏对白", "查看游戏对白").replace("念上一句", "看上一句")
        ui = ui.replace("</svg>念这句", "</svg>看这句").replace("再听听", "再看一遍")
        ui += """
<style>#mic,#mute,#mix,#endings,#sound{display:none!important}</style>
<script>mute.setAttribute("aria-pressed","true")</script>
"""
    return stage + ui + "</html>"


def prepare_assets(dest, voice=False):
    dest.mkdir(parents=True)
    index = (UI / "index.html").read_text("utf-8")
    (dest / "index.html").write_text(index, "utf-8")
    (dest / "pocket.html").write_text(pocket(index, voice), "utf-8")
    names = ("stage.css", "perform.css", "preview.css", "direction.js", "actor.js", "stage.js", "score.js",
             "reader.js", "perform.js", "preview.js")
    public = [UI / name for name in names]
    for folder in ("portraits", "collection"):
        # Keep the registered eye frames and skip the superseded sheets.
        public.extend(p for p in sorted((UI / folder).glob("*.webp"))
                      if p.name not in {"blink.webp", "half.webp", "eyelids.webp"})
    for source in public:
        rel = source.relative_to(UI)
        if not source.resolve().is_relative_to(UI) or not re.fullmatch(r"[a-z0-9_/-]+\.(?:css|js|webp)", rel.as_posix()):
            raise ValueError(f"Unsupported WebView resource: {rel}")
        (dest / rel).parent.mkdir(parents=True, exist_ok=True)
        shutil.copyfile(source, dest / rel)
    persona = (HERE.parent / "大肥鱼.md").read_text("utf-8").partition("## 攻略和进度")[0].strip()
    (dest / "persona.txt").write_text(persona, "utf-8")
    keys = HERE / "pinyin"
    script = "\n".join((keys / n).read_text("utf-8") for n in ("pinyin.js", "compose.js", "keys.js"))
    (dest / "pinyin.js").write_text(script, "utf-8")
    shutil.copyfile(keys / "NOTICE.txt", dest / "pinyin-notice.txt")
    shutil.copyfile(HERE / "airi" / "airi.js", dest / "airi.js")
    shutil.copyfile(HERE / "airi" / "NOTICE.txt", dest / "airi-notice.txt")
