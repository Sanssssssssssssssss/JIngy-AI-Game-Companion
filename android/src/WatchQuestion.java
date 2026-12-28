package cn.xiaojing.duo;

import java.util.regex.Pattern;

/** Which sources can answer this turn? Decide before the screen request. */
enum WatchQuestion {
    SCENE(true,false), DISCUSSION(false,true), COMPARE(true,true),
    AUDIO(false,false), PERSONAL(false,false), PREFERENCE(false,false), EXPERIENCE(false,false),
    CORRECTION(false,false), EARLIER(false,false), REPUTATION(false,false);

    final boolean image,crowd;
    WatchQuestion(boolean image,boolean crowd){this.image=image;this.crowd=crowd;}

    // Negation binds to a source, not the entire turn. "Don't read it all"
    // still needs the screen, whereas "ignore chat" excludes audience data.
    private static final String PUBLIC="弹幕|热评|评论区?|留言|(?:高赞|热门|楼主的?)回复|楼主|观众|网友|大伙|大家";
    private static final String NO="(?:别|甭|不(?:用|要|必|想)?|没(?:有)?|忽略|跳过|无视)";
    private static final String GAP="[^，,。！？!?；;\\n]";
    private static Pattern excluded(String sources){
        String term="(?:"+sources+")";
        return Pattern.compile("(?:"+NO+"(?:再|光|只|能|去|给我|帮我|再给我|都|要|想|一味){0,3}"
            +"(?:看|管|问|提|信|念|读|听|说|理|参考|复述|转述|引用|用|拿|凭|假设)|忽略|跳过|无视|不要|不用)"
            +GAP+"{0,4}"+term+"|"+term+"(?:就|都|先|可|你|咱|这次){0,3}"+NO+"(?:用|看|听|念|管|提|理|读|信|猜|算|参考)");
    }
    private static final Pattern EXCLUDE=excluded(PUBLIC);
    private static final Pattern NO_SCREEN=excluded("屏幕?|画面|镜头|字幕");
    private static final Pattern FEED=Pattern.compile(PUBLIC);
    private static final Pattern SPECIFIC=Pattern.compile("弹幕|热评|评论区?|留言|回复");
    private static final Pattern GENERAL=Pattern.compile("口碑|风评|普遍|评价如何|人气|(?:网上|别人|大家|大伙|观众|网友).{0,16}(?:怎么看|怎么评价|喜欢|觉得|好看).{0,12}(?:番|剧|片|动画|作品|系列|电影)");
    private static final Pattern VISIBLE=Pattern.compile("屏幕|画面|字幕|实物|(?:这|那|当前)个?镜头|[这那][一张幅]?(?:幕|行|张|帧)|片尾|对[一下照].{0,5}(?:片头|名单|署名)|[记计]分牌|排行榜|写着|显示|实际|[左右]边|手[上里]|[穿戴]的|长什么样|什么颜色|谁说|谁在说|读一下|现在.{0,6}(?:排|到|是|变|在|做|干|写|说)|这会儿.{0,12}(?:是|有|在|露|戴|穿)|眼前|这[个位]是|对照|改[价名]|变[成化了]|不一样|比起|比刚才");
    private static final Pattern PAIR=Pattern.compile("接[回着上]|继续.{0,4}(?:说|聊|答)|前一个问题|按我|你我|(?:[你我]|我们|咱[俩们])(?:刚[才刚]?|前头|之前|前面|当时|先前|起初|原来|到底|自己|还|都|各|又|最|一起|当初|前天|昨天|上周|上次|那时|一开始|才|说过的){0,4}(?:原话|劝|说|问|聊|提|讲|押|猜的|担心|怕|想|喜欢|选|放弃|约|答应|打赌)|[我你]小时候|咱[俩们].{0,6}(?:谁|哪个|看完|重看)|假想|记不记得|还记得");
    private static final Pattern PAST=Pattern.compile("(?:前面|当时|刚才|早先|之前|先前).{0,12}(?:[牌表单板卡]|名字|人名|写着|字样|原文|原字|写的|上写|怎么写)");
    private static final Pattern AMEND=Pattern.compile("听写|(?:打|写|敲|发|识别|听|认|念|说|记)错|同音|更正|纠正|我(?:是|刚才|刚刚)?[说问](?:你)?的是?|我指的|我指哪|我意思是|我是指|不是.{1,12}[，,]是");
    private static final Pattern LIFE=Pattern.compile("你(?:以前|之前|也|有|到底|平时|最|都|小时候|自己|是不是|真|真的|还){0,4}(?:看过|追过|看没看过|有没有看过|听说过|看没看|小时候|去过|玩过|读过)|你.{0,5}真.{1,4}过|假想");
    private static final Pattern TASTE=Pattern.compile("你(?:自己|最|更|会|平时|也|都|到底){0,4}(?:喜欢|爱看|选|想|喜不喜欢|愿意|偏爱|推荐|站哪|更想|[二三]选一)|要是(?:你|咱)|换[作成]你|你呢|这[部个]?(?:剧|番|片|动画|电影|作品|系列).{0,10}(?:好看|值得|喜欢|推荐)");

