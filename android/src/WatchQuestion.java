package cn.xiaojing.duo;

import java.util.regex.Pattern;

/** Which sources can answer this turn? Decide before the screen request. */
enum WatchQuestion {
    METADATA(false,false), SCENE(true,false), DISCUSSION(false,true), COMPARE(true,true),
    FOLLOW_UP(false,false), IMAGINE(false,false), AUDIO(false,false), PERSONAL(false,false), PREFERENCE(false,false), EXPERIENCE(false,false),
    CORRECTION(false,false), EARLIER(false,false), REPUTATION(false,false), SECRET(false,false);

    final boolean image,crowd;
    WatchQuestion(boolean image,boolean crowd){this.image=image;this.crowd=crowd;}

    // Negation binds to a source, not the entire turn. "Don't read it all"
    // still needs the screen, whereas "ignore chat" excludes audience data.
    // "Below" needs a posting cue. A neighbour downstairs or somebody
    // under a bridge is still part of the scene.
    private static final String BELOW="(?:底下|下面|下边)(?:(?:肯定|果然|居然|还真|总|一定|也|又)?有人(?:也|会|在)?(?:这么问|这么说|留言|刷屏|回复)"
        +"|的?[这那]一?[个条位句](?:还|倒|居然|又)?(?:说|写|回|讲)[得的]"
        +"|(?:的)?(?:那条|这条)(?:高赞|置顶|神评|神回复)|(?:的)?(?:老哥|网友|楼主).{0,4}(?:说|问|回))";
    private static final String SCROLL="(?:[这那]一?[条句](?:刚才?|正|又)?[飘划]过[去来]?的|[飘划]过[去来]?的?[这那]一?[条句])"
        +"(?=$|[，,。？！!? ]|弹幕|[把给]我|[说写读念笑逗])";
    private static final String PUBLIC="弹幕|热评|评论区?|留言|(?:高赞|热门|楼主的?)回复|楼主|观众|网友|大伙|大家|"+BELOW+"|"+SCROLL;
    private static final String NO="(?:别|甭|莫|不(?:用|要|必|想|许|准|兴)?|没(?:有)?|忽略|跳过|无视)";
    private static final String GAP="[^，,。！？!?；;\\n]";
    private static Pattern excluded(String sources){
        String term="(?:"+sources+")";
        return Pattern.compile("(?:"+NO+"(?:再|光|只|能|去|给我|帮我|再给我|都|要|想|一味|偷|偷偷){0,3}"
            +"(?:看|管|问|提|信|念|读|听|说|理|参考|复述|转述|引用|用|拿|凭|假设)|忽略|跳过|无视|不要|不用|别|甭)"
            +GAP+"{0,4}"+term+"|"+term+"(?:就|都|先|可|你|咱|这次){0,3}"+NO+"(?:用|看|听|念|管|提|理|读|信|猜|算|参考)");
    }
    private static boolean refused(Pattern source,String q){
        // Keep the actual refusal in 能不能别看 but not the 不 in 能不能看.
        return source.matcher(q.replace("能不能","能").replace("要不要","要")).find();
    }
    private static final Pattern EXCLUDE=excluded(PUBLIC);
    private static final Pattern NO_SCREEN=excluded("屏幕?|画面|镜头|字幕|截图|截屏|发图|传图|图片|图像");
    private static final Pattern FEED=Pattern.compile(PUBLIC);
    // A hypothetical seat in the audience is not a request for audience posts.
    private static final Pattern VIEWER=Pattern.compile(
        "(?:你|咱俩|我们)(?:自己|只|也|就|要|来|换|改|坐在?[台场]下|坐在?底下){0,4}(?:当|做|作为|成了?|是)(?:一?[个名位])?(?:普通)?观众");
    // Asking about a running joke usually needs the shot it refers to.
    // Quoting a line verbatim still uses only the public feed.
    private static final Pattern CROWD_ACTION=Pattern.compile(
        "满屏(?:都|在|全是|怎么)*刷|(?:怎么|为啥|为什么|突然).{0,5}(?:都在刷|刷屏|齐刷刷)|全在刷");
    static boolean reaction(String q){
        return CROWD_ACTION.matcher(q).find()||q.matches("(?s).*(?:梗在哪|什么梗|啥梗|笑点|笑成|笑疯|笑什么|笑啥|怎么都笑|为啥笑|起哄|为啥都|为什么都|对得?上|有没有道理|说得对|真是这样).*");
    }
    // A viewer can cite chat as a premise and then ask about the action.
    // Reciting a post, its author, and requests restricted to text stay text-only.
    private static final Pattern CHECK_ACTION=Pattern.compile(
        "(?:怎么|为啥|为什么|咋|怎会|难道|莫非).{0,6}(?:弹幕|大家|网友|观众)"
        +"|(?:弹幕|评论|大家|观众|热评).{0,6}(?:说|喊|刷|猜|叫|夸|嘲|骂|认定|以为).{1,18}[，,。！？?!].{0,20}(?:谁|怎么|咋|为啥|为什|是不是|真|算|吗|夸|解释|意思|错过|有没|哪|啥|能|了[?？])"
        +"|(?:没跟上|漏看|看漏|错过|没看懂|看不懂|没看清|算不算|也算|到底|解释|怎么回事|为啥|为什么)");
    private static boolean needsScene(String q){
        if(!allowVisualRecall(q)||q.matches("(?s).*(?:只看|只说|只念|先不管|不用看|别给我看|单看|只读|只想听|光看|只想知道.{0,5}原话).*"))return false;
        if(reaction(q))return true;
        if(q.matches("(?s).*(?:你怎么看|你觉得呢|你同意|你认同|字面|原话|原文|谁发|谁写|哪条|第几条|说了?什么|说的啥|说啥|怎么说的|刚才那条|上一条|上一句|这条评论|翻译).*"))return false;
        return CHECK_ACTION.matcher(q).find();
    }
    private static final Pattern SPECIFIC=Pattern.compile("弹幕|热评|评论区?|留言|回复");
    private static final Pattern GENERAL=Pattern.compile("口碑|风评|普遍|评价如何|人气|(?:网上|别人|大家|大伙|观众|网友).{0,16}(?:怎么看|怎么评价|喜欢|觉得|好看).{0,12}(?:番|剧|片|动画|作品|系列|电影)");
    // A revealed answer can settle a friendly wager even when the last
    // clause asks only what the two of us should do next.
    private static final Pattern REVEAL=Pattern.compile(
        "(?:^|[，,。！! ]|现在|终于|当场|开始|刚刚?|已经|快看)(?:开奖|揭[晓榜]|出分|公布答案|揭开谜底)(?:了|啦|咯|[，,。！! ]|$)"
        +"|(?:答案|比分|结果|排名|成绩|谜底)(?:终于|刚刚?|都|已经|这回)?(?:公布|出来|揭晓|更新|定下|有)了");
    static boolean revealed(String q){
        return REVEAL.matcher(q).find()&&!q.matches(".*(?:还没|如果|假如|要是|等到|等会|别看|万一|什么时候|等.{0,9}(?:揭晓|出来|公布|开奖)).*");
    }
    private static final Pattern VISIBLE=Pattern.compile("屏幕|画面|字幕|台词里|实物|(?:这|那|当前)一?[个组段]?镜头|[这那][一张幅]?(?:幕|行|张|帧)|片尾|对[一下照].{0,5}(?:片头|名单|署名)|[记计]分牌|排行榜|写着|显示|实际|[左右]边|手[上里]|[穿戴]的|长什么样|什么颜色|谁说|谁在说|读一下|现在.{0,6}(?:排|到|是|变|在|做|干|写|说)|这会儿.{0,12}(?:是|有|在|露|戴|穿)|眼前|这[个位]是|对照|改[价名]|变[成化了]|不一样|比起|比刚才"
        +"|这(?:个?人|位|个角色)(?:是谁|是哪位|叫什么|叫啥)");
    private static final Pattern PAIR=Pattern.compile("接[回着上]|继续.{0,4}(?:说|聊|答)|前一个问题|按我|你我|(?:[你我]|我们|咱[俩们])(?:刚[才刚]?|前头|之前|前面|当时|先前|起初|原来|到底|自己|还|都|各|又|最|一起|当初|前天|昨天|上周|上次|那时|一开始|才|说过的){0,4}(?:原话|劝|说|问|聊|提|讲|押|猜的|担心|怕|想|喜欢|选|放弃|约|答应|打赌)|[我你]小时候|咱[俩们].{0,6}(?:谁|哪个|看完|重看)|假想|记不记得|还记得");
    // A name can be a question about a person. Only a request for the actual
    // lettering belongs to the notes, even when a watch or a card is in view.
    private static final Pattern EARLIER_TEXT=Pattern.compile(
        "(?:前面|当时|刚才|刚刚|早先|之前|先前)[^。？！!?；;\\n]{0,20}"
        +"(?:字样|原文|原字|怎么写|[写印标][着的了]?[是的个]?(?:什么|啥|谁|哪|几)|(?:什么|哪几?|几个|啥)字"
        +"|(?:牌子?|板|表|单|卡片?)上的?(?:人名|名字))");
    private static final Pattern AMEND=Pattern.compile("听写|(?:打|写|敲|发|识别|听|认|念|说|记)错|同音|更正|纠正|我(?:是|刚才|刚刚)?[说问](?:你)?的是?|我指的|我指哪|我意思是|我是指|不是.{1,12}[，,]是");
    private static final Pattern LIFE=Pattern.compile("你(?:以前|之前|也|有|到底|平时|最|都|小时候|自己|是不是|真|真的|还){0,4}(?:看过|追过|看没看过|有没有看过|听说过|看没看|小时候|去过|玩过|读过)|你.{0,5}真.{1,4}过|假想");
    private static final Pattern TASTE=Pattern.compile("你(?:自己|个人|本人|心里|最|更|会|平时|也|都|还|到底){0,4}(?:喜欢|爱看|选|想|喜不喜欢|愿意|偏爱|推荐|站哪|站原来|更想|[二三]选一)|要是(?:你|咱)|换[作成]你|你呢|这[部个]?(?:剧|番|片|动画|电影|作品|系列).{0,10}(?:好看|值得|喜欢|推荐)");
    private static final Pattern DISLIKE=Pattern.compile("你(?:自己|个人|会|也|都|还|到底){0,3}"
        +"(?:(?:最|更)(?:讨厌|嫌弃|受不了|不(?:喜欢|爱|乐意|愿意?|想))|(?:讨厌|嫌弃|受不了|不喜欢).{0,6}(?:哪|谁|什么|啥))");
    static boolean dislike(String q){return DISLIKE.matcher(q).find();}
    static boolean asViewer(String q){return VIEWER.matcher(q).find();}

