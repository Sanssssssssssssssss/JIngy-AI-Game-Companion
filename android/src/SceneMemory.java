package cn.xiaojing.duo;

import java.util.ArrayDeque;

/** In-memory resume buffer. Narrative interpretation belongs to the model.
 * The durable journal and recall tool are independent of this buffer. */
final class SceneMemory {
    static final long DIALOGUE_TTL=30*60_000L;
    private static final int WINDOW=256*1024,KEEP=WINDOW*3/4;
    private final ArrayDeque<Long> times=new ArrayDeque<>();
    private final ArrayDeque<String> screen=new ArrayDeque<>();
    private int units,count;
    void clear(){screen.clear();times.clear();units=count=0;}
    void restore(String[] pages,int folds){
        clear();
        for(String page:pages)see(page);
        count=folds;
    }
    boolean see(String text){
        if(text.isEmpty()||text.equals(screen.peekLast()))return false;
        if(screen.size()>=5)screen.removeFirst();
        screen.addLast(text);
        return true;
    }
    String[] excerpts(){return screen.toArray(new String[0]);}
    int folds(){return count;}
    void restoredTurn(long at,String[] pair){times.addLast(at);units+=cost(pair);}
    java.util.Iterator<Long> newestTimes(){return times.descendingIterator();}
    private static int cost(String[] pair){
        int units=0;
        for(String s:pair)if(s!=null)for(int i=0;i<s.length();i++)
            units+=s.charAt(i)<128?1:4;
        return 30+(units+3)/4;
    }

    private void evict(ArrayDeque<String[]> turns){
        times.removeFirst();
        units-=cost(turns.removeFirst());
    }
    void compact(ArrayDeque<String[]> turns,long now){
        int added=turns.size()-times.size();
        if(added==1)restoredTurn(now,turns.getLast());
        else if(added>1){
            int skip=times.size();
            for(String[] pair:turns)if(skip--<=0)restoredTurn(now,pair);
        }
        while(!times.isEmpty()&&now-times.peekFirst()>=DIALOGUE_TTL)evict(turns);
        if(units<=WINDOW||turns.size()<2)return;
        while(turns.size()>1&&units>KEEP)evict(turns);
        count++;
    }
}
