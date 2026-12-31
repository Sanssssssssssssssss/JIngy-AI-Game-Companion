package cn.xiaojing.duo;

import java.net.InetAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;

/** No URLs are opened in the default suite. */
public final class WebResearchCheck {
    private static void report(String group,String prompt,boolean ok,long start,String url){
        long ms=(System.nanoTime()-start)/1000000;
        System.out.println(String.join("\t",group,prompt,ok?"ok":"miss",Long.toString(ms),url));
    }
    private static void check(boolean ok,String name){
        if(!ok)throw new AssertionError(name);
    }
    public static void main(String[] args)throws Exception{
        URI base=URI.create("https://wiki.example.org/story/");
        for(String location:new String[]{"http://example.org/path","file:///etc","//name:password@example.org/",
                "//example.org:8443/","//127.0.0.1/","//[::1]/","//localhost/","//x.local/",
                "/index?%61ccess_token=example","/story?X-Amz-Signature=example","/story?%2574oken%253Dexample",
                "/story?foo=%0D%0Avalue","//user%40example.org@public.example.org/"}){
            check(!WebResearch.publicUrl(base.resolve(location).toASCIIString()),"redirect "+location);
        }
        check(WebResearch.publicUrl(base.resolve("../Secret_of_Mana#Magic").toString()),"public article");
        for(String address:new String[]{"127.0.1.1","0.0.0.0","10.0.0.2","100.64.0.1","172.31.3.2","192.168.1.3",
                "169.254.169.254","198.18.0.1","224.0.0.1","::1","::ffff:10.2.3.4","fc00::1","fe80::1","2001:db8::1"}){
            check(!WebResearch.publicAddress(InetAddress.getByName(address)),"address "+address);
        }
        check(WebResearch.publicAddress(InetAddress.getByName("2606:4700:4700::1111")),"public ipv6");
        check(WebResearch.publicAddress(InetAddress.getByName("1.1.1.1")),"public ipv4");
        WebResearch web=new WebResearch();
        web.cancel();
        for(String q:new String[]{"a@example.org", "Authorization: dummy", "user_abcdefghijklmnopqrst", "https://private.local/foo",
                "private%40example.org", "Bearer dummy", "api_key=example", "ＡＰＩ ＫＥＹ", "账号 123456"}){
            check(web.search(q).contains("私人信息"),"redaction");
        }
        check(web.search("Secret of Mana magic").equals("取消"),"cancel before search");
        check(web.read(base.toString(),"").equals("取消"),"cancel before read");
        ArrayList<String> attempts=new ArrayList<>();
        WebResearch audited=new WebResearch((op,engine,host,ms,count,status,http,stages)->{
            attempts.add(String.join("/",op,engine,host,status,""+http,""+count));
            throw new IllegalStateException("observer offline");
        });
        String blocked=audited.read("https://private.local/page?session=private","private");
        check(attempts.equals(Collections.singletonList("read/PAGE//blocked/0/0"))
                &&!blocked.contains("private")&&!blocked.contains("https://"),"blocked page reveals no address, observer failures isolated");
        String noCards=WebResearch.failureNote("EN","example.org",12,"no_cards",200);
        String filtered=WebResearch.failureNote("EN","example.org",12,"filtered",200);
        String throttled=WebResearch.failureNote("EXA","example.org",12,"http",429);
        check(throttled.contains("429")&&throttled.contains("限流")&&!throttled.contains("无可用结果"),
                "service throttling does not imply an empty result set");
        check(!noCards.equals(filtered)&&filtered.contains("HTTP 200")&&filtered.contains("12 ms")
                &&filtered.contains("example.org"),"empty markup and discarded results remain distinguishable");
        check(!WebResearch.failureNote("PAGE","",110,"timeout",0).contains("HTTP")
                &&WebResearch.failureNote("PAGE","example.org",53,"http",403).contains("HTTP 403"),
                "a timeout before headers is distinct from an HTTP refusal");
        String old="<html lang=\"ja\"><title>旅人の手帳</title><p>王都の宿</p></html>";
        check(old.equals(WebResearch.decodePage("text/html",old.getBytes("windows-31j"))),"unlabelled legacy guide");
        check(old.equals(WebResearch.decodePage("text/html",old.getBytes(StandardCharsets.UTF_8))),"valid UTF-8 wins");
        String manual="<html lang=\"ja\">説明書の目次</html>";
        check(manual.equals(WebResearch.decodePage("text/html; charset=EUC-JP",manual.getBytes("EUC-JP"))),"declared encoding wins");
        String appendix=String.join("",Collections.nCopies(550,"<p>unrelated section</p>"));
        String chapter=appendix+"<h2>Stage ２０</h2><p>Time: 6am</p><p>Reward: raincoat</p>"+appendix;
        String reward=WebResearch.extract(chapter,"stage 20");
        check(reward.startsWith("\n命中行：Stage ２０")&&reward.indexOf("raincoat")<180&&reward.contains("raincoat"),
            "heading and neighboring facts survive reduction without mutating the source");
        String source="<script>bad text</script><table><tr><th>skill</th><th>chance %</th></tr>"
                +"<tr><td>blade</td><td>50</td></tr></table><table><tr><th>skill</th><th>cost</th></tr>"
                +String.join("",Collections.nCopies(400,"<tr><td>other</td><td>120</td></tr>"))
                +"<tr><td>blade</td><td>900</td></tr></table><script>bad text</script>";
        String extract=WebResearch.extract(source,"900");
        check(extract.indexOf("[skill | cost] blade | 900")<250,"match survives a short excerpt");
        String empty=WebResearch.extract(source,"unlisted blade");
        check(empty.contains("未找到连续原文")&&!empty.contains("unlisted"),"a failed lookup never echoes the query");
        check(extract.contains("[skill | cost] blade | 900")&&!extract.contains("chance")&&!extract.contains("bad text"),"window and table units");
        String table="<table><tr><th><div>item</div></th><th>price<br>coins</th></tr>"
                +"<tr><th scope='row'><p>green herb</p></th><td><div>15</div></td></tr>"
                +"<tr><td>blue herb</td><td>30</td></tr></table>tail";
        String prices=WebResearch.extract(table,"green herb");
        check(prices.contains("[item | price coins] green herb | 15")
                &&prices.contains("[item | price coins] blue herb | 30")&&prices.endsWith("tail"),"nested cell and row headers");
        String sparse=WebResearch.extract("<table><tr><td>boat</td><td>east</td><td>west</td><td>south</td><td>north</td></tr>"
                +"<tr><td>raft</td><td></td><td>&nbsp;</td><td>open</td><td></td></tr>"
                +"<tr><td>ferry</td><td>a|b</td><td>c</td><td>d</td></tr>"
                +"<tr><td>barge</td><td>day</td><td>night</td><td>off</td></tr></table>","raft");
        check(sparse.contains("#4=south")&&sparse.contains("#1=raft | #4=open")
                &&sparse.contains("ferry | a|b | c | d"),"keep sparse column indices without splitting literal pipes");
        check(sparse.contains("barge | day | night | off"),"dense data remains searchable by adjacent fields");
        String merged=WebResearch.extract("<table><thead><tr><th>route</th><th>mark</th><th colspan='2'>hours</th><th>fee</th></tr></thead>"
                +"<tbody><tr><td>west</td><td rowspan=2></td><td>6</td><td>9</td><td>50</td></tr>"
                +"<tr><td>east</td><td COLSPAN=\"2\">closed</td><td>20</td></tr>"
                +"<tr><td>south</td><td>blue</td><td></td><td>9</td><td>30</td></tr></tbody></table>","east");
        check(merged.contains("#3-4=hours | #5=fee")&&merged.contains("#1=east | #3-4=closed | #5=20")
                &&merged.contains("#1=south | #2=blue | #4=9 | #5=30"),"preserve sparse indices across spans and release them at row end");
        String cards="<a href=\"https://search.yahoo.co.jp/video/search?p=harbor\" class=\"sw-Card__space\"><h3>Harbor</h3></a>"
                +"<a href=\"https://media.example.org/tile\" class=\"sw-Card__space\"><h4>Harbor clip</h4></a>"
                +"<a href=\"https://wiki.example.org/map\" class=\"sw-Card__space\"><h3>Harbor map</h3></a>"
                +"<a href=\"https://guide.example.org/shop\" class=\"sw-Card__space\"><h3>Harbor store</h3>"
                +"<p class=\"sw-Card__summary\">Sells herbs</p></a>";
        String results=WebResearch.results(cards,WebResearch.Engine.JP,"harbor");
        check(results.contains("Harbor map\nhttps://wiki.example.org/map\n")
                &&results.contains("Harbor store\nhttps://guide.example.org/shop\nSells herbs")
                &&results.indexOf("Sells herbs")==results.lastIndexOf("Sells herbs")
                &&!results.contains("media.example.org")&&!results.contains("search.yahoo.co.jp"),"search card attribution");
        check(WebResearch.relevance("case book game wiki","unrelated video feed")==0,"irrelevant feed");
        check(WebResearch.relevance("rings dark duration","dark unrelated feed")==0,"single common word");
        check(WebResearch.relevance("ゲーム 攻略","ゲーム 攻略")>0,"Japanese results");
        check(WebResearch.relevance("River Story 动物园 门票","动物园门票 半价活动")==0,"unrelated mixed-language feed");
        String news="<a class='result-link' href='https://story.example.org/1'>RX4S 空港商店 買い物 特産品</a>"
                +"<a class='result-link' href='https://guide.example.org/2'>ＲＸ４ 空港商店</a>"
                +"<td class='result-snippet'>売り場案内</td>";
        String editions=WebResearch.results(news,WebResearch.Engine.LITE,"RX4 空港商店 買い物 特産品");
        check(editions.startsWith("ＲＸ４")&&editions.contains("RX4S")&&editions.contains("売り場案内")
                &&editions.indexOf("売り場案内")==editions.lastIndexOf("売り場案内"),"edition rank and card boundaries");
        String cut=WebResearch.results(news.replace("売り場案内","売り場案内...水曜日"),WebResearch.Engine.LITE,"RX4 空港商店");
        check(cut.contains("【有省略】売り場案内...水曜日"),"distinguish stitched search fragments");
        String large=String.join("",Collections.nCopies(1720,"x"));
        String links="";
        for(int i=0;i<4;i++)links+="<a class='result-link' href='https://guide.example.org/"+large+i+"'>harbor</a>";
        String grouped=WebResearch.results(links,WebResearch.Engine.LITE,"harbor");
        check(grouped.length()<4801&&grouped.endsWith(large+"1\n"),"never emit a prefix of a URL under budget");
        String mixed="<a class='result-link' href='http://local.invalid/'>harbor</a>"
                +"<a class='result-link' href='https://elsewhere.example.com/'>harbor</a>"
                +"<a class='result-link' href='https://guide.example.org/a'>unrelated</a>"+links;
        WebResearch.Stages stages=new WebResearch.Stages();
        String scoped="harbor site:example.org";
        ArrayList<String> picks=WebResearch.cards(mixed,WebResearch.Engine.LITE,scoped,stages);
        java.util.Map<String,Integer> totals=stages.counts();
        check(totals.get("parsed")==7&&totals.get("public")==6&&totals.get("site")==5&&totals.get("relevant")==4
                &&picks.size()==2&&String.join("\n\n",picks).equals(WebResearch.results(mixed,WebResearch.Engine.LITE,scoped)),
                "count extraction, public links, site, relevance and output limits separately without changing results");
        System.out.println("WebResearch offline checks passed.");
        if(args.length>0&&"--live".equals(args[0])){
            WebResearch live=new WebResearch((op,engine,host,ms,count,status,http,counts)->
                System.out.println(String.join("\t","attempt",op,engine,host,""+ms,""+count,status,""+http,""+counts)));
            for(String query:new String[]{"BG3 Wiki Bless","dark souls Lingering Dragoncrest Ring","FFT 侍 両手持ち JP","博德之门3 武僧 光耀 附伤 多少级"}){
                long start=System.nanoTime();
                String hits=live.search(query);
                String[] lines=hits.split("\n");
                String url=lines.length>2?lines[2]:"";
                report("search",query,WebResearch.publicUrl(url),start,url);
            }
            for(String[] sample:new String[][]{{"https://bg3.wiki/wiki/Bless","3 creatures"},
                    {"https://darksouls.wikidot.com/lingering-dragoncrest-ring","90 seconds"},
                    {"https://gcgx.games/fft/support_ability","両手持ち | 侍 | 900"}}){
                long start=System.nanoTime();
                String text=live.read(sample[0],sample[1]);
                report("read",sample[1],text.contains(sample[1]),start,sample[0]);
            }
        }
    }
}