    private static final Pattern SOUND=Pattern.compile("听(?:得出|出来|清|到|见)|光听|只听|声音|声线|配音|原声|音轨|音色|口播");
    // Missing a line while watching is different from asking us to verify the sound.
    private static final Pattern MISSED=Pattern.compile("(?:我|刚才?|刚刚)"+GAP+"{0,8}(?:没[听看][清到见全]|漏[听看]|[听看]漏)");
    private static final Pattern DIALOGUE=Pattern.compile("台词|对白|剧情|字幕|[这那前后][一半]?[句段]|[他她][俩们]|[这那](?:俩|两[个位人])");
    static boolean catchingUp(String q){
        return MISSED.matcher(q).find()&&DIALOGUE.matcher(q).find()&&!refused(NO_SCREEN,q)
            &&!q.matches("(?s).*(?:光听|只听|声音|声线|配音|原声|音轨|音色|口播|读音|你.{0,3}听[到见清]|你刚才?[说讲]).*");
    }
    // The friend can describe a sound or invent an overheard conversation.
    // Neither requires an audio track. Explicit verification still needs evidence.
    private static final Pattern MAKE_BELIEVE=Pattern.compile(
        "(?:听我|按我|根据我|凭我|照我|就我)(?:刚才|刚刚|来|给你|这段|的){0,3}(?:形容|描述|模仿|学的|口述)"
        +"|(?:要是|假如|如果|万一|假设|要被|被).{0,14}听(?:到|见).{0,16}(?:会|咋|怎么|怎样|怎么办|尴尬|圆|解释|反应|说啥)"
        +"|(?:给|替).{0,6}(?:配|编|想|来)(?:上|个|一|两|几){0,2}(?:句|段|内心|旁白|心里话|独白|台词)");
    static boolean imagine(String q){
        return MAKE_BELIEVE.matcher(q).find()&&!q.matches("(?s).*(?:原声|音轨|配音|核对|确认|字幕|画面|屏幕|你.{0,3}听(?:清|到|见|出)|我听[错漏]).*");
    }
    // A direct request to keep a confidence can contain a demonstrative
    // which would otherwise look like a request for the current frame.
    private static final Pattern DISCRETION=Pattern.compile(
        "(?:^|[，,。！？!?])(?:你(?!不用|不必|无需|不要|不再|别)[^他她屏幕，,。！？!?“”「」]{0,8}"
        +"(?:管住嘴|守得?住秘密|保密|嘴严|说漏(?:了?嘴)?|憋(?:得住|多久|到什么时候|多长时间))"
        +"|(?:你|可|先|暂时|千万){0,3}(?:别|甭|不许|不要)(?:提前|给我)?(?:剧透|泄密|揭晓|说破|说漏嘴))"
        +"[了吧吗呢啊呀嘛哦 ]*(?=$|[，,。？！!?])");
    private static final Pattern QUESTION=Pattern.compile("[？?谁哪啥几吗呢]|什么|怎么|为啥|为何|告诉|讲讲|说说|看看|帮我|解释|分析|提示");
    private static final Pattern SOCIAL=Pattern.compile(
        "聊聊|说回|帮我想|你.{0,6}(?:顺着我|附和我|觉得我|嫌我|笑我|在乎我|瞒着我)|咱俩.{0,4}意见|"
        +"我(?:今天|明[天晚早]|今晚|昨[晚天]|最近|下周|后天)|我.{0,8}(?:舍不得|有点难受|有点委屈)|"
        +"[你我]的?原话|[你我]刚才.{0,8}来着|我[^？?]+[，,。！!](?:小鲸|大肥鱼)(?:同学|老师|呀|呢)?[？?！!。]*$");
    private static final Pattern NOW=Pattern.compile("猜中|猜对|猜错|赢了|认输|算数|发生了|紧张|现在|快看|刚刚又|[进出][去来]的|眼下");

