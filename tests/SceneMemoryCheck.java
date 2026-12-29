package cn.xiaojing.duo;

import java.util.ArrayDeque;

public final class SceneMemoryCheck {
    private static void checkPairBudget(){
        SceneMemory memory=new SceneMemory();
        ArrayDeque<String[]> recent=new ArrayDeque<>();
        // A long conversation should survive several full windows. Every fold
        // must retain a continuous suffix with the original timestamps.
        int last=0;
        for(int i=0;i<7200;i++){
            recent.addLast(new String[]{"我在码头看见一只头顶行李箱的水鸟，第"+i+"次。","思考","行李都带了，它倒是上船呀。"});
            memory.compact(recent,i*200L);
            if(i==3599)assert memory.folds()==0 && recent.size()==3600;
            if(memory.folds()==last)continue;
            assert memory.folds()==++last && recent.size()>2500;
            int j=i+1-recent.size();
            for(String[] pair:recent)assert pair[0].endsWith("第"+(j++)+"次。");
            java.util.Iterator<Long> stamps=memory.newestTimes();
            while(stamps.hasNext())assert stamps.next()==--j*200L;
            assert j==i+1-recent.size();
        }
        assert last>=3;
        memory.compact(recent,SceneMemory.DIALOGUE_TTL+7200*200L);
        assert recent.isEmpty()&&memory.folds()==last;
    }

    public static void main(String... args){
        checkPairBudget();
        SceneMemory m=new SceneMemory();
        m.restore(new String[]{"山顶","古井"},4);
        assert !m.see("古井")&&m.see("山顶");
        String[] labels={"过场","令牌","按下按钮","地图","自动存档"};
        for(String name:labels)m.see(name);
        assert java.util.Arrays.equals(labels,m.excerpts())&&m.folds()==4;
        m.clear();
        assert m.excerpts().length==0&&m.folds()==0;
        System.out.println("PASS chronological checkpoints, 7200 turns, recovery, compaction");
    }
}
