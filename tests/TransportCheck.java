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
            net.send(()->++opened[0]==1?one:two,"test",new byte[]{1,2,3},()->active[0],()->{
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
        long now=1_700_000_000_000L;
        for(int i=0;i<8;i++){
            assert ReplyTransport.waitFor(false,now+i*1000,now,now-1,0)==0;
            assert ReplyTransport.waitFor(true,now+i*1000,now,0,0)>0;
        }
        assert ReplyTransport.waitFor(true,now+31000,now,0,0)==0;
        assert ReplyTransport.waitFor(true,now+31000,now,now-5000,0)==25000;
        assert ReplyTransport.waitFor(true,now+56000,now,now-5000,0)==0;
        assert ReplyTransport.waitFor(true,now+62000,now,now-5000,now+72000)==10000;
        assert ReplyTransport.waitFor(false,now,now,0,now+37000)==37000;
        assert ReplyTransport.waitFor(false,now+37000,now,0,now+37000)==0;
        assert ReplyTransport.retryDelay(null,now)==0;
        assert ReplyTransport.retryDelay("unknown",now)==0;
        assert ReplyTransport.retryDelay(" 7 ",now)==7000;
        assert ReplyTransport.retryDelay("Tue, 14 Nov 2023 22:13:30 GMT",now)==10000;
        System.out.println("PASS manual foreground priority, server deadline, HTTP date, background restraint");
        for(String mode:new String[]{"ok","connect","tls","send","read","busy","quota","early","cancel"})run(mode,false);
        run("connect",true);
        run("ok",true);
        ReplyTransport.TextRoute route=new ReplyTransport.TextRoute();
        assert route.choose(true,0)&&!route.choose(false,0);
        ReplyTransport q=new ReplyTransport(false,false);
        assert !route.finish(q,true,1);
        q.sent=23;q.status=429;
        assert !route.finish(q,true,2)&&!route.choose(false,3);
        q.status=200;q.headers=800;
        assert !route.finish(q,false,4)&&!route.choose(false,5);
        q.headers=7646;
        assert !route.finish(q,false,6)&&route.choose(false,7);
        assert !route.choose(false,120006);
        q.status=0;q.headers=-1;
        assert route.finish(q,true,120007)&&route.choose(false,120008);
        ReplyTransport mini=new ReplyTransport(false,true);
        mini.status=503;mini.sent=46;
        assert route.finish(mini,true,120009)&&!route.choose(true,120010);
        assert route.choose(true,240009);
        for(int delay:new int[]{100,4500,8800}){
            var route2=new ReplyTransport.TextRoute();
            var body=new ReplyTransport(false,false);
            body.status=200;body.sent=20;body.headers=60;body.received=body.sent+delay;
            route2.finish(body,false,0);
            assert route2.choose(false,60000)==(delay>=4500);
        }
        // A long recap must not send ordinary chat to the backup model.
        ReplyTransport full=new ReplyTransport(false,true,true);
        Channel longRead=new Channel("ok");
        full.send(()->longRead,"test",new byte[1024*1024],()->true,()->{});
        assert !full.mini && longRead.getReadTimeout()>20000;
        full.received=full.sent+18000;
        var next=new ReplyTransport.TextRoute();
        next.finish(full,false,0);
        assert !next.choose(false,1);
        ReplyTransport chat=new ReplyTransport(false,false);
        Channel largePhoto=new Channel("ok");
        chat.send(()->largePhoto,"test",new byte[1024*1024],()->true,()->{});
        assert largePhoto.getReadTimeout()<16000;
        System.out.println("PASS recall default, pre-body failure, 429, fast, slow headers or body, timeout, 503, recovery");
    }
}
