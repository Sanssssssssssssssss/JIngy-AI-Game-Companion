package cn.xiaojing.duo;

import static cn.xiaojing.duo.VisionReplay.require;

/** Compare the exact same passive reads. Only the scorer knows when the page turned. */
public final class OpeningReplay {
    private static final long WINDOW=71;
    private static final int[][] PIXELS=frames();

    private static int[][] frames(){
        VisionReplay.Tape tape=new VisionReplay.Tape("dialogue",false,VisionReplay.Change.LINE,0,0);
        return new int[][]{tape.pixels(0,1),tape.pixels(0,2)};
    }

    static final class Count {
        int right,wrong,missing;
        void score(PageHistory pages,PageCadence cadence,long at,int expected){
            SpeechScene scene=SpeechScene.game(pages,WINDOW,at,cadence,"港口","a");
            if(scene==null)missing++;
            else if(scene.page.image[0]==expected)right++;
            else wrong++;
        }
        public String toString(){return right+"/"+wrong+"/"+missing;}
    }

    static void sweep(String label,int duration,boolean duo){
        Count before=new Count(),after=new Count(),preview=new Count();
        int reads=0;
        // The first stable page is captured at 610 or 740 ms. Shift the turn
        // through all phases of one interval including 90 ms for capture.
        int start=duo?620:750;
        for(int turn=start;turn<start+(duo?770:1890);turn+=10){
            PageCadence cadence=new PageCadence();
            PageHistory pages=PageHistory.EMPTY,pending=PageHistory.EMPTY;
            int next=0;
            for(int delay:new int[]{200,500,900,1200,1500}){
                int opening=turn+delay;
                while(next<=opening){
                    int id=next>=turn&&next<turn+duration?1:0;
                    byte[] image={(byte)id};
                    if(cadence.inspect(PIXELS[id],next,duo)){
                        pages=pages.retain(image,PIXELS[id],WINDOW,next);
                        pending=PageHistory.EMPTY;
                    }else pending=PageHistory.EMPTY.retain(image,PIXELS[id],WINDOW,next);
                    reads++;
                    next+=cadence.delay()+90;
                }
                int expected=delay<duration?1:0;
                before.score(pages,cadence,opening,expected);
                PageHistory selected=cadence.opening(pages,opening);
                after.score(selected,cadence,opening,expected);
                // Lab only. Borrow the single unconfirmed shot instead of falling back.
                boolean borrow=selected!=pages&&pending.latestBefore(WINDOW,opening,350)!=null;
                preview.score(borrow?pending:selected,cadence,opening,expected);
            }
        }
        require(after.wrong<=before.wrong&&after.right<=before.right&&after.missing>=before.missing,label);
        if(duration==0||duration>1500)require(after.right==before.right,"lost a sustained page "+label);
        if(duo&&duration>0)require(after.wrong<before.wrong,"no improvement "+label);
        System.out.println(label+" reads="+reads+" old="+before+" new="+after+" preview="+preview);
    }

    static void boundaries(){
        PageCadence cadence=new PageCadence();
        byte[] a={0},b={1};
        PageHistory history=PageHistory.EMPTY.retain(a,PIXELS[0],WINDOW,1000);
        cadence.inspect(PIXELS[0],1000,true);
        require(!cadence.inspect(PIXELS[1],1710,true),"new page should await confirmation");
        require(cadence.opening(history,1709)==history,"a later turn cannot erase the opening");
        require(cadence.opening(history,1710)==PageHistory.EMPTY,"observed conflict");
        require(!cadence.inspect(PIXELS[0],1100,true)&&cadence.opening(history,1720)==PageHistory.EMPTY,
                "a late callback cannot restore the old page");
        require(history.previous(PIXELS[1],WINDOW,1750).image==a,"retain the previous page");
        PageHistory manual=history.retain(b,PIXELS[1],WINDOW,1750);
        require(cadence.opening(manual,1750)==manual,"fresh manual shot");
        require(cadence.opening(manual,1720)==PageHistory.EMPTY,"opening before the manual shot");
        require(cadence.inspect(PIXELS[1],2320,true),"second sample confirms the page");
        PageHistory confirmed=history.retain(b,PIXELS[1],WINDOW,2320);
        require(cadence.opening(confirmed,2320)==confirmed,"confirmed frame");
        require(SpeechScene.game(confirmed,WINDOW+1,2320,cadence,"港口","a")==null,"window changed");
    }

    public static void main(String[] args){
        boundaries();
        sweep("Duo",3000,true);
        sweep("Projection",3000,false);
        sweep("Still",0,true);
        sweep("Flash",350,true);
    }
}
