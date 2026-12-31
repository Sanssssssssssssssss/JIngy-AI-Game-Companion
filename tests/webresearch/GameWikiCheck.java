package cn.xiaojing.duo;

import java.util.ArrayList;
import org.json.JSONObject;

/** Offline MediaWiki fixtures by default. --live adds public requests only. */
public final class GameWikiCheck {
    private static void check(boolean ok,String label){
        if(!ok)throw new AssertionError(label);
    }
    private static String link(String text,String suffix){
        for(String line:text.split("\n"))if(line.startsWith("https://")&&line.endsWith(suffix))return line;
        throw new AssertionError("Missing "+suffix+": "+text.substring(0,Math.min(150,text.length())));
    }
    public static void main(String[] args)throws Exception{
        ArrayList<String> receipts=new ArrayList<>();
        WebResearch web=new WebResearch((op,source,host,ms,n,status,http,stages)->receipts.add(status));
        for(String url:new String[]{"https://bg3.wiki.evil.example/wiki/Foo","https://strategywiki.org/w/api.php",
                "https://other.example/wiki/Extra_Attack","https://bg3.wiki/wiki/Foo?token=q",
                "https://name@bg3.wiki/wiki/Foo","https://bg3.wiki/wiki/","http://strategywiki.org/wiki/Test"}){
            check(GameWiki.request(true,"WIKI",url)==null,"public article only");
        }
        check(GameWiki.request(false,"WIKI","test@private.example")==null,"private query");
        check(GameWiki.request(false,"auto","Adventure")==null,"no implicit routing");
        check(GameWiki.request(true,"CHAPTERS","https://bg3.wiki/wiki/Foo")==null,"no implicit read");
        String denied=GameWiki.call(web,false,"CHAPTERS","token=private","");
        check(!denied.contains("private")&&receipts.get(0).equals("blocked"),"blocked receipt");
        JSONObject search=new JSONObject("{\"query\":{\"search\":[{\"title\":\"Quest: A+B/Floor 2\",\"snippet\":\"\"}]}}");
        String results=GameWiki.render(search,"strategywiki.org",false,"WIKI","");
        String page=link(results,"/Floor_2");
        String url=GameWiki.request(true,"WIKI",page+"#west");
        check(url.endsWith("page=Quest%3A_A%2BB%2FFloor_2"),"empty snippet, literal plus, no fragment");
        search.getJSONObject("query").getJSONArray("search").getJSONObject(0).put("snippet","Find <span>stairs</span>.");
        check(GameWiki.render(search,"strategywiki.org",false,"WIKI","").contains(page+"\nFind stairs."),"separate URL and excerpt");
        JSONObject chapters=new JSONObject("{\"query\":{\"allpages\":[{\"title\":\"Quest/Cavern\"}]}}");
        check(GameWiki.render(chapters,"strategywiki.org",false,"CHAPTERS","").contains("/wiki/Quest/Cavern"),"chapter directory");
        String html="<p>"+String.join("",java.util.Collections.nCopies(2000,"intro "))+"</p><p>Carried by <a>Amber</a> at the river.</p>";
        JSONObject data=new JSONObject().put("parse",new JSONObject().put("title","Old Ring")
            .put("text",new JSONObject().put("*",html)));
        String item=GameWiki.render(data,"bg3.wiki",true,"WIKI","Amber");
        check(item.startsWith("https://bg3.wiki/wiki/Old_Ring\nOld Ring\n")&&item.contains("Carried by Amber at the river."),"late item evidence");
        String ref="<a href=\"/wiki/Guide:Old_Ring\"><b>user guide</b></a>";
        data.getJSONObject("parse").getJSONObject("text").put("*",
            "<a href='/img/icon.png'><!-- hidden image --></a><p>Open the "+ref+" at the river.</p><p>"+ref+"</p>"
            +"<nav><a href='/all'>user guide</a></nav><a href='//other.example/page'>offsite</a>"
            +"<a href='#west'>fragment</a><a href='?sessionid=abc'>private</a><a href='bad url'>bad</a>");
        String guide=GameWiki.render(data,"bg3.wiki",true,"WIKI","user guide at the river");
        String route="https://bg3.wiki/wiki/Guide:Old_Ring";
        check(guide.contains("Open the user guide at the river.")&&guide.endsWith(route)
            &&guide.indexOf(route)==guide.lastIndexOf(route)&&!guide.contains("other.example")&&!guide.contains("sessionid")
            &&!guide.contains("/all")&&!guide.contains("icon.png")&&!guide.contains("#west"),"preserve real article link once without following it");
        web.cancel();
        check(GameWiki.call(web,false,"WIKI","Guide","").equals("取消")&&receipts.get(1).equals("cancelled"),"cancel");
        if(args.length==0||!"--live".equals(args[0]))return;
        WebResearch online=new WebResearch((op,s,h,ms,n,status,http,stages)->
            System.out.println(op+" "+s+" "+h+" "+ms+" ms "+n+" "+status+" "+http));
        String hit=link(GameWiki.call(online,false,"WIKI","Deepwood Shrine",""),"/Deepwood_Shrine");
        Thread.sleep(1100);
        String list=GameWiki.call(online,false,"CHAPTERS","The Legend of Zelda: The Minish Cap","");
        check(hit.equals(link(list,"/Deepwood_Shrine")),"chapter and search agree");
        Thread.sleep(1100);
        String shrine=GameWiki.call(online,true,"WIKI",hit,"lily pad");
        check(shrine.contains("opposite way")&&shrine.contains("path of the water to the right"),"movement and next turn");
        String armour=GameWiki.call(online,true,"WIKI","https://bg3.wiki/wiki/Helldusk_Armour","Where to find");
        check(armour.contains("House of Hope")&&armour.contains("Raphael"),"rendered location");
    }
}
