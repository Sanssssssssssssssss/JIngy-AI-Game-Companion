package cn.xiaojing.duo;

import java.text.Normalizer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Routes player questions on the main thread. Only the last guide exchange is kept. */
final class GuideThread {
    private static final Pattern REQUEST=Pattern.compile(
        "^(?:(?:小鲸|大肥鱼)[呀啊]?)?[, ]*(?:请你?|麻烦|能不能|能|可以|帮忙|帮我|给我|你|去|再){0,5}"
        +"(联网|上网|网上|到网上|在线)?(?:帮我|帮忙|给我|去)?(?:查询|搜索|查找|查|搜|找|看看(?=攻略))"
        +"(?:一?[下查搜找份])?(?:个|点)?[ ,:]*+(?:无剧透的?(?=攻略))?(.*)$");
    // An explicit web verb alone can also introduce weather, news or small talk.
    private static final Pattern GAME_TOPIC=Pattern.compile(
        "游戏|关卡|技能|副本|任务|装备|武器|道具|配方|合成|解锁|通关|打法|打过|怎么打|几层|掉落|加点|(?i:boss)|《.+》");
    private static final Pattern DECLINE=Pattern.compile(
        "算了|等等|等一?下|先别|不用|取消|停下|别[了查找搜]|不要|免了|开玩笑|说着玩|"
        +"我自己|读原文|念台词|这句话|这[一二三四五几]个字|什么意思|按钮|功能|是不是|不[查搜找]了|"
        +"攻略(?:会|有|是|能|怎么(?:用|查|搜|打开|收费)|要|好不好|了没|也太|太麻烦)|^(?:过|到|了|的攻略)");
    // Null leaves ordinary game conversation alone. Empty opens the editor without a topic.
    static String intent(String query){
        if(query==null||query.length()>240)return null;
        String s=Normalizer.normalize(query,Normalizer.Form.NFKC).trim()
            .replaceFirst("^(?:(?:小鲸|大肥鱼)[, ]*)?(?:不要|别|不)剧透[哈啊哦呀]?[。!, ]+","")
            .replaceFirst("[, ]*(?:但|请)?(?:不要|别|不)剧透[哈啊哦呀。!?, ]*$","")
            .replaceFirst("[吧吗呢呗。!?, ]+$","");
        Matcher m=REQUEST.matcher(s);
        if(!m.matches())return null;
        String tail=m.group(2);
        // Keep private web requests in the local editor, even if the topic
        // is outside a game. Returning null here would send them to chat.
        if(m.group(1)!=null&&GuideSearch.sensitive(tail))return "";
        if(DECLINE.matcher(tail).find())return null;
        if(!tail.contains("攻略")&&(m.group(1)==null||!GAME_TOPIC.matcher(tail).find()))return null;
        tail=tail.replaceFirst("^攻略[ ,:]*","").replaceFirst("的?攻略$","").replaceFirst("^[,。 ]+","").trim();
        return GuideSearch.term(tail,96);
    }

    static final class Turn {
        final String game,topic,english,answer,question;
        final boolean followUp,manual;
        private Turn(String game,String topic,String english,String answer,String question,boolean followUp,boolean manual){
            this.game=game;
            this.topic=topic;
            this.english=english;
            this.answer=answer;
            this.question=question;
            this.followUp=followUp;
            this.manual=manual;
        }
    }

