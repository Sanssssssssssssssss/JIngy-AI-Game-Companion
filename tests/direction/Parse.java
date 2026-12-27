package cn.xiaojing.duo;

import java.nio.charset.StandardCharsets;
import org.json.JSONArray;
import org.json.JSONObject;

/** Read the same synthetic packets used by the browser and emit just the validated stage fields. */
public final class Parse {
    public static void main(String[] args)throws Exception{
        JSONArray rows=new JSONArray(new String(System.in.readAllBytes(), StandardCharsets.UTF_8));
        JSONArray out=new JSONArray();
        for(int i=0;i<rows.length();i++){
            JSONObject row=rows.getJSONObject(i);
            Performance p=Performance.parse(row,row.getString("line"),row.getString("mood"));
            out.put(new JSONObject().put("cue",p.cue).put("intensity",p.intensity).put("beats",p.beats));
        }
        System.out.write(out.toString().getBytes(StandardCharsets.UTF_8));
    }
}
