package cn.xiaojing.duo;

import android.app.Activity;
import android.app.Application;
import android.app.AlertDialog;
import android.content.Context;
import android.net.LocalServerSocket;
import android.net.LocalSocket;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.system.Os;
import android.system.OsConstants;
import android.system.StructPollfd;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;
import android.text.InputType;
import android.widget.EditText;
import android.widget.TextView;
import android.widget.Toast;
import android.view.View;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.concurrent.FutureTask;
import javax.crypto.*;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

final class DeviceKey {
    private static final String NAME="jingy.commandcode.v1";
    private static volatile long revision;
    static long revision(){return revision;}
    private static synchronized void remove(Context c,String type){
        c.getSharedPreferences(NAME,0).edit().remove(slot(type)).apply();
        revision++;
    }
    private static SecretKey master() throws Exception {
        KeyStore store=KeyStore.getInstance("AndroidKeyStore");
        store.load(null);
        if(store.containsAlias(NAME))return (SecretKey)store.getKey(NAME,null);
        KeyGenerator generator=KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,"AndroidKeyStore");
        generator.init(new KeyGenParameterSpec.Builder(NAME,KeyProperties.PURPOSE_ENCRYPT|KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build());
        return generator.generateKey();
    }
    private static String encode(byte[] b){return Base64.encodeToString(b,Base64.NO_WRAP);}
    private static String slot(String type){
        return Provider.COMMAND.equals(type)?"sealed":"profile."+type;
    }
    private static synchronized void save(Context c,String key) throws Exception {
        save(c,Provider.command(key));
    }
    // The built-in account keeps its original encrypted slot. A custom account
    // seals the destination together with the credential, bound to its protocol.
    private static synchronized void save(Context c,Provider p) throws Exception {
        Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE,master());
        String value=p.key;
        if(!Provider.COMMAND.equals(p.type)){
            cipher.updateAAD(p.type.getBytes(StandardCharsets.UTF_8));
            value=new org.json.JSONArray().put(p.endpoint).put(p.model).put(p.key).toString();
        }
        String sealed=encode(cipher.getIV())+"."+encode(cipher.doFinal(value.getBytes(StandardCharsets.UTF_8)));
        if(!c.getSharedPreferences(NAME,0).edit().putString(slot(p.type),sealed).putString("active",p.type).commit())
            throw new IOException();
        revision++;
    }
    private static Provider read(Context c,String type) throws IOException {
        try{
            String[] parts=c.getSharedPreferences(NAME,0).getString(slot(type),"").split("\\.");
            if(parts.length!=2)throw new IOException();
            Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE,master(),new GCMParameterSpec(128,Base64.decode(parts[0],Base64.NO_WRAP)));
            if(!Provider.COMMAND.equals(type))cipher.updateAAD(type.getBytes(StandardCharsets.UTF_8));
            String value=new String(cipher.doFinal(Base64.decode(parts[1],Base64.NO_WRAP)),StandardCharsets.UTF_8);
            if(Provider.COMMAND.equals(type))return Provider.command(value);
            org.json.JSONArray a=new org.json.JSONArray(value);
            return new Provider(type,a.getString(0),a.getString(1),a.getString(2));
        }catch(Exception err){throw new IOException();}
    }
    private static String active(Context c){
        return c.getSharedPreferences(NAME,0).getString("active",Provider.COMMAND);
    }
    static synchronized Provider provider(Context c)throws IOException{
        return read(c,active(c));
    }
    private static EditText field(Context context,String hint,String value,boolean secret){
        EditText input=new EditText(context);
        input.setHint(hint);
        input.setSingleLine(true);
        input.setSaveEnabled(false);
        input.setImportantForAutofill(EditText.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
        input.setInputType(InputType.TYPE_CLASS_TEXT|(secret?InputType.TYPE_TEXT_VARIATION_PASSWORD:
                InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS|InputType.TYPE_TEXT_VARIATION_URI));
        if(!secret)input.setText(value);
        return input;
    }
    static void settings(MainActivity host){
        String[] types={Provider.COMMAND,Provider.OPENAI,Provider.ANTHROPIC};
        String[] names={"默认 · DeepSeek","OpenAI 兼容","Claude 兼容"};
        int selected=Arrays.asList(types).indexOf(active(host));
        MainActivity.showTouchDialog(new AlertDialog.Builder(host).setTitle("对话服务")
            .setSingleChoiceItems(names,selected,(d,i)->{d.dismiss();edit(host,types[i],names[i]);})
            .setNegativeButton("返回",null));
    }
    private static void edit(MainActivity host,String type,String name){
        boolean builtin=Provider.COMMAND.equals(type),exists=host.getSharedPreferences(NAME,0).contains(slot(type));
        Provider previous=null;
        if(exists)try{previous=read(host,type);}catch(IOException ignored){}
        final Provider original=previous;
        android.widget.LinearLayout form=new android.widget.LinearLayout(host);
        form.setOrientation(android.widget.LinearLayout.VERTICAL);
        int inset=Math.round(20*host.getResources().getDisplayMetrics().density);
        form.setPadding(inset,0,inset,inset/3);
        EditText url=field(host,"服务地址（https）",original==null?"":original.endpoint,false);
        EditText model=field(host,"模型名称",original==null?"":original.model,false);
        EditText key=field(host,original==null?"输入密钥":"密钥已保存，留空沿用","",true);
        if(!builtin){form.addView(url);form.addView(model);}
        form.addView(key);
        TextView note=new TextView(host);
        note.setText("对话、相关记忆和允许分享的画面会发到这里。"+(builtin?"":"换地址要重新填密钥。"));
        form.addView(note);
        android.widget.ScrollView wrap=new android.widget.ScrollView(host);
        wrap.addView(form);
        AlertDialog.Builder choices=new AlertDialog.Builder(host).setTitle(name).setView(wrap)
            .setPositiveButton("保存并使用",null).setNegativeButton("取消",null);
        if(exists)choices.setNeutralButton("移除密钥",(d,w)->remove(host,type));
        else if(builtin)choices.setNeutralButton("USB 导入",(d,w)->Usb.open(host));
        AlertDialog dialog=MainActivity.showTouchDialog(choices);
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
            try{
                String secret=key.getText().toString().trim();
                String endpoint=builtin?"":Provider.endpoint(type,url.getText().toString());
                if(secret.isEmpty()){
                    if(original==null||!builtin&&!endpoint.equals(original.endpoint)){
                        key.setError("请填写这个服务的密钥");key.requestFocus();return;
                    }
                    secret=original.key;
                }
                save(host,builtin?Provider.command(secret):new Provider(type,endpoint,model.getText().toString(),secret));
                dialog.dismiss();Toast.makeText(host,"收好了",Toast.LENGTH_SHORT).show();
            }catch(Exception e){note.setText(builtin?"密钥没能保存，请检查一下。":"请检查服务地址、模型名和密钥。");}
        });
    }
    /** One foreground dialog, one local shell connection. The pairing code never enters WebView. */
    private static final class Usb implements Application.ActivityLifecycleCallbacks {
        private static Usb current;
        private final MainActivity host;
        private final Handler main=new Handler(Looper.getMainLooper());
        private final long until=SystemClock.elapsedRealtime()+120_000;
        private final Runnable expire=()->finish("配对码已过期");
        private final LocalServerSocket server;
        private final byte[] code;
        private volatile LocalSocket peer;
        private volatile boolean closed;
        private AlertDialog dialog;

        private static String hex(byte[] data){
            StringBuilder text=new StringBuilder();
            for(byte b:data)text.append(Integer.toHexString(256+(b&255)).substring(1));
            return text.toString();
        }
        private Usb(MainActivity host)throws Exception{
            this.host=host;
            byte[] random=new byte[12];
            new SecureRandom().nextBytes(random);
            code=hex(random).getBytes(StandardCharsets.US_ASCII);
            String suffix=hex(MessageDigest.getInstance("SHA-256").digest(code)).substring(0,24);
            server=new LocalServerSocket("jingy.usb."+suffix);
        }
        static void open(MainActivity host){
            if(!host.active()||host.getSharedPreferences(NAME,0).contains("sealed"))return;
            if(current!=null)current.finish(null);
            try{current=new Usb(host);current.show();}
            catch(Exception failed){
                if(current!=null)current.finish(null);
                Toast.makeText(host,"USB 导入暂不可用",Toast.LENGTH_SHORT).show();
            }
        }
        private void show(){
            TextView label=new TextView(host);
            label.setTypeface(android.graphics.Typeface.MONOSPACE);
            label.setGravity(android.view.Gravity.CENTER);
            label.setTextSize(17);
            label.setText(new String(code,StandardCharsets.US_ASCII).replaceAll("(.{4})(?!$)","$1 "));
            dialog=MainActivity.showTouchDialog(new AlertDialog.Builder(host).setTitle("USB 导入 · 一次性配对码")
                .setMessage("仅在信任的电脑上配对。两分钟内有效，关闭窗口即取消。")
                .setView(label).setNegativeButton("取消",null));
            // Keep the activity's own dialog tracking and controller listeners intact.
            dialog.getWindow().getDecorView().addOnAttachStateChangeListener(new View.OnAttachStateChangeListener(){
                public void onViewAttachedToWindow(View v){}
                public void onViewDetachedFromWindow(View v){dialog=null;finish(null);}
            });
            host.getApplication().registerActivityLifecycleCallbacks(this);
            main.postDelayed(expire,120_000);
            new Thread(this::receive,"key-import").start();
        }
        private void finish(String message){
            if(closed)return;
            closed=true;current=null;
            main.removeCallbacks(expire);
            host.getApplication().unregisterActivityLifecycleCallbacks(this);
            try{server.close();}catch(IOException ignored){}
            LocalSocket socket=peer;
            if(socket!=null)try{socket.close();}catch(IOException ignored){}
            Arrays.fill(code,(byte)0);
            if(dialog!=null&&dialog.isShowing())dialog.dismiss();
            if(message!=null&&host.active())Toast.makeText(host,message,Toast.LENGTH_SHORT).show();
        }
        private byte[] proof(char role,byte[] nonce,byte[] data)throws Exception{
            Mac mac=Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(code,"HmacSHA256"));
            mac.update((byte)role);mac.update(nonce);
            if(data!=null)mac.update(data);
            return mac.doFinal();
        }
        private boolean store(byte[] data)throws Exception{
            if(closed||current!=this||!dialog.isShowing()||!host.active()||SystemClock.elapsedRealtime()>=until)return false;
            synchronized(DeviceKey.class){
                if(host.getSharedPreferences(NAME,0).contains("sealed"))return false;
                save(host,new String(data,StandardCharsets.US_ASCII));
            }
            return true;
        }
        private void receive(){
            byte[] data=null;
            boolean saved=false;
            try{
                StructPollfd wait=new StructPollfd();
                wait.fd=server.getFileDescriptor();wait.events=(short)OsConstants.POLLIN;
                while(!closed&&SystemClock.elapsedRealtime()<until){
                    if(Os.poll(new StructPollfd[]{wait},350)==0)continue;
                    if((wait.revents&OsConstants.POLLIN)==0)return;
                    break;
                }
                if(closed||SystemClock.elapsedRealtime()>=until)return;
                try(LocalSocket socket=server.accept()){
                    peer=socket;
                    server.close();
                    if(closed)return;
                    int uid=socket.getPeerCredentials().getUid();
                    if(uid!=2000&&uid!=0)return;
                    socket.setSoTimeout(8000);
                    DataInputStream in=new DataInputStream(socket.getInputStream());
                    OutputStream out=socket.getOutputStream();
                    byte[] nonce=new byte[32],tag=new byte[32];
                    new SecureRandom().nextBytes(nonce);
                    out.write(nonce);in.readFully(tag);
                    if(!MessageDigest.isEqual(tag,proof('C',nonce,null)))return;
                    out.write(proof('D',nonce,null));
                    int size=in.readUnsignedShort();
                    if(size<12||size>256)return;
                    data=new byte[size];
                    in.readFully(data);in.readFully(tag);
                    if(!MessageDigest.isEqual(tag,proof('K',nonce,data)))return;
                    byte[] input=data;
                    FutureTask<Boolean> commit=new FutureTask<>(()->store(input));
                    main.post(commit);saved=commit.get();
                    out.write(saved?1:0);
                }
            }catch(Exception ignored){/* Never log the input, code, or transport errors. */}
            finally{
                if(data!=null)Arrays.fill(data,(byte)0);
                String status=saved?"已安全保存":"USB 导入未完成";
                main.post(()->finish(status));
            }
        }
        public void onActivityPaused(Activity activity){if(host==activity)finish(null);}
        public void onActivityDestroyed(Activity activity){if(host==activity)finish(null);}
        public void onActivityCreated(Activity activity,Bundle saved){}
        public void onActivityStarted(Activity activity){}
        public void onActivityResumed(Activity activity){}
        public void onActivityStopped(Activity activity){}
        public void onActivitySaveInstanceState(Activity activity,Bundle out){}
    }
}
