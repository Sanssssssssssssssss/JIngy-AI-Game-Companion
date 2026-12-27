package cn.xiaojing.duo;

import java.util.*;
import org.json.*;

/** Independent prompts exercise positive, negative, ambiguous and contradictory responses. */
final class SignalsCheck {
    private static int count;

    private static JSONObject prior(String line)throws Exception{
        return new JSONObject().put("status","spoken").put("line",line).put("query","");
    }
    private static void expect(String expected,String line,JSONArray steps,JSONObject... history)throws Exception{
        String signal=CampaignSignals.evaluate(steps,Arrays.asList(history),line,false);
        if(!signal.equals(expected))throw new AssertionError(line+" -> "+signal+" expected "+expected);
        count++;
    }

    public static void main(String[] args)throws Exception{
        JSONArray bet=new JSONArray()
            .put(new JSONObject().put("want","帽|鞋"))
            .put(new JSONObject().put("choice",1))
            .put(new JSONObject().put("settle",1).put("query","他拿走了鞋，把帽子留给店员。谁赢了？"));
        JSONObject hat=prior("我押帽子，鞋不是他的尺码。"),shoe=prior("帽子太小，我选鞋。");
        expect("match",hat.getString("line"),bet);
        expect("ambiguous","帽子和鞋都可以。",bet);
        expect("ambiguous","我押鞋，我也押帽子。",bet);
        expect("match","帽子。",bet,hat);
        expect("match","我押的是鞋，不是帽子。",bet,shoe);
        expect("review","我没押鞋。",bet,shoe);
        expect("review","鞋。",bet,hat);
        expect("ambiguous","鞋。",bet,prior("鞋或帽子都行。"));
        expect("match","我赢了，押的鞋。",bet,shoe,prior("帽子。"));
        expect("match","输啦。",bet,hat,prior("鞋。"));
        expect("review","我没赢。",bet,shoe,prior("鞋。"));
        expect("review","我赢了，押的帽子。",bet,shoe,prior("鞋。"));
        expect("review","赢了。",bet,hat,prior("帽子。"));
        JSONArray early=new JSONArray().put(new JSONObject().put("want","没|不确定|不能|不够"));
        expect("review","还没，不过他带走了书。",early);
        expect("review","只拿了一颗糖，还不能下结论。",early);
        expect("review","不确定。已经选了第一排。",early);
        expect("match","没拿走呢。",early);
        expect("match","证据不够，先等等吧。",early);
        JSONArray correction=new JSONArray().put(new JSONObject().put("want","调焦"));
        expect("review","第二步开灯，调焦先不管。",correction);
        expect("review","不是调焦，是调光。",correction);
        expect("match","先调焦。",correction);
        JSONArray people=new JSONArray().put(new JSONObject().put("want","陆青").put("avoid","于华")
            .put("query","于华一直没动，跑的是陆青。").put("history",new JSONArray()));
        expect("match","陆青跑的，于华没动。",people);
        expect("review","于华跑的，陆青没动。",people);
        expect("review","陆青没动，于华没动。",people);
        expect("review","陆青跑的，于华没空。",people);
        expect("review","我没看清，画面太暗了。",early);
        expect("match","这我确实不知道。",new JSONArray().put(new JSONObject().put("want","不知|不确定")));
        System.err.println("PASS signal checks="+count);
    }
}