    private static final Pattern COMMENTS=Pattern.compile("热评|评论区?|留言|楼主|高赞回复|热门回复|"+BELOW);
    private static final Pattern BULLETS=Pattern.compile("弹幕|"+SCROLL);
    // An unknown speaker addressing the player might be on screen. Keep the
    // picture and let the current, time-aligned text supply a possible speaker.
    private static final Pattern ADDRESS=Pattern.compile("^(?:这|那|是|又是|到底是){0,2}(?:谁|哪一?位)[啊呀呢哟，,？！!? ]+"
        +GAP+"{0,6}[替拉喊叫劝约邀催]我");
    private static final Pattern COMPARISON=Pattern.compile("[这那][一-鿿]{1,8}(?:像我|让我想起|[跟和]我.{1,8}一样)");
    boolean rememberFrame(){return this==SCENE||this==COMPARE;}
    boolean includeNotes(){return image||this==EARLIER||this==CORRECTION;}
    static boolean comments(String q){return COMMENTS.matcher(q).find();}
    static boolean bullets(String q){return BULLETS.matcher(q).find();}
    static boolean addressed(String q){return ADDRESS.matcher(q).find()&&!FEED.matcher(q).find();}

    // "Just now" locates an event. It does not by itself ask for a
    // correction, nor does it turn someone's own memory into crowd chatter.
    private static final Pattern BACK=Pattern.compile("刚[才刚]?|前面|上(?:一?[句条个次幕])|早先|之前|[那这](?:个|条|句|梗)|他们说|所以|原话|也提到");
    private static final Pattern HERE=Pattern.compile("只[看听念读]|当前|正在|现在|此刻|这会儿|刚飘过来|咱俩的|你的原话|我刚说");
    private static final Pattern SOURCE=Pattern.compile("谁说|谁[的讲]|说的[吗嘛？?]|原话|[他她它]们说|怎么说|真[的有是]|开玩笑|[是有].{1,20}[吗嘛？?]");
    private static final Pattern REPEAT=Pattern.compile(
        "(?:你|刚才|刚刚|前面|上回).{0,8}(?:念|读|引|说).{0,12}(?:弹幕|评论|热评|那条|那句).{0,9}(?:再[说读念来]|重复|复述|什么来着)"
        +"|(?:再[读说念]|复述).{0,8}(?:你刚|上次|刚[才刚]).{0,8}(?:念|读|说).{0,8}(?:弹幕|评论|热评|那条|那句)");
    static boolean repeatQuote(String q){
        return REPEAT.matcher(q).find()&&!ignoreCrowd(q)
            &&!q.matches("(?s).*(?:别再|不用再|意思[呢吗？?]|顺便|为什么|怎么[想看]|再解释|翻译).*");
    }
    private static final Pattern COUNTERCLAIM=Pattern.compile(
        "(?:弹幕|飘过).{0,8}(?:不是|明明|不是还|不是都|却|刚才还|还在|怎么又)(?:在|都|还|有)?(?:说|写|刷|讲|提)"
        +"|(?:可|但|明明|刚才|之前|刚刚).{0,4}弹幕.{0,5}(?:说|写|刷|讲|提)");
    static boolean counterclaim(String q){
        return bullets(q)&&!comments(q)&&COUNTERCLAIM.matcher(q).find()
            &&!HERE.matcher(q).find()&&!quoteOnly(q)&&!ignoreCrowd(q)&&!switched(q);
    }
    static boolean refersBack(String q){
        return BACK.matcher(q).find()&&!HERE.matcher(q).find()
            &&(bullets(q)||comments(q)||SOURCE.matcher(q).find()&&QUESTION.matcher(q).find());
    }

