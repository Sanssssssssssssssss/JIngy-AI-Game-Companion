package cn.xiaojing.duo;

import java.io.*;
import java.nio.file.Path;
import org.json.JSONArray;
import static java.nio.charset.StandardCharsets.UTF_8;

/** Drive the shipped AIRI bundle from a JVM test without an Android device. */
final class SessionBridge implements AutoCloseable {
    final Process js;
    final AiriSession airi;
    SessionBridge(Path root,String nodeExe)throws Exception{
        js=new ProcessBuilder(nodeExe,root.resolve("tests/session/airi-stdio.cjs").toString())
            .redirectError(ProcessBuilder.Redirect.INHERIT).start();
        BufferedReader from=new BufferedReader(new InputStreamReader(js.getInputStream(),UTF_8));
        PrintWriter to=new PrintWriter(new OutputStreamWriter(js.getOutputStream(),UTF_8),true);
        if(!"ready".equals(from.readLine()))throw new IOException("WebView failed to load");
        airi=new AiriSession(code->{
            int open=code.indexOf('(');
            String method=code.substring(code.lastIndexOf('.',open)+1,open);
            to.println("[\""+method+"\",["+code.substring(open+1,code.length()-1)+"]]");
        });
        airi.loaded=true;
        Thread reader=new Thread(()->{
            try{
                for(String line;(line=from.readLine())!=null;){
                    JSONArray m=new JSONArray(line);
                    airi.accept(m.getInt(0),m.getInt(1),m.getString(2));
                }
            }catch(Exception e){throw new IllegalStateException(e);}
            finally{airi.finish(null);}
        },"airi-bridge");
        reader.setDaemon(true);reader.start();
    }
    public void close(){airi.finish(null);js.destroy();}
}
