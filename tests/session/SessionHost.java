package cn.xiaojing.duo;

import java.io.*;
import java.nio.file.Files;
import org.json.JSONArray;
import java.lang.reflect.Method;
import java.util.HashMap;
import java.util.Map;

/** Synthetic fixture. Keep each run's journal and assets in the test working directory. */
class SessionHost implements AgentHost {
    static long now=1_000_000L;
    final Map<String,String> data=new HashMap<>();

    @Override public long elapsedRealtime(){return now;}
    @Override public long revision(){return 0;}
    @Override public Provider provider()throws IOException{throw new AssertionError("offline");}
    @Override public File files(){return new File(".");}
    void ageJournal(String game,String run,int count,int days)throws Exception{
        Backlog.barrier();
        var file=files().toPath().resolve("backlog").resolve(PlaySessions.key(game)).resolve(run).resolve("0.jsonl");
        var rows=Files.readAllLines(file);
        if(rows.size()!=count||days<1)throw new IllegalArgumentException("Invalid fixture journal");
        long then=System.currentTimeMillis()-days*86400000L-count*500L;
        for(int i=0;i<rows.size();i++)rows.set(i,new JSONArray(rows.get(i)).put(0,then+i*500L).toString());
        Files.writeString(file,String.join("\n",rows)+"\n");
    }
    @Override public InputStream asset(String name)throws IOException{
        if(!"persona.txt".equals(name)&&!"pinyin.js".equals(name))throw new AssertionError(name);
        return new FileInputStream(name);
    }
    @Override public AgentStore store(String group){
        return new AgentStore(){
            public String getString(String key,String fallback){
                synchronized(data){return data.getOrDefault(group+key,fallback);}
            }
            public long getLong(String key,long fallback){
                return Long.parseLong(getString(key,String.valueOf(fallback)));
            }
            public Editor edit(){
                return new Editor(){
                    final Map<String,String> updates=new HashMap<>();
                    public Editor putString(String key,String value){updates.put(group+key,value);return this;}
                    public Editor putLong(String key,long value){return putString(key,String.valueOf(value));}
                    public Editor remove(String key){return putString(key,null);}
                    public void apply(){
                        synchronized(data){
                            updates.forEach((k,v)->{if(v==null)data.remove(k);else data.put(k,v);});
                            updates.clear();
                        }
                    }
                };
            }
        };
    }

}