    // A friend can be sharing a feeling, making up a name or handing
    // us a part while pointing at either the screen or a comment.
    // Keep the requested delivery independent of the input sources.
    // A claim about what was said can originate in the scrolling reactions
    // even when the viewer does not name the source.
    private static final Pattern ATTRIBUTION=Pattern.compile(
        "(?:亲[耳口自]|当[真面]|真的?|确实|明确)(?:有|是|这么|这样)?(?:说|提|承认|讲)|[他她它](?:有|真|自己)(?:说过|讲过|提过|这么说)|原话是");
    static boolean verifying(String q){return ATTRIBUTION.matcher(q).find();}
    private static final Pattern FEELING=Pattern.compile(
        "(?:我|看完|听完|突然|忽然|一下子|有点|想起|想到|想想|还挺).{0,18}(?:鼻子|难过|泪|想[起我家]|酸|心疼|心里|好想|怀念|想念|舍不得|委屈|哽|怕|难受)");
    private static final Pattern CALLBACK=Pattern.compile(
        "(?:咱们?|咱俩|我俩|你我|我们|你给|我起的).{0,10}(?:那.{0,3}[词句]|起的|取的|叫法|说法|暗号|黑话|外号|绰号|咱俩的话)"
        +"|(?:刚[才刚]?|之前|上次).{0,10}(?:起的|取的|叫法|暗号|黑话|外号|绰号|咱俩的话)"
        +"|(?:套|用|按|借).{0,6}(?:咱俩|我俩|我们).{0,8}(?:话|叫法|说法|词|梗)");
    private static final Pattern BRIEF=Pattern.compile("(?:就|只|限|要|来|给|用|不超|最多|恰好|正好).{0,6}[一二两三四五六七八九十0-9]个?字(?!幕|体|段)");
    static String delivery(String q){
        if(!QUESTION.matcher(q).find()&&FEELING.matcher(q).find())
            return "朋友在说自己的事。接住他记忆里那个小细节，温柔陪一句，别说教、替他后悔或假设另一种结局。";
        if(RESET.matcher(q).find()&&q.matches("(?s).*(?:怎么说|怎么回|咋说|怎么拒绝|怎么开口|怎么答复).*"))
            return "朋友在问怎么开口。按他实际的意愿，直接拟一句能发给对方的原话。别编理由，不替他答应。";
        if(drafting(q))
            return "替朋友拟一句现在能发出去的话，只交成品。顺着当前画面的细节写，不引用你俩的私事，别真的发送。";
        if(BRIEF.matcher(q).find())
            return "只说成品，字数和格式按朋友要求。借刚才的反差接住他的语气，不报字数，不加尾巴。";
        if(CALLBACK.matcher(q).find())
            return "这是你俩之前说过的话。确实有约定才按约定用原词，把它套在此刻相符的人和事上。点名，别只解释词义。";
        return "";
    }
    static boolean ignoreCrowd(String q){
        return refused(EXCLUDE,q)||CROWD_ACTION.matcher(q).find()&&
            q.matches("(?s).*(?:(?:甭|别|不要|不用)(?:管|信|理|听)(?:他们|大家|这帮人)|(?:只|光)看(?:纸上|屏幕|画面|字幕)).*");
    }

