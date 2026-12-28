package cn.xiaojing.duo;

import java.util.Random;

final class Scenes {
    static final String[] KINDS={"flash","ticker","scroll","menu","intro","cut",
            "brief","dim","driftText","pan","shimmer","segmented","toast","jitter"};
    static final int[] LEGACY={3,6,7,5,8,4};
    static final int[] SIZE={63,37,82,35,42,55,61,77,91,31,49,58,69,79,88};
    static final int DEV=3;
    static final int FIRST=9;
    static int count(int kind){return kind<LEGACY.length?FIRST:SIZE.length;}
    static boolean target(int kind){return kind==0 || kind>=6 && kind<=8;}

    static void draw(Drawing c,int kind,int style,int state){
        if(kind<LEGACY.length){
            Detail.draw(c,LEGACY[kind],style,state);
            return;
        }
        Random r=new Random((style<DEV?6377L:987371L)+kind*817+style*47);
        int size=SIZE[style], x=320+r.nextInt(730),y=605+r.nextInt(366);
        int motion=kind==9?51*state:kind==13?(state==1?9:0):kind==8?12*state:0;
        boolean light=style%2==1;
        c.background(light?0xffefe1cf:0xff182a3c);
        for(int i=0;i<290;i++){
            int u=r.nextInt(2060)-motion,v=r.nextInt(1080);
            c.color((kind==8?0x22000000:0x83000000) | (light?0x402311:0xc5d7de));
            c.rect(u,v,u+15+r.nextInt(126),v+14+r.nextInt(58));
        }
        c.color(light?0xff131627:0xfff4f3da);
        c.font(size,Drawing.Face.DEFAULT);
        if(kind==10){
            r.setSeed(9073L*style+state);
            for(int j=0;j<700;j++){
                int u=r.nextInt(1920),v=r.nextInt(1080);
                c.rect(u,v,u+4,v+5);
            }
        }
        if(state==1)switch(kind){
            case 6:c.text(style%2==0?"等等！":"船开了！",x,y);break;
            case 7:c.alpha(105);c.text("顺着河岸往前走。",x,y);break;
            case 8:c.text("灯塔就在前面。",x,y);break;
            case 11:
                int pitch=style<FIRST?39:28+r.nextInt(25);
                for(int j=0;j<16;j++)c.rect(x+pitch*j,y,x+pitch*j+pitch-8,y+size/3);
                break;
            case 12:c.text("奖励已领取",x,y);break;
        }
    }
}
