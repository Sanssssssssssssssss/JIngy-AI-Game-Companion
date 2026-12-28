package cn.xiaojing.duo;

import java.util.Random;
import static cn.xiaojing.duo.Drawing.*;

/** The original nine fixtures and full-frame comparison used by both triple benchmarks. */
final class Detail {
    static final int DEV=3;
    static final String[] KINDS={"digit","multi","line","flash","cut","menu","ticker","scroll","intro"};
    static final int[] SIZES={62,44,76,32,39,53,67,84,96};
    private static final String[] DIGITS={"98","27","50","68","43","79","08","61","35"};

    // Count edges shared by changed pixels. A filled rectangle has many more than narrow strokes.
    // Compare every part of the image. A broad scene change bypasses the shape filter.
    static boolean candidate(int[] a,int[] b,int width) {
        int count=0,links=0,brighter=0,left=width,right=0,first=-1,last=0;
        for(int i=0;i<a.length;i++){
            int d=a[i]-b[i];
            if(Math.abs(d)<120)continue;
            if(++count>a.length/4)return true;
            if(d>0)brighter++;
            int x=i%width;
            left=Math.min(left,x);right=Math.max(right,x);
            if(first<0)first=i/width;
            last=i/width;
            if(x>0 && Math.abs(a[i-1]-b[i-1])>=120)links++;
            if(i>=width && Math.abs(a[i-width]-b[i-width])>=120)links++;
        }
        if(count<2)return false;
        int w=right-left+1,h=last-first+1;
        if(count>=5 && count*4>=w*h*3)return false;
        if(count>=8 && links*10>=count*11)return false;
        return count<5 || links*10<count*8 || Math.min(brighter,count-brighter)*6>=count;
    }

    // State 0 precedes the event, 1 is the candidate, 2 is another look 520 ms later.
    static void draw(Drawing c,int kind,int style,int state){
        Random r=new Random(1073L*kind+271L*style+(style<DEV?31:77531));
        boolean light=style%3==1,flat=style%3==0;
        int bg=light?0xfff6ecd7:flat?0xff16243b:0xff203d45;
        int ink=light?0xff2b3657:flat?0xffffedbc:0xffa0ffe2;
        c.background(bg);
        if(!flat){
            c.color(light?0x1c93524e:0x2760aece);
            for(int k=0;k<180;k++){
                int x=r.nextInt(W),y=r.nextInt(H);
                c.rect(x,y,x+20+r.nextInt(100),y+12+r.nextInt(84));
            }
        }
        boolean on=state>0;
        int size=SIZES[style],x=80+r.nextInt(690),y=145+r.nextInt(820);
        c.font(size,style%3==0?Face.DEFAULT:style%3==1?Face.MONOSPACE:Face.BOLD);
        c.color(ink);
        switch(kind){
        case 0:
            c.text("TIME  1"+DIGITS[style].charAt(on?1:0),x,y);break;
        case 1:
            c.text("HP  "+(on?181+style*23:956-style*27),x+110,y);break;
        case 2:
            c.text(on?"要去桥头等他吗？":"钥匙还在桌子上。",x,y);break;
        case 3:
            if(state==1)c.text("那边有辆车！",x+75,y);break;
        case 4:
            if(on)c.rect(20,60,W-40,H/2+style*15);
            c.text("港口",x,y);break;
        case 5:
            c.text("继续游戏",x+size,y);
            if(state==1||state==2&&style%3==0){
                if(style%3==0)c.rect(x,y-size*.7f,x+size*.55f,y);
                else if(style%3==1)c.circle(x,y-size*.36f,size*.31f);
                else c.rect(x,y-size*.14f,x+size*5,y);
            }
            break;
        case 6:
            c.rect(x,y-size*.62f,x+(on?812:238)+(state==2&&style%2==0?36:0),y);
            break;
        case 7:
            int top=95+style*21+(on?375:0)+(state==2&&style%2!=0?30:0);
            c.rect(x+style*80,top,x+style*80+size*.33f,top+size*3);break;
        case 8:
            // A brief centered title fading away. An intentional confounder for short dialogue.
            if(on){
                if(state==2)c.alpha(72);
                c.center();
                c.text("第"+(style+1)+"章   海风来信",W/2,y);
            }
        }
    }
}