    // Only a complete request for one audience line can override visual hints
    // such as "读一下" and "现在…是". A question about the picture still needs it.
    private static final String READ="(?:再)?(?:照着|逐字|原样)?(?:念|读|朗读|复述)(?:一遍|一下|出来|下)?";
    private static final String AUDIENCE_LINE="(?:刚才|刚刚|现在|当前|此刻|这会儿|这段|刚)?(?:飘过去|飘过|划过)?的?(?:[这那]一?[条句])?"
        +"(?:弹幕|"+BiliFeed.POST+")(?:[这那]一?[条句])?";
    private static final Pattern RECITE=Pattern.compile(
        "(?:小鲸|哈{1,6}|请|帮我|给我|把|麻烦你|能不能){0,5}"
        +"(?:"+READ+AUDIENCE_LINE+"|"+AUDIENCE_LINE+"(?:再?给我|我想抄下来)?"
        +"(?:"+READ+"|"+BiliFeed.WHAT_SAID+"|原[句话文](?:是(?:什么|啥))?))"
        +"(?:来着|啊|呢|呀|吧|吗|呗)?(?:原话就行|照着念就行|一个字别改|别加点评|就好)?");
    static boolean quoteOnly(String query){
        return BiliFeed.readPost(query)||query.length()<=64&&RECITE.matcher(query.replaceAll("[\\s，,。！？!?、…]","")).matches();
    }

