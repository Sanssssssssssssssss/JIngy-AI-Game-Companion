package cn.xiaojing.duo;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;
import android.text.InputType;
import android.widget.EditText;
import android.widget.Toast;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import javax.crypto.*;
import javax.crypto.spec.GCMParameterSpec;

final class DeviceKey {
    private static final String NAME="xiaojing.cloud";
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
    private static synchronized void save(Context c,String key) throws Exception {
        if(!key.matches("[A-Za-z0-9._~-]{12,256}"))throw new IOException();
        Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE,master());
        String sealed=encode(cipher.getIV())+"."+encode(cipher.doFinal(key.getBytes(StandardCharsets.UTF_8)));
        if(!c.getSharedPreferences(NAME,0).edit().putString("sealed",sealed).commit())throw new IOException();
    }
    static synchronized String read(Context c) throws IOException {
        try{
            File seed=new File(c.getFilesDir(),"radeon.key");
            if(seed.isFile()){
                try(BufferedReader in=new BufferedReader(new FileReader(seed))){save(c,in.readLine().trim());}
                finally {seed.delete();}
            }
            String[] parts=c.getSharedPreferences(NAME,0).getString("sealed","").split("\\.");
            if(parts.length!=2)throw new IOException();
            Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE,master(),new GCMParameterSpec(128,Base64.decode(parts[0],Base64.NO_WRAP)));
            return new String(cipher.doFinal(Base64.decode(parts[1],Base64.NO_WRAP)),StandardCharsets.UTF_8);
        }catch(Exception err){throw new IOException();}
    }
    static void settings(Activity host){
        boolean exists=host.getSharedPreferences(NAME,0).contains("sealed");
        EditText field=new EditText(host);
        field.setHint(exists?"输入新密钥替换":"AMD Radeon Cloud 密钥");
        field.setSingleLine(true);
        field.setImportantForAutofill(EditText.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
        field.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_PASSWORD);
        MainActivity.showTouchDialog(new AlertDialog.Builder(host).setTitle("AMD Radeon Cloud · "+(exists?"已配置":"未连接")).setView(field)
            .setMessage("密钥保存在这台掌机。问答、相关记忆和你允许共享的游戏画面会送往 AMD。")
            .setPositiveButton("保存",(d,w)->{
                try{save(host,field.getText().toString().trim());Toast.makeText(host,"收好了",Toast.LENGTH_SHORT).show();}
                catch(Exception e){Toast.makeText(host,"没保存，请检查密钥",Toast.LENGTH_LONG).show();}
            }).setNegativeButton("取消",null)
            .setNeutralButton(exists?"移除密钥":null,(d,w)->host.getSharedPreferences(NAME,0).edit().clear().apply()));
    }
}
