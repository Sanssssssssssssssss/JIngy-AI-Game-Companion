package cn.xiaojing.duo;

/** A snapshot of two distinct pages of one visible window. Never persisted. */
final class PageHistory {
    static final long TTL=45_000;
    // One uninterrupted visit to a page. Hold the original signature, never a JPEG.
    static final class Mark {
        private final int[] origin;
        private Mark(int[] key){origin=key;}
    }
    static final class Page {
        final byte[] image;
        final int[] key;
        final long version,at,captionAt;
        final String window,lastSentence,speaker;
        final int[] captionKey;
        final Mark mark;
        Page(byte[] image,int[] key,long version,long at,String window,String text,String speaker,Mark mark,long captionAt){
            this.image=image;this.key=key;this.version=version;this.at=at;this.window=window;lastSentence=text;
            this.speaker=speaker;this.mark=mark;captionKey=text==null?null:mark.origin;this.captionAt=captionAt;
        }
        boolean valid(long v,long now){return version==v && now>=at && now-at<TTL;}
        Page withText(String text,String name){return new Page(image,key,version,at,window,text,name,mark,at);}
        // A passive refresh may keep a page visible but cannot renew its OCR for a new answer.
        boolean freshCaption(long now){
            return lastSentence!=null && !lastSentence.isEmpty() && now>=captionAt && now-captionAt<TTL;
        }
    }
    static final PageHistory EMPTY=new PageHistory(null,null);
    private final Page latest,older;
    private PageHistory(Page latest,Page older){this.latest=latest;this.older=older;}

    PageHistory forWindow(String name){
        return latest!=null&&latest.window.equals(name)?this:EMPTY;
    }
    PageHistory expire(long version,long now){
        return expire(version,now,TTL);
    }
    PageHistory expire(long version,long now,long span){
        if(latest==null || !latest.valid(version,now)||now-latest.at>=span)return EMPTY;
        return older!=null && (!older.valid(version,now)||now-older.at>=span)?new PageHistory(latest,null):this;
    }
    // A newer passive read may contradict the page while it awaits confirmation.
    // Exclude it only for this opening. Keep both pages for later comparisons.
    PageHistory forOpening(long now,long sampledAt,int[] sample){
        if(latest==null||sampledAt>now)return this;
        Page page=latest.at<=now?latest:older;
        return page!=null&&page.at<sampledAt&&changed(sample,page.key)?EMPTY:this;
    }
    // The decoder can report when a word began after a newer page has arrived.
    Page latestBefore(long version,long now,long maxAge){
        if(latest==null||latest.version!=version||maxAge<0)return null;
        Page page=latest.at<=now?latest:older;
        return page!=null&&page.at>=0&&page.valid(version,now)&&now-page.at<=maxAge?page:null;
    }
    Page previous(int[] key,long version,long now){
        return previous(key,version,now,PageHistory::changed);
    }
    Page previous(int[] key,long version,long now,java.util.function.BiPredicate<int[],int[]> different){
        if(latest==null || !latest.valid(version,now))return null;
        if(different.test(key,latest.key))return latest;
        return older!=null && older.valid(version,now) && different.test(key,older.key)?older:null;
    }
    PageHistory retain(byte[] image,int[] key,long version,long now){
        return retain(image,key,version,now,"");
    }
    PageHistory retain(byte[] image,int[] key,long version,long now,String window){
        return retain(image,key,version,now,window==null?"":window,PageHistory::changed);
    }
    PageHistory retain(byte[] image,int[] key,long version,long now,java.util.function.BiPredicate<int[],int[]> different){
        return retain(image,key,version,now,"",different);
    }
    private PageHistory retain(byte[] image,int[] key,long version,long now,String window,java.util.function.BiPredicate<int[],int[]> different){
        // Both capture workers report the time of acquisition, not the callback time.
        if(latest!=null && now<latest.at)return this;
        if(image==null || key==null || version<0)return EMPTY;
        // PPSSPP can change the game without replacing its Android window.
        boolean same=latest!=null && latest.valid(version,now) && window.equals(latest.window);
        Page prev=same?previous(key,version,now,different):null;
        boolean keep=same && prev!=latest && sameLine(key,latest.mark.origin);
        return new PageHistory(new Page(image,key,version,now,window,keep?latest.lastSentence:null,
                keep?latest.speaker:"",keep?latest.mark:new Mark(key),keep?latest.captionAt:0),prev);
    }
    String cached(int[] key,long version,long now){
        return latest!=null && latest.valid(version,now) && latest.captionKey!=null
                && !changed(key,latest.key) && sameLine(key,latest.captionKey)?latest.lastSentence:null;
    }
    Page currentCaption(int[] key,long version,long now){
        return latest!=null && latest.freshCaption(now) && cached(key,version,now)!=null?latest:null;
    }
    Mark mark(byte[] image){
        if(latest!=null && latest.image==image)return latest.mark;
        return older!=null && older.image==image?older.mark:null;
    }
    // Do not promote an older page when a delayed transcription comes back.
    PageHistory caption(Mark mark,String text,String name){
        if(latest!=null && latest.mark==mark)return new PageHistory(latest.withText(text,name),older);
        if(older!=null && older.mark==mark)return new PageHistory(latest,older.withText(text,name));
        return this;
    }
    // A few letters can change without triggering a whole-page transition.
    // Captions, replay follow-ups and retries must agree on which text is visible.
    static boolean sameLine(int[] a,int[] b){
        if(changed(a,b))return false;
        // A blinking end marker can cover a small block of adjacent samples.
        // Compare to the original caption, never to a drifting last sample.
        int changes=0,left=80,right=-1,first=-1;
        for(int i=80*30;i<a.length;i++){
            // The top edge includes moving scenery above the subtitles. Use
            // the scene threshold there, keeping full sensitivity on the text.
            if(Math.abs(a[i]-b[i])<=(i<80*32?92:52))continue;
            if(first<0)first=i/80;
            left=Math.min(left,i%80);
            right=Math.max(right,i%80);
            if(++changes>6 && (right-left>4 || i/80-first>4 || changes>18))return false;
        }
        return true;
    }
    static boolean changed(int[] a,int[] b){
        if(a==null||b==null)return true;
        int count=0,subtitle=0,strong=0,nameInk=0;
        for(int i=0;i<a.length;i++){
            int difference=Math.abs(a[i]-b[i]);
            if(difference<=92)continue;
            if(++count>220)return true;
            // The name plate sits above the dialogue on the Duo's 80x48
            // grid. Two bright strokes can change while the line stays put.
            // Ignore fading pad controls and leave the cursor below it alone.
            if(i>=80*27 && i<80*32 && i%80<17 && difference>190
                    && Math.max(a[i],b[i])>510 && ++nameInk>=2)return true;
            if(i>=80*31 && i%80>3 && i%80<75){
                subtitle++;
                if(difference>190)strong++;
            }
        }
        // Translucent controls fade on both sides of the text box. A real
        // added line is either concentrated there or has a strong ink change.
        return subtitle>26 && (count-subtitle<26 || strong*3>=subtitle || strong>28);
    }
}
