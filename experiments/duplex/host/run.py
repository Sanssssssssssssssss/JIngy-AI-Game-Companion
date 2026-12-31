"""Replay the production wired-interruption path on a local JDK. No Android SDK."""
import argparse
import os
from pathlib import Path
import subprocess
from tempfile import TemporaryDirectory

here = Path(__file__).resolve().parent
src = here.parents[2] / "android/src"
production = "Interruption AndroidTrial TrialPermit PcmBridge DuplexGuard".split()

# Only signatures consumed by the Android adapter. The stateful doubles live in
# Hardware.java. Keep the main queue separate from background playback/capture.
stubs = {
    "android.Manifest": "public static class permission {public static final String RECORD_AUDIO=\"record\";}",
    "android.content.pm.PackageManager": "public static final int PERMISSION_GRANTED=0;",
    "android.os.Build": "public static class VERSION {public static int SDK_INT=35;}",
    "android.os.Looper": "public static Looper getMainLooper(){return new Looper();}",
    "android.os.SystemClock": """
        private static volatile long now;
        public static long elapsedRealtime(){return now;}
        public static synchronized void advance(long delta){now+=delta;SystemClock.class.notifyAll();}
        public static synchronized void sleep(long ms){
            long limit=now+ms;
            while(now<limit)try{SystemClock.class.wait();}
            catch(InterruptedException e){throw new AssertionError("interrupted virtual sleep",e);}
        }""",
    "android.os.Handler": """
        private static final java.util.Map<Runnable,Long> queue=new java.util.LinkedHashMap<>();
        public Handler(Looper ignored){}
        public boolean post(Runnable task){return postDelayed(task,0);}
        public boolean postDelayed(Runnable task,long delay){
            synchronized(queue){queue.put(task,SystemClock.elapsedRealtime()+delay);}
            return true;
        }
        public void removeCallbacks(Runnable task){synchronized(queue){queue.remove(task);}}
        public static int pending(){synchronized(queue){return queue.size();}}
        public static void drain(){
            for(;;){
                Runnable next=null;
                synchronized(queue){
                    for(Runnable r:queue.keySet())if(queue.get(r)<=SystemClock.elapsedRealtime()){next=r;break;}
                    if(next==null)return;
                    queue.remove(next);
                }
                next.run();
            }
        }""",
    "android.content.Context": """
        public volatile boolean granted=true;
        public final android.media.AudioManager media=new android.media.AudioManager();
        public Context getApplicationContext(){return this;}
        public int checkSelfPermission(String permission){
            if(!android.Manifest.permission.RECORD_AUDIO.equals(permission))throw new AssertionError();
            return granted?0:-1;
        }
        public <T> T getSystemService(Class<T> service){return service.cast(media);}""",
    "android.media.AudioAttributes": """
        public static final int USAGE_MEDIA=1;
        public static class Builder {
            public Builder setUsage(int usage){return this;}
            public AudioAttributes build(){return new AudioAttributes();}
        }""",
    "android.media.AudioDeviceInfo": """
        public static final int TYPE_WIRED_HEADSET=3,TYPE_WIRED_HEADPHONES=4,TYPE_USB_HEADSET=22;
        private final int id,type;
        public AudioDeviceInfo(int id,int type){this.id=id;this.type=type;}
        public int getId(){return id;}
        public int getType(){return type;}""",
    "android.media.AudioDeviceCallback": "public void onAudioDevicesRemoved(AudioDeviceInfo[] removed){}",
    "android.media.AudioManager": """
        public volatile java.util.List<AudioDeviceInfo> route=java.util.Collections.emptyList();
        private AudioDeviceCallback callback;
        private android.os.Handler main;
        public boolean isMusicActive(){return false;}
        public java.util.List<AudioDeviceInfo> getAudioDevicesForAttributes(AudioAttributes a){return route;}
        public void registerAudioDeviceCallback(AudioDeviceCallback cb,android.os.Handler h){
            callback=cb;main=h;
        }
        public void unregisterAudioDeviceCallback(AudioDeviceCallback cb){if(callback==cb)callback=null;}
        public void remove(AudioDeviceInfo d){
            route=java.util.Collections.emptyList();
            AudioDeviceCallback cb=callback;
            if(cb!=null)main.post(()->cb.onAudioDevicesRemoved(new AudioDeviceInfo[]{d}));
        }""",
    "android.media.AudioTrack": """
        public static final int WRITE_NON_BLOCKING=1;
        public abstract int getBufferSizeInFrames();
        public abstract boolean setPreferredDevice(AudioDeviceInfo d);
        public abstract int setStartThresholdInFrames(int frames);
        public abstract int getPlaybackHeadPosition();
        public abstract AudioDeviceInfo getRoutedDevice();
        public abstract int write(float[] data,int off,int count,int mode);
        public abstract void play();
        public abstract void pause();
        public abstract void flush();""",
    "com.k2fsa.sherpa.onnx.Vad": """
        private boolean speech;
        public volatile boolean released;
        public void acceptWaveform(float[] samples){
            if(released||samples.length!=512)throw new AssertionError("bad VAD window");
            speech=false;
            for(float x:samples)if(Math.abs(x)>.1f)speech=true;
        }
        public volatile Runnable onDecision;
        public boolean isSpeechDetected(){
            if(onDecision!=null)onDecision.run();
            return speech;
        }
        public boolean empty(){return true;}
        public void pop(){throw new AssertionError();}
        public void release(){if(released)throw new AssertionError("double VAD release");released=true;}"""
}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--repeat", type=int, default=1)
    parser.add_argument("--hours", type=int, default=0, help="extra hours of synthetic PCM on one host")
    parser.add_argument("--work", type=Path, default=Path(os.getenv("TMPDIR") or here.parents[2]/"build"))
    options = parser.parse_args()
    if options.repeat < 1:
        parser.error("repeat must be positive")
    if options.hours < 0:
        parser.error("hours cannot be negative")
    options.work.mkdir(parents=True, exist_ok=True)
    jdk = Path(os.environ["JAVA_HOME"])/"bin" if os.getenv("JAVA_HOME") else Path()
    with TemporaryDirectory(dir=options.work, prefix="duplex-host-") as tmp:
        out = Path(tmp).resolve()
        for full, body in stubs.items():
            pkg, name = full.rsplit(".", 1)
            kind = "abstract class" if name == "AudioTrack" else "class"
            (out/(name+".java")).write_text(f"package {pkg}; public {kind} {name} {{{body}}}\n", "utf8")
        flags = ["-XX:-UsePerfData", "-Djava.io.tmpdir="+str(out), "-Dfile.encoding=UTF-8"]
        files = [src/(name+".java") for name in production] + list(here.glob("*.java")) + list(out.glob("*.java"))
        subprocess.run([jdk/"javac", *["-J"+f for f in flags], "--release", "8", "-Xlint:-options",
                        "-encoding", "UTF-8", "-d", out, *files], cwd=out, check=True, timeout=45)
        subprocess.run([jdk/"java", *flags, "-ea", "-Xmx32m", "-cp", out, "cn.xiaojing.duo.HostReplay",
                        str(options.repeat), str(options.hours)],
                       cwd=out, check=True, timeout=20+15*options.repeat+180*options.hours)


if __name__ == "__main__":
    main()
