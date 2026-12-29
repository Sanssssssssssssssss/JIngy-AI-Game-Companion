package cn.xiaojing.duo;

import java.text.Normalizer;
import java.util.List;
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
    // A player may describe an enemy pausing or checking things separately.
    // Preserve imperatives such as “停下来” and “这部分别查”.
    private static final String HALT="(?:(?:^|[ ,。!?请先你])停下|停下(?!来[一-鿿]))";
    private static final String DONT="(?:(?<!分)别|(?<=部分)别)";
    private static final Pattern DECLINE=Pattern.compile(
        "算了|等等|等一?下|先别|不用|取消|"+HALT+"|"+DONT+"[了查找搜]|不要|免了|开玩笑|说着玩|"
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
        final String game,topic,english,answer,question,unresolved;
        final boolean followUp,manual;
        final Pages pages;
        private Turn(String game,String topic,String english,String answer,String question,boolean followUp,boolean manual,Pages pages,String unresolved){
            this.game=game;
            this.topic=topic;
            this.english=english;
            this.answer=answer;
            this.question=question;
            this.followUp=followUp;
            this.manual=manual;
            this.pages=pages;
            this.unresolved=unresolved;
        }
    }

    // Only freshly fetched public passages can survive to the next question.
    static final class Pages {
        final String subject,english;
        final List<GuideSearch.Hit> hits;
        final long saved;
        final boolean verified;
        private Pages(String subject,String english,List<GuideSearch.Hit> hits,long saved,boolean verified){
            this.subject=subject;
            this.english=english;
            this.hits=hits;
            this.saved=saved;
            this.verified=verified;
        }
        boolean current(long now){return now>=saved&&now-saved<MAX_AGE_MS;}
    }

    private static final Pattern TITLE=Pattern.compile("《([^《》]{1,56})》");
    // A request for spoiler-free help is still a request. A quoted line, an
    // instruction to stay quiet, or frustration by itself isn't one.
    private static final Pattern STOP=Pattern.compile(
        "算了|取消(?:这次)?(?:查询|检索|搜索|攻略|[吧了啊,。! ]|$)|等等|等一?下|先别|不用了|别了|"+HALT+"|免了|"
        +"开玩笑|说着玩|我自己(?:来|试|想|找|玩|摸|探|推)|"
        +"(?:"+DONT+"|不要|不许|不用|不想|不必|不需要|无需|先不|不准)(?:再|任何|给我|帮我|去|看|要|给|网上|上网|联网){0,3}"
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
    private static final String[] GAME_WORDS=(
        "游戏 这关 关卡 开局 开荒 周目 支线 主线 任务 委托 副本 迷宫 隐藏 难度 阶段 机关 陷阱 "
        +"招式 连招 大招 出招 必杀 法术 魔法 天赋 转职 进化 成就 奖杯 "
        +"物品 武器 护甲 饰品 强化 配方 合成 打造 材料 矿石 钥匙 宝箱 补给 收集 拿不到 "
        +"主角 角色 队伍 阵容 队友 怪物 小怪 关底 首领 战斗 讨伐 回合 血量 回血 掉血 "
        +"复活 治疗 抗性 防御 命中 冲刺 硬直 格挡 连击 手柄 按键 键位 二段跳 地图 传送点 存档点 "
        +"机制 冷却 数值 奖励 掉的 捡到 持有 解开 装上 地点 位置 部位 开关 状态 模式 选项 "
        +"目标 版本 经验 等级 概率 想刷 打完 选择 哪一章 怎么才能 法师 骑士 头目 副手 暴击 重击 扣血").split(" ");
    private static final Pattern GAME=Pattern.compile(
        "第.{1,5}[关章幕层]|敌[人方]|怪.{0,3}[杀刷掉]|[杀刷打].{0,3}[怪它]|击[败杀]|(?i:boss|npc|dlc)|[a-zA-Z0-9]+版");
    // A numeral followed by 的 is usually a quantity, except in a known series.
    private static final Pattern SPOKEN_EDITION=Pattern.compile("^([一-鿿]{1,6}?)(?:[一二三四五六七八九]|[1-9](?=的))");
    private static boolean spokenEdition(String q){
        Matcher m=SPOKEN_EDITION.matcher(q);
        if(!m.find())return false;
        // Sibling releases can confirm the series, never the requested version.
        for(int n=1;n<=9;n++)if(!GuideSearch.statedGame(m.group(1)+n).isEmpty())return true;
        return false;
    }
    private static final Pattern EDITION=Pattern.compile(
        "^(?:[一-鿿]{2,8}[A-Z]{2,4}|[\\p{L}]{1,16}(?<!第) *[1-9][0-9]?+(?![0-9年月日时点分号个次层级的变降血]))");
    // Only reinterpret the exact edition candidate. A cost or duration later
    // in the question must never hide a new title at the beginning.
    private static final Pattern STAT=Pattern.compile(
        "(?:多少|几[点格个]|[加扣吸耗回满]|恢复|提升|减半|减少)(?:[A-Z]P|EXP?)$|的NPC$|"
        +"(?:力量|敏捷|体质|智力|感知|魅力|属性|骰面|点数)(?:[为是]|只有|剩下)?[0-9]+$");
    private static final Pattern UNIT=Pattern.compile("[dD][0-9]+|秒(?!杀)|回合(?!制)|章(?!节)|格|轮|%");
    private static boolean gameValue(String text,int end){
        if(end<text.length()&&Character.isDigit(text.charAt(end)))return false;
        return STAT.matcher(text.substring(0,end)).find()
            ||Character.isDigit(text.charAt(end-1))&&UNIT.matcher(text).region(end,text.length()).lookingAt();
    }
    // Everyday verbs such as "make" need a subject or another game cue.
    private static final String WAY="(?:怎么|如何|咋|怎样)(?:样|才|可以|能够?|去){0,3}";
    private static final Pattern HOW=Pattern.compile(
        "[\\p{L}0-9]{2}[ ,]*"+WAY+"(?:获得|获取|拿|入手|开启|触发|达成|刷|挖|制作|升级)|"
        +WAY+"(?:解锁|通关|过关|打过|打赢|击败|打败|打倒|打断|采集|捕捉|合成|打造|强化|加点|配装|配队|"
        +"招募|转职|开荒|开局|联机|闪避|格挡|弹反|连招|放大招|出招|漂移|跳跃|二段跳|破防|回血|复活|练级|"
        +"过(?:这|第)|打(?:这|第|怪|(?i:boss))|(?:打|过|破|走|解|开|进|跳)(?=[呢呀啊嘛吗吧 ,]|$))|"
        +"哪(?:里|儿|一层|层|几层|张图)(?:可以|能|有|去)?(?:挖|刷|拿|掉|获得|领|采|抓|解锁|捡)|"
        +"(?:几层|哪层)(?:出|有|刷)|什么(?:怪|条件)(?:出|掉|触发)|(?:在哪|哪里)(?:掉落|接任务)|"
        +"按(?:什么|哪个|哪两个|啥)键|用(?:什么|哪个)键");
    private static final Pattern ASK=Pattern.compile(
        "怎么|怎样|如何|咋|哪|何处|什么|啥|谁|多少|多[大长远久高快]|(?<![这那好每了])几[\\p{L}]|[之到是成]几$|"
        +"有没有|能不能|可不可以|是否|(?:必须|需要|能否|可以|还能|也要|还得|还要|算).{0,12}吗$|"
        +"(?:路线|条件|位置|配方|打法|弱点|攻略|解法|加点)(?:是啥|是什么|呢|吗)?$");
    private static final Pattern FRUSTRATION=Pattern.compile(
        "(?:怎么|咋|怎样)[^,。!?]{0,5}(?:都|也)(?:打不|过不|没|不|找不|拿不)|"
        +"(?:怎么|咋)(?:就|会|又|这么|那么|老是|总是|突然|还没|还不|还这么)");
    // A request for play advice needs a different response from a reaction,
    // an invitation to role-play, or a request to recall a scene.
    private static final String[] COMPANY=(
        "弹幕 字幕 评论 热评 画外音 原话 镜头 笑点 演出 画面 上屏 屏幕 视频 电影 台词 对白 帮我念 重看 上一集 这一幕 片里 剧情怎么 剧情是 啥意思 什么意思 什么梗 结局是什么 "
        +"刚才 刚刚 上次 昨天 还记得 我记得 我知道 我已经知道 我来告诉 我跟你说 我教你 我发现 猜猜 猜怎么 "
        +"喜欢 好玩 值得买 工作室 哪年 换游戏 推荐游戏 游戏推荐 夸我 鼓励我 陪我 咱 "
        +"新闻 房价 笑话 几点了 周末 下周 帮我记 记下来 打电话 打字 打招呼 打车 打扮").split(" ");
    // A named game and a mechanic can distinguish a practical question from small talk.
    private static final String[] AMBIGUOUS="这段 什么关系 天气 生日 打工 想玩".split(" ");
    private static final String[] MECHANIC=(
        "技能 职业 攻击 装备 伤害 道具 充能 属性 解锁 消耗 触发 加成 加点 弱点 掉落 入口 通关").split(" ");
    // With an active thread, an operation, direction or quantity can identify
    // a follow-up without repeating the object or the game.
    private static final String[] DETAIL=(
        "恢复 流程 找谁 找什么 需要 才能 房间 附近 怎么选 用什么 第几 还要 还缺 然后 之后 以后 接下来 接着 "
        +"对应 反过来 同样 优先 什么怪 哪 多少 几次 几秒 多久 多远 多大 拿到 叫啥 叫什 怎么才 有什么 "
        +"生命 方法 方向 旁边 怎样 效果 是什么 交给谁 选谁 换什么 能拿什么 能学什么").split(" ");
    private static final Pattern QUANTITY=Pattern.compile("几[星层级回枚秒种次件格只环张发]|[之到是成]几$|(?:升|加|降|减|回|花|提到)几点");
    // A player often quotes a fragment of the last answer and asks for a
    // number or a participant. A generic question alone is not a reference.
    private static final Pattern DETAIL_QUERY=Pattern.compile("谁|几[一-鿿]|多少|哪[个种位只]|什么");
    private static final Pattern FRAGMENT=Pattern.compile("(?=([一-鿿]{2}))");
    private static final Pattern CHANGE=Pattern.compile("(?:升|降|加|减|涨|提高|减少)几[个点]");
    private static boolean repeatsDetail(String question,String context){
        if(context.isEmpty()||!DETAIL_QUERY.matcher(question).find())return false;
        Matcher m=FRAGMENT.matcher(DETAIL_QUERY.matcher(question).replaceAll(" "));
        String first=null;
        while(m.find()){
            String word=m.group(1);
            if(!context.contains(word))continue;
            if(first==null)first=word;
            else if(!word.equals(first))return true;
        }
        return first!=null&&CHANGE.matcher(question).find();
    }
    private static boolean contains(String text,String[] words){
        for(String word:words)if(text.contains(word))return true;
        return false;
    }
    private static final Pattern PERSONAL=Pattern.compile(
        "为什么(?:又|总|这么|.{0,6}(?:这样|这么做|背叛))|想出来的|累了|怎么着|怎么样$|(?:咋|怎么)(?:每|老|还|哪|哭)|"
        +"(?:主角|角色|NPC)(?:是谁|说了什么|叫啥|叫什么名字)|天没玩|你(?!帮我|能否|能不能|能帮|能告诉|可以|知道(?!我)|说说|告诉我|教我)");
    private static final Pattern FOLLOW=Pattern.compile(
        "(?:那|然后|接着|接下来|之后|下一步|这里|那里|这个|那个|它|他|她|再|更|具体|详细|,| ){0,4}"
        +"(?:然后|接下来|下一步|接着|之后|继续|还有|换个办法|具体点|点|一点|说一遍|讲细点|"
        +"(?:还有|有没有|有|能不能换个)(?:别的|其他|其它|更.{1,3}的)?(?:办法|方法|路线|选择|打法)|"
        +"(?:怎么|咋|如何)(?:去|走|找|进|选|拿|做|办|弄|用|打|开|过|到|刷|得)|"
        +"(?:入口|位置|材料|配方|前置|条件|路线|要|需要|从|往|去|找|用|按|是)?(?:在?哪儿?|第?几|谁|多少|什么|啥)|"
        +".{0,12}(?:版|阶段|模式|难度|材料|路线|打法|配装|道具|入口|位置)呢|"
        +"(?:找不到|没找到|拿不到|打不过|进不去|没有).{0,8}怎么办)(?:呢|吗|啊|呀|吧)?");
    private static final Pattern SWITCH=Pattern.compile(
        "换(?:个|一款|到|成|了).{0,5}游戏|另(?:一款|一个)游戏|换个话题|改玩|现在玩的是");
    private static final Pattern CORRECTION=Pattern.compile(
        "撤回|作废|取消了|不对|不是|说错|搞错|弄错|问错|答错|理解错|我指的?是|重新问|换个问题|另一个问题");
    private static final Pattern VERSION=Pattern.compile(
        "(?i)版|重制|重置|复刻|移植|前作|续作|初代|第.{1,3}代|资料片|本体|掌机|手机|主机|安卓|补丁|[0-9]+\\.[0-9]+|"
        +"(?<![a-z])(?:GBA|PSP|PS[1-5]|PC|Switch|Steam|Xbox|Android|iOS|DLC|remake|remaster|edition|version)");
    static boolean versioned(String text){return VERSION.matcher(text).find();}
    private static final Pattern OTHER_TOPIC=Pattern.compile(
        "聚餐|约饭|火锅|午饭|晚饭|宵夜|吃饭|开会|会议|下班|上班|通勤|打车|公交|地铁|高铁|航班|"
        +"(?:在哪|哪里|哪儿|怎么|哪个|从哪|哪趟).{0,6}(?:上车|下车|车站|机场|车)|"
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
    private String selected,game="",topic="",english="",answer="",unresolved="";
    private boolean clarifying;
    private long saved=-1;
    private Pages pages;

    static String safe(String raw,int limit){
        if(raw==null||raw.length()>limit)return "";
        String s=Normalizer.normalize(raw,Normalizer.Form.NFKC).trim();
        if(s.length()>limit||GuideSearch.sensitive(s)||UNSAFE.matcher(s).find()
                ||UNSAFE.matcher(s.replaceAll("\\s+","")).find())return "";
        return s;
    }

    private boolean follows(String q,boolean named,boolean question,boolean practical){
        if(saved<0||q.isEmpty()||q.length()>64||SWITCH.matcher(q).find())return false;
        if(clarifying&&!question&&(!named||game.isEmpty())
                &&!SMALL_TALK.matcher(q).matches()&&!GuideSearch.term(q,36).isEmpty())return true;
        return !named&&(FOLLOW.matcher(q).matches()||question&&practical);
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
        if(STOP.matcher(q).find()&&!(privateText&&(legacy!=null||q.contains("攻略")))){clear();return null;}

        // A direct request takes precedence. Keep a player's reaction, story
        // question or report of their own solution out of the guide flow.
        boolean help=legacy!=null||REQUEST_HELP.matcher(q).find();
        boolean chatting=PERSONAL.matcher(q).find()||contains(q,COMPANY);
        boolean everyday=OTHER_TOPIC.matcher(q).find();
        boolean mechanic=contains(q,MECHANIC);
        boolean gameplay=mechanic||GAME.matcher(q).find()||contains(q,GAME_WORDS);
        if(privateText&&(help||q.contains("攻略")||gameplay&&!chatting)){
            clear();
            return new Turn(current,"","","","",false,true,null,"");
        }
        if(!help&&chatting){clear();return null;}

        // A named game supplies context even on the idle screen. A title left
        // on the screen alone is never a request for advice.
        Matcher explicit=TITLE.matcher(q);
        boolean named=explicit.find();
        String stated=named?GuideSearch.term(explicit.group(1),56):GuideSearch.statedGame(q);
        boolean spoken=!named&&stated.isEmpty()&&spokenEdition(q);
        Matcher candidate=EDITION.matcher(q);
        boolean edition=candidate.find()||spoken;
        boolean value=edition&&!spoken&&saved>=0&&!named&&stated.isEmpty()&&!versioned(q)
            &&gameValue(q,candidate.end());
        boolean hasTitle=named||!stated.isEmpty()||edition||!current.isEmpty()&&q.contains(current);
        if(!help&&contains(q,AMBIGUOUS)&&(!hasTitle||!mechanic)){clear();return null;}
        String inquiry=FRUSTRATION.matcher(q).replaceAll("");
        boolean question=ASK.matcher(inquiry).find();
        boolean how=HOW.matcher(inquiry).find();
        boolean ask=how||question&&(gameplay||hasTitle);
        boolean newGame=named||edition&&!value||!stated.isEmpty()&&!stated.equals(GuideSearch.canonical(game));
        boolean practical=gameplay||how||value||contains(q,DETAIL)||QUANTITY.matcher(q).find();
        if(!practical&&question&&!clarifying){
            String context=pages!=null&&pages.verified?pages.subject+" "+answer:unresolved;
            practical=repeatsDetail(inquiry,context);
        }
        boolean follow=!everyday&&!CORRECTION.matcher(q).find()&&follows(inquiry,newGame,question,practical);
        if(!help&&!ask&&!follow){clear();return null;}
        if(privateText||everyday||"".equals(legacy)){
            clear();
            return new Turn(current,"","","","",false,true,null,"");
        }
        if(follow){
            Pages prior=pages;
            pages=null;
            if(chatting||help||versioned(q)||q.matches(".*[不没别非否].*")
                    ||current.isEmpty()&&title!=null&&!title.isEmpty())prior=null;
            return new Turn(game,topic,english,answer,text,true,false,prior,unresolved);
        }
        boolean uncertain=spoken||saved>=0&&edition&&!value;
        clear();
        selected=current;
        String suggested=stated.isEmpty()&&!uncertain?current:stated;
        return new Turn(suggested,"","","",text,false,false,null,"");
    }

    void remember(String title,GuideAssistant.Plan plan,GuideAssistant.Answer result,long nowMs){
        if(result==null&&plan.ready()){clear();return;}
        remember(title,plan.game,plan.topic,plan.english,result==null?plan.clarify:result.line,!plan.ready(),nowMs);
        // A search candidate is not an established referent. Retain the
        // player's constraints, never promote a guessed foreign article.
        if(selected!=null&&(result==null||!result.verified)){
            unresolved=safe(plan.question,240);
            english="";
        }
        if(result!=null&&!result.fresh.isEmpty()&&!game.isEmpty()&&!topic.isEmpty()&&!answer.isEmpty()
                &&!(selected.isEmpty()&&title!=null&&!title.isEmpty())&&(result.verified||!plan.subject.isEmpty())
                &&!versioned(plan.topic)&&!versioned(plan.question.replace(plan.game,"")))
            pages=new Pages(plan.subject,english,result.fresh,nowMs,result.verified);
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
        pages=null;
        selected=null;
        clarifying=false;
        game=topic=english=answer=unresolved="";
        saved=-1;
    }
}
