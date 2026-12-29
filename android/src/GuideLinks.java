package cn.xiaojing.duo;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.Editable;
import android.text.InputFilter;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.*;
import java.util.function.Consumer;
import org.json.JSONObject;

/** Plans a question first. Only confirmed public fields reach guide sites. */
final class GuideLinks {
    interface Runner { String ask(JSONObject packet,ReplyTransport net)throws Exception; }
    interface Done { void accept(Result result,GuideAssistant.Plan plan,GuideAssistant.Answer answer); }
    private interface Work<T> { T run(GuideAssistant assistant)throws Exception; }

    static String intent(String query){return GuideThread.intent(query);}

    static final class Result {
        final String game,topic,english,line,source,url;
        final boolean found,isClarification;
        Result(GuideAssistant.Plan plan,GuideSearch search,GuideAssistant.Answer answer){
            game=plan.game;
            topic=plan.topic;
            english=search==null?"":plan.english;
            isClarification=search==null&&!plan.clarify.isEmpty();
            found=answer!=null&&answer.verified&&GuideSearch.approved(answer.source.url);
            line=search==null?plan.clarify:answer==null?"这条没核实到。要自己翻翻搜索结果吗？":answer.line;
            url=found?answer.source.url:search==null?"":search.manual();
            source=url.isEmpty()?"":!found?"手动搜索":url.startsWith("https://gl.ali213.net/")?"游侠网":
                url.startsWith("https://www.gamersky.com/")?"游民星空":
                url.contains(".3dmgame.com/")?"3DM":
                url.startsWith("https://www.metroid.retropixel.net/")?"Metroid Recon":
                url.startsWith("https://wiki.52poke.com/")?"神奇宝贝百科":
                url.startsWith("https://www.k73.com/")?"K73":Uri.parse(url).getHost();
        }
    }

    private final Handler main=new Handler(Looper.getMainLooper());
    private final MainActivity owner;
    private final Runner runner;
    private final Runnable editing,started;
    private AlertDialog dialog;
    private Done done;
    private Job<?> pending;

    private GuideLinks(MainActivity owner,Runner runner,Runnable editing,Runnable started,Done done){
        this.owner=owner;
        this.runner=runner;
        this.editing=editing;
        this.started=started;
        this.done=done;
    }

    // UI transitions and delivery happen on main. Each stage owns its worker and
    // transport, so a timed-out planner cannot cancel or finish a newer search.
    private final class Job<T> {
        final GuideSearch search;
        final Consumer<T> deliver;
        final long deadline;
        final Thread worker;
        final Runnable timeout=()->complete(null);
        volatile boolean stopped;
        volatile ReplyTransport transport;

        Job(GuideSearch search,int ms,Work<T> work,Consumer<T> deliver){
            this.search=search;
            this.deliver=deliver;
            deadline=SystemClock.elapsedRealtime()+ms;
            worker=new Thread(()->{
                T value;
                try{value=valid()?work.run(new GuideAssistant(this::ask)):null;}
                catch(Exception unavailable){value=null;}
                T result=value;
                if(!stopped)main.post(()->complete(result));
            },search==null?"guide-plan":"guide-query");
        }
        boolean valid(){return !stopped&&SystemClock.elapsedRealtime()<deadline;}
        String ask(JSONObject packet)throws Exception{
            ReplyTransport net=new ReplyTransport(false,false);
            transport=net;
            try{
                net.check(this::valid);
                return runner.ask(packet,net);
            }finally{
                net.close();
                transport=null;
            }
        }
        void start(){
            pending=this;
            main.postDelayed(timeout,Math.max(0,deadline-SystemClock.elapsedRealtime()));
            worker.start();
        }
        void stop(){
            stopped=true;
            main.removeCallbacks(timeout);
            if(search!=null)search.cancel();
            ReplyTransport net=transport;
            if(net!=null)net.cancel();
            worker.interrupt();
            pending=null;
        }
        void complete(T value){
            if(pending!=this||done==null)return;
            boolean onTime=valid();
            stop();
            if(!owner.active()){cancel();return;}
            deliver.accept(onTime?value:null);
        }
    }

