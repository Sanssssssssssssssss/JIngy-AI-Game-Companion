"""Read the optional ARM64 speech pack. Only named runtime files enter the APK."""
from pathlib import Path
import shutil
import struct
import zipfile

VOICE_SOURCES = {"Speech.java", "LiveDraft.java", "Listen.java", "PocketVoice.java", "HojoVoice.java",
                 "Interruption.java", "AndroidTrial.java", "TrialPermit.java", "PcmBridge.java", "DuplexGuard.java"}
AARS = {
    "sherpa-onnx.aar": ["libsherpa-onnx-jni.so"],
    "onnxruntime-android.aar": ["libonnxruntime.so", "libonnxruntime4j_jni.so"],
}
MODELS = {
    "sense": ["model.int8.onnx", "silero_vad_16k_op15.onnx", "tokens.txt"],
    "stream": ["model.int8.onnx", "tokens.txt"],
    "suxin": ["suxin.onnx", "aishell3.onnx", "tokens.txt", "lexicon.txt",
              "phone.fst", "date.fst", "number.fst", "hojo_zh_f_01.bin",
              *[f"preview-{n}.bin" for n in (102, 104, 105, 106, 107, 108)]],
    "hojo": ["lm.onnx", "fine.onnx", "decoder.onnx", "voice.bin", "vocab.txt"],
}


def prepare_voice(root: Path, work: Path):
    files = [f"speech/{bank}/{item}" for bank, items in MODELS.items() for item in items]
    missing = [f for f in [*AARS, "kotlin-stdlib.jar", *files]
               if not (root / f).is_file() or not (root / f).stat().st_size]
    if missing:
        raise ValueError("Incomplete voice pack. Missing " + ", ".join(missing))
    if (root / "speech/suxin/hojo_zh_f_01.bin").stat().st_size != 4 * (16 * 512 + 192):
        raise ValueError("Expected Hojo preset header with 8,384 float32 values")
    for name in (n for n in files if "/preview-" in n):
        file = root / name
        with file.open("rb") as f:
            header = f.read(8)
        hz, count = struct.unpack(">ii", header) if len(header) == 8 else (0, 0)
        if not (16000 <= hz <= 48000 and 0 < count <= hz * 5 and file.stat().st_size == 8 + count * 4):
            raise ValueError(f"Invalid mono preview: {name}")
    for card in ("NOTICE.txt", "suxin/LICENSE", "suxin/AISHELL3_MODEL_CARD", "suxin/HOJO_MODEL_CARD"):
        if (root / "speech" / card).is_file():
            files.append("speech/" + card)
    jars = [root / "kotlin-stdlib.jar"]
    entries = {"assets/" + name: root / name for name in files}
    for aar, libs in AARS.items():
        jar = work / Path(aar).with_suffix(".jar")
        jars.append(jar)
        with zipfile.ZipFile(root / aar) as archive:
            wanted = {"classes.jar": jar}
            for lib in libs:
                wanted["jni/arm64-v8a/" + lib] = work / lib
                entries["lib/arm64-v8a/" + lib] = work / lib
            for item, dest in wanted.items():
                if item not in archive.namelist():
                    raise ValueError(f"{aar} is missing {item}")
                with archive.open(item) as src, dest.open("wb") as out:
                    shutil.copyfileobj(src, out)
    return jars, entries