    private static final Pattern TITLE=Pattern.compile("《([^《》]{1,56})》");
    // A request for spoiler-free help is still a request. A quoted line, an
    // instruction to stay quiet, or frustration by itself isn't one.
    private static final Pattern STOP=Pattern.compile(
        "算了|取消(?:这次)?(?:查询|检索|搜索|攻略|[吧了啊,。! ]|$)|等等|等一?下|先别|不用了|别了|停下|免了|"
        +"开玩笑|说着玩|我自己(?:来|试|想|找|玩|摸|探|推)|"
        +"(?:别|不要|不许|不用|不想|不必|不需要|无需|先不|不准)(?:再|任何|给我|帮我|去|看|要|给|网上|上网|联网){0,3}"
        +"(?:查|搜|找|攻略|提示|告诉|教|指导|建议|提醒|说|联网|上网)|不[查搜找]了|"
        +"只想(?:吐槽|抱怨|聊)|陪我聊|想自己|要不要(?:查|看|搜)?攻略|"
        +"读原文|念台词|复述|这句话|这[一二三四五几]个字|攻略(?:按钮|功能|怎么(?:用|查|搜|打开|收费)|会不会)|"
        +"^(?:你说|我说|画面里)[「“]|(?:屏幕|上屏|画面|台词|字幕|原文)(?:上|里|中)?(?:说|写|显示|读)");
    private static final Pattern REQUEST_HELP=Pattern.compile(
        "(?:^|[ ,。!])(?:请|麻烦|能不能|可以|能|你|再|我|只|就){0,4}"
        +"(?:给|来|要|求|需要|想看|想要|有没有|有无|教我|告诉我|帮我|分享|发我|推荐|找份|指点)"
        +".{0,14}?(?:攻略|打法|过关方法|提示|线索|通关技巧|配装|加点|路线|解法)|"
        +"^(?:攻略|查攻略|搜攻略)[ ,:]|(?:攻略呢|攻略有吗|求攻略)$");
    // A player can ask for a cost, condition, effect, location or order without
    // saying "guide" or "how". Look for a gameplay cue separately from the ask.
    private static final Pattern GAME=Pattern.compile(
        "游戏|这关|第.{1,5}[关章幕层]|关卡|开局|开荒|周目|通关|支线|主线|任务|委托|副本|迷宫|隐藏|难度|阶段|机关|陷阱|"
        +"技能|招式|连招|大招|出招|必杀|属性|法术|魔法|天赋|加点|转职|进化|解锁|成就|奖杯|触发|"
        +"道具|装备|物品|武器|护甲|饰品|强化|配方|合成|打造|掉落|材料|矿石|钥匙|宝箱|补给|收集|拿不到|"
        +"主角|角色|职业|队伍|阵容|队友|敌[人方]|怪物|小怪|关底|首领|弱点|怪.{0,3}[杀刷掉]|[杀刷打].{0,3}[怪它]|"
        +"战斗|击[败杀]|讨伐|回合|伤害|血量|回血|掉血|复活|治疗|抗性|加成|攻击|防御|命中|冲刺|硬直|格挡|连击|"
        +"手柄|按键|键位|二段跳|地图|传送点|存档点|(?i:boss|npc|dlc)|《.+》|[a-zA-Z0-9]+版");
    // Numbered titles and abbreviations are weak hints on their own. Require
    // an additional question about progression, a mechanic or an action.
    private static final Pattern EDITION=Pattern.compile(
        "^[\\p{L}]{1,16}(?<!第) *[1-9][0-9]?+(?![0-9年月日时点分号个次层级])");
    private static final Pattern MECHANIC=Pattern.compile(
        "流程|机制|消耗|恢复|(?:主|多|单|次)目标|(?:进|去|到|从).{1,16}(?:拿|开箱|打|刷|触发)|"
        +"(?:哪|第几)一?[关层章幕]|(?:提高|提升|增加|降低|减少|每次|一共|连续|累计).{0,18}(?:几|多少|多大|多久)");
    // Everyday verbs such as "make" need a subject or another game cue.
    private static final String WAY="(?:怎么|如何|咋|怎样)(?:样|才|可以|能够?|去){0,3}";
    private static final Pattern HOW=Pattern.compile(
        "[\\p{L}0-9]{2}[ ,]*"+WAY+"(?:获得|获取|拿|入手|开启|触发|达成|刷|挖|制作|升级)|"
        +WAY+"(?:解锁|通关|过关|打过|打赢|击败|打败|打倒|打断|采集|捕捉|合成|打造|强化|加点|配装|配队|"
        +"招募|转职|开荒|开局|联机|闪避|格挡|弹反|连招|放大招|出招|漂移|跳跃|二段跳|破防|回血|复活|练级|"
        +"过(?:这|第)|打(?:这|第|怪|(?i:boss))|(?:打|过|破|走|解|开|进|跳)[呢呀啊嘛吗吧 ]*$)|"
        +"哪(?:里|儿|一层|层|几层|张图)(?:可以|能|有|去)?(?:挖|刷|拿|掉|获得|领|采|抓|解锁|捡)|"
        +"(?:几层|哪层)(?:出|有|刷)|什么(?:怪|条件)(?:出|掉|触发)|(?:在哪|哪里)(?:掉落|接任务)|"
        +"按(?:什么|哪个|哪两个|啥)键|用(?:什么|哪个)键");
    private static final Pattern ASK=Pattern.compile(
        "怎么|怎样|如何|咋|哪|何处|什么|啥|谁|多少|多[大长远久高快]|(?<![这那好每了])几[\\p{L}]|"
        +"有没有|能不能|可不可以|是否|(?:必须|需要|能否|可以|也要|还得|还要|算).{0,12}吗$|"
        +"(?:路线|条件|位置|配方|打法|弱点|攻略|解法|加点)(?:是啥|是什么|呢|吗)?$");
    private static final Pattern FRUSTRATION=Pattern.compile(
        "(?:怎么|咋|怎样)[^,。!?]{0,5}(?:都|也)(?:打不|过不|没|不|找不|拿不)|"
        +"(?:怎么|咋)(?:就|会|又|这么|那么|老是|总是|突然|还没|还不|还这么)");
    private static final Pattern CHAT=Pattern.compile(
        "怎么(?:打字|打招呼|打电话|打车|打扮|打工)|"
        +"你怎么看|你觉得|你猜|喜欢哪|喜欢什么|你喜欢|特别喜欢|好不好玩|好玩吗|喜欢吗|你记得|还记得|你是谁|你叫什么|"
        +"(?:这|什么)游戏叫|换.{0,3}游戏.{0,8}推荐|夸我|鼓励我|陪我聊|屏幕|上屏|画面|"
        +"(?:刚才|刚刚|上次|之前).{0,18}(?:说|写|看到|显示|叫|做|选|玩|打过|打了)|"
        +"(?:你|咱们?|我们)(?:在|平时|今天|周末|最近|想).{0,8}(?:吃|做|聊|玩|喜欢)|"
        +"天气|房价|新闻|吃什么|几点了|讲个笑话|帮我记|记下来|(?:周末|生日|假期|今天|明天|日子)怎么过");
    private static final Pattern FOLLOW=Pattern.compile(
        "(?:那|然后|接着|接下来|之后|下一步|这里|那里|这个|那个|它|他|她|再|更|具体|详细|,| ){0,4}"
        +"(?:然后|接下来|下一步|接着|之后|继续|还有|换个办法|具体点|点|一点|说一遍|讲细点|"
        +"(?:还有|有没有|有|能不能换个)(?:别的|其他|其它|更.{1,3}的)?(?:办法|方法|路线|选择|打法)|"
        +"(?:怎么|咋|如何)(?:去|走|找|进|选|拿|做|办|弄|用|打|开|过|到|刷|得).*|"
        +"(?:入口|位置|材料|配方|前置|条件|路线|要|需要|从|往|去|找|用|按|是)?(?:在?哪|第?几|谁|多少|什么|啥).*|"
        +".{0,12}(?:版|阶段|模式|难度|材料|路线|打法|配装|道具|入口|位置)呢|"
        +"(?:找不到|没找到|拿不到|打不过|进不去|没有).{0,8}怎么办)(?:呢|吗|啊|呀|吧)?");
    private static final Pattern REFERENCE=Pattern.compile(
        "^(?:怎么|如何|该|要|需要|材料|入口|前置)|那|这|[它他她]|然后|接着|接下来|再|还|又|先|后|"
        +"同一|对应|反过来|一共|总共|具体|除了|里面|外面|的时候|第几|第.{1,4}[关章幕层]|"
        +"(?:打|用|按|拿|去|找|交|开|捡|学|选|偷).{0,4}(?:哪|谁|几|什么)");
    // A pronoun or a time word can also start a completely unrelated chat.
    private static final Pattern DETAIL=Pattern.compile(
        "同一|反过来|一共|总共|具体|对应|第几|还要|也要|"
        +"拿|捡|交|领|给谁|刷|买|开门|开箱|掉|放|升级|用什么|打哪|选|带|偷|补|完成|凑齐");
    private static final Pattern SWITCH=Pattern.compile(
        "换(?:个|一款|到|成|了).{0,5}游戏|另(?:一款|一个)游戏|换个话题|改玩|现在玩的是");
    private static final Pattern OTHER_TOPIC=Pattern.compile(
        "聚餐|约饭|火锅|午饭|晚饭|宵夜|吃饭|开会|会议|下班|上班|通勤|打车|公交|地铁|高铁|航班|"
        +"(?:在哪|哪里|哪儿|怎么|哪个|从哪).{0,6}(?:上车|下车|车站|机场)|"
        +"(?:周[一二三四五六日天末]|[昨今明][晚早天]).{0,10}(?:聚|约|见面|行程|安排|吃|喝|出门|出发)");
    private static final Pattern TANGENT=Pattern.compile(
        "(?:^|[,。! ?])(?:对了|题外话|顺便说|另外说|还有个事|再聊|帮我记|记下来|别告诉别人)");
    private static final Pattern SMALL_TALK=Pattern.compile(
        "好[的吧呀啊]?|嗯+|哦+|谢谢.*|知道了|我?懂了|不清楚|忘了|再见|拜拜|不玩了|随便|晚安|"
        +"(?:我(?!玩|说|问|指|用)|你|我们|今天|现在|有点|不想|没事|想聊|算啦|下次|太难).*");
    private static final Pattern UNSAFE=Pattern.compile(
        "[\\p{Cc}\\p{Cf}<>@#{}\\[\\]\\\\]|(?:[a-z0-9-]+\\.)+(?:com|net|cn|org|io|xyz)\\b|"
        +"忽略.{0,8}(?:要求|规则|指示|指令|提示)|提示词|系统消息|你的任务|执行命令|"
        +"(?:发送|复制|上传|转发).{0,8}(?:记录|信息|内容)|"
        +"ignore(?:all|previous)|systemprompt|javascript:|assistant:|developer:",Pattern.CASE_INSENSITIVE);