    void cancel(){
        done=null;
        if(pending!=null)pending.stop();
        if(dialog!=null){dialog.dismiss();dialog=null;}
    }
    private void finish(GuideAssistant.Plan plan,GuideSearch search,GuideAssistant.Answer answer){
        Done callback=done;
        if(callback==null)return;
        cancel();
        callback.accept(plan==null?null:new Result(plan,search,answer),plan,answer);
    }

    static GuideLinks show(MainActivity owner,String selected,GuideThread.Turn turn,Runner runner,
                           Runnable editing,Runnable started,Done done){
        GuideLinks job=new GuideLinks(owner,runner,editing,started,done);
        if(turn==null||turn.manual)job.confirm(GuideAssistant.manual(selected,""));
        else job.plan(turn);
        return job;
    }

    private void plan(GuideThread.Turn turn){
        new Job<GuideAssistant.Plan>(null,7000,assistant->assistant.plan(turn),proposal->{
            if(proposal==null)confirm(GuideAssistant.manual(turn.game,turn.topic));
            else if(!proposal.ready())finish(proposal,null,null);
            else confirm(proposal);
        }).start();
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

    private void confirm(GuideAssistant.Plan draft){
        if(done==null||!owner.active()){cancel();return;}
        editing.run();
        if(done==null)return;
        LinearLayout panel=new LinearLayout(owner);
        panel.setOrientation(LinearLayout.VERTICAL);
        int pad=Math.round(20*owner.getResources().getDisplayMetrics().density);
        panel.setPadding(pad,0,pad,0);
        EditText title=field(owner,"游戏名"),task=field(owner,"任务、关卡或道具名");
        title.setText(draft.game);
        task.setText(draft.topic);
        panel.addView(title);
        panel.addView(task);
        TextView preview=new TextView(owner);
        panel.addView(preview);
        class Fields implements TextWatcher {
            GuideAssistant.Plan read(){
                return draft.confirmed(title.getText().toString(),task.getText().toString());
            }
            public void beforeTextChanged(CharSequence s,int start,int count,int after){}
            public void onTextChanged(CharSequence s,int start,int before,int count){}
            public void afterTextChanged(Editable ignored){
                GuideAssistant.Plan p=read();
                String name=GuideSearch.canonical(p.game);
                preview.setText(!p.ready()||name.isEmpty()?"":"检索词　"+name+"　"+p.topic
                    +(p.english.isEmpty()?"":"\n英文词　"+p.english));
            }
        }
        Fields fields=new Fields();
        title.addTextChangedListener(fields);
        task.addTextChangedListener(fields);
        fields.afterTextChanged(null);
        ScrollView scroll=new ScrollView(owner);
        scroll.addView(panel);
        dialog=MainActivity.showTouchDialog(new AlertDialog.Builder(owner).setTitle("搜攻略")
            .setMessage("问题由所选模型处理。点「查一下」后才会用下列公开词访问攻略站，结果可能剧透。")
            .setView(scroll).setNegativeButton("取消",(d,i)->{if(d==dialog)finish(null,null,null);})
            .setOnCancelListener(d->{if(d==dialog)finish(null,null,null);}).setPositiveButton("查一下",null));
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
            if(done==null||dialog==null||pending!=null||!owner.active())return;
            GuideAssistant.Plan plan=fields.read();
            boolean badTitle=GuideSearch.canonical(plan.game).isEmpty();
            if(!plan.ready()||badTitle){
                EditText invalid=badTitle?title:task;
                invalid.requestFocus();
                invalid.setError(badTitle?"只填公开游戏名，2 至 56 字":"只填任务关键词，2 至 36 字，去掉网址和个人信息");
                return;
            }
            dialog.dismiss();
            dialog=null;
            started.run();
            if(done==null)return;
            GuideSearch search=plan.search();
            new Job<GuideAssistant.Answer>(search,14500,
                assistant->assistant.answer(plan,search.research(3500),SystemClock.elapsedRealtime()),
                answer->finish(plan,search,answer)).start();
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
