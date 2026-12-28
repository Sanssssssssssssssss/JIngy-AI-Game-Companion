package cn.xiaojing.duo;

import android.content.Context;
import android.content.SharedPreferences;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Base64;
import java.util.UUID;
import java.util.regex.Pattern;

/** Private per-game checkpoints. One preference transaction replaces the run and its index. */
final class PlaySessions {
    static final Pattern MOODS=Pattern.compile("倾听|思考|讲解|吐槽|关心|开心|惊讶");
    private static final int RECENT=16, RUNS=5;
    private static final Object LOCK=new Object(); // Activity recreation can briefly leave two agents alive.
    // Only the revision is shared. Each reader caches one window match, including misses.
    private static long titlesRevision;
    private long matchedRevision=-1;
    private String matchedKey="",matchedName="";
    private static final Pattern PRIVATE=Pattern.compile(
        "(?i)密码|口令|密钥|秘钥|手机|电话|住址|地址|身份证|邮箱|微信|账号|验证码|银行卡|真名|我叫[\\p{L}]{2,4}$"
        +"|token|bearer|password|api.?key|(?:sk|rc)-|https?[:：]|@|\\d{6}");
    // Preserve word boundaries when distinguishing English game prompts from long keys.
    private static final Pattern LONG_KEY=Pattern.compile("(?i)[a-z0-9_/-]{20}");
    private static final Pattern PRIVATE_TURN=Pattern.compile("我叫|我住|账号|账户|微信|联系方式|[<>|]");
    private static final String NICKNAME="[一-鿿]{1,10}";
    private static final Pattern NAME_OBJECT=Pattern.compile("我叫(?=它(?:“"+NICKNAME+"”|‘"+NICKNAME+"’|「"+NICKNAME+"」|\""+NICKNAME+"\"))");
    private final SharedPreferences prefs;
    private final java.io.File files;
    final Backlog backlog;

    PlaySessions(Context context){this(context.getSharedPreferences("whale.sessions",Context.MODE_PRIVATE),context.getFilesDir());}
    PlaySessions(SharedPreferences prefs){this(prefs,null);}
    private PlaySessions(SharedPreferences prefs,java.io.File base){
        this.prefs=prefs;files=base;backlog=base==null?null:new Backlog(base);
    }
    private void prune(String key,String id){
        if(files!=null&&!key.isEmpty())Backlog.prune(files,key,id);
    }
    String selected(String title){synchronized(LOCK){return active(rows(key(title)));}}
    void append(String title,String id,String q,String mood,String answer,String seen){
        if(backlog==null||id.isEmpty())return;
        synchronized(LOCK){
            if(id.equals(selected(title)))backlog.append(title,id,q,mood,answer,seen);
        }
    }

    static String key(String title){
        if(title==null || title.trim().isEmpty() || title.length()>96)return "";
        return digest(title);
    }
    // A title-only player can put the episode number after a long series name.
    // Keep the journal format and all existing short IDs, but use the whole source.
    static String watchKey(String item){
        return digest(item.trim().isEmpty()?"未命名":item).substring(0,12).replaceAll("[0-9_-]","X");
    }
    private static String digest(String title){
        try{
            byte[] digest=MessageDigest.getInstance("SHA-256").digest(title.trim().getBytes(StandardCharsets.UTF_8));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(digest);
        }catch(NoSuchAlgorithmException impossible){throw new AssertionError(impossible);}
    }