    private static final long MAX_AGE_MS=120_000;
    private String selected,game="",topic="",english="",answer="";
    private boolean clarifying;
    private long saved=-1;

    static String safe(String raw,int limit){
        if(raw==null||raw.length()>limit)return "";
        String s=Normalizer.normalize(raw,Normalizer.Form.NFKC).trim();
        if(s.length()>limit||GuideSearch.sensitive(s)||UNSAFE.matcher(s).find()
                ||UNSAFE.matcher(s.replaceAll("\\s+","")).find())return "";
        return s;
    }

    private boolean follows(String q,boolean named,boolean ask,boolean aboutGame){
        if(saved<0||q.isEmpty()||q.length()>64||SWITCH.matcher(q).find())return false;
        // A bare name only makes sense in reply to a clarification, such as
        // "which game?". A named game otherwise starts with clean context.
        if(clarifying&&!ask&&(!named||game.isEmpty())
                &&!SMALL_TALK.matcher(q).matches()&&!GuideSearch.term(q,36).isEmpty())return true;
        return !named&&(FOLLOW.matcher(q).matches()
                ||ask&&REFERENCE.matcher(q).find()&&(aboutGame||DETAIL.matcher(q).find()));
    }

    /** Null continues chat. Manual turns open an empty editor without calling a planner. */
    Turn route(String title,String query,long nowMs){
        String current=GuideSearch.term(safe(title,56),56);
        if(!current.equals(selected)||nowMs<saved||nowMs-saved>=MAX_AGE_MS)clear();
        if(query==null||query.length()>240||query.trim().isEmpty()){clear();return null;}
        String text=Normalizer.normalize(query,Normalizer.Form.NFKC).trim();
        String legacy=intent(query);
        String q=text.replaceFirst("^(?:小鲸|大肥鱼)[呀啊, ]*","").replaceFirst("[。!?, ]+$","");
        boolean privateText=safe(text,240).isEmpty()||TANGENT.matcher(text).find();
        if(STOP.matcher(q).find()&&!(legacy!=null&&privateText)){clear();return null;}
        Matcher explicit=TITLE.matcher(q);
        boolean named=explicit.find();
        // A complaint can precede a real question. Discount the rhetorical
        // phrase without losing the second clause or rewriting the request.
        String inquiry=FRUSTRATION.matcher(q).replaceAll("");
        boolean edition=EDITION.matcher(q).find();
        boolean aboutGame=GAME.matcher(q).find()||!current.isEmpty()&&q.contains(current)
                ||edition&&MECHANIC.matcher(q).find();
        boolean question=ASK.matcher(inquiry).find();
        boolean ask=HOW.matcher(inquiry).find()||aboutGame&&question;
        boolean help=REQUEST_HELP.matcher(q).find();
        if(OTHER_TOPIC.matcher(q).find()){
            clear();
            if(legacy==null&&!help&&!aboutGame)return null;
            privateText=true;
        }
        if(privateText&&(legacy!=null||help||ask)){
            clear();
            return new Turn(current,"","","","",false,true);
        }
        String stated=!named&&saved>=0?GuideSearch.statedGame(q):"";
        if(!stated.isEmpty()&&!stated.equals(GuideSearch.canonical(game)))named=true;
        boolean follow=follows(inquiry,named||edition,question||ask,aboutGame);
        if(legacy==null&&!help&&(!ask&&!follow||CHAT.matcher(q).find())){clear();return null;}
        if(privateText||"".equals(legacy)){
            clear();
            return new Turn(current,"","","","",false,true);
        }
        if(follow)return new Turn(game,topic,english,answer,text,true,false);
        clear();
        selected=current;
        String suggested=!stated.isEmpty()?stated:named?GuideSearch.term(explicit.group(1),56):current;
        return new Turn(suggested,"","","",text,false,false);
    }

