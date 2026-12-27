package cn.xiaojing.duo;

import java.text.Normalizer;
import java.util.List;
import java.util.Locale;

/** Provenance of a single observation. Never use player-supplied OCR as a session key. */
final class ScreenSource {
    final String kind,window;
    final long mediaMs;
    private ScreenSource(String kind,String window,long mediaMs){
        this.kind=kind;this.window=window;this.mediaMs=mediaMs;
    }
    static ScreenSource game(CharSequence title){
        return new ScreenSource("game",title==null?"":title.toString(),-1);
    }
    // Reserved for an explicit player timeline. No video capture permission is implied.
    static ScreenSource video(String item,long position){
        if(position<0||item==null||item.isEmpty())throw new IllegalArgumentException();
        return new ScreenSource("video",item,position);
    }
    boolean visibleAt(ScreenSource now){
        return kind.equals(now.kind)&&window.equals(now.window)&&mediaMs<=now.mediaMs;
    }
    private static String normal(String s){
        return Normalizer.normalize(s,Normalizer.Form.NFKC).trim().toLowerCase(Locale.ROOT).replaceAll("\\s+"," ");
    }
    String otherGame(String selected,List<String> known){
        if(!kind.equals("game")||window.isEmpty()||window.length()>180)return "";
        String label=normal(window).replaceFirst("^ppsspp(?: gold)?(?: v?[0-9.]+)?\\s+[-–—|:]\\s+","")
            .replaceFirst("\\s+[-–—|:]\\s+ppsspp(?: gold)?$","").replaceFirst("\\.(iso|cso|pbp)$","");
        if(label.length()<2||label.equals(normal(selected))||label.startsWith("ppsspp"))return "";
        String match="";
        for(String name:known)if(label.equals(normal(name))){
            if(!match.isEmpty())return "";
            match=name;
        }
        return match;
    }
}