    private static String cut(String text,int length){
        return text.codePointCount(0,text.length())<=length?text:text.substring(0,text.offsetByCodePoints(0,length-1))+"…";
    }
    static String safe(Object raw,int max){
        if(!(raw instanceof String))return "";
        String s=((String)raw).replaceAll("[\\p{Cc}\\p{Cf}\\s]+"," ").trim();
        return PRIVATE.matcher(s.replaceAll("[ .－-]","")).find() || PRIVATE.matcher(s.replace(" ","")).find() || LONG_KEY.matcher(s).find()?"":cut(s,max);
    }
    // Both sides have already passed safe(). Only exempt the verb in an
    // assistant's quoted object name. Check the name and surrounding words too.
    static boolean privateTurn(String question,String reply){
        if(reply.contains("我叫它"))reply=NAME_OBJECT.matcher(reply).replaceAll("");
        return PRIVATE_TURN.matcher((question+reply).replaceAll("[\\p{Cc}\\p{Cf}\\s.－-]","")).find();
    }
    private static JSONArray excerpts(JSONArray input,int limit,int width){
        JSONArray result=new JSONArray();
        if(input!=null)for(int i=Math.max(0,input.length()-limit);i<input.length();i++){
            String s=safe(input.opt(i),width);
            if(!s.isEmpty())result.put(s);
        }
        return result;
    }
    // Keep a contiguous tail. Dropping half a pair or jumping over a private
    // reply could make an older answer look like the last thing she said.
    static final int RESUME_PAIRS=12, SNAPSHOT_LIMIT=4096;
    static JSONArray history(JSONArray input){
        JSONArray out=new JSONArray();
        if(input==null)return out;
        long now=System.currentTimeMillis();
        for(int i=Math.max(0,input.length()-RESUME_PAIRS);i<input.length();i++){
            JSONArray pair=input.optJSONArray(i);
            long at=pair==null?0:pair.optLong(0,0);
            String question=pair==null?"":safe(pair.opt(1),97);
            String mood=pair==null?"":pair.optString(2,"");
            String reply=pair==null?"":safe(pair.opt(3),65);
            if(at<=0||at>now||now-at>=SceneMemory.DIALOGUE_TTL||question.isEmpty()||question.length()>96
                    ||reply.isEmpty()||reply.length()>64||!MOODS.matcher(mood).matches()
                    ||privateTurn(question,reply)){
                out=new JSONArray();
            }else out.put(new JSONArray().put(at).put(question).put(mood).put(reply));
        }
        return out;
    }
    // Project saved data in memory, including earlier versions that used
    // system notices as the run label. Keep the original journal intact.
    private static JSONObject gameplay(JSONObject data){
        if(data!=null)for(String key:new String[]{"screen","clues"}){
            JSONArray pages=data.optJSONArray(key);
            if(pages!=null)for(int i=pages.length()-1;i>=0;i--)
                if(SceneMemory.systemNotice(pages.optString(i,"")))pages.remove(i);
        }
        return data;
    }
    private static JSONObject snapshot(String raw) throws JSONException {
        JSONObject input=gameplay(new JSONObject(raw));
        JSONArray screen=excerpts(input.optJSONArray("screen"),5,64);
        JSONArray facts=excerpts(input.optJSONArray("facts"),2,36);
        JSONArray clues=excerpts(input.optJSONArray("clues"),2,64);
        JSONArray moves=excerpts(input.optJSONArray("moves"),2,36);
        JSONArray turns=history(input.optJSONArray("turns"));
        int folds=input.optInt("folds",0);
        String goal=safe(input.opt("goal"),36);
        String player=safe(input.opt("player"),40);
        String correction=safe(input.opt("correction"),24);
        String team=safe(input.opt("team"),12),stake=safe(input.opt("stake"),32);
        if(folds<=0&&screen.length()+facts.length()+clues.length()+moves.length()+turns.length()==0 && player.isEmpty()
                && correction.isEmpty() && team.isEmpty() && stake.isEmpty() && goal.isEmpty())return null;
        JSONObject result=new JSONObject().put("screen",screen).put("facts",facts).put("player",player);
        if(clues.length()>0)result.put("clues",clues);
        if(moves.length()>0)result.put("moves",moves);
        if(turns.length()>0)result.put("turns",turns);
        if(folds>0)result.put("folds",folds);
        if(!goal.isEmpty())result.put("goal",goal);
        if(!team.isEmpty())result.put("team",team);
        if(!stake.isEmpty())result.put("stake",stake);
        if(!player.isEmpty() && input.optBoolean("nameUsed"))result.put("nameUsed",true);
        if(!correction.isEmpty())result.put("correction",correction);
        return result;
    }
    private static String label(JSONObject summary){
        if(summary==null)return "刚开始";
        if(summary.has("goal"))return cut(summary.optString("goal",""),18);
        for(String field:new String[]{"screen","facts","moves"}){
            JSONArray a=summary.optJSONArray(field);
            if(a!=null && a.length()>0)return cut(a.optString(a.length()-1),18);
        }
        if(summary.has("team"))return cut(summary.optString("team",""),18);
        if(summary.has("stake"))return cut(summary.optString("stake",""),18);
        String name=summary.optString("player","");
        return cut(name.isEmpty()?summary.optString("correction",summary.has("turns")?"一起聊了几句":"刚开始"):name,18);
    }

