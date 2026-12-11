package ru.takt.player;

import android.app.*;
import android.content.*;
import android.media.*;
import android.media.session.*;
import android.net.Uri;
import android.os.*;
import org.json.*;

public class Playback extends Service {
    final class Link extends Binder { Playback service() { return Playback.this; } }
    final Handler timer=new Handler(Looper.getMainLooper());
    Catalog folder;
    int index, pending, duration, revision;
    boolean ready, playing, seeking, resumeAfterFocus;
    String error="";
    private MediaPlayer player;
    private MediaSession session;
    private AudioManager audio;
    private AudioFocusRequest focus;
    private final AudioAttributes attributes=new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build();
    private final BroadcastReceiver unplug=new BroadcastReceiver() {
        public void onReceive(Context c,Intent i) { pause(); }
    };
    public IBinder onBind(Intent intent) { return new Link(); }
    public void onCreate() {
        super.onCreate();
        audio=getSystemService(AudioManager.class);
        focus=new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN).setAudioAttributes(attributes)
            .setOnAudioFocusChangeListener(change -> {
                if(change==AudioManager.AUDIOFOCUS_GAIN) {
                    if(resumeAfterFocus) { resumeAfterFocus=false; resume(); }
                } else if(change<0) {
                    boolean temporary=playing && change!=AudioManager.AUDIOFOCUS_LOSS;
                    pauseInternal(!temporary);
                    resumeAfterFocus=temporary;
                }
            }).build();
        session=new MediaSession(this,"Такт");
        session.setCallback(new MediaSession.Callback(){
            public void onPlay(){resume();}
            public void onPause(){pause();}
            public void onSkipToNext(){step(1);}
            public void onSkipToPrevious(){step(-1);}
            public void onSeekTo(long ms){seek((int)ms);}
        });
        session.setActive(true);
        getSystemService(NotificationManager.class).createNotificationChannel(
            new NotificationChannel("music","Воспроизведение",NotificationManager.IMPORTANCE_LOW));
        IntentFilter filter=new IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY);
        if(Build.VERSION.SDK_INT>=33) registerReceiver(unplug,filter,Context.RECEIVER_NOT_EXPORTED);
        else registerReceiver(unplug,filter);
        timer.post(new Runnable(){public void run(){if(playing && ready) save(); timer.postDelayed(this,3000);}});
    }
    int position(){return ready && !seeking && player!=null?player.getCurrentPosition():pending;}
    private void save(){
        if(folder==null) return;
        folder.savePosition(Catalog.prefs(this),index,position());
    }
    void open(Catalog f){
        save();
        int selected=f.savedIndex(Catalog.prefs(this));
        int ms=f.savedPosition(Catalog.prefs(this),selected);
        folder=f; revision++; load(Math.max(0,selected),ms);
    }
    private void releasePlayer(){
        if(player!=null){ player.release(); player=null; }
        ready=false; seeking=false; playing=false;
    }
    void select(int n){if(folder!=null && n>=0 && n<folder.tracks.size()) load(n,0);}
    void step(int delta){select(index+delta);}
    private void load(int n,int ms){
        releasePlayer(); index=n; pending=ms; duration=0; error=""; resumeAfterFocus=false;
        playing=true;
        startForeground(1,notification());
        publish();
        save();
        player=new MediaPlayer();
        MediaPlayer p=player;
        try{
            p.setAudioAttributes(attributes);
            p.setWakeMode(this,PowerManager.PARTIAL_WAKE_LOCK);
            p.setDataSource(this,Uri.parse(folder.tracks.get(n).uri));
            p.setOnErrorListener((m,w,e)->{if(m==player)failed();return true;});
            p.setOnPreparedListener(m->{
                if(m!=player)return;
                ready=true; duration=m.getDuration();
                if(pending>0)seek(pending);
                if(playing)resume(); else publish();
            });
            p.setOnSeekCompleteListener(m->{if(m==player){seeking=false;save();publish();}});
            p.setOnCompletionListener(m->{
                if(m!=player)return;
                if(index+1<folder.tracks.size())step(1);
                else {pause();seek(0);}
            });
            p.prepareAsync();
        }catch(Exception e){failed();}
    }
    private void failed(){
        releasePlayer(); error="Не удалось прочитать файл. Выберите другой трек.";
        audio.abandonAudioFocusRequest(focus); publish(); stopForeground(STOP_FOREGROUND_DETACH);
    }
    void seek(int ms){
        if(!ready)return;
        pending=Math.max(0,Math.min(ms,Math.max(0,duration-1))); seeking=true;
        player.seekTo(pending,MediaPlayer.SEEK_CLOSEST);save();
    }
    void resume(){
        if(folder==null)return;
        if(player==null){load(index,pending);return;}
        playing=true; error=""; startForeground(1,notification());
        if(ready){
            if(audio.requestAudioFocus(focus)!=AudioManager.AUDIOFOCUS_REQUEST_GRANTED){
                error="Звук сейчас занят. Нажмите «Играть» ещё раз.";pause();return;
            }
            player.start();
        }
        publish();
    }
    void pause(){pauseInternal(true);}
    private void pauseInternal(boolean abandon){
        if(folder==null)return;
        resumeAfterFocus=false;
        if(ready && player.isPlaying())player.pause();
        playing=false;save();
        if(abandon)audio.abandonAudioFocusRequest(focus);
        publish(); stopForeground(STOP_FOREGROUND_DETACH);
    }
    private PendingIntent action(String s){
        return PendingIntent.getService(this,0,new Intent(this,Playback.class).setAction(s),PendingIntent.FLAG_IMMUTABLE);
    }
    private Notification notification(){
        PendingIntent open=PendingIntent.getActivity(this,0,new Intent(this,MainActivity.class)
            .setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP|Intent.FLAG_ACTIVITY_CLEAR_TOP),PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(this,"music").setSmallIcon(ru.takt.player.R.drawable.disc)
            .setContentTitle(folder.tracks.get(index).name).setContentText(folder.name).setContentIntent(open)
            .setOnlyAlertOnce(true).setOngoing(playing)
            .addAction(android.R.drawable.ic_media_previous,"Назад",action("prev"))
            .addAction(playing?android.R.drawable.ic_media_pause:android.R.drawable.ic_media_play,playing?"Пауза":"Играть",action("toggle"))
            .addAction(android.R.drawable.ic_media_next,"Дальше",action("next"))
            .setStyle(new Notification.MediaStyle().setMediaSession(session.getSessionToken()).setShowActionsInCompactView(0,1,2)).build();
    }
    private void publish(){
        long actions=PlaybackState.ACTION_PLAY|PlaybackState.ACTION_PAUSE|PlaybackState.ACTION_PLAY_PAUSE|PlaybackState.ACTION_SEEK_TO;
        if(index>0)actions|=PlaybackState.ACTION_SKIP_TO_PREVIOUS;
        if(index+1<folder.tracks.size())actions|=PlaybackState.ACTION_SKIP_TO_NEXT;
        session.setMetadata(new MediaMetadata.Builder().putString(MediaMetadata.METADATA_KEY_TITLE,folder.tracks.get(index).name)
            .putString(MediaMetadata.METADATA_KEY_ALBUM,folder.name).putLong(MediaMetadata.METADATA_KEY_DURATION,duration).build());
        session.setPlaybackState(new PlaybackState.Builder().setActions(actions)
            .setState(playing?(ready?PlaybackState.STATE_PLAYING:PlaybackState.STATE_BUFFERING):PlaybackState.STATE_PAUSED,position(),playing?1:0).build());
        getSystemService(NotificationManager.class).notify(1,notification());
    }
    public int onStartCommand(Intent intent,int flags,int id){
        String a=intent==null?null:intent.getAction();
        if("toggle".equals(a)){if(playing)pause();else resume();}
        else if("prev".equals(a))step(-1);else if("next".equals(a))step(1);
        if(folder==null && a!=null)stopSelf();
        return START_NOT_STICKY;
    }
    public void onDestroy(){
        save();timer.removeCallbacksAndMessages(null);releasePlayer();
        unregisterReceiver(unplug);audio.abandonAudioFocusRequest(focus);session.release();
        getSystemService(NotificationManager.class).cancel(1);super.onDestroy();
    }
}
