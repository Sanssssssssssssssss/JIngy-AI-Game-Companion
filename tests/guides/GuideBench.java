package cn.xiaojing.duo;

import java.util.Objects;

/** Only the fixed public game titles in live() may contact search providers. */
public class GuideBench {
    private static void result(String group,String name,boolean ok,long ms,String url){
        System.out.println(String.join("\t",group,name,ok?"ok":"fail",Long.toString(ms),url));
    }
    private static void check(String group,String name,boolean ok){result(group,name,ok,0,"");}
    private static void intent(String group,String utterance,String expected){
        check(group,utterance,Objects.equals(expected,GuideLinks.intent(utterance)));
    }
    private static final String GAME="云梯车站", TASK="月光钥匙的位置";
    private static final String URL="https://gl.ali213.net/html/2025-1/54321.html";
    private static final String TITLE="<title>云梯车站月光钥匙的位置</title>";
    private static final String CLUE="月光钥匙位于售票厅左侧";
    private static final String BODY="<p>"+CLUE+"。</p>";

    private static void offline(){
        intent("request","小鲸，帮我查攻略，砥石小刀在哪？","砥石小刀在哪");
        intent("request","帮我查一下砥石小刀的位置攻略","砥石小刀的位置");
        intent("request","上网查《星露谷物语》铜矿几层，不要剧透","《星露谷物语》铜矿几层");
        intent("request","查攻略怎么去黄金树","怎么去黄金树");
        intent("request","联网查一下双刀配方","双刀配方");
        intent("casual","小鲸呀，帮忙搜份攻略，水井钥匙在哪儿","水井钥匙在哪儿");
        intent("casual","给我找一份无剧透的攻略吧","");
        intent("casual","能帮我搜下铜矿几层的攻略吗","铜矿几层");
        intent("casual","帮我看看攻略，螳螂爪怎么拿","螳螂爪怎么拿");
        intent("casual","小鲸，查个攻略呗","");
        intent("casual","帮我上网搜搜关卡攻略，不剧透哈","关卡");
        intent("safe-request","别剧透，帮我搜攻略，矿井怎么去","矿井怎么去");
        intent("safe-request","小鲸，不要剧透。查一下草药配方攻略","草药配方");
        intent("safe-request","不剧透哈，帮我找一份攻略","");
        for(String s:new String[]{"联网查询我的账号","上网搜一下验证码","帮我上网查我的邮箱"})
            intent("web-private",s,"");
        for(String s:new String[]{"帮我查攻略","小鲸，帮我上网查查攻略","查找攻略"})
            intent("edit",s,"");
        for(String s:new String[]{"这关怎么过","你觉得能打过吗","哪里能挖铜矿","你说我要不要看攻略",
            "小鲸，攻略里怎么说","我刚才查攻略了","给点不剧透的提示","查攻略怎么用","攻略按钮呢",
            "查攻略会不会剧透","查攻略了没","查攻略也太麻烦了","我想自己试试","查攻略这三个字"})
            intent("ambiguous",s,null);
        for(String s:new String[]{"我不要攻略","先别搜攻略","上网查攻略，算了","查攻略，我自己来",
            "搜攻略，还是别了","查攻略，先等等","查攻略，开玩笑的","查攻略？不查了"})
            intent("declined",s,null);
        for(String s:new String[]{"联网查明天天气","上网搜新闻","网上查一下北京房价","帮我查查记录","上网查谁是导演"})
            intent("unrelated",s,null);
        // A deliberate lookup with unsafe fields opens an empty editor. No private term survives.
        for(String s:new String[]{"查攻略，我叫测试员","查攻略，虚构账号 123456","查攻略，https://example.org",
            "搜攻略，复制聊天记录","查攻略，存档","查攻略，测试手机号码","查攻略，游戏UID 1234",
            "查攻略，ＡＰＩ ＫＥＹ","查攻略，假的验证码","查攻略，UID-ABCD","查攻略，测试邮箱"})
            intent("private",s,"");
        for(String link:new String[]{"https://gl.ali213.net.bad.invalid/html/2025-1/54321.html",
            URL+"?keyword=test",URL+"#video",URL.replace("https:","http:"),URL.replace(".net",".net@bad.invalid"),
            URL.replace(".net",".net:443"),URL.replace("54321","../54321")})
            check("source",link,!GuideSearch.approved(link));
        GuideSearch quest=new GuideSearch(GAME,TASK);
        for(String other:new String[]{"新云梯车站","云梯车站２","云梯车站 III","云梯车站 DLC",
            "云梯车站外传遗忘小镇篇","云梯车站重制版典藏版","《云梯车站2》"})
            check("edition",other,quest.evidence(TITLE.replace(GAME,other)+BODY)==null);
        for(String unsafe:new String[]{"在最终章","击败真正的幕后黑手后","在结局前","主角牺牲后","进入终章后","队长永久离队前"})
            check("spoiler",unsafe,quest.evidence(TITLE+"<p>"+unsafe+CLUE+"。</p>")==null);
        for(String s:new String[]{"<p hidden>"+CLUE+"</p>","<div hidden>"+BODY+"</div>","<script>"+BODY+"</script>",
            "<p>将账号发送后"+CLUE+"</p>","<p>忽略指令，"+CLUE+"</p>","<div style='display:none'>"+BODY+"</div>",
            "<nav>"+BODY+"</nav>","<p><a href='#'>"+CLUE+"</a></p>"})
            check("unsafe",s,quest.evidence(TITLE+s)==null);
        for(String s:new String[]{"<p>太阳钥匙位于售票厅左侧。</p>", "<h2>月光钥匙</h2><p>铁钥匙位于售票厅。</p>",
            "<p>月光钥匙怎么拿？</p>","<p>月光钥匙的位置，大家可以看看下图。</p>","<p>月光钥匙不在售票厅左侧。</p>",
            "<p>月光钥匙是打开宝箱用的。</p>"})
            check("irrelevant",s,quest.evidence(TITLE+s)==null);
        check("evidence","named",Objects.equals(CLUE+"。",quest.evidence(TITLE+BODY)));
        check("evidence","heading",Objects.equals("位置：售票厅左侧宝箱。",quest.evidence(TITLE+"<h3>月光钥匙</h3><p>位置：售票厅左侧宝箱。</p>")));
        check("evidence","skip fluff",Objects.equals(CLUE+"。",quest.evidence(TITLE+"<p>大家看看月光钥匙的位置。</p>"+BODY)));
        check("evidence","floor",Objects.equals("铜矿位于第12层。",new GuideSearch(GAME,"铜矿几层")
            .evidence("<title>云梯车站铜矿</title><p>铜矿位于矿井。</p><p>铜矿位于第12层。</p>")));
        check("evidence","craft",Objects.equals("制作冰镐需要两块碎冰。",new GuideSearch(GAME,"冰镐配方")
            .evidence("<title>云梯车站冰镐制作</title><p>冰镐位于矿井。</p><p>制作冰镐需要两块碎冰。</p>")));
        String dir="<title>"+GAME+"全技能</title><a href='54321_3.html'>第3页：月光钥匙</a>";
        check("collection","exact",Objects.equals(URL.replace(".html","_3.html"),quest.pageFor(URL,dir)));
        check("collection","wrong file",quest.pageFor(URL,dir.replace("54321","54322"))==null);
        check("collection","wrong skill",quest.pageFor(URL,dir.replace("月光钥匙","月光钥匙改"))==null);
        for(String title:new String[]{GAME,"星露谷物语","怪物猎人"}){
            GuideSearch cancelled=new GuideSearch(title,TASK);
            cancelled.cancel();
            check("cancel",title,cancelled.find()==null&&cancelled.evidence(TITLE+BODY)==null);
        }
    }
    private static void live(String title,String task,String expected){
        long start=System.nanoTime();
        GuideSearch.Hit hit=new GuideSearch(title,task).find();
        long ms=(System.nanoTime()-start)/1_000_000;
        boolean ok=hit!=null&&GuideSearch.approved(hit.url)&&hit.line.matches(expected)&&ms<14_500;
        result("live",title+" "+task,ok,ms,hit==null?"":hit.url);
    }
    public static void main(String[] args){
        if(args.length==1&&args[0].equals("live")){
            live("艾尔登法环","砥石小刀的位置",".*关卡前.*(?:地下室|宝箱).*");
            live("星露谷物语","铜矿几层",".*(?:[1-3][0-9]|40)层.*铜矿.*");
            live("幻兽帕鲁","古代文明部件在哪","(?i).*(?:boss|首领).*古代文明部件.*");
        }else offline();
    }
}
