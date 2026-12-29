"""Minimal JVM broadcast surface for the real DuoLink. Other API types come from android.jar."""
import os
from pathlib import Path
import subprocess


def run(src, work, android, javac, java):
    out = work / "lease"
    out.mkdir()

    def stub(package, name, body):
        (out / (name + ".java")).write_text(
            f"package android.{package};\npublic {body}\n", encoding="utf8")

    stub("app", "BroadcastOptions", """class BroadcastOptions {
    public static BroadcastOptions makeBasic(){return new BroadcastOptions();}
    public BroadcastOptions setShareIdentityEnabled(boolean value){return this;}
    public android.os.Bundle toBundle(){return null;}
}""")
    stub("content", "Context", "class Context { public static final int MODE_PRIVATE=0, RECEIVER_EXPORTED=2; }")
    stub("content", "IntentFilter", "class IntentFilter { public IntentFilter(String action){} }")
    stub("content", "BroadcastReceiver", """abstract class BroadcastReceiver {
    public abstract void onReceive(Context context, Intent source);
    public String getSentFromPackage(){return "cn.xfangfang.biliduo.jingy";}
}""")
    stub("content", "SharedPreferences", """class SharedPreferences {
    public boolean getBoolean(String key,boolean fallback){return key.equals("enabled");}
    public SharedPreferences edit(){return this;}
    public SharedPreferences putBoolean(String key,boolean value){throw new AssertionError();}
    public void apply(){}
}""")
    stub("content", "Intent", """class Intent {
    public static final int FLAG_RECEIVER_REGISTERED_ONLY=1, FLAG_RECEIVER_FOREGROUND=2;
    final String action;
    final java.util.Map<String,Object> fields=new java.util.HashMap<>();
    public Intent(String action){this.action=action;}
    public String getAction(){return action;}
    public String[] getStringArrayExtra(String key){return (String[])fields.get(key);}
    public long[] getLongArrayExtra(String key){return (long[])fields.get(key);}
    public Intent addFlags(int flags){return this;}
    public Intent setPackage(String target){return this;}
    public Intent putExtra(String key,Object value){fields.put(key,value);return this;}
    public long getLongExtra(String key,long fallback){return ((Number)fields.getOrDefault(key,fallback)).longValue();}
    public boolean getBooleanExtra(String key,boolean fallback){return (boolean)fields.getOrDefault(key,fallback);}
    public int getIntExtra(String key,int fallback){return (int)fields.getOrDefault(key,fallback);}
    public float getFloatExtra(String key,float fallback){return (float)fields.getOrDefault(key,fallback);}
    public String getStringExtra(String key){return (String)fields.get(key);}
    public <T>T getParcelableExtra(String key,Class<T> type){return null;}
}""")
    stub("os", "Build", "class Build { public static class VERSION { public static int SDK_INT=35; } }")
    stub("os", "Looper", "class Looper { public static Looper getMainLooper(){return null;} public static Looper myLooper(){return null;} }")
    stub("os", "SystemClock", """class SystemClock {
    public static long now=10000, sequence;
    public static long elapsedRealtime(){return now;}
    public static long elapsedRealtimeNanos(){return now*1000000+(++sequence);}
}""")
    stub("os", "Handler", """class Handler {
    public interface Callback { boolean handleMessage(Message message); }
    public Handler(Looper looper){}
    public Handler(Looper looper,Callback callback){}
    private static final java.util.TreeMap<Long,java.util.List<Runnable>> queue=new java.util.TreeMap<>();
    public boolean postDelayed(Runnable job,long delay){
        queue.computeIfAbsent(SystemClock.now+delay,t->new java.util.ArrayList<>()).add(job);
        return true;
    }
    public void removeCallbacks(Runnable job){queue.values().forEach(list->list.removeIf(r->r==job));}
    public static void advance(long delay){
        long end=SystemClock.now+delay;
        while(!queue.isEmpty() && queue.firstKey()<=end){
            SystemClock.now=Math.max(SystemClock.now,queue.firstKey());
            for(Runnable job:queue.pollFirstEntry().getValue())job.run();
        }
        SystemClock.now=end;
    }
}""")
    cp = os.pathsep.join([str(out), str(android)])
    subprocess.run([*javac, "-cp", cp, "-d", out, src / "WatchSnapshot.java",
                    src / "DuoLink.java", Path(__file__).with_name("MicLease.java"),
                    *out.glob("*.java")], check=True, cwd=work)
    subprocess.run([*java, "-ea", "-cp", cp, "cn.xiaojing.duo.MicLease"], check=True, cwd=work)