    private static final Pattern SOUND=Pattern.compile("听(?:得出|出来|清|到|见)|光听|只听|声音|声线|配音|原声|音轨|音色|口播");
    private static final Pattern SOCIAL=Pattern.compile("聊聊|说回|帮我想|我(?:今天|明[天晚早]|今晚|昨[晚天]|最近|下周|后天)|[你我]的?原话|[你我]刚才.{0,8}来着");
    private static final Pattern NOW=Pattern.compile("猜中|猜对|猜错|赢了|认输|算数|发生了|紧张|现在|快看|刚刚又|[进出][去来]的|眼下");

    private static final Pattern COMMENTS=Pattern.compile("热评|评论区?|留言|楼主|高赞回复|热门回复");
    static boolean comments(String q){return COMMENTS.matcher(q).find();}

    static boolean ignoreCrowd(String q){return EXCLUDE.matcher(q).find();}

    static WatchQuestion of(String text,boolean aside){
        if(aside)return COMPARE;
        String q=text==null?"":text;
        boolean exclude=ignoreCrowd(q);
        boolean noScreen=NO_SCREEN.matcher(q).find();
        boolean visible=!noScreen&&VISIBLE.matcher(q).find();
        if(!exclude&&FEED.matcher(q).find()&&(SPECIFIC.matcher(q).find()||!GENERAL.matcher(q).find()))
            return visible?COMPARE:DISCUSSION;
        if(visible)return SCENE;
        if(noScreen&&SOUND.matcher(q).find())return AUDIO;
        if(PAST.matcher(q).find())return EARLIER;
        if(AMEND.matcher(q).find())return CORRECTION;
        if(GENERAL.matcher(q).find())return REPUTATION;
        if(LIFE.matcher(q).find())return EXPERIENCE;
        if(TASTE.matcher(q).find())return PREFERENCE;
        if(noScreen||SOCIAL.matcher(q).find()||PAIR.matcher(q).find()&&!NOW.matcher(q).find())return PERSONAL;
        return SCENE;
    }

    String focus(boolean notes){
        switch(this){
            case AUDIO:return "没有原声音轨。坦白听不到，不从画面或别人的话猜。";
            case PERSONAL:return "接朋友自己的话题，不把它拉回视频。问你还记不记得就直接说细节，别埋汰朋友。朋友说的是他的，小鲸说的是你的。分清最新选择和起初的选择，按他问的顺序回答。";
            case PREFERENCE:return "用你自己的口吻选，前面表过态就接上那个选择，给个你在意的小细节。不必打赌。";
            case EXPERIENCE:return "问你自己的经历就直说。你是现在陪他看的，没有自己的童年，没私下追过。假设只是假设。说完就好，不另起话题。";
            case CORRECTION:return "先分清指谁。称呼有歧义，直接把两位各自的身份说出来让他选。指代明确就接着答原问题。人名可结合片名和常识辨同音，不嘲笑错字。没提过名字就说还不知道。";
            case EARLIER:return notes?"核对早先画面的原字，照原样写字，不另拆字。":"没有那时画面的记录。朋友的听写、猜想都不能证明原字。说清没看清的部分。";
            case REPUTATION:return "分清作品的一般评价和身边几个人的意见。熟悉的作品可说无剧透的常见看法。不了解或样本不足就坦白，只说你知道的分歧。";
            case DISCUSSION:case COMPARE:return "分清屏幕、弹幕和评论，各说各的。只回应问到的那一条。问你怎么听出来的、为什么，就用前文发生过的事说明理由。单条发言不代表大家。";
            default:return "";
        }
    }
}
