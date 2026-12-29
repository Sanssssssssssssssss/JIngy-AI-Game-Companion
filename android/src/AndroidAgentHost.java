package cn.xiaojing.duo;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.SystemClock;
import android.text.InputFilter;
import android.widget.EditText;
import android.widget.Toast;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;

final class AndroidAgentHost implements AgentHost {
    private final Context app;
    AndroidAgentHost(Context context){app=context.getApplicationContext();}

    @Override public long elapsedRealtime(){return SystemClock.elapsedRealtime();}
    @Override public File files(){return app.getFilesDir();}
    @Override public InputStream asset(String name)throws IOException{return app.getAssets().open(name);}
    @Override public Provider provider()throws IOException{return DeviceKey.provider(app);}
    @Override public long revision(){return DeviceKey.revision();}

    @Override public AgentStore store(String name){
        SharedPreferences prefs=app.getSharedPreferences(name,Context.MODE_PRIVATE);
        return new AgentStore(){
            public String getString(String key,String fallback){return prefs.getString(key,fallback);}
            public long getLong(String key,long fallback){return prefs.getLong(key,fallback);}
            public Editor edit(){
                SharedPreferences.Editor edit=prefs.edit();
                return new Editor(){
                    public Editor putString(String key,String value){edit.putString(key,value);return this;}
                    public Editor putLong(String key,long value){edit.putLong(key,value);return this;}
                    public Editor remove(String key){edit.remove(key);return this;}
                    public void apply(){edit.apply();}
                };
            }
        };
    }

    static void editNote(Activity host,WhaleBook book,String game){
        EditText field=new EditText(host);
        field.setHint("留在这款游戏里的梗，换一局也记得");
        WhaleBook.Page page=book.open(game);
        field.setText(page.text);
        field.setMaxLines(4);
        field.setFilters(new InputFilter[]{new InputFilter.LengthFilter(192)});
        MainActivity.showTouchDialog(new AlertDialog.Builder(host).setTitle(game+" · 小本子").setView(field)
            .setMessage("只跟着这款游戏。你提问时可能把相关内容发到云端。小鲸自己接话时不会翻这页。清空后保存即可擦掉。")
            .setPositiveButton("记好",(d,w)->{
                WhaleBook.Saved result=book.save(page,field.getText().toString().trim());
                String message=result==WhaleBook.Saved.OK?"收好啦":result==WhaleBook.Saved.STALE?"这页刚改过，请重新打开。":"这句没存。请去掉敏感信息。";
                Toast.makeText(host,message,Toast.LENGTH_SHORT).show();
            }).setNegativeButton("取消",null));
    }
}
