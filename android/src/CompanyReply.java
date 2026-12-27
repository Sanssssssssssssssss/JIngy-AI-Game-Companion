package cn.xiaojing.duo;

import java.util.function.Predicate;
import java.util.regex.Pattern;

/** A player asking only for company can get a local response if the provider stalls. */
final class CompanyReply {
    static final int AFTER_MS=7500;
    static final String ROUTE="本机陪伴";
    private static final Pattern OFFER=Pattern.compile(
        "(?:小鲸)?(?:我)?(?:这关|这里|这儿|这段|这个谜题)?(?:又|还是|还|一直|有点)?"
        +"(?:卡(?:关|在?[这那](?:儿|里)?)?(?:住)?了?|打不过|过不去|解不开|想不出来)"
        +"[呀啊啦呢]?(?:(?:先)?(?:别|不要|不用)(?:直接)?(?:告诉我答案|给我答案|说答案|给我提示|提示我|剧透|教我|查攻略)"
        +"|(?:你)?(?:就)?陪我(?:一会儿?|待着|玩|就好|就行))(?:呀|啊|哈|哦|嘛|吧|就好|就行)?");
    private static final String[] COMPANY={
        "关心|不说，我挪近点儿陪你。",
        "倾听|嗯，你慢慢想。我不剧透。",
        "关心|慢慢来，想多久都行。"
    };
    private static final String[] RETRY={
        "倾听|欸，我忍住。你接着试。",
        "关心|再来嘛，我又不赶时间。",
        "倾听|我就坐这儿看你跟它较劲。"
    };
    static boolean matches(String query){
        return query.length()<=48&&OFFER.matcher(query.replaceAll("[\\s，,。！!…]","")).matches();
    }
    static String choose(String query,Predicate<String> repeated){
        if(!matches(query))return null;
        String[] options=query.matches(".*(?:又|还是|一直).*")?RETRY:COMPANY;
        for(String option:options)if(!repeated.test(option))return option;
        return null;
    }
}
