package cn.xiaojing.duo;

import android.app.Activity;
import android.app.NotificationManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.service.notification.NotificationListenerService;
import java.util.ArrayList;
import java.util.List;

/** Notification access is Android's opt-in gate for MediaSessionManager.
 * No notification callbacks, notification queries or playback controls. */
public final class WatchListener extends NotificationListenerService {
    private static volatile WatchListener bound;
    private final Handler main=new Handler(Looper.getMainLooper());
    private final ArrayList<Player> players=new ArrayList<>();
    private MediaSessionManager manager;
    private MediaSessionManager.OnActiveSessionsChangedListener changes;
    private final Runnable expire=this::release;

    static boolean openSettings(Activity host){
        if(Build.VERSION.SDK_INT>=30){
            try{
                host.startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS)
                        .putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME,
                                new ComponentName(host,WatchListener.class).flattenToString()));
                return true;
            }catch(RuntimeException unsupported){}
        }
        try{host.startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS));return true;}
        catch(RuntimeException unsupported){return false;}
    }
    static boolean granted(Context host){
        try{return host.getSystemService(NotificationManager.class)
                .isNotificationListenerAccessGranted(new ComponentName(host,WatchListener.class));}
        catch(RuntimeException unavailable){return false;}
    }
    static WatchSnapshot read(Context host){
        boolean allowed=granted(host);
        WatchListener service=bound;
        if(!allowed||service==null){
            if(service!=null)service.release();
            return WatchSnapshot.empty(allowed,false);
        }
        return service.sample();
    }
    static void stop(){
        WatchListener service=bound;
        if(service!=null)service.release();
    }

    @Override public void onListenerConnected(){bound=this;}
    @Override public void onListenerDisconnected(){disconnect();}
    @Override public void onDestroy(){disconnect();super.onDestroy();}
    private void disconnect(){
        if(bound==this)bound=null;
        release();
    }

    // No background observation while the companion is idle. Once subscribed,
    // normal ticks just extrapolate a cached timestamp instead of fetching metadata.
    private synchronized WatchSnapshot sample(){
        if(bound!=this)return WatchSnapshot.empty(false,false);
        if(manager==null){
            try{
                ComponentName component=new ComponentName(this,WatchListener.class);
                manager=getSystemService(MediaSessionManager.class);
                changes=new MediaSessionManager.OnActiveSessionsChangedListener(){
                    @Override public void onActiveSessionsChanged(List<MediaController> controllers){
                        synchronized(WatchListener.this){
                            if(changes==this)attach(controllers);
                        }
                    }
                };
                manager.addOnActiveSessionsChangedListener(changes,component,main);
                attach(manager.getActiveSessions(component));
            }catch(RuntimeException unavailable){
                release();
                return WatchSnapshot.empty(granted(this),false);
            }
        }
        main.removeCallbacks(expire);
        main.postDelayed(expire,5000);
        long now=SystemClock.elapsedRealtime();
        WatchSnapshot paused=null;
        for(Player player:players){
            WatchSnapshot current=player.sample(now);
            if(current.playing)return current;
            if(current.active&&paused==null)paused=current;
        }
        return paused!=null?paused:WatchSnapshot.empty(true,true);
    }
    private void attach(List<MediaController> list){
        List<Player> prior=new ArrayList<>(players);
        clearPlayers();
        if(list==null)return;
        for(MediaController controller:list){
            Player player=null;
            try{
                String pkg=controller.getPackageName();
                if(!WatchSnapshot.accepts(pkg))continue;
                // The system may rebuild the list when an unrelated player starts.
                // Keep this session's local identity across such refreshes only.
                Object origin=new Object();
                for(Player previous:prior){
                    if(previous.pkg.equals(pkg)&&previous.controller.getSessionToken().equals(controller.getSessionToken())){
                        origin=previous.origin;
                        break;
                    }
                }
                player=new Player(controller,pkg,origin);
                controller.registerCallback(player,main);
                player.metadata(controller.getMetadata());
                player.state(controller.getPlaybackState());
                players.add(player);
            }catch(RuntimeException gone){if(player!=null)player.detach();}
        }
    }
    private void clearPlayers(){
        for(Player player:players)player.detach();
        players.clear();
    }
    private synchronized void release(){
        main.removeCallbacks(expire);
        if(manager!=null){
            try{manager.removeOnActiveSessionsChangedListener(changes);}
            catch(RuntimeException gone){}
        }
        changes=null;manager=null;
        clearPlayers();
    }

    private final class Player extends MediaController.Callback {
        final MediaController controller;
        final String pkg;
        final Object origin;
        String title="";
        WatchSnapshot key=WatchSnapshot.empty(false,false),snapshot=WatchSnapshot.empty(true,true);
        long duration=-1,resync;
        PlaybackState last;
        Player(MediaController controller,String pkg,Object origin){this.controller=controller;this.pkg=pkg;this.origin=origin;}
        void detach(){
            try{controller.unregisterCallback(this);}
            catch(RuntimeException gone){}
        }
        void metadata(MediaMetadata m){
            String name=m==null?null:m.getString(MediaMetadata.METADATA_KEY_TITLE);
            if(m!=null&&(name==null||name.isEmpty()))name=m.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE);
            if(name==null)name="";
            WatchSnapshot next=WatchSnapshot.fromLink(m==null?null:m.getString(MediaMetadata.METADATA_KEY_MEDIA_URI));
            if(next.mediaId.isEmpty()&&m!=null)next=WatchSnapshot.fromLink(m.getString(MediaMetadata.METADATA_KEY_MEDIA_ID));
            // A player may publish the new clock before the new title. Invalidate
            // the old pair and sample once after the update if no event follows.
            if(last!=null&&(!title.equals(name)||!key.url.equals(next.url))){
                last=null;
                resync=SystemClock.elapsedRealtime()+500;
            }
            title=name;key=next;
            duration=m==null?-1:m.getLong(MediaMetadata.METADATA_KEY_DURATION);
            state(last);
        }
        WatchSnapshot sample(long now){
            if(resync!=0&&now>=resync){
                long changed=resync-500;
                resync=0;
                try{
                    PlaybackState current=controller.getPlaybackState();
                    if(current!=null&&current.getLastPositionUpdateTime()>=changed-1000)state(current);
                }catch(RuntimeException gone){}
            }
            return snapshot.at(now);
        }
        void state(PlaybackState s){
            last=s;
            if(s!=null)resync=0;
            int status=s==null?PlaybackState.STATE_NONE:s.getState();
            if(status==PlaybackState.STATE_NONE||status==PlaybackState.STATE_ERROR||status==PlaybackState.STATE_STOPPED){
                snapshot=WatchSnapshot.empty(true,true);return;
            }
            snapshot=WatchSnapshot.player(pkg,title,key,status==PlaybackState.STATE_PLAYING,
                    s.getPosition(),duration,s.getPlaybackSpeed(),s.getLastPositionUpdateTime(),origin);
        }
        @Override public void onMetadataChanged(MediaMetadata metadata){
            synchronized(WatchListener.this){
                if(!players.contains(this))return;
                try{metadata(metadata);}
                catch(RuntimeException invalid){metadata(null);}
            }
        }
        @Override public void onPlaybackStateChanged(PlaybackState state){
            synchronized(WatchListener.this){if(players.contains(this))state(state);}
        }
        @Override public void onSessionDestroyed(){
            synchronized(WatchListener.this){if(players.remove(this))detach();}
        }
    }
}