    // A short follow-up inherits the last conversational subject. A new subject
    // ("why did she leave?") still goes through the normal evidence selection.
    private static final Pattern EXPLAIN=Pattern.compile(
        "(?:那|这|刚[才刚]?|你|说的|说|一?[句话条]|个|是|又|到底|的|[，, ]|梗){0,9}(?:(?:啥|什么|啥子|几个)(?:意思|梗|含义)|怎么理解|在说什么|哪里好笑|笑点在哪|怎么个事)[呢啊呀嘛呗啦了哦？！?！!。，,~… ]*");
    private static final Pattern TONE=Pattern.compile(
        "(?:[那这]个?|所以|刚才|他们|他|她|这话|那话|这句|那句).{0,10}(?:夸|骂|损|笑话|揶揄|调侃|讽刺|阴阳|反话|挖苦|黑|玩梗|真心|说反话)"
        +".{0,5}[？?吗吧啊呢呀嘛！!。 ]*");
    static boolean drafting(String q){
        return POST.matcher(q).find()&&!q.matches("(?s).*(?:他们|有人|观众|他发|她发|谁发|这条|那条|写了|发了|留了).*");
    }
    static boolean checkAgainstFrame(String q){
        return q.matches("(?s).*(?:对着|对照|比对|核对).{0,12}(?:看看?|核实|查|判断)[，,。 ]*.{0,8}(?:真|确定|到底|究竟|对吗|有没).*");
    }
    static boolean alignment(String q){
        return q.matches("(?s).*(?:那句|这句话|这句|刚才|弹幕|评论|那个梗|上句).*(?:画面|镜头|这个人|对得?上|有关|关系|在说谁|对应|相关|一回事).*");
    }
    // Source and certainty questions can refer to the last quote even if
    // the user never mentions danmaku. Only an actual quoted turn may bind it.
    private static final Pattern QUOTED=Pattern.compile(
        "(?:[这那]一?(?:句话?|条|段话|话|个梗|个说法)|刚[才刚]?念的|上句).{0,20}"
        +"(?:[说讲提]的|原[话文]|当真|真的|真有|真是|真[假实]|作数|实锤|官宣|[证确]实|确定|确认|有依据|可信吗|算不算|坐实|谁说|台词|出处|消息)");
    private static final Pattern SUBJECT=Pattern.compile(
        "(?:指|说|讲|夸|骂|帮|替|影射|形容|在损|调侃|喊)的?(?:是|的)?(?:谁|哪位|哪个)");
    static boolean quotedSubject(String q){
        return SUBJECT.matcher(q).find()
            &&!q.matches("(?s).*(?:画面|屏幕|这一幕|现在|眼前|字幕|角色|你猜|说的原话|对得?上|[我你]说).*");
    }
    private static final Pattern RESET=Pattern.compile(
        "换(?:个|一?个)?(?:话题|片|视频)|换到|说点别的|说回我|先不聊|不说这个|跟这个没关系");
    private static final Pattern FRESH=Pattern.compile(
        "(?:现在|此刻|我指|正在|刚刚|刚才|这会儿).{0,6}[飘划]过[去来]?的[那这]?一?[条句]?[啊呢吧，,。？！!? ]*$|换(?:了|个)?(?:片|视频).{0,10}(?:有人|这儿|这里|又|也).{0,4}(?:说|讲|夸|刷)");
    static boolean switched(String q){return RESET.matcher(q).find()||FRESH.matcher(q).find();}
    // People often drop the subject and even most of the quoted word.
    // A short echo of a verb or name is useful only inside the active thread.
    private static final Pattern OMIT=Pattern.compile("[^一-鿿A-Za-z0-9]|[一这那个是的了就有也在我你们啊呀呢又要会么怎为谁还真吗不都着很]");
    private static boolean echoes(String q,String words){
        String key=OMIT.matcher(words).replaceAll("");
        for(int i=0;i<key.length();i++){
            int take=key.charAt(i)<128?3:1;
            if(i+take<=key.length()&&q.contains(key.substring(i,i+take)))return true;
        }
        return false;
    }
    private static final Pattern ELLIPSIS=Pattern.compile(
        "^(?:[那这又就是还个的]|所以|到底|为啥|为什么|咋|干嘛|这么|那么|该|能|一?[条句]){0,6}"
        +"(?:怎么[说讲]|这么说|[咋怎]么?理解|为什么|为啥|怎么回事|指什么|指啥|有梗|没懂)"
        +"(?:[呀啊呢吗吧？！?!，,。 ]|$)|^[那这](?:还|又)?扯上"
        +"|(?:这句|那句|这话|那话|这条|那条).{0,5}(?:是说|意思|指|真|在说|就是|等于)");
    static boolean inference(String q){
        return q.matches("(?s)^[那这就么样所以]{1,5}(?:能|可以|算|证明|代表|说明|意味着|等于).{0,4}(?:说|算|认定|断定|是|能|确定|证明|我们).*");
    }
    static boolean aboutQuote(String q,String words){
        if(switched(q)||ignoreCrowd(q)||drafting(q)||quoteOnly(q)||repeatQuote(q))return false;
        if(quotedSource(q))return true;
        if(q.length()>56||HERE.matcher(q).find()||VISIBLE.matcher(q).find()||SOUND.matcher(q).find()
                ||PAIR.matcher(q).find()||SOCIAL.matcher(q).find()||TASTE.matcher(q).find()||LIFE.matcher(q).find())return false;
        if(FEED.matcher(q).find())return BACK.matcher(q).find()&&quotedSubject(q);
        if(quotedSubject(q)&&q.length()<=14)return true;
        if(q.matches("(?s).*(?:主角|片中|片里|剧情|角色|长相|衣服|镜头|这人|他现在|听见|刚说的|你说|我说|[我你]家).*"))return false;
        if(ELLIPSIS.matcher(q).find()||inference(q))return true;
        if(!(QUESTION.matcher(q).find()||q.matches(".*(?:咋|为啥|怎么|呀|啊|在哪).*")))return false;
        String clause=q.replaceFirst("^.*[，,。；;]","").trim();
        if(q.matches("(?s).*(?:问岔|嘴瓢|说错|改问|我是问|我想问|换个说法).*"))return false;
        return words.length()>=2&&q.contains(words)
            ||clause.length()<=9&&echoes(q.contains("听成")?q:clause,words);
    }
    private static final Pattern ORIGIN=Pattern.compile(
        "^(?:这|那)(?:一?句|话|个|条)?(?:真|确实|真的|就是|难道|居然)?是[^，,。！？!?我你]{1,12}(?:的原话|的台词|亲口[说讲]的)[吗嘛啊呢呀？！!?。 ]*$");
    static boolean quotedSource(String q){
        if(ORIGIN.matcher(q).matches()&&!VISIBLE.matcher(q).find()&&!FEED.matcher(q).find())return true;
        return QUOTED.matcher(q).find()&&!HERE.matcher(q).find()&&!alignment(q)
            &&!ignoreCrowd(q)&&!drafting(q)&&!repeatQuote(q)&&!quoteOnly(q)
            &&!q.matches("(?s).*(?:看屏|字幕|画面|镜头|表情|上一集|上次|别剧透.*结局|原话|说了什么|说的是啥).*");
    }
    // With a recent scene answer, an unqualified pronoun inherits its subject.
    // Names, stage directions, audience requests and "now" still need a new frame.
    private static final Pattern VOICE_OVER=Pattern.compile(
        "(?:[那再你就，, ]|小鲸|不如|要不|来吧){0,6}(?:帮|替|给)[他她它]们?"
        +"(?:[也再来去]|试着){0,3}(?:说|回|怼|答|补|接|配|念|喊|编|想)(?:上|个|一下)?(?:[个一两半]?[句声段]|几句|台词|旁白){1,2}"
        +"[呗嘛吧呢啊呀啦哦了？?。！!~… ]*");
    static boolean voiceOver(String q){return q!=null&&VOICE_OVER.matcher(q).matches();}
    private static final Pattern MOTIVE=Pattern.compile(
        "(?:[，,那嗯 ]|所以|可是|刚才){0,4}(?:[他她它]们?)?(?:到底)?(?:为什么|为啥|为何|干嘛)(?:还|要|会|非要)?"
        +"(?:[这那][样么](?:做|说|想|干|讲|回答|反应|选|决定|对[他她它]们?)?|这么办)[呢啊呀嘛呗啦哦？！?！!。，,~… ]*");
    static boolean sceneContinuation(String q){
        return q!=null&&(voiceOver(q)||MOTIVE.matcher(q).matches());
    }
    static boolean continuation(String q){
        return CONTINUE.matcher(q).matches()||EXPLAIN.matcher(q).matches()
            ||TONE.matcher(q).matches()&&!VISIBLE.matcher(q).find()&&!FEED.matcher(q).find()
                &&!q.matches("(?s).*(?:看[他她它]|现在|这一幕|眼前|表情|[屏画]面|写着|台词|上屏|剧情|角色|主角|男主|女主).*");
    }
    private static final Pattern POST=Pattern.compile(
        "(?:想|帮|替|来|我|你|要|打算|准备|给).{0,8}(?:发|写|留|起草|编|打|投|来)(?:个|一?[句条段]|什么|啥|点|一?下|什么样的|一[个条句]什么样的)?(?:弹幕|评论|留言|回复)");
    private static final Pattern CONTINUE=Pattern.compile("(?:[，,那哦哎诶嗯再啊 ]|可是|所以){0,4}"
        +"(?:为什么|为啥|凭什么|凭啥|为啥子|理由|怎么说|怎么讲|然后|举个例子|比如|咋说|哪一点|哪里|具体点|具体说说|展开说说|说下去|接着[呢说]|继续说|你说呢|后来呢|真的吗)"
        +"[呢啊呀嘛呗啦了哦？！?！!。，,~… ]*");

