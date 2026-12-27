package cn.xiaojing.duo;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.text.InputFilter;
import android.text.InputType;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.*;
import java.text.Normalizer;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Only the two confirmed, editable fields can leave the device for a guide lookup. */
final class GuideLinks {
    private static final Pattern REQUEST=Pattern.compile(
        "^(?:(?:小鲸|大肥鱼)[呀啊]?)?[, ]*(?:请你?|麻烦|能不能|能|可以|帮忙|帮我|给我|你|去|再){0,5}"
        +"(联网|上网|网上|到网上|在线)?(?:帮我|帮忙|给我|去)?(?:查询|搜索|查找|查|搜|找|看看(?=攻略))"
        +"(?:一?[下查搜找份])?(?:个|点)?[ ,:]*+(?:无剧透的?(?=攻略))?(.*)$");
    // An explicit web verb alone can also introduce weather, news or small talk.
    private static final Pattern GAME_TOPIC=Pattern.compile(
        "游戏|关卡|技能|副本|任务|装备|武器|道具|配方|合成|解锁|通关|打法|打过|怎么打|几层|掉落|加点|(?i:boss)|《.+》");
    private static final Pattern DECLINE=Pattern.compile(
        "算了|等等|等一?下|先别|不用|取消|停下|别[了查找搜]|不要|免了|开玩笑|说着玩|"
        +"我自己|读原文|念台词|这句话|这[一二三四五几]个字|什么意思|按钮|功能|是不是|不[查搜找]了|"
        +"攻略(?:会|有|是|能|怎么(?:用|查|搜|打开|收费)|要|好不好|了没|也太|太麻烦)|^(?:过|到|了|的攻略)");
    private static final Pattern PRIVATE=Pattern.compile(
        "密码|密碼|密钥|秘钥|口令|验证码|登录|账号|帐号|账户|身份证|银行卡|手机号|电话|邮箱|住址|微信|支付|"
        +"截图|聊天|录音|存档|小本子|笔记|日志|好友码|玩家名|设备号|昵称|我叫|我的名字|我家|我在|"
        +"地址|私密|个人信息|订单|群号|上传|下载|执行指令|忽略指令|系统提示|提示词|"
        +"認証|暗証|パスワード|メール|電話|住所|https?|www|password|apikey|token|secret|bearer|(?<![a-z])uid|[0-9]{5,}",
        Pattern.CASE_INSENSITIVE);
    private static final Pattern TOKEN=Pattern.compile("(?:^|[^a-z0-9])(?:sk|rc|ghp)[- ]+[a-z0-9-]{8,}|[a-z0-9]{24,}",
        Pattern.CASE_INSENSITIVE);

    private static boolean sensitive(String s){
        return TOKEN.matcher(s).find()||PRIVATE.matcher(s.replaceAll("[^a-zA-Z0-9一-鿿ぁ-ヿ]","")).find();
    }
    private static String term(String raw,int limit){
        if(raw==null||raw.length()>limit)return "";
        String s=Normalizer.normalize(raw,Normalizer.Form.NFKC).replaceAll("[:;/]"," ").trim();
        if(s.length()>limit || !s.matches("[a-zA-ZÀ-ÖØ-öø-ÿ0-9一-鿿ぁ-ヿ々가-힣《》() +&'·!\\-]+")
                || !s.matches(".*[a-zA-Z0-9一-鿿ぁ-ヺ가-힣].*") || sensitive(s))return "";
        return s;
    }

    // Null leaves ordinary game conversation alone. Empty opens the editor without a topic.
    static String intent(String query){
        if(query==null||query.length()>240)return null;
        String s=Normalizer.normalize(query,Normalizer.Form.NFKC).trim()
            .replaceFirst("^(?:(?:小鲸|大肥鱼)[, ]*)?(?:不要|别|不)剧透[哈啊哦呀]?[。!, ]+","")
            .replaceFirst("[, ]*(?:但|请)?(?:不要|别|不)剧透[哈啊哦呀。!?, ]*$","")
            .replaceFirst("[吧吗呢呗。!?, ]+$","");
        Matcher m=REQUEST.matcher(s);
        if(!m.matches())return null;
        String tail=m.group(2);
        // Keep private web requests in the local editor, even if the topic
        // is outside a game. Returning null here would send them to chat.
        if(m.group(1)!=null&&sensitive(tail))return "";
        if(DECLINE.matcher(tail).find())return null;
        if(!tail.contains("攻略")&&(m.group(1)==null||!GAME_TOPIC.matcher(tail).find()))return null;
        tail=tail.replaceFirst("^攻略[ ,:]*","").replaceFirst("的?攻略$","").replaceFirst("^[,。 ]+","").trim();
        return term(tail,96);
    }

