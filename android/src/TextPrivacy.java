package cn.xiaojing.duo;

import java.util.regex.Pattern;

/** The same exclusion rules apply to public quotes and saved dialogue. */
final class TextPrivacy {
    private TextPrivacy(){}
    private static final Pattern PRIVATE=Pattern.compile(
        "(?i)密码|口令|密钥|秘钥|手机|电话|住址|地址|身份证|邮箱|微信|账号|验证码|银行卡|真名|我叫[\\p{L}]{2,4}$"
        +"|token|bearer|password|api.?key|(?:sk|rc)-|https?[:：]|@|\\d{6}");
    // Preserve word boundaries when distinguishing English game prompts from long keys.
    private static final Pattern LONG_KEY=Pattern.compile("(?i)[a-z0-9_/-]{20}");
    private static final Pattern SEPARATORS=Pattern.compile("[ .－-]");
    static boolean sensitive(String text){
        String compact=SEPARATORS.matcher(text).replaceAll("");
        return PRIVATE.matcher(compact).find()||PRIVATE.matcher(text.replace(" ","")).find()||LONG_KEY.matcher(text).find();
    }
}