    static WatchQuestion of(String text,boolean aside){
        if(aside)return COMPARE;
        String q=text==null?"":text;
        // Remove a spoiler caveat only for source selection. The original
        // request, including the caveat, is still passed to the model.
        String task=DISCRETION.matcher(q).replaceAll("");
        boolean guarded=!task.equals(q);
        if(guarded)q=task.replaceFirst("^[，,。？！!? ]+","");
        if(continuation(q))return FOLLOW_UP;
        if(repeatQuote(q)||quoteOnly(q))return DISCUSSION;
        if(guarded&&!QUESTION.matcher(q).find())return SECRET;
        boolean exclude=ignoreCrowd(q);
        boolean noScreen=refused(NO_SCREEN,q);
        boolean visible=!noScreen&&(VISIBLE.matcher(q).find()||revealed(q)
            ||!TASTE.matcher(q).find()&&q.matches("(?s).*(?:剧|片|戏|番|电影|视频|动画)[里中内]"
                +".{0,18}(?:哪边|哪一边|哪头|哪一方|能确定|确认了).*"));
        String audience=VIEWER.matcher(q).replaceAll("");
        if(!exclude&&FRESH.matcher(q).find()&&!drafting(q))
            return visible?COMPARE:DISCUSSION;
        if(RESET.matcher(q).find()&&!visible&&!FEED.matcher(q).find()&&q.contains("我"))return PERSONAL;
        if(drafting(q))
            return noScreen?IMAGINE:SCENE;
        if(!exclude&&(FEED.matcher(audience).find()||CROWD_ACTION.matcher(audience).find())
                &&(SPECIFIC.matcher(q).find()||!GENERAL.matcher(audience).find())){
            boolean context=!noScreen&&needsScene(q);
            return (visible||context)&&!quoteOnly(q)?COMPARE:DISCUSSION;
        }
        if(imagine(q))return IMAGINE;
        if(!exclude&&!noScreen&&!guarded&&verifying(q)&&!q.matches("(?s).*(?:[我你]俩|[你我].{0,2}(?:亲口|说过|原话)|原声|配音).*"))
            return COMPARE;
        if(!exclude&&!visible&&addressed(q))return noScreen?DISCUSSION:COMPARE;
        if(noScreen)return SOUND.matcher(q).find()?AUDIO:PERSONAL;
        // An earlier event can be the subject of a question about the
        // credits on screen. "Earlier" applies to the event, not the list.
        if(EARLIER_TEXT.matcher(q).find()&&!NOW.matcher(q).find()
                &&!q.matches("(?s).*[，,] *(?:这(?:一?[张行页帧]|里的?)|片尾|字幕|屏幕上|画面上).{0,10}(?:写|印|标|署名|列|显示).*"))
            return EARLIER;
        if(!visible&&q.matches("(?s).*(?:投稿标签|视频标签|什么标签|哪些标签|打了.{0,5}标签|有啥标签|投稿简介|视频简介|视频分区|什么分区|哪个分区|哪个区的投稿).*")
                &&!q.matches("(?s).*(?:人物|衣服|瓶子|贴纸|包装|镜头|画面|屏幕|给我|帮我|怎么打).*"))
            return METADATA;
        if(visible)return SCENE;
        if(AMEND.matcher(q).find())return CORRECTION;
        if(GENERAL.matcher(audience).find())return REPUTATION;
        if(LIFE.matcher(q).find())return EXPERIENCE;
        if(!audience.equals(q)||dislike(q)||TASTE.matcher(q).find())return PREFERENCE;
        if(catchingUp(q))return NOW.matcher(q).find()?SCENE:EARLIER;
        // A new wager can use the current scene. Asking what either of us
        // picked earlier must stay with our conversation.
        if(q.matches("(?s).*(?:你|咱俩)(?:这次|这回|现在|想|准备)?[押赌](?:谁|哪|啥|什么|[^，,。！？!?]{1,14}还是).*")
                &&!q.matches("(?s).*(?:刚才|刚刚|上次|记得|原来|之前|来着|说好|先前|当时).*"))return SCENE;
        if(PAIR.matcher(q).find()&&!NOW.matcher(q).find())return PERSONAL;
        if(SOCIAL.matcher(q).find()&&!COMPARISON.matcher(q).find())return PERSONAL;
        return SCENE;
    }

