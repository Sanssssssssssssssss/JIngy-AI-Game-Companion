package cn.xiaojing.duo;

import java.util.Arrays;

/** Replay synthetic 80x48 signatures against the production two-page cache. */
public final class PageHistoryCheck {
    private static final int BAND=80*36+8;
    private static final long WINDOW=(1L<<60)+75, NOW=65_000;
    private static final String QUOTE="今天下雨。";
    private static int failed;

    private static void check(String label,boolean pass) {
        System.out.println((pass?"ok ":"fail ")+label);
        if(!pass)failed++;
    }
    private static int[] paint(int[] source,int pos,int size) {
        int[] page=source.clone();
        Arrays.fill(page,pos,pos+size,900);
        return page;
    }
    private static int[] name(int[] source,int... samples){
        int[] page=source.clone();
        for(int row=0;row<3;row++)System.arraycopy(samples,row*5,page,(28+row)*80+6,5);
        return page;
    }
    private static boolean page(PageHistory.Page p,byte[] image,String text){
        return p!=null && p.image==image && java.util.Objects.equals(p.lastSentence,text);
    }
    // Feed measured screenshot signatures through the same two-page sequence
    // that previously evicted the last subtitle as PPSSPP's controls faded.
    private static void cadence(int[] a,int[] b,int[] c){
        // Sweep the player's first press across a full fast interval, allowing
        // 90 ms per capture. The middle line is fully rendered for 1.5 s.
        byte[] initial={21},middle={22};
        int hits=0;
        for(int start=800;start<1570;start+=10){
            PageCadence timer=new PageCadence();
            timer.reading(0);
            PageHistory h=PageHistory.EMPTY.retain(initial,a,WINDOW,0);
            for(int t=630;t<start+1500;t+=timer.delay()+90){
                boolean mid=t>=start;
                int[] key=mid?b:a;
                if(timer.inspect(key,t,true))h=h.retain(mid?middle:initial,key,WINDOW,t);
            }
            if(page(h.previous(c,WINDOW,start+1500),middle,null))hits++;
        }
        check("1500ms_middle_page_during_read_77_offsets",hits==77);
        // A one-frame flash must not evict a real page. Sustained motion should
        // leave burst mode, and a static screen should fall back to idle.
        PageCadence timer=new PageCadence();
        timer.inspect(a,0,true);
        check("ignore_flash",!timer.inspect(b,620,true)&&!timer.inspect(a,1210,true));
        for(long t=2000;t<9000;t+=timer.delay())timer.inspect(a,t,true);
        check("rest_after_reading",timer.delay()>=1500);
        timer=new PageCadence();
        int shots=0;
        for(int t=0;t<60000;t+=timer.delay()){
            timer.inspect(++shots%2==0?a:b,t,true);
        }
        check("sustained_motion_budget",shots<85);
    }
    private static void replay(String path){
        int[][] key=new int[11][80*48];
        try(java.io.DataInputStream in=new java.io.DataInputStream(new java.io.FileInputStream(path))){
            for(int[] image:key)for(int i=0;i<image.length;i++)image[i]=in.readUnsignedShort();
        }catch(java.io.IOException e){throw new AssertionError(e);}
        cadence(key[1],key[3],key[5]);
        for(int i=6;i<key.length;i++){
            byte[] frame={(byte)i};
            PageHistory same=PageHistory.EMPTY.retain(frame,key[i],WINDOW,0);
            PageHistory.Mark pending=same.mark(frame);
            for(int j=6;j<key.length;j++)same=same.retain(new byte[]{(byte)j},key[j],WINDOW,j*550);
            same=same.caption(pending,QUOTE,"小泉");
            check("device_scenery_and_cursor_"+i,QUOTE.equals(same.cached(key[i],WINDOW,6200))
                    && same.cached(key[1],WINDOW,6400)==null);
        }
        check("device_arrow",!PageHistory.changed(key[0],key[1]));
        check("device_controls_1",!PageHistory.changed(key[2],key[3]));
        check("device_controls_2",!PageHistory.changed(key[4],key[5]));
        check("device_new_page",PageHistory.changed(key[1],key[2]));
        check("device_added_row",PageHistory.changed(key[3],key[4]) && PageHistory.changed(key[3],key[5]));
        byte[] a={11},b={12};
        PageHistory submitted=PageHistory.EMPTY.retain(a,key[0],WINDOW,0);
        PageHistory h=submitted.caption(submitted.mark(a),QUOTE,"小泉")
                .retain(b,key[1],WINDOW,1500).retain(new byte[]{13},key[2],WINDOW,3800);
        check("device_arrow_kept_prior",page(h.previous(key[3],WINDOW,6000),b,QUOTE));
        PageHistory refreshed=submitted.retain(b,key[1],WINDOW,1500).caption(submitted.mark(a),QUOTE,"小泉");
        check("device_arrow_pending_read",QUOTE.equals(refreshed.cached(key[1],WINDOW,1600))
                && refreshed.cached(key[2],WINDOW,1600)==null);
        check("device_speaker_only_on_matching_page",refreshed.currentCaption(key[1],WINDOW,1600)!=null
                && refreshed.currentCaption(key[2],WINDOW,1600)==null);
        submitted=PageHistory.EMPTY.retain(b,key[3],WINDOW,0);
        h=submitted.caption(submitted.mark(b),QUOTE,"小泉")
                .retain(new byte[]{14},key[4],WINDOW,1800).retain(new byte[]{15},key[5],WINDOW,6400);
        check("device_fade_kept_prior",page(h.previous(key[5],WINDOW,8200),b,QUOTE));
    }
    private static void atSpeechStart(){
        int[] a=new int[80*48], b=paint(a,BAND,45);
        byte[] first={1},next={2},other={3};
        String name="PPSSPP — 星 港  [DISC 1]";
        PageHistory h=PageHistory.EMPTY.retain(first,a,WINDOW,NOW,name);
        PageHistory.Mark mark=h.mark(first);
        h=h.caption(mark,QUOTE,"小泉").retain(next,b,WINDOW,NOW+900,name);
        PageHistory.Page opening=h.latestBefore(WINDOW,NOW+700,700);
        check("voice_page_before_turn",page(opening,first,QUOTE)&&name.equals(opening.window)
                &&opening.at==NOW&&"小泉".equals(opening.speaker));
        check("voice_page_expired_before_next",h.latestBefore(WINDOW,NOW+701,700)==null);
        check("voice_page_on_turn",page(h.latestBefore(WINDOW,NOW+900,0),next,null));
        check("voice_page_reject_future_and_other_window",h.latestBefore(WINDOW,NOW-1,2000)==null
                &&h.latestBefore(WINDOW+1,NOW+901,2000)==null&&h.latestBefore(WINDOW,NOW+900,-1)==null);
        check("voice_page_retention_limit",h.latestBefore(WINDOW,NOW+900+PageHistory.TTL,Long.MAX_VALUE)==null);

        // Same PPSSPP window, same pixels, different title. A late transcription
        // cannot resurrect the previous game's dialogue or speaker.
        PageHistory switched=h.retain(other,b,WINDOW,NOW+1000,"PPSSPP — 星 港  [DISC 2]")
                .caption(h.mark(next),"前一局的字幕","馆长");
        check("voice_game_changed_without_window_change",switched.previous(a,WINDOW,NOW+1100).image==other
                &&switched.previous(b,WINDOW,NOW+1100)==null&&switched.cached(b,WINDOW,NOW+1100)==null
                &&switched.latestBefore(WINDOW,NOW+950,500)==null);
    }
    public static void main(String[] args){
        atSpeechStart();
        int[] a=new int[80*48], b=paint(a,BAND,45), c=paint(a,BAND+160,40);
        byte[] ia={1}, ib={2}, ic={3};
        PageHistory empty=PageHistory.EMPTY;
        PageHistory pending=empty.retain(ia,a,WINDOW,NOW);
        PageHistory.Mark requested=pending.mark(ia);
        PageHistory first=pending.caption(requested,QUOTE,"小泉");
        PageHistory both=first.retain(ib,b,WINDOW,NOW+1000);

        check("cold_start",empty.previous(a,WINDOW,NOW)==null);
        check("ignore_idle_repaint",first.previous(a.clone(),WINDOW,NOW+1)==null);
        check("quick_turn_before_poll",page(first.previous(b,WINDOW,NOW+1),ia,QUOTE));
        check("current_signature_selects_previous",page(both.previous(b,WINDOW,NOW+1001),ia,QUOTE));
        check("new_signature_selects_most_recent",page(both.previous(c,WINDOW,NOW+1001),ib,null));
        check("revisit_A_after_B",page(both.previous(a,WINDOW,NOW+1001),ib,null));
        check("whole_scene_changed",PageHistory.changed(a,paint(a,80*3,540)));

        PageHistory delayed=both.caption(requested,"补全的句子","小泉").caption(both.mark(ib),"下一行","小泉");
        check("speaker_follows_caption","小泉".equals(delayed.previous(b,WINDOW,NOW+1100).speaker));
        check("late_caption_keeps_order",page(delayed.previous(b,WINDOW,NOW+1100),ia,"补全的句子")
                && page(delayed.previous(c,WINDOW,NOW+1100),ib,"下一行"));
        check("immutable_reader_snapshot",page(both.previous(b,WINDOW,NOW+1100),ia,QUOTE));
        check("do_not_alias_identical_bytes",page(both.caption(both.mark(ib.clone()),"串台","小泉")
                .previous(c,WINDOW,NOW+1100),ib,null));
        PageHistory third=delayed.retain(ic,c,WINDOW,NOW+2000).caption(requested,"迟到","小泉");
        check("ignore_evicted_caption",page(third.previous(c,WINDOW,NOW+2001),ib,"下一行")
                && page(third.previous(a,WINDOW,NOW+2001),ic,null));

        int[] sparkle=paint(a,80*8,15),cursor=paint(a,BAND,3);
        byte[] newA={4};
        PageHistory jitter=first.retain(newA,sparkle,WINDOW,NOW+150);
        check("portrait_jitter_keeps_quote",page(jitter.previous(b,WINDOW,NOW+160),newA,QUOTE));
        check("cursor_jitter_keeps_quote",page(first.retain(newA,cursor,WINDOW,NOW+150)
                .previous(b,WINDOW,NOW+160),newA,QUOTE));
        int[] marker=paint(paint(paint(a,BAND,4),BAND+80,4),BAND+160,4);
        check("animated_end_marker_keeps_quote",page(first.retain(newA,marker,WINDOW,NOW+150)
                .previous(b,WINDOW,NOW+160),newA,QUOTE));
        // Keep the line and portrait identical. Only the name glyphs differ,
        // sampled from edition30/game-b and game-d on the 80x48 grid.
        int[] nameA=name(a,919,822,473,893,813, 805,703,484,825,758, 664,628,473,698,761);
        int[] nameB=name(a,789,630,573,530,666, 983,660,689,700,518, 634,743,483,468,765);
        PageHistory submitted=empty.retain(ia,nameA,WINDOW,NOW);
        PageHistory.Mark oldName=submitted.mark(ia);
        PageHistory named=submitted.caption(oldName,QUOTE,"小泉");
        check("name_only_change_rejects_cached_speaker",named.currentCaption(nameB,WINDOW,NOW+50)==null
                && named.cached(nameB,WINDOW,NOW+50)==null);
        PageHistory renamed=submitted.retain(ib,nameB,WINDOW,NOW+100).caption(oldName,QUOTE,"小泉");
        check("late_caption_stays_with_previous_speaker",renamed.currentCaption(nameB,WINDOW,NOW+150)==null
                && page(renamed.previous(nameB,WINDOW,NOW+150),ia,QUOTE));
        int[] blinking=nameA.clone();
        System.arraycopy(marker,80*36,blinking,80*36,80*3);
        check("marker_below_name_keeps_speaker",named.currentCaption(blinking,WINDOW,NOW+100)!=null
                && named.previous(blinking,WINDOW,NOW+100)==null);
        int[] scattered=paint(paint(a,BAND,4),BAND+80+20,4);
        check("separate_glyphs_invalidate_quote",page(first.retain(newA,scattered,WINDOW,NOW+150)
                .previous(b,WINDOW,NOW+160),newA,null));
        check("small_subtitle_edit_evicts_quote",page(first.retain(newA,paint(a,BAND,14),WINDOW,NOW+150)
                .previous(b,WINDOW,NOW+160),newA,null));

        // A player opens the microphone, turns a page while waiting for OCR and
        // immediately asks to hear the previous line. Its bytes have been replaced.
        PageHistory resampled=pending.retain(newA,marker,WINDOW,NOW+250);
        PageHistory spoken=resampled.caption(requested,QUOTE,"小泉");
        check("same_page_refresh_during_read",requested!=null && resampled.mark(newA)==requested
                && resampled.mark(ia)==null && QUOTE.equals(spoken.cached(a,WINDOW,NOW+500)));
        PageHistory inVoice=resampled.retain(ib,b,WINDOW,NOW+1000).caption(requested,QUOTE,"小泉");
        check("caption_after_refresh_and_turn",page(inVoice.previous(b,WINDOW,NOW+1200),newA,QUOTE)
                && page(inVoice.previous(c,WINDOW,NOW+1200),ib,null));
        PageHistory revisit=resampled.retain(ib,b,WINDOW,NOW+1000)
                .retain(ia,a,WINDOW,NOW+1200).caption(requested,"迟到","小泉");
        check("late_caption_cannot_claim_revisited_page",revisit.cached(a,WINDOW,NOW+1300)==null
                && page(revisit.previous(a,WINDOW,NOW+1300),ib,null));
        PageHistory retyped=pending.retain(newA,scattered,WINDOW,NOW+300).retain(ia,a,WINDOW,NOW+600);
        check("late_caption_cannot_claim_retyped_line",retyped.caption(requested,"迟到","小泉")
                .cached(a,WINDOW,NOW+700)==null);
        check("late_caption_cannot_cross_window",pending.retain(newA,a,WINDOW+1,NOW+300)
                .caption(requested,"迟到","小泉").cached(a,WINDOW+1,NOW+500)==null);
        check("late_caption_cannot_cross_expiry",pending.retain(newA,a,WINDOW,NOW+45_000)
                .caption(requested,"迟到","小泉").cached(a,WINDOW,NOW+45_001)==null);
        check("repeat_only_latest",inVoice.cached(a,WINDOW,NOW+1200)==null);
        check("repeat_requires_unchanged_text",spoken.cached(scattered,WINDOW,NOW+1200)==null);
        check("speaker_requires_verified_caption",pending.currentCaption(a,WINDOW,NOW)==null
                && "小泉".equals(first.currentCaption(a,WINDOW,NOW).speaker));
        check("fresh_caption_rejects_small_text_edit",!PageHistory.changed(a,scattered)
                && first.currentCaption(scattered,WINDOW,NOW+500)==null);
        check("fresh_caption_requires_window_and_time",first.currentCaption(a,WINDOW+1,NOW+500)==null
                && first.currentCaption(a,WINDOW,NOW-1)==null && first.currentCaption(null,WINDOW,NOW+500)==null);
        PageHistory steady=first.retain(newA,a,WINDOW,NOW+44_500);
        check("static_samples_cannot_extend_question_cache",steady.currentCaption(a,WINDOW,NOW+44_999)!=null
                && steady.currentCaption(a,WINDOW,NOW+45_000)==null
                && !steady.previous(b,WINDOW,NOW+45_000).freshCaption(NOW+45_000));
        check("repeat_validity",spoken.cached(a,WINDOW+1,NOW+500)==null
                && spoken.cached(a,WINDOW,NOW+100)==null && spoken.cached(null,WINDOW,NOW+500)==null
                && QUOTE.equals(spoken.cached(a,WINDOW,NOW+45_249)) && spoken.cached(a,WINDOW,NOW+45_250)==null);

        PageHistory stale=both.retain(ic,c,WINDOW,NOW+500);
        check("late_capture_keeps_both_pages",page(stale.previous(b,WINDOW,NOW+1100),ia,QUOTE)
                && page(stale.previous(c,WINDOW,NOW+1100),ib,null) && stale.mark(ic)==null);
        check("late_capture_cannot_reopen_old_window",both.retain(ic,c,WINDOW-1,NOW+500)
                .previous(b,WINDOW,NOW+1100)!=null);
        check("late_missing_frame_cannot_purge_newer_page",both.retain(null,null,WINDOW,NOW+500)
                .previous(b,WINDOW,NOW+1100)!=null);
        check("late_repaint_cannot_shorten_ttl",spoken.retain(ic,a,WINDOW,NOW+100)
                .cached(a,WINDOW,NOW+45_249)!=null);

        check("previous_before_45s",page(both.previous(b,WINDOW,NOW+44_999),ia,QUOTE));
        check("previous_expires_at_45s",both.previous(b,WINDOW,NOW+45_000)==null);
        PageHistory aged=delayed.expire(WINDOW,NOW+45_000);
        check("do_not_renew_old_page_on_caption",aged.previous(b,WINDOW,NOW+45_000)==null);
        check("expire_only_old_page",page(aged.previous(a,WINDOW,NOW+45_000),ib,"下一行"));
        check("all_pages_expire",both.expire(WINDOW,NOW+46_000).previous(c,WINDOW,NOW+46_000)==null);
        check("clock_regression_rejected",first.previous(b,WINDOW,NOW-1)==null);
        check("version_must_match",both.previous(c,WINDOW+1,NOW+1300)==null);
        PageHistory switched=both.retain(ic,c,WINDOW+1,NOW+2100);
        check("new_window_isolated",switched.previous(c,WINDOW+1,NOW+2200)==null);
        check("same_pixels_new_window",page(first.retain(newA,a,WINDOW+1,NOW+1)
                .previous(b,WINDOW+1,NOW+2),newA,null));
        check("invalid_revision_purges_both",both.expire(-1,NOW+3000).previous(c,WINDOW,NOW+3100)==null);
        check("missing_sample_purges_both",both.retain(null,null,WINDOW,NOW+3000).caption(requested,"迟到","小泉")
                .previous(c,WINDOW,NOW+3100)==null);

        // A typewriter prints a few strokes per tick. A moving baseline can
        // otherwise carry a stale quote through an entire subtitle replacement.
        PageHistory typing=first;
        int[] partial=a;
        byte[] current=null;
        for(int n=1;n<=9;n++){
            partial=paint(partial,BAND+4*(n-1),4);
            current=new byte[]{(byte)(n+4)};
            typing=typing.retain(current,partial,WINDOW,NOW+1800*n);
        }
        check("gradual_change_invalidates_old_quote",PageHistory.changed(a,partial)
                && page(typing.previous(c,WINDOW,NOW+16_300),current,null));
        if(args.length>0)replay(args[0]);
        if(failed!=0)System.exit(1);
    }
}