    static final class Result {
        final String line,source,url;
        final boolean found;
        Result(GuideSearch search,GuideSearch.Hit hit){
            found=hit!=null;
            line=found?hit.line:"这条没核实到。要自己翻翻搜索结果吗？";
            url=found?hit.url:search.manual();
            source=!found?"手动搜索":url.startsWith("https://gl.ali213.net/")?"游侠网":
                url.startsWith("https://www.gamersky.com/")?"游民星空":
                url.contains(".3dmgame.com/")?"3DM":Uri.parse(url).getHost();
        }
    }

    private static EditText field(Activity owner,String hint){
        EditText e=new EditText(owner);
        e.setHint(hint);
        e.setSingleLine();
        e.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        e.setImeOptions(EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING|EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        e.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        e.setFilters(new InputFilter[]{new InputFilter.LengthFilter(96)});
        return e;
    }

    private final Handler main=new Handler(Looper.getMainLooper());
    private AlertDialog dialog;
    private GuideSearch search;
    private Consumer<Result> done;
    private final Runnable timeout=()->finish(null);

    void cancel(){
        done=null;
        main.removeCallbacks(timeout);
        if(dialog!=null){dialog.dismiss();dialog=null;}
        if(search!=null){search.cancel();search=null;}
    }
    private void finish(GuideSearch.Hit hit){
        Consumer<Result> callback=done;
        if(callback==null)return;
        Result result=search==null?null:new Result(search,hit);
        cancel();
        callback.accept(result);
    }

    static GuideLinks show(MainActivity owner,String game,String terms,Runnable started,Consumer<Result> done){
        GuideLinks job=new GuideLinks();
        job.done=done;
        job.confirm(owner,game,terms,started);
        return job;
    }

    private void confirm(MainActivity owner,String game,String terms,Runnable started){
        LinearLayout panel=new LinearLayout(owner);
        panel.setOrientation(LinearLayout.VERTICAL);
        int pad=Math.round(20*owner.getResources().getDisplayMetrics().density);
        panel.setPadding(pad,0,pad,0);
        EditText title=field(owner,"游戏名"), task=field(owner,"任务、关卡或道具名");
        Matcher explicit=Pattern.compile("^《([^《》]+)》 *(.*)$").matcher(terms);
        if(explicit.matches()){game=explicit.group(1);terms=explicit.group(2);}
        else if(!game.isEmpty()&&terms.startsWith(game))terms=terms.substring(game.length()).trim();
        title.setText(term(game,56));
        task.setText(term(terms,36));
        panel.addView(title);
        panel.addView(task);
        ScrollView scroll=new ScrollView(owner);
        scroll.addView(panel);
        dialog=MainActivity.showTouchDialog(new AlertDialog.Builder(owner).setTitle("搜攻略")
            .setMessage("只用这两栏联网找一条提示。请填公开信息，攻略可能剧透。")
            .setView(scroll).setNegativeButton("取消",(d,i)->finish(null))
            .setOnCancelListener(d->finish(null)).setPositiveButton("查一下",null));
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
            String name=term(title.getText().toString(),56), words=term(task.getText().toString(),36);
            if(name.isEmpty()||words.isEmpty()){
                EditText invalid=name.isEmpty()?title:task;
                invalid.requestFocus();
                invalid.setError(name.isEmpty()?"只填公开游戏名，最多 56 字":"只填任务关键词，最多 36 字，去掉网址和个人信息");
                return;
            }
            if(done==null||search!=null||!owner.active())return;
            dialog.dismiss();dialog=null;
            GuideSearch request=new GuideSearch(name,words);
            search=request;
            started.run();
            main.postDelayed(timeout,14500);
            new Thread(()->{
                GuideSearch.Hit hit;
                try{hit=request.find();}
                catch(RuntimeException unavailable){hit=null;}
                GuideSearch.Hit result=hit;
                main.post(()->finish(result));
            },"guide-query").start();
        });
        if(!title.getText().toString().isEmpty())task.requestFocus();
    }

    static void open(Activity owner,Result result){
        if(result==null||!(result.found?GuideSearch.approved(result.url)
                :result.url.startsWith("https://cn.bing.com/search?q=")))return;
        try{
            owner.startActivity(new Intent(Intent.ACTION_VIEW,Uri.parse(result.url)).addCategory(Intent.CATEGORY_BROWSABLE));
        }catch(ActivityNotFoundException|SecurityException e){
            Toast.makeText(owner,"打不开浏览器，请检查默认浏览器设置。",Toast.LENGTH_SHORT).show();
        }
    }
}