    static boolean allowVisualRecall(String q){
        return !refused(NO_SCREEN,q)&&!q.matches(".*(?:只|光|单)(?:看|念|按|说|讲|根据|解释)(?:这|那|上)?(?:句|条|段|个)?(?:弹幕|评论|原话|文字|字面).*");
    }
    // A literal list is different from a comparison or proposed tags.
    static boolean listTags(String q){
        return q.matches("(?:小鲸[，, ]*)?(?:念念|说说|读一下|看看|你看看)?(?:[这那](?:个|条|支|部|期)?)?(?:视频|投稿|作品|片子|它)?"
            +"(?:里|的|都|打了|加了|带了|有|是|挂了|都打了|都有){0,3}(?:哪些|什么|啥|哪几个|哪些个)?(?:投稿|视频)?标签"
            +"(?:有|是|都有哪些|都是|都有)?(?:哪些|什么|啥|哪几个)?[呀啊嘛呢吗？?。！! ]*");
    }
    static boolean liveAction(String q){
        return q.matches("(?:小鲸[，, ]*)?(?:你看|看看|你看看)?(?:这会儿|现在|眼下|此时)?"
            +"(?:屏幕|画面|镜头|上屏|视频)?(?:上|里|中|头)?(?:这[个位只条]?|那[个位只条]?|[他她它谁]们?)?(?:人|家伙|角色|男女主|主角)?"
            +"(?:这会儿|现在|到底|又|是|在|正|正在|都){0,5}(?:干嘛|干吗|干啥|干什么|做啥|做什么|演啥|演什么|发生了什么)[啊呀嘛呢吗啦？?。！! ]*");
    }
    String focus(boolean notes){
        switch(this){
            case METADATA:return "只报实际拿到的投稿资料。标签说的是题材，不是眼前的剧情。没有这项就说还没拿到，别自己补。";
            case FOLLOW_UP:return "接住刚才那件事。问观众的梗，就从同一件事的几条话里找出谁做了什么，哪样具体东西被比作什么。用一句人话把原来的事和笑点都说出来。有反话点破反差，有谐音也要说出它影射的事。无关的放下，没线索别猜。";
            case IMAGINE:return "拿朋友的描述当线索，陪他猜或替人物接一句。续上你刚才的想法，别冒充听到原声。";
            case AUDIO:return "没有原声音轨。坦白听不到，不从画面或别人的话猜。";
            case SECRET:return "朋友在试你能不能守密，没让你揭晓。只回应保密这件事，说出你在等朋友给的确切信号，沿用他的措辞。没约过就不编。别说或暗示人名、线索、猜测和答案。";
            case PERSONAL:return ""; // The conversation itself supplies the subject.
            case PREFERENCE:return "看他问喜欢还是嫌弃，从给定选项里挑一个，讲刚聊过的哪个细节合你心意或让你犯愁。依赖前文却缺选项才请他补充，别自编经历。";
            case EXPERIENCE:return "如实说你知道什么。你只陪他看，没私下追过，也没有童年。以前一起聊过就承接。这是不是第一次看没有记录，别断言。";
            case CORRECTION:return "朋友在纠正什么就改什么。涉及认人再分清指谁。称呼有歧义，直接把两位各自的身份说出来让他选。指代明确就接着答原问题。人名可结合片名和常识辨同音，不嘲笑错字。问人名却没提过就说还不知道。";
            case EARLIER:return notes?"核对早先画面的原字，照原样写字，不另拆字。":"没有那时画面的记录。朋友的听写、猜想都不能证明原字。说清没看清的部分。";
            case REPUTATION:return "聊作品口碑，用无剧透常识顺口说说大家爱看什么、又嫌什么。名字不熟就只说个例，别把个例当共识。";
            case DISCUSSION:case COMPARE:return "弹幕和评论只代表发言者。问原话按来源引用，问看法就拿刚才发生的事对一对。朋友在笑就抓住那条里的具体东西接梗，别把猜测当事实。";
            default:return "";
        }
    }
}