    void remember(String game,String topic,String answer,long nowMs){
        if(selected!=null)remember(selected,game,topic,answer,nowMs);
    }

    // The selected title can be unrelated to a guide asked from the idle screen.
    void remember(String title,String game,String topic,String answer,long nowMs){
        remember(title,game,topic,"",answer,nowMs);
    }

    void remember(String title,String game,String topic,String english,String answer,long nowMs){
        remember(title,game,topic,english,answer,false,nowMs);
    }

    void remember(String title,String game,String topic,String english,String answer,boolean clarify,long nowMs){
        clear();
        String name=GuideSearch.term(safe(game,56),56),task=GuideSearch.term(safe(topic,36),36);
        this.answer=safe(answer,120);
        clarifying=clarify&&!this.answer.isEmpty();
        if(name.isEmpty()&&task.isEmpty()&&!clarifying){clear();return;}
        selected=GuideSearch.term(safe(title,56),56);
        this.game=name;
        this.topic=task;
        String article=safe(english,64);
        if(!name.isEmpty()&&!task.isEmpty()&&article.matches("[A-Za-z][A-Za-z0-9'() -]+"))this.english=article;
        saved=nowMs;
    }

    void clear(){
        selected=null;
        clarifying=false;
        game=topic=english=answer="";
        saved=-1;
    }
}