    // The first row is the most recently used. Removing it leaves no selection.
    private JSONArray rows(String k){
        try{return new JSONArray(prefs.getString(k,"[]"));}
        catch(JSONException|ClassCastException bad){return new JSONArray();}
    }
    private static String active(JSONArray rows){
        JSONObject row=rows.optJSONObject(0);
        return row!=null && row.optBoolean("active")?row.optString("id"):"";
    }
    // Existing saves used irreversible game keys. Learn the display name on
    // the next visit instead of guessing titles from the game's dialogue.
    private static String displayName(String title){
        String name=title.trim();
        return name.equals(safe(name,96))?name:"";
    }
    // A legacy journal may have only an exact title digest. It can still be
    // reopened by hand, without advertising that name or creating a new key.
    private static boolean allowed(String title,JSONArray runs){
        JSONObject first=runs.optJSONObject(0);
        return first!=null&&!first.optString("id").isEmpty()||!displayName(title).isEmpty();
    }
    boolean allowTitle(String title){
        synchronized(LOCK){
            String k=key(title);
            return !k.isEmpty()&&allowed(title,rows(k));
        }
    }
    String matchTitle(String label,java.util.function.UnaryOperator<String> normalize){
        synchronized(LOCK){
            String lookup=digest(label);
            if(matchedRevision==titlesRevision&&lookup.equals(matchedKey))return matchedName;
            JSONArray order=rows("order");
            String match="";
            for(int i=order.length()-1;i>=0;i--){
                String k=order.optString(i);
                String name=prefs.getString("title/"+k,"");
                if(name.isEmpty()||!label.equals(normalize.apply(name))||!k.equals(key(name)))continue;
                // Cache an ambiguous label as null. A miss ("") would allow
                // the next frame to be sent to an unrelated conversation.
                if(!match.isEmpty()&&!match.equals(name)){match=null;break;}
                match=name;
            }
            matchedRevision=titlesRevision;matchedKey=lookup;matchedName=match;
            return match;
        }
    }
    String games(){return games(RECENT);}
    String library(){return games(Integer.MAX_VALUE);}
    private String games(int limit){
        synchronized(LOCK){
            JSONArray order=rows("order"),names=new JSONArray();
            for(int i=order.length()-1;i>=0&&names.length()<limit;i--){
                String k=order.optString(i);
                String name=prefs.getString("title/"+k,"");
                if(!name.isEmpty()&&k.equals(key(name)))names.put(name);
            }
            return names.toString();
        }
    }
    private void write(String title,JSONArray rows){
        String k=key(title);
        SharedPreferences.Editor edit=prefs.edit();
        JSONArray order=rows("order");
        for(int i=order.length()-1;i>=0;i--)if(k.equals(order.optString(i)))order.remove(i);
        if(rows.length()==0){
            edit.remove(k).remove("title/"+k);
            titlesRevision++;
        }
        else{
            if(rows.length()>RUNS){
                JSONObject oldest=rows.optJSONObject(RUNS);
                if(oldest!=null&&!oldest.optString("id").isEmpty())prune(k,oldest.optString("id"));
                rows.remove(RUNS);
            }
            edit.putString(k,rows.toString());
            String name=displayName(title);
            if(!name.isEmpty()&&!name.equals(prefs.getString("title/"+k,""))){
                edit.putString("title/"+k,name);
                titlesRevision++;
            }
            order.put(k);
        }
        // Recent games are a shortcut. Opening a different game must
        // never delete another title's journal or a shared viewing session.
        edit.putString("order",order.toString()).apply();
    }

