package cn.xiaojing.duo;

import java.nio.file.*;
import org.json.*;

/** Freeze actual requests for independent semantic evaluation. No labels travel with a request. */
final class WatchReplay {
    private static void replay(AiriSession airi,Path file,Path out)throws Exception{
        var samples=new JSONArray(Files.readString(file));
        Files.createDirectories(out);
        for(int i=0;i<samples.length();i++){
            JSONObject item=samples.getJSONObject(i);
            String id=item.optString("id","r"+(i+1));
            if(!id.matches("[a-zA-Z0-9_-]+"))throw new IllegalArgumentException("case id");
            String q=item.getString("question");
            boolean aside=q.isEmpty();
            var host=new ProviderCheck();
            airi.clear();
            var agent=new PocketAgent(host,airi);
            WatchMoment video=null;
            if(!item.has("game")){
                video=new WatchMoment(item.getBoolean("series"),item.getString("name"),"fixture-"+id,
                    42000,true,1,BiliFeed.clean(item.optString("bullet"),48),BiliFeed.clean(item.optString("comment"),48));
                if(item.has("note"))video=video.withNotes("00:39 "+item.getString("note"));
            }
            String title=video==null?item.getString("game"):video.title;
            PlaySessions journal=new PlaySessions(host);
            String run=journal.current(title);
            JSONArray prev=item.getJSONArray("previous");
            assert prev.length()%2==0;
            for(int j=0;j<prev.length();j+=2)
                journal.append(title,run,prev.getString(j),"倾听",prev.getString(j+1),video==null?"":video.stamp());
            byte[] image=item.has("frame")?WatchVision.card(item.getJSONArray("frame")):null;
            ProviderCheck.sent.clear();
            ProviderCheck.replies.add(ProviderCheck.answer("嗯，我也看到了。"));
            agent.reply(title,q,image,null,null,null,aside,new ReplyTransport(aside,false),()->true,video);
            assert ProviderCheck.sent.size()==1:id;
            JSONObject packet=ProviderCheck.sent.get(0).packet();
            JSONArray m=packet.getJSONArray("messages");
            // JSONObject escapes punctuation such as the ellipsis when re-encoding.
            // Inspect the actual player text, including messages with image parts.
            Object body=m.getJSONObject(m.length()-1).get("content");
            String text=body instanceof String?(String)body:"";
            boolean hasImage=false;
            if(body instanceof JSONArray parts)for(int j=0;j<parts.length();j++){
                JSONObject part=parts.getJSONObject(j);
                if("text".equals(part.optString("type")))text+=part.getString("text");
                if("image_url".equals(part.optString("type")))hasImage=true;
            }
            assert text.contains(q):id;
            for(int j=0;j<m.length();j++){
                String content=j==m.length()-1?text:m.getJSONObject(j).optString("content");
                assert !content.contains(item.getString("expect")):id;
                if(!item.optString("fail").isEmpty())assert !content.contains(item.getString("fail")):id;
            }
            if(image!=null)assert hasImage:id;
            if(video!=null&&!video.bullet.isEmpty())assert text.contains(video.bullet):id;
            if(!aside&&prev.length()>0){
                var last=m.getJSONObject(m.length()-2);
                assert last.getString("role").equals("assistant"):id;
                assert new JSONObject(last.getString("content")).getString("line").equals(prev.getString(prev.length()-1)):id;
            }
            Files.writeString(out.resolve(id+".body.json"),packet.toString(),StandardOpenOption.CREATE_NEW);
            airi.finish(null);
        }
        System.out.println("PASS "+samples.length()+" AIRI packets "+file.getFileName()+" (fixture transport only)");
    }
    public static void main(String[] args)throws Exception{
        Path base=Path.of(args[0]),root=base.resolve("tests/watchlistener"),trace=Path.of(System.getProperty("session.trace"));
        ProviderCheck.offline();
        try(var bridge=new SessionBridge(base,args[1])){
            replay(bridge.airi,root.resolve("scenes.json"),trace.resolve("watch"));
            replay(bridge.airi,Path.of(System.getProperty("session.conversation",root.resolve("conversation.json").toString())),
                trace.resolve("conversation"));
        }
    }
}
