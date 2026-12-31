package cn.xiaojing.duo;

import java.io.*;
import java.net.*;
import javax.net.ssl.SSLHandshakeException;

/** No sockets. Faults are injected at the points where a second POST becomes unsafe. */
public class TransportCheck {
    static class Channel extends HttpURLConnection {
        final String mode;
        int sent;
        boolean closed;
        String scope;
        Channel open(String id){scope=id;return this;}
        Runnable afterHeaders=()->{};
        Channel(String mode) throws Exception {super(new URL("https://example.invalid/"));this.mode=mode;}
        public void disconnect(){closed=true;}
        public boolean usingProxy(){return false;}
        public void connect(){}
        public OutputStream getOutputStream() throws IOException {
            if(mode.equals("connect")) throw new SocketTimeoutException();
            if(mode.equals("tls")) throw new SSLHandshakeException("test");
            return new OutputStream(){
                public void write(int b)throws IOException{
                    sent++;
                    if(mode.equals("send"))throw new SocketException();
                }
            };
        }
        public int getResponseCode() throws IOException {
            if(mode.equals("read"))throw new SocketTimeoutException();
            afterHeaders.run();
            return mode.equals("busy")?429:200;
        }
    }
    static void run(String mode, boolean aside) throws Exception {
        Channel one=new Channel(mode),two=new Channel("ok");
        ReplyTransport net=new ReplyTransport(aside,false);
        int[] opened={0},claimed={0},uploads={0};
        net.afterUpload=()->{
            assert net.sent>=0&&net.headers==-1&&one.sent+two.sent==3:mode;
            uploads[0]++;
        };
        boolean[] active={!mode.equals("early")};
        if(mode.equals("cancel")) one.afterHeaders=()->{active[0]=false;net.cancel();};
        if(mode.equals("ok"))one.afterHeaders=()->{
            assert net.awaitingResponse()!=aside;
            assert net.sent>=0&&net.received<0;
        };
        IOException caught=null;
        try{
            net.send(id->++opened[0]==1?one:two,new byte[]{1,2,3},()->active[0],()->{
                assert !net.awaitingResponse();
                if(mode.equals("quota"))throw new IOException();
                claimed[0]++;
            });
            if(net.status==200){
                assert net.awaitingResponse()!=aside;
                net.received=net.elapsed();
            }
            assert !net.awaitingResponse();
        }catch(IOException e){caught=e;}finally{net.close();}
        assert !net.awaitingResponse();
        boolean recover=mode.equals("connect")&&!aside;
        assert opened[0]==(mode.equals("early")?0:recover?2:1):mode;
        assert claimed[0]<=1;
        assert uploads[0]==(one.sent+two.sent==3?1:0):mode;
        assert net.afterUpload==null;
        assert net.reconnected==recover;
        assert one.sent+two.sent<=3;
        if(recover)assert one.closed && two.sent==3 && claimed[0]==1;
        if(mode.equals("busy"))assert net.status==429;
        if(mode.equals("quota")||mode.equals("tls")||mode.equals("early"))assert claimed[0]==0&&one.sent==0;
        if(mode.equals("send"))assert one.sent==1 && caught!=null;
        if(mode.equals("read"))assert one.sent==3 && caught!=null;
        assert (caught==null)==(recover||mode.equals("busy")||mode.equals("ok")):mode;
        System.out.println(mode+(aside?" aside":"")+"  channels="+opened[0]+" quota="+claimed[0]+" bytes="+(one.sent+two.sent));
    }
    public static void main(String[] args)throws Exception{
        // A foreground video reply can arrive between the former socket
        // timeout and the host deadline. Background turns get no extension.
        var video=new ReplyTransport(false,false);
        video.sceneBound();
        Channel channel=new Channel("ok");
        video.send(channel::open,new byte[]{1},()->true,()->{});
        int expires=channel.getReadTimeout()+video.elapsed();
        assert expires>14698 && expires<ReplyTransport.PLAYER_REPLY_MS:expires;
        video.close();
        // Paired captures do not have the single-frame observation fallback.
        var pair=new ReplyTransport(false,false);
        pair.gameFrame();
        var capture=new Channel("ok");
        pair.send(capture::open,new byte[]{1},()->true,()->{});
        int until=capture.getReadTimeout()+pair.elapsed();
        assert until>19_500&&until<=ReplyTransport.FRAME_LIMIT_MS:until;
        assert pair.replyDeadline()==ReplyTransport.FRAME_LIMIT_MS;
        pair.close();
        // A text question can still be waiting for its first tool call when
        // a screen-bound turn would already be stale.
        var player=new ReplyTransport(false,false,true);
        player.textOnly();
        var beforeTool=new Channel("ok");
        player.send(beforeTool::open,new byte[]{1},()->true,()->{});
        int pending=beforeTool.getReadTimeout()+player.elapsed();
        assert pending>30_000 && pending<ReplyTransport.TEXT_REPLY_MS:pending;
        assert !player.extended;
        player.close();
        long now=1_700_000_000_000L;
        for(int i=0;i<8;i++){
            assert ReplyTransport.waitFor(false,now+i*1000,now,now-1,0)==0;
            assert ReplyTransport.waitFor(true,now+i*1000,now,0,0)>0;
        }
        assert ReplyTransport.waitFor(true,now+13999,now,0,0)==1;
        assert ReplyTransport.waitFor(true,now+14000,now,0,0)==0;
        // A crowd reaction can follow a quiet upload. It cannot exceed
        // the rolling limit, a real Retry-After, or delay the human.
        assert ReplyTransport.waitFor(true,true,now+4599,now,0,0)==1;
        assert ReplyTransport.waitFor(true,true,now+4600,now,0,0)==0;
        assert ReplyTransport.waitFor(true,true,now+5000,now,now-5000,0)==51000;
        assert ReplyTransport.waitFor(true,true,now+6500,now,0,now+16000)==9500;
        assert ReplyTransport.waitFor(false,false,now+1,now,now-5000,0)==0;
        assert ReplyTransport.waitFor(true,now+31000,now,now-5000,0)==25000;
        assert ReplyTransport.waitFor(true,now+56000,now,now-5000,0)==0;
        assert ReplyTransport.waitFor(true,now+62000,now,now-5000,now+72000)==10000;
        assert ReplyTransport.waitFor(false,now,now,0,now+37000)==37000;
        assert ReplyTransport.waitFor(false,now+37000,now,0,now+37000)==0;
        assert ReplyTransport.retryDelay(null,now)==0;
        assert ReplyTransport.retryDelay("unknown",now)==0;
        assert ReplyTransport.retryDelay(" 7 ",now)==7000;
        long start=java.time.Instant.parse("2026-12-29T19:45:00Z").toEpochMilli();
        assert ReplyTransport.commandDelay("5-hour window resets at 2026-12-29T23:00:01.093Z.",start)==11701093;
        assert ReplyTransport.commandDelay("resets at 2026-12-29T10:00:00Z",start)==0;
        assert ReplyTransport.commandDelay("resets at 2026-12-30T72:00:00Z",start)==0;
        assert ReplyTransport.commandDelay("unknown 2026-12-29T23:00:01.093Z",start)==0;
        assert ReplyTransport.retryDelay("Tue, 14 Nov 2023 22:13:30 GMT",now)==10000;
        System.out.println("PASS manual foreground priority, server deadline, HTTP date, background restraint");
        for(String mode:new String[]{"ok","connect","tls","send","read","busy","quota","early","cancel"})run(mode,false);
        run("connect",true);
        run("ok",true);
        for(ReplyTransport net:new ReplyTransport[]{new ReplyTransport(false,false,true),new ReplyTransport(false,true)}){
            Channel blocked=new Channel("connect");
            int[] opens={0};
            try{
                net.send(id->{opens[0]++;return blocked;},new byte[]{1},()->true,()->{});
                throw new AssertionError("unexpected retry");
            }catch(SocketTimeoutException expected){assert opens[0]==1&&!net.retrying();}
            finally{net.close();}
        }
        ReplyTransport dns=new ReplyTransport(false,false);
        Channel gateway=new Channel("ok");
        int[] opens={0};
        dns.send(id->{if(++opens[0]==1)throw new UnknownHostException();return gateway;},
            new byte[]{1},()->true,()->{});
        assert opens[0]==2&&dns.reconnected&&gateway.sent==1;
        dns.received=dns.elapsed();
        assert !dns.retryEmpty()&&!dns.canDefer();
        dns.close();
        System.out.println("PASS no stacked reconnect, retry or automatic resubmission");
        ReplyTransport user=new ReplyTransport(false,false);
        assert !user.retryEmpty();
        Channel first=new Channel("ok"),second=new Channel("ok");
        user.send(first::open,new byte[]{1},()->true,()->{});
        assert !user.retryEmpty();
        user.received=user.elapsed();
        assert user.retryEmpty()&&first.closed&&!user.awaitingResponse();
        user.send(second::open,new byte[]{1},()->true,()->{});
        user.received=user.elapsed();
        assert !user.retryEmpty()&&user.retriedEmpty;
        String scope=first.scope;
        assert scope!=null&&scope.equals(second.scope)&&!second.getInstanceFollowRedirects();
        for(var net:new ReplyTransport[]{new ReplyTransport(true,false),new ReplyTransport(false,true)}){
            net.status=200;net.received=1;
            assert !net.retryEmpty();
        }
        ReplyTransport full=new ReplyTransport(false,true);
        Channel longRead=new Channel("ok");
        full.send(longRead::open,new byte[1024*1024],()->true,()->{});
        assert longRead.getReadTimeout()>20000;
        assert !scope.equals(longRead.scope);
        ReplyTransport chat=new ReplyTransport(false,false);
        Channel largePhoto=new Channel("ok");
        chat.send(largePhoto::open,new byte[1024*1024],()->true,()->{});
        assert largePhoto.getReadTimeout()<16000;
        System.out.println("PASS foreground empty retry, scope isolation, recap vs. photo timeout");
    }
}