    String current(String title){
        synchronized(LOCK){
            String k=key(title);
            if(k.isEmpty())return "";
            String id=active(rows(k));
            if(!id.isEmpty()){
                if(prefs.getString("title/"+k,"").isEmpty()&&!displayName(title).isEmpty()){
                    prefs.edit().putString("title/"+k,displayName(title)).apply();
                    titlesRevision++;
                }
                return id;
            }
            action(title,"new","");
            return active(rows(k));
        }
    }
    String read(String title){
        synchronized(LOCK){
            JSONArray runs=rows(key(title));
            if(active(runs).isEmpty())return "";
            JSONObject summary=gameplay(runs.optJSONObject(0).optJSONObject("summary"));
            return summary==null?"":summary.toString();
        }
    }
    // Read the selection and its contents under one lock across activity recreation.
    String[] open(String title,boolean create){
        synchronized(LOCK){
            String id=create?current(title):active(rows(key(title)));
            return new String[]{id,id.isEmpty()?"":read(title)};
        }
    }
    void save(String title,String id,String summary){
        if(id==null || id.isEmpty() || summary==null || summary.length()>SNAPSHOT_LIMIT)return;
        synchronized(LOCK){
            String k=key(title);
            JSONArray runs=rows(k);
            if(k.isEmpty() || !id.equals(active(runs)))return;
            try{
                JSONObject data=snapshot(summary);
                if(data==null){
                    // A later ineligible turn retires the old replay. Keep unrelated summary fields.
                    JSONObject old=runs.getJSONObject(0).optJSONObject("summary");
                    if(old==null||!old.has("turns")||!new JSONObject(summary).has("turns"))return;
                    old.remove("turns");write(title,runs);return;
                }
                long now=System.currentTimeMillis();
                data.put("savedAt",now);
                runs.getJSONObject(0).put("summary",data).put("time",now);
                write(title,runs);
            }catch(JSONException bad){ /* An incomplete snapshot never replaces a checkpoint. */ }
        }
    }
    // Preview only the chosen run's stored excerpts. The long-term notebook
    // is deliberately separate and opened through its own native editor.
    private static JSONObject preview(JSONObject data)throws JSONException{
        JSONObject out=new JSONObject();
        if(data==null)return out;
        JSONArray story=excerpts(data.optJSONArray("clues"),2,64);
        if(story.length()>0)out.put("剧情",story);
        else {
            JSONArray last=excerpts(data.optJSONArray("screen"),1,64);
            if(last.length()>0)out.put("上屏",last);
        }
        JSONArray progress=excerpts(data.optJSONArray("facts"),2,36);
        String goal=safe(data.opt("goal"),36);
        if(!goal.isEmpty())progress.put(goal);
        if(progress.length()>0)out.put("进度",progress);
        JSONArray moves=excerpts(data.optJSONArray("moves"),2,36);
        if(moves.length()>0)out.put("打法",moves);
        JSONArray shared=new JSONArray();
        for(String key:new String[]{"team","player","stake"}){
            String line=safe(data.opt(key),40);
            if(!line.isEmpty())shared.put(line);
        }
        if(shared.length()>0)out.put("约定",shared);
        return out;
    }
    String list(String title){
        synchronized(LOCK){
            JSONArray runs=rows(key(title)),result=new JSONArray();
            try{
                for(int i=0;i<runs.length();i++){
                    JSONObject row=runs.getJSONObject(i);
                    JSONObject summary=gameplay(row.optJSONObject("summary"));
                    result.put(new JSONObject().put("id",row.getString("id")).put("time",row.getLong("time"))
                        .put("label",label(summary)).put("active",row.optBoolean("active"))
                        .put("memory",preview(summary)));
                }
            }catch(JSONException bad){return "[]";}
            return result.toString();
        }
    }
    boolean action(String title,String op,String id){
        synchronized(LOCK){
            String k=key(title);
            if(k.isEmpty())return false;
            if("clear".equals(op)){prune(k,"");write(title,new JSONArray());return true;}
            JSONArray runs=rows(k);
            try{
                JSONObject row;
                if("new".equals(op)){
                    if(!allowed(title,runs))return false;
                    // Validate the row the player actually saw under the same
                    // lock as eviction. A queued or repeated tap cannot delete another run.
                    if(runs.length()>=RUNS){
                        if(runs.length()!=RUNS||id==null||id.isEmpty()
                                ||!id.equals(runs.getJSONObject(RUNS-1).getString("id")))return false;
                    }else if(id!=null&&!id.isEmpty())return false;
                    row=new JSONObject().put("id",UUID.randomUUID().toString());
                }
                else{
                    if(!"delete".equals(op) && !"resume".equals(op))return false;
                    int i=0;
                    while(i<runs.length() && !runs.getJSONObject(i).getString("id").equals(id))i++;
                    if(i==runs.length())return false;
                    row=(JSONObject)runs.remove(i);
                    if("delete".equals(op)){prune(k,id);write(title,runs);return true;}
                }
                JSONArray next=new JSONArray().put(row.put("active",true).put("time",System.currentTimeMillis()));
                for(int i=0;i<runs.length();i++)next.put(runs.getJSONObject(i).put("active",false));
                write(title,next);return true;
            }catch(JSONException bad){ return false; }
        }
    }
}
