package cn.xiaojing.duo;

import android.graphics.*;

/** Frozen Companion.signature baseline for the December 2026 CPU measurements. */
final class Reference {
    static int[] decode(byte[] jpeg){return signature(jpeg);}
    private static int[] signature(byte[] jpg){
        BitmapFactory.Options opts=new BitmapFactory.Options();opts.inSampleSize=4;
        Bitmap b=BitmapFactory.decodeByteArray(jpg,0,jpg.length,opts);
        if(b==null)return null;
        Bitmap tiny=Bitmap.createScaledBitmap(b,80,48,true);
        int[] p=new int[80*48];
        tiny.getPixels(p,0,80,0,0,80,48);tiny.recycle();if(b!=tiny)b.recycle();
        for(int i=0;i<p.length;i++)p[i]=((p[i]>>16)&255)+2*((p[i]>>8)&255)+(p[i]&255);
        return p;
    }
}
