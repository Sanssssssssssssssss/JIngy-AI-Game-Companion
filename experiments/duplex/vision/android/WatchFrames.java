package cn.xiaojing.duo;

/** Frozen WatchFrames.usable for StillGate in the bitmap APK. JVM replay uses the app source. */
final class WatchFrames {
    static boolean usable(int[] key){
        if(key==null||key.length!=80*48)return false;
        // A uniform grey surface counts as both "ink" and "light". Require
        // detail along both axes so the edge of a letterbox is not a scene.
        int ink=0,light=0,horizontal=0,vertical=0;
        for(int i=0;i<key.length;i++){
            int v=key[i];
            if(v>65)light++;
            if(v<960)ink++;
            if(i%80!=0&&Math.abs(v-key[i-1])>=32)horizontal++;
            if(i>=80&&Math.abs(v-key[i-80])>=32)vertical++;
            if(ink>=24&&light>=24&&horizontal>=8&&vertical>=8)return true;
        }
        return false;
    }
}
