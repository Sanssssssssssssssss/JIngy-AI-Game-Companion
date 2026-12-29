package cn.xiaojing.duo;

import javax.net.ssl.HttpsURLConnection;
import java.io.*;
import java.net.*;
import java.security.cert.Certificate;
import java.util.*;
import org.json.*;
import static java.nio.charset.StandardCharsets.UTF_8;

/** Exercise the actual HTTP request and response path, with all sockets disabled. */
final class ProviderCheck extends SessionHost {
    private static long version;
    @Override public long revision(){return version;}
    String credential="offline-fixture";
    Provider alternate;
    @Override public Provider provider()throws IOException{return alternate==null?Provider.command(credential):alternate;}
    static final List<Fake> sent=new ArrayList<>();
    static boolean revoke,limited;
    static final Queue<String> replies=new ArrayDeque<>();
    static final Queue<Integer> codes=new ArrayDeque<>();
    static String retryAfter="1";
    static String refusal="";
    static void changeConnection(){version++;}
    static Runnable discarded=()->{};

    static class Fake extends HttpsURLConnection {
        final ByteArrayOutputStream data=new ByteArrayOutputStream();
        Fake(URL url){super(url);}
        public void connect(){}
        public void disconnect(){if(sent.size()==1)discarded.run();}
        public boolean usingProxy(){return false;}
        public String getCipherSuite(){return "";}
        public Certificate[] getLocalCertificates(){return null;}
        public Certificate[] getServerCertificates(){return null;}
        public OutputStream getOutputStream()throws IOException{
            if(url.getHost().equals("api.commandcode.ai")){
                assert url.toString().equals("https://api.commandcode.ai/provider/v1/chat/completions");
                assert "1".equals(getRequestProperty("x-cmd-zdr"))&&getRequestProperty("CommandCode-Session-Id")!=null;
                assert getRequestProperty("x-api-key")==null&&getRequestProperty("anthropic-version")==null;
                assert getRequestProperty("Authorization").equals("Bearer offline-fixture");
            }else{
                assert url.getHost().equals("test.invalid");
                assert getRequestProperty("x-cmd-zdr")==null&&getRequestProperty("CommandCode-Session-Id")==null;
                assert !getRequestProperties().toString().contains("offline-fixture");
            }
            assert !getInstanceFollowRedirects();
            sent.add(this);
            if(Integer.valueOf(-1).equals(codes.peek())){
                codes.remove();
                throw new UnknownHostException();
            }
            return data;
        }
        public int getResponseCode(){
            if(revoke)version++;
            return codes.isEmpty()?(limited&&sent.size()==2?429:200):codes.remove();
        }
        public String getHeaderField(String key){return "Retry-After".equals(key)?retryAfter:null;}
        public InputStream getErrorStream(){return new ByteArrayInputStream(refusal.getBytes(UTF_8));}
        public InputStream getInputStream(){return new ByteArrayInputStream(replies.remove().getBytes(UTF_8));}
        JSONObject packet()throws Exception{return new JSONObject(data.toString(UTF_8));}
    }
    static void offline(){
        URL.setURLStreamHandlerFactory(protocol->new URLStreamHandler(){
            protected URLConnection openConnection(URL u){throw new AssertionError("unexpected route");}
            protected URLConnection openConnection(URL u,Proxy p){assert p==Proxy.NO_PROXY;return new Fake(u);}
        });
    }
    static String answer(String content)throws Exception{
        JSONObject choice=new JSONObject().put("finish_reason","stop").put("message",new JSONObject().put("role","assistant").put("content",content));
        return new JSONObject().put("model",ReplyTransport.MODEL).put("choices",new JSONArray().put(choice)).toString();
    }
}
