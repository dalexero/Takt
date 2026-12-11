package ru.takt.player;

import android.app.Activity;
import android.content.*;
import android.net.Uri;
import android.os.*;
import android.view.*;
import android.webkit.*;
import org.json.*;
import java.util.concurrent.*;

public class MainActivity extends Activity {
    private WebView web;
    private Playback service;
    private boolean loaded, visible, busy, showPlayer;
    private int token, sentRevision=-1;
    private String message="";
    private Catalog waiting;
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private final Handler handler=new Handler(Looper.getMainLooper());
    private final Runnable tick=new Runnable(){public void run(){render();handler.postDelayed(this,450);}};
    private final ServiceConnection connection=new ServiceConnection(){
        public void onServiceConnected(ComponentName c,IBinder b){
            service=((Playback.Link)b).service();sentRevision=-1;
            if(service.folder!=null)showPlayer=true;
            deliver();render();
        }
        public void onServiceDisconnected(ComponentName c){service=null;sentRevision=-1;}
    };
    public void onCreate(Bundle state){
        super.onCreate(state);
        web=new WebView(this);
        web.setBackgroundColor(0xff172220);
        if(Build.VERSION.SDK_INT>=35)web.setOnApplyWindowInsetsListener((v,i)->{
            android.graphics.Insets s=i.getInsets(WindowInsets.Type.systemBars()|WindowInsets.Type.displayCutout());
            v.setPadding(s.left,s.top,s.right,s.bottom);return i;
        });
        setContentView(web);
        web.getSettings().setJavaScriptEnabled(true);
        web.getSettings().setAllowContentAccess(false);
        web.addJavascriptInterface(new Controls(),"Takt");
        web.setWebViewClient(new WebViewClient(){
            public boolean shouldOverrideUrlLoading(WebView w,WebResourceRequest r){return true;}
            public void onPageFinished(WebView w,String url){loaded=true;render();}
        });
        web.loadUrl("file:///android_asset/player.html");
        bindService(new Intent(this,Playback.class),connection,BIND_AUTO_CREATE);
    }
    public void onNewIntent(Intent intent){super.onNewIntent(intent);showPlayer=service!=null && service.folder!=null;render();}
    public void onStart(){super.onStart();visible=true;deliver();handler.post(tick);}
    public void onStop(){visible=false;handler.removeCallbacks(tick);super.onStop();}
    public void onDestroy(){token++;worker.shutdownNow();unbindService(connection);web.destroy();super.onDestroy();}
    public void onBackPressed(){if(showPlayer){showPlayer=false;render();}else super.onBackPressed();}
    public void onActivityResult(int request,int result,Intent data){
        super.onActivityResult(request,result,data);
        if(request!=4 || result!=RESULT_OK || data==null || data.getData()==null)return;
        Uri uri=data.getData();
        try{
            getContentResolver().takePersistableUriPermission(uri,Intent.FLAG_GRANT_READ_URI_PERMISSION);
            scan(uri.toString());
        }catch(SecurityException e){message="Нет доступа. Выберите папку повторно.";render();}
    }
    private void scan(String uri){
        int job=++token;waiting=null;busy=true;message="";render();
        worker.execute(()->{
            Catalog result=null;String problem="";
            try{
                result=Catalog.read(this,uri);
                if(result.tracks.isEmpty())problem="В папке нет файлов MP3, M4A, OGG или WAV.";
            }catch(RuntimeException e){problem="Папка недоступна. Выберите её заново.";}
            Catalog found=result;String failure=problem;
            runOnUiThread(()->{
                if(job!=token || isDestroyed())return;
                if(!failure.isEmpty()){busy=false;message=failure;}
                else {waiting=found;deliver();}
                render();
            });
        });
    }
    private void deliver(){
        if(waiting==null || service==null || !visible)return;
        startService(new Intent(this,Playback.class));
        Catalog.remember(this,waiting);service.open(waiting);waiting=null;busy=false;showPlayer=true;
    }
    final class Controls {
        @JavascriptInterface public void doAction(String action,String arg){
            runOnUiThread(()->{
                if(!visible)return;
                switch(action){
                    case "pick":
                        startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)
                            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION|Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION),4);break;
                    case "open":scan(arg);break;
                    case "library":showPlayer=false;message="";break;
                    case "player":showPlayer=true;break;
                    case "toggle":if(service!=null){if(service.playing)service.pause();else service.resume();}break;
                    case "next":if(service!=null)service.step(1);break;
                    case "prev":if(service!=null)service.step(-1);break;
                    case "track":if(service!=null)service.select(Integer.parseInt(arg));break;
                    case "seek":if(service!=null)service.seek(Integer.parseInt(arg));break;
                }
                render();
            });
        }
    }
    private void render(){
        if(!visible || !loaded)return;
        try{
            JSONObject j=new JSONObject().put("busy",busy).put("message",message).put("screen",showPlayer?"player":"library");
            Playback s=service;
            if(!showPlayer)j.put("folders",Catalog.library(this));
            if(s!=null && s.folder!=null){
                j.put("folder",s.folder.name).put("index",s.index).put("duration",s.duration)
                 .put("pos",s.position()).put("playing",s.playing).put("error",s.error);
                if(sentRevision!=s.revision){
                    JSONArray tracks=new JSONArray();for(Catalog.Track t:s.folder.tracks)tracks.put(t.name);
                    j.put("tracks",tracks);sentRevision=s.revision;
                }
            }
            web.evaluateJavascript("window.update("+j.toString()+")",null);
        }catch(JSONException e){throw new IllegalStateException(e);}
    }
}
