package cn.xiaojing.duo;

import java.util.List;

/** Confirm an observation independently of the app's speech and subtitle receipt. */
final class LateFrames {
    public static void main(String[] args)throws Exception{
        SessionMemory app=new SessionMemory();
        PlaySessions sessions=new PlaySessions(app);
        for(String mode:List.of("cancel","switch","superseded")){
            String game="渡船"+mode;
            PocketAgent a=app.open(game);
            String run=sessions.selected(game);
            PocketAgent.Turn t=new PocketAgent.Turn("开心|没播出的回答","要起锚了。","船长");
            a.observe(game,t,false);
            if(mode.equals("switch"))a.session(game,"new","");
            if(mode.equals("superseded"))a.observe(game,new PocketAgent.Turn("安静","靠岸。"),true);
            a.cancel();
            var rows=sessions.backlog.recent(game,run,10);
            assert rows.size()==(mode.equals("superseded")?2:1);
            assert rows.get(0).seen.equals("船长：要起锚了。")&&rows.get(0).answer.isEmpty()&&rows.get(0).question.isEmpty();
            if(mode.equals("switch"))assert sessions.backlog.recent(game,sessions.selected(game),10).isEmpty();
        }
        for(String mode:List.of("chat","reading","ambient")){
            String game="港口"+mode;
            PocketAgent a=app.open(game);
            PocketAgent.Turn t=new PocketAgent.Turn("倾听|风平浪静。","风平浪静。","水手");
            a.observe(game,t,mode.equals("ambient"));
            if(mode.equals("reading"))a.reading(game,"念这句",t.seen,t.speaker);
            else a.remember(game,mode.equals("chat")?"天气怎么样？":null,t.spoken,t.seen);
            a.cancel();
            var rows=sessions.backlog.recent(game,sessions.selected(game),10);
            assert rows.size()==1&&rows.get(0).seen.equals("水手：风平浪静。");
            assert rows.get(0).answer.isEmpty()==mode.equals("reading");
        }
        for(int deadline:new int[]{10500,16000}){
            assert !ReplyTransport.inFrameGrace(deadline-1,deadline);
            assert ReplyTransport.inFrameGrace(deadline,deadline);
            assert ReplyTransport.inFrameGrace(24000,deadline);
            assert !ReplyTransport.inFrameGrace(24001,deadline);
            ReplyTransport net=new ReplyTransport(deadline==10500,false);
            assert !net.acceptsFrame(4);
            net.singleFrame(4);
            assert !net.acceptsFrame(4);
            net.sent=200;
            assert net.acceptsFrame(4)&&!net.acceptsFrame(5);
            for(int status:new int[]{400,401,429,500}){
                net.status=status;
                assert !net.acceptsFrame(4);
            }
            net.status=200;
            assert net.acceptsFrame(4);
            net.cancel();
            assert !net.acceptsFrame(4);
        }
        String game="返航";
        PocketAgent a=app.open(game);
        String run=sessions.selected(game);
        var late=new PocketAgent.Turn("开心|已经过时的玩笑","改在东岸见。","信使");
        assert a.archiveLate(game,late);
        assert !a.archiveLate("其他游戏",late);
        assert !a.archiveLate(game,PocketAgent.SKIP);
        assert !a.archiveLate(game,new PocketAgent.Turn("安静","验证码 654321"));
        sessions.action(game,"new","");
        assert !a.archiveLate(game,late);
        var rows=sessions.backlog.recent(game,run,10);
        assert rows.size()==1&&rows.get(0).seen.equals("信使：改在东岸见。");
        assert rows.get(0).answer.isEmpty()&&rows.get(0).question.isEmpty();
        assert sessions.backlog.recent(game,sessions.selected(game),10).isEmpty();
        System.out.println("PASS interrupted manual frames, single receipts, late frame limits and session isolation");
    }
}
