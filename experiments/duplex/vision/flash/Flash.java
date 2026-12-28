package cn.xiaojing.duo;

/** Keep B as a possible line. C, if available, must resemble A at the new strokes. */
final class Flash {
    static boolean line(int[] a,int[] b,int[] c,int width) {
        return line(a,b,c,width,false);
    }
    static boolean line(int[] a,int[] b,int[] c,int width,boolean rejectBars) {
        int rows=0,first=0,last=0,peak=0,distinct=0;
        long prev=0;
        for(int y=0;y<b.length;y+=width){
            int starts=0,left=width,right=0;
            int gap=0,repeats=0,longest=0;
            long positions=0;
            boolean previous=false;
            for(int x=0;x<width;x++){
                int i=y+x, delta=Math.abs(b[i]-a[i]);
                boolean ink=delta>=160 && (c==null || Math.abs(c[i]-a[i])*5<=delta);
                if(ink && !previous && x>0 && Math.abs(b[i]-b[i-1])>=95){
                    if(rejectBars && starts>0){
                        int distance=x-right;
                        repeats=Math.abs(distance-gap)<=1?repeats+1:1;
                        longest=Math.max(repeats,longest);
                        gap=distance;
                    }
                    starts++;
                    // A segmented progress bar repeats the same edge coordinates down its height.
                    positions=331*positions+x;
                    if(x<left)left=x;
                    right=x;
                }
                previous=ink;
            }
            // A few narrow bars, a single cursor or a noisy whole row are weak evidence.
            if(starts<4 || right-left<10 || right-left>220)continue;
            if(longest>=4 && longest*2>=starts-1)continue;
            if(positions!=prev)distinct++;
            prev=positions;
            if(rows++==0)first=y;
            last=y;
            peak=Math.max(peak,starts);
        }
        return rows>=2 && distinct>=2 && peak>=5 && last-first<=20*width;
    }
}
