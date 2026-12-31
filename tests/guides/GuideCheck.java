package cn.xiaojing.duo;

import java.util.*;
import org.json.*;

/** No sockets. Check the actual provider packets before discarding the fixture. */
final class GuideCheck {
    public static void main(String[] args) throws Exception {
        ProviderCheck.offline();
        if (args.length == 3) {
            for (int i = 0; i < Integer.parseInt(args[2]); i++)
                ProviderCheck.replies.add(ProviderCheck.answer("收到。"));
            GuideBench.main(args);
            assert ProviderCheck.replies.isEmpty();
            return;
        }
        JSONObject step = new JSONObject(ProviderCheck.answer(""));
        var fn = new JSONObject().put("name", "progress")
                .put("arguments", new JSONObject().put("line", "让我看看。").toString());
        var call = new JSONObject().put("id", "test").put("type", "function").put("function", fn);
        step.getJSONArray("choices").getJSONObject(0).put("finish_reason", "tool_calls")
                .getJSONObject("message").put("tool_calls", new JSONArray().put(call))
                .put("reasoning_content", "private_marker");
        ProviderCheck.replies.add(step.put("usage", new JSONObject().put("total_tokens", 21)).toString());
        ProviderCheck.replies.add(new JSONObject(ProviderCheck.answer("去蓝塔。"))
                .put("usage", new JSONObject().put("total_tokens", 32)).toString());
        ProviderCheck.replies.add(ProviderCheck.answer("塔顶。"));
        ProviderCheck.codes.addAll(List.of(200, 200, 200, 429));
        ProviderCheck.retryAfter = "1";
        GuideBench.main(args);
        assert ProviderCheck.sent.size() == 4;
        assert messages(1).contains("private_marker");
        String first = messages(0), follow = messages(2), fresh = messages(3);
        assert first.contains("青石在哪") && !first.contains("第几层") && !first.contains("fixture-one");
        assert follow.contains("去蓝塔") && follow.contains("第几层");
        assert !fresh.contains("青石在哪") && !fresh.contains("去蓝塔");
    }

    private static String messages(int step) throws Exception {
        return ProviderCheck.sent.get(step).packet().getJSONArray("messages").toString();
    }
}
