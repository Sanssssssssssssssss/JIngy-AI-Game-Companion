package cn.xiaojing.duo;

import java.net.InetAddress;
import java.net.URI;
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
        System.out.println("WebResearch offline checks passed.");
        if(args.length>0&&"--live".equals(args[0])){
            WebResearch live=new WebResearch();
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
