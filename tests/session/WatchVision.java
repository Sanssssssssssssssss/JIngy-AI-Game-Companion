package cn.xiaojing.duo;

import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.nio.file.*;
import java.util.*;
import javax.imageio.ImageIO;
import org.json.*;

/** Original test cards for the actual image path. No player screenshots, account or network. */
final class WatchVision {
    static byte[] card(JSONArray frame)throws Exception{
        if(frame.length()<2)throw new IllegalArgumentException("A test card needs a title and caption");
        String[] lines=new String[frame.length()-1];
        for(int i=0;i<lines.length;i++)lines[i]=frame.getString(i+1);
        return card(frame.getString(0),lines);
    }
    static byte[] card(String label,String... lines)throws Exception{
        BufferedImage picture=new BufferedImage(800,450,BufferedImage.TYPE_INT_RGB);
        Graphics2D g=picture.createGraphics();
        try{
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING,RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            g.setPaint(new GradientPaint(0,0,new Color(0x182949),800,450,new Color(0x533455)));
            g.fillRect(0,0,800,450);
            Font heading=new Font(Font.DIALOG,Font.BOLD,29);
            int width=Math.max(195,g.getFontMetrics(heading).stringWidth(label)+36);
            if(width>712)throw new IllegalArgumentException("Test card title too long: "+label);
            Font caption=new Font(Font.DIALOG,Font.BOLD,38);
            java.util.List<java.awt.font.TextLayout> rows=new ArrayList<>();
            for(String line:lines){
                if(line.isEmpty())continue;
                java.text.AttributedString text=new java.text.AttributedString(line);
                text.addAttribute(java.awt.font.TextAttribute.FONT,caption);
                java.awt.font.LineBreakMeasurer wrap=new java.awt.font.LineBreakMeasurer(
                    text.getIterator(),java.text.BreakIterator.getLineInstance(Locale.CHINESE),g.getFontRenderContext());
                while(wrap.getPosition()<line.length())rows.add(wrap.nextLayout(712));
            }
            int shift=52*Math.max(0,rows.size()-1);
            if(shift>225)throw new IllegalArgumentException("Test card caption does not fit: "+label);
            g.setColor(new Color(0xffd38e));
            g.fillRoundRect(44,242-shift,width,58,22,22);
            g.setFont(heading);
            g.setColor(new Color(0x222744));
            g.drawString(label,62,281-shift);
            g.setColor(Color.WHITE);
            for(int i=0;i<rows.size();i++)rows.get(i).draw(g,44,372-shift+52*i);
        }finally{g.dispose();}
        ByteArrayOutputStream out=new ByteArrayOutputStream();
        ImageIO.write(picture,"jpeg",out);
        return out.toByteArray();
    }
    static int[] sample(byte[] jpeg)throws Exception{
        BufferedImage picture=ImageIO.read(new java.io.ByteArrayInputStream(jpeg));
        BufferedImage small=new BufferedImage(80,48,BufferedImage.TYPE_INT_RGB);
        Graphics2D g=small.createGraphics();
        try{g.drawImage(picture,0,0,80,48,null);}finally{g.dispose();}
        int[] luma=small.getRGB(0,0,80,48,null,0,80);
        for(int i=0;i<luma.length;i++){
            int v=luma[i];
            luma[i]=((v>>16)&255)+2*((v>>8)&255)+(v&255);
        }
        assert WatchFrames.usable(luma);
        return luma;
    }
    private static void opening(AiriSession airi)throws Exception{
        for(boolean series:new boolean[]{true,false}){
            String name=series?"回家的列车":"沿途探站",id=series?"voiceseries":"voicevideo";
            WatchMoment first=new WatchMoment(series,name,id,42000,true,1,"","");
            WatchMoment sample=new WatchMoment(series,name,id,46900,true,1,"站牌是白沙","应该是南滩");
            WatchMoment press=new WatchMoment(series,name,id,47400,true,1,"车票印反了","先看票号");
            WatchMoment later=new WatchMoment(series,name,id,50100,true,1,"已经到红叶了","终点是港口");
            byte[] jpeg=card("下一站","白沙");
            WatchFrames cache=new WatchFrames();
            cache.ready(4000,7);
            cache.remember(first,"列车驶出山洞",7,4000);
            cache.retain(jpeg,sample(jpeg),7,8000,sample);
            WatchMoment film=cache.atOpening(press,7,8500);
            PageHistory.Page page=cache.openingFrame(press,7,8500);
            assert film==sample&&page!=null&&page.image==jpeg;
            // A new shot and a later conversation arrive during dictation.
            byte[] next=card("到达","红叶");
            cache.retain(next,sample(next),7,11200,later);
            cache.remember(later,"列车抵达红叶",7,11200);
            WatchMoment evidence=cache.context(film,7,page.at);
            for(String query:new String[]{"画面里的站名是什么？","画面和弹幕说的是同一站吗？",
                    "画面和热评说的是同一站吗？","热评让他先检查什么？","弹幕在怀疑什么？"}){
                ProviderCheck app=new ProviderCheck();
                PlaySessions journal=new PlaySessions(app);
                String run=journal.current(film.title);
                journal.append(film.title,run,later.bullet,"倾听",later.comment,later.stamp());
                Backlog.barrier();
                assert journal.backlog.recent(film.title,run,1).size()==1;
                airi.finish(null);
                boolean image=query.contains("画面");
                WatchMoment clip=image?evidence:press;
                String prompt=Observations.scenePrompt(new PocketAgent(app,airi),clip.title,query,
                        image?page.image:null,clip,image);
                assert prompt.contains(clip.playhead())&&!prompt.contains(later.playhead()):prompt;
                assert prompt.contains("列车驶出山洞")==image&&!prompt.contains("列车抵达红叶"):prompt;
                assert prompt.contains(sample.bullet)==(image&&query.contains("弹幕")):prompt;
                assert prompt.contains(sample.comment)==(image&&query.contains("热评")):prompt;
                assert prompt.contains(press.bullet)==(!image&&query.contains("弹幕")):prompt;
                assert prompt.contains(press.comment)==(!image&&query.contains("热评")):prompt;
                assert !prompt.contains(later.bullet)&&!prompt.contains(later.comment):prompt;
            }
        }
        System.out.println("PASS opening frame, audience and playhead isolation via AIRI cases=10");
    }
    private static void followDetail(AiriSession airi)throws Exception{
        byte[] now=card("题面","白鸽二号");
        String prompt="请看看这张卡上写的是什么？";
        for(boolean series:new boolean[]{false,true}){
            airi.finish(null);
            WatchFrames notes=new WatchFrames();
            notes.ready(100,7);
            WatchMoment shot=new WatchMoment(series,"星港", "b3",5000,true,1,"纸片做的吧","不要装傻");
            PocketAgent agent=new PocketAgent(new ProviderCheck(),airi);
            ProviderCheck.sent.clear();ProviderCheck.replies.clear();
            ProviderCheck.replies.add(ProviderCheck.answer(new JSONObject().put("mood","讲解")
                .put("line","上面写的是白鸽二号。").put("seen","白鸽二号").toString()));
            PocketAgent.Turn turn=agent.reply(shot.title,prompt,now,null,null,null,false,
                new ReplyTransport(false,false),()->true,shot);
            assert turn.excerpt().equals("白鸽二号");
            notes.remember(shot,turn.excerpt(),7,100);
            for(String bad:new String[]{shot.bullet,shot.comment,"我叫测试员","观众都说是乌鸦","可能是纸片"})
                notes.remember(shot,bad,7,101);
            WatchMoment cut=new WatchMoment(series,"星港","b3",10500,true,1,"","");
            WatchMoment next=notes.context(cut,7,5600);
            assert next.notes.equals("\n00:05 "+JSONObject.quote("白鸽二号")):next.notes;
            assert notes.context(shot,7,5600).notes.isEmpty();
            assert !next.evidence("弹幕原话是什么",false).contains("白鸽二号");
            assert next.evidence("白色的那行字刚才是什么",false).contains("白鸽二号");
            notes.ready(5700,-1);
            assert notes.context(cut,7,5800).notes.isEmpty();
        }
        System.out.println("PASS manual viewing note delivery, recency, review, audience and revocation");
    }
    static void check(AiriSession airi,Path root,Path folder)throws Exception{
        ImageIO.setUseCache(false);
        opening(airi);
        followDetail(airi);
        JSONArray cases=new JSONArray(Files.readString(root.resolve("tests/watchlistener/vision.json")));
        Files.createDirectories(folder);
        int paired=0;
        for(int i=0;i<cases.length();i++){
            JSONArray row=cases.getJSONArray(i);
            String q=row.getString(6);
            WatchMoment m=new WatchMoment("series".equals(row.getString(0)),row.getString(1),"vision"+i,46100,true,1,"弹幕有人打字","热评不属于字幕");
            byte[] before=card(row.getString(2),row.getString(3)),now=card(row.getString(4),row.getString(5));
            int[] key=sample(before),after=sample(now);
            PageHistory h=PageHistory.EMPTY.retain(before,key,8,3000);
            byte[] previous=WatchFrames.previous(h,q,after,8,5600);
            boolean compare=i<9;
            assert compare==(previous!=null):q;
            if(compare)paired++;
            airi.finish(null);
            PocketAgent agent=new PocketAgent(new ProviderCheck(),airi);
            ReplyTransport net=new ReplyTransport(false,false);
            ProviderCheck.replies.clear();ProviderCheck.sent.clear();
            ProviderCheck.replies.add(ProviderCheck.answer("{\"line\":\"瞧见啦。\",\"mood\":\"倾听\"}"));
            agent.reply(m.title,q,now,previous,null,null,false,net,()->true,m);
            assert net.projection.equals("AIRI")&&ProviderCheck.sent.size()==1;
            JSONObject packet=ProviderCheck.sent.get(0).packet();
            JSONArray messages=packet.getJSONArray("messages");
            assert messages.length()==2;
            JSONArray parts=messages.getJSONObject(1).getJSONArray("content");
            int count=compare?2:1;
            assert parts.length()==count+1;
            for(int k=0;k<count;k++){
                String url=parts.getJSONObject(k).getJSONObject("image_url").getString("url");
                assert url.equals("data:image/jpeg;base64,"+Base64.getEncoder().encodeToString(k==count-1?now:before));
            }
            String prompt=parts.getJSONObject(count).getString("text");
            assert prompt.contains(q)&&!prompt.contains(m.bullet)&&!prompt.contains(m.comment);
            assert !prompt.contains(row.getString(3))&&!prompt.contains(row.getString(5));
            Files.writeString(folder.resolve("v"+(i+1)+".body.json"),packet.toString());
        }
        // The same unrelated card must not steer a conversation about the work.
        String[] questions={"你以前看过这部动画吗？","大家都是怎么看这部番的？","字打错了，我说的是站长。",
            "这位是谁？","刚才谁说要回去？","弹幕觉得这部剧好看吗？","你最喜欢哪个角色？"};
        for(int i=0;i<questions.length;i++){
            String q=questions[i];
            WatchMoment m=new WatchMoment(true,"末班线","mixed"+i,46100,true,1,"这剧太有意思了","");
            airi.finish(null);
            PocketAgent agent=new PocketAgent(new ProviderCheck(),airi);
            ReplyTransport net=new ReplyTransport(false,false);
            ProviderCheck.replies.clear();ProviderCheck.sent.clear();
            ProviderCheck.replies.add(ProviderCheck.answer("{\"line\":\"嗯。\",\"mood\":\"倾听\"}"));
            agent.reply(m.title,q,card("制作","白水"),null,null,null,false,net,()->true,m);
            JSONObject packet=ProviderCheck.sent.get(0).packet();
            Object request=packet.getJSONArray("messages").getJSONObject(1).get("content");
            // A question solely about chat needs the comment, not the unrelated credit card.
            assert (request instanceof String)==(i<3||i>=5):q;
            String last=request instanceof String?(String)request:((JSONArray)request).getJSONObject(1).getString("text");
            assert last.endsWith(JSONObject.quote(q))&&last.contains(m.name):last;
            assert last.contains(m.bullet)==(i==5):last;
            Files.writeString(folder.resolveSibling("mixed"+i+".body.json"),packet.toString());
        }
        System.out.println("PASS conversation and visible evidence requests: " + questions.length);
        System.out.println("PASS visual requests: "+paired+" pairs, "+(cases.length()-paired)+" current only");
    }
}
