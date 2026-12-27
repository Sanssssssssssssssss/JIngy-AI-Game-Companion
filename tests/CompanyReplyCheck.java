package cn.xiaojing.duo;

import java.util.HashSet;

/** Explicit support requests must not mask a question, a quiet request or a hint. */
public class CompanyReplyCheck {
    public static void main(String[] args){
        for(String q:new String[]{"又卡这儿了，别告诉我答案啊。","这关打不过，你就陪我一会儿。","小鲸，我卡住了，不要剧透！",
                "卡关了，别给我提示。","我还是过不去，先别教我吧。","这里解不开，你陪我就好。"}){
            var used=new HashSet<String>();
            for(int i=0;i<3;i++){
                String line=CompanyReply.choose(q,used::contains);
                assert line!=null&&used.add(line):q;
            }
            assert CompanyReply.choose(q,used::contains)==null;
        }
        for(String q:new String[]{"我卡住了，告诉我答案啊。","我又卡关了，给我一点提示。","卡在这了，不要剧透，但我该按哪个键？",
                "卡住了，你先别说话。","我想安静待会。","卡住了，为什么不给我答案？","我刚才卡在哪儿？",
                "卡这儿了，别告诉我答案，讲一下前面的剧情。","卡了，别剧透？","上屏台词：又卡这儿了，别告诉我答案啊。",
                "又卡了，别告诉我答案，帮我查攻略。","别告诉我答案啊。","卡了，别给我提示，那个暗号是什么？"})
            assert !CompanyReply.matches(q):q;
        System.out.println("PASS support only, decline repetition, exclude questions, mixed intents and quiet requests");
    }
}
