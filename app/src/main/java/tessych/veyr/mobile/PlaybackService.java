package tessych.veyr.mobile;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.Intent;
import android.content.UriPermission;
import android.content.res.ColorStateList;
import android.database.Cursor;
import android.graphics.*;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.media.*;
import android.net.Uri;
import android.os.*;
import android.provider.OpenableColumns;
import android.text.*;
import android.view.*;
import android.widget.*;
import org.json.JSONArray;
import org.json.JSONObject;
import java.util.*;
import java.util.concurrent.*;

import android.app.*;
import android.content.*;
import android.media.session.*;

public final class PlaybackService extends Service {
    final class LocalBinder extends Binder {
        PlaybackService service() { return PlaybackService.this; }
    }
    @Override public IBinder onBind(Intent i) { return new LocalBinder(); }
    Runnable listener;
    private MediaSession session;
    private final MediaTile mediaTile=new MediaTile();
    private Online request;
    private ProgressiveAudio progressive;
    private FragmentAudio fragments;
    private long selectedAt;
    private static final long STREAM_TTL=300000L;
    private final Map<Uri,Pending> pending=new LinkedHashMap<>();
    private final ExecutorService lookups=Executors.newFixedThreadPool(2);
    private final android.util.LruCache<Uri,Online.Stream> recent=new android.util.LruCache<>(12);

    private static final class Pending {
        final Online job=new Online();
        Future<Online.Stream> future;
        void cancel(){job.cancel();future.cancel(true);}
    }

    // At most two metadata lookups. HEAD primes TLS without requesting audio.
    void anticipate(Track candidate){
        if(destroyed || offline(candidate) || !Online.supported(candidate.uri) || (player!=null && !prepared))return;
        Uri uri=candidate.uri;
        if(pending.containsKey(uri))return;
        Online.Stream cached=recent.get(uri);
        if(valid(cached)){
            warm(cached);
            return;
        }
        if(pending.size()>=2){
            Uri oldest=pending.keySet().iterator().next();
            pending.remove(oldest).cancel();
        }
        Pending next=new Pending();
        pending.put(uri,next);
        next.future=lookups.submit(()->{
            Online.Stream result=null;
            try{
                result=next.job.resolve(this,uri);
                return result;
            }finally{
                Online.Stream resolved=result;
                handler.post(()->{
                    if(destroyed || pending.get(uri)!=next)return;
                    pending.remove(uri);
                    if(resolved!=null){
                        recent.put(uri,resolved);
                        warm(resolved);
                    }
                });
            }
        });
    }

    private void warm(Online.Stream stream){
        long now=SystemClock.elapsedRealtime();
        if(!stream.progressive || now-stream.warmedAt<30000L)return;
        stream.warmedAt=now;
        lookups.execute(stream::connect);
    }

    private Track lastPlayed;

    void anticipateQueue(){
        if(player!=null || queue.isEmpty())return;
        int start=Math.max(0,queue.indexOf(lastPlayed));
        int remaining=2;
        for(int offset=0;offset<queue.size() && remaining>0;offset++){
            Track t=queue.get((start+offset)%queue.size());
            if(!Online.supported(t.uri))continue;
            anticipate(t);
            remaining--;
        }
    }

    private boolean valid(Online.Stream stream){
        return stream!=null && SystemClock.elapsedRealtime()-stream.created<STREAM_TTL;
    }

    private void anticipateNext(){
        if(index<0 || shuffle || repeat==2 || queue.size()<2)return;
        int next=index+1;
        if(next==queue.size() && repeat==1)next=0;
        if(next<queue.size())anticipate(queue.get(next));
        if(index>0)anticipate(queue.get(index-1));
    }

    private void timing(String event){
        android.util.Log.i("VeyrTiming",event+" "+(SystemClock.elapsedRealtime()-selectedAt)+" ms");
    }
    private boolean started, resuming;
    private static final String CHANNEL = "playback";
    static final int MAX_TRACKS = 250;
    final ArrayList<Track> queue = new ArrayList<>();
    final Set<String> favorites = new HashSet<>();
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ExecutorService covers = Executors.newFixedThreadPool(2);
    private final ExecutorService metadata = Executors.newSingleThreadExecutor();
    private final ExecutorService libraryWorker = Executors.newSingleThreadExecutor();
    private final Random random = new Random();
    private AudioManager audioManager;
    private AudioFocusRequest focusRequest;
    boolean focusHeld, prepared, shuffle;
    float volumeLevel;
    int index = -1, repeat, revision;
    String failure = "";
    MediaPlayer player;
    Bitmap artwork;
    ArtworkPalette artPalette;
    private boolean destroyed;
    private Future<?> artworkJob;
    private final Runnable libraryChanged = () -> {
        if (destroyed) return;

        refreshPlayer();
        saveLibrary();
    };
    private final AudioManager.OnAudioFocusChangeListener focusListener = change -> {
        if (change < 0 && prepared && player != null && player.isPlaying()) {
            player.pause();
            abandonFocus();
            refreshPlayer();
        }
    };
    static final class Track {
        final Uri uri;
        String title, artist = "", album = "";
        long duration,lastListen;
        int plays;
        boolean persisted;
        String preview="";
        Online.Stream cachedStream; // Short-lived signed URLs stay in memory only.
        Track(Uri uri, String title) { this.uri = uri; this.title = title; }
    }

    private static final class Details {
        String title, artist, album;
        long duration;
        Bitmap art;
        ArtworkPalette palette;
    }


    @Override public void onCreate() {
        super.onCreate();
        audioManager = (AudioManager)getSystemService(AUDIO_SERVICE);
        repeat = getSharedPreferences("MainActivity",MODE_PRIVATE).getInt("repeat", 0);
        shuffle = getSharedPreferences("MainActivity",MODE_PRIVATE).getBoolean("shuffle", false);
        volumeLevel = Math.max(0f,Math.min(1f,getSharedPreferences("MainActivity",MODE_PRIVATE).getFloat("volume",1f)));
        restoreLibrary();
        for(Track item:queue){
            if(soundCloud(item)&&offline(item))copies.execute(()->{
                try{
                    long ms=OfflineAudio.normalize(cached(item.uri));
                    if(ms>0)handler.post(()->{
                        if(destroyed||!queue.contains(item)||!offline(item))return;
                        item.duration=ms;saveLibrary();refreshPlayer();
                    });
                }catch(Exception e){android.util.Log.w("Veyr","Offline audio repair failed",e);}
            });
            if(item!=lastPlayed && Online.supported(item.uri) && offline(item)
                    && !Covers.offlineArt(this,item.uri).exists())
                copies.execute(()->{if(offline(item))offlineArtwork(item,new Details());});
        }
        // Restore the last card without opening a stream or taking audio focus.
        if(lastPlayed!=null){
            Track saved=lastPlayed;
            index=queue.indexOf(saved);
            covers.execute(()->{
                try{
                    if(Online.supported(saved.uri)&&offline(saved)){
                        Details d=new Details();
                        offlineArtwork(saved,d);
                        handler.post(()->{
                            if(d.art==null||destroyed||player!=null||index<0||queue.get(index)!=saved)return;
                            artwork=d.art;artPalette=d.palette;
                            if(listener!=null)listener.run();
                        });
                        return;
                    }
                    java.io.File thumb=Covers.thumbnailFile(getCacheDir(),saved.uri.toString());
                    if(!thumb.isFile())return;
                    Bitmap image=BitmapFactory.decodeFile(thumb.getPath());
                    if(image==null)return;
                    Bitmap sample=Bitmap.createScaledBitmap(image,40,40,true);
                    int[] pixels=new int[1600];sample.getPixels(pixels,0,40,0,0,40,40);
                    ArtworkPalette colors=ArtworkPalette.fromPixels(pixels);
                    handler.post(()->{
                        if(destroyed||player!=null||index<0||queue.get(index)!=saved)return;
                        artwork=image;artPalette=colors;
                        if(listener!=null)listener.run();
                    });
                }catch(Exception ignored){}
            });
        }
        if (Build.VERSION.SDK_INT >= 26) {
            getSystemService(NotificationManager.class).createNotificationChannel(
                new NotificationChannel(CHANNEL, I18n.text("Воспроизведение","Playback"), NotificationManager.IMPORTANCE_LOW));
        }
        session = new MediaSession(this, "Veyr");
        session.setCallback(new MediaSession.Callback() {
            @Override public void onPlay() { if (player==null || (prepared && !playing())) togglePlayback(); }
            @Override public void onPause() { pause(); }
            @Override public void onStop() { stopTrack(); }
            @Override public void onCustomAction(String action,Bundle extras){
                if("veyr.favorite".equals(action))toggleLike();
            }
            @Override public void onSkipToNext() { advance(false); }
            @Override public void onSkipToPrevious() { previousTrack(); }
            @Override public void onSeekTo(long pos) { seekTo((int)pos); }
        });
        registerReceiver(noisy, new IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY));
    }

    private final BroadcastReceiver noisy = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) { pause(); }
    };

    @Override public int onStartCommand(Intent intent, int flags, int id) {
        String action = intent == null ? null : intent.getAction();
        if ("like".equals(action)) toggleLike();
        if ("prev".equals(action)) previousTrack();
        if ("next".equals(action)) advance(false);
        if ("toggle".equals(action)) togglePlayback();
        if ("stop".equals(action)) stopTrack();
        if (!started) stopSelf(id);
        return START_NOT_STICKY;
    }

    private PendingIntent command(String action) {
        return PendingIntent.getService(this,0,new Intent(this,PlaybackService.class).setAction(action),
                PendingIntent.FLAG_IMMUTABLE);
    }

    boolean playing() { return prepared && player != null && player.isPlaying(); }
    AudioDeviceInfo output;
    boolean route(AudioDeviceInfo device){
        if(player!=null&&!player.setPreferredDevice(device))return false;
        output=device;
        return true;
    }

    private long seekGuardUntil;
    boolean fragmentOpening(){return !prepared&&fragments!=null;}
    int positionMillis(){
        if(fragments==null)return player.getCurrentPosition();
        return Math.min(totalMillis(),fragments.startMs+Math.max(0,player.getCurrentPosition()));
    }

    boolean seekLine(int target){
        if(!prepared||player==null||!Lyrics.canSeek(target,totalMillis()))return false;
        return seekTo(target);
    }

    boolean seekTo(int ms){
        if(!prepared||player==null||totalMillis()<=0)return false;
        int target=Math.max(0,Math.min(ms,totalMillis()-500));
        if(fragments!=null){
            reopenFragments(target,playing());
            return true;
        }
        seekGuardUntil=SystemClock.elapsedRealtime()+Math.min(2500,totalMillis()-target-200);
        try{
            if(Build.VERSION.SDK_INT>=26)player.seekTo(target,MediaPlayer.SEEK_PREVIOUS_SYNC);
            else player.seekTo(target);
            return true;
        }catch(IllegalStateException e){seekGuardUntil=0;return false;}
    }

    private void reopenFragments(int target,boolean resume){
        FragmentAudio slice=fragments.startingAt(target);
        android.util.Log.i("VeyrTiming","fragment seek "+target+" ms");
        select(index,false,false,slice,resume);
    }

    private java.io.File cached(Uri uri){
        String name=UUID.nameUUIDFromBytes(uri.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8)).toString();
        return new java.io.File(getFilesDir(),"offline-"+name);
    }

    private void offlineArtwork(Track t,Details d){
        java.io.File target=Covers.offlineArt(this,t.uri);
        java.io.File thumb=Covers.thumbnailFile(getCacheDir(),t.uri.toString());
        try{
            for(java.io.File candidate:new java.io.File[]{target,thumb}){
                long n=candidate.length();
                if(n<=0||n>4000000)continue;
                try(java.io.DataInputStream in=new java.io.DataInputStream(new java.io.FileInputStream(candidate))){
                    byte[] bytes=new byte[(int)n];in.readFully(bytes);decodeArt(d,bytes);
                }catch(java.io.IOException ignored){continue;}
                if(d.art!=null){
                    if(candidate==target){
                        android.util.Log.i("Veyr","Offline artwork from disk, palette="+(d.palette!=null));
                        return;
                    }
                    break;
                }
            }
            if(d.art==null){
                String url=Online.youtubeCover(t.uri);
                if(url.isEmpty())url=t.preview;
                if(url==null||url.isEmpty())return;
                decodeArt(d,Online.cover(url));
            }
            if(d.art==null)return;
            java.io.File temp=java.io.File.createTempFile("art-", ".tmp",getFilesDir());
            try{
                try(java.io.FileOutputStream out=new java.io.FileOutputStream(temp)){
                    if(!d.art.compress(Bitmap.CompressFormat.JPEG,94,out))return;
                }
                synchronized(this){
                    if(offline(t)&&temp.renameTo(target))
                        android.util.Log.i("Veyr","Offline artwork saved, palette="+(d.palette!=null));
                }
            }finally{temp.delete();}
        }catch(Exception|OutOfMemoryError e){
            android.util.Log.w("Veyr","Offline artwork unavailable: "+e.getClass().getSimpleName());
        }
    }

    private synchronized boolean removeOffline(Track t){
        if(!cached(t.uri).delete()&&offline(t))return false;
        Covers.offlineArt(this,t.uri).delete();
        return true;
    }

    private static boolean soundCloud(Track t){
        return Online.supported(t.uri)&&t.uri.getHost().endsWith("soundcloud.com");
    }

    boolean offline(Track track){return cached(track.uri).isFile();}
    private final ExecutorService copies=Executors.newSingleThreadExecutor();
    boolean copying;
    String copyTitle="";
    Track copyTrack;
    Runnable copyListener;
    private void copyProgress(String message,String title){
        copyStatus=message;
        copyTitle=title;
        if(copyListener!=null)copyListener.run();
    }
    private volatile Online downloading;
    String copyStatus="";
    void cacheTracks(Map<Track,Uri> sources,boolean remove){
        if(copying){notice(I18n.text("Сохранение уже идёт","Already saving"));return;}
        if(sources.isEmpty()){notice(I18n.text("Нет доступных аудиофайлов","No audio files available"));return;}
        copying=true;
        copyProgress(remove?I18n.text("Удаление копий","Removing copies"):I18n.text("Подготовка загрузки","Preparing download"),"");
        copies.execute(()->{
            int done=0,skipped=0,processed=0;
            for(Map.Entry<Track,Uri> entry:sources.entrySet()){
                if(Thread.currentThread().isInterrupted())break;
                String message=(remove?I18n.text("Удаление","Removing"):I18n.text("Загрузка","Downloading"))+" · "+(++processed)+I18n.text(" из "," of ")+sources.size();
                String title=entry.getKey().title;
                handler.post(()->{copyTrack=entry.getKey();copyProgress(message,title);});
                java.io.File file=cached(entry.getKey().uri);
                java.io.File temp=new java.io.File(file+".pending");
                try{
                    if(remove){if(removeOffline(entry.getKey()))done++;continue;}
                    if(!file.exists()){
                        if(Online.supported(entry.getValue())){
                            if(temp.exists()&&!temp.delete())continue;
                            Online job=downloading=new Online();
                            if(Thread.currentThread().isInterrupted())break;
                            if(!job.download(this,entry.getValue(),temp)){skipped++;continue;}
                        }else try(java.io.InputStream in=getContentResolver().openInputStream(entry.getValue());
                            java.io.FileOutputStream out=new java.io.FileOutputStream(temp)){
                            if(in==null)throw new java.io.IOException();
                            byte[] buf=new byte[65536];
                            for(int n;(n=in.read(buf))!=-1;){
                                if(Thread.currentThread().isInterrupted())throw new java.io.InterruptedIOException();
                                out.write(buf,0,n);
                            }
                        }
                        if(soundCloud(entry.getKey()))OfflineAudio.normalize(temp);
                        try(MediaMetadataRetrieverCompat r=new MediaMetadataRetrieverCompat()){
                            r.value.setDataSource(temp.getPath());
                            if(!"yes".equals(r.value.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO)))continue;
                        }
                        if(!temp.renameTo(file))continue;
                    }
                    done++;
                    Track track=entry.getKey();
                    long savedDuration=soundCloud(track)?readDetails(Uri.fromFile(file),false).duration:0;
                    Details art=new Details();
                    if(Online.supported(track.uri))offlineArtwork(track,art);
                    handler.post(()->{
                        if(!queue.contains(track))removeOffline(track);
                        else {
                            if(savedDuration>0)track.duration=savedDuration;
                            track.persisted=true;saveLibrary();
                            if(art.art!=null&&artwork==null&&index>=0&&queue.get(index)==track){
                                artwork=art.art;artPalette=art.palette;refreshPlayer();
                            }
                        }
                    });
                }catch(Exception e){android.util.Log.w("Veyr","Offline copy failed: "+e.getClass().getSimpleName());}
                finally{downloading=null;temp.delete();}
            }
            int total=done,skippedCount=skipped;
            handler.post(()->{
                copying=false;copyTrack=null;
                if(!destroyed){
                    copyStatus=(remove?I18n.text("Удалено из кэша","Removed from downloads"):I18n.text("Сохранено для офлайна","Saved offline"))+" · "+total+I18n.text(" из "," of ")+sources.size()
                            +(skippedCount>0?I18n.text(" · Пропущено: "," · Skipped: ")+skippedCount:"")
                            +(total+skippedCount<sources.size()?I18n.text(" · Ошибок: "," · Errors: ")+(sources.size()-total-skippedCount):"");
                    copyProgress(copyStatus,"");
                    refreshPlayer();
                }
            });
        });
    }

    private void notice(String text){Toast.makeText(this,text,Toast.LENGTH_LONG).show();}

    int totalMillis(){
        return fragments!=null?(int)fragments.duration:player.getDuration();
    }



    private void pause() {
        if (playing()) togglePlayback();
        else if (!prepared && player != null) stopTrack();
    }

    private void stopTrack() {
        revision++;
        releasePlayer();
        abandonFocus();
        refreshPlayer();
    }

    void toggleLike(){
        if(index<0||index>=queue.size())return;
        String uri=queue.get(index).uri.toString();
        if(!favorites.remove(uri))favorites.add(uri);
        saveLibrary();
        refreshPlayer();
    }

    private void refreshPlayer(){
        if(destroyed)return;
        updateSession();
        if(listener!=null)listener.run();
    }

    void updateSession() {
        if (destroyed) return;
        boolean active = playing(), loading = player != null && (!prepared || resuming);
        if (index >= 0 && index < queue.size() && player != null) {
            Track t = queue.get(index);
            ArtworkPalette colors=MediaTile.palette(this,getSharedPreferences("MainActivity",MODE_PRIVATE).getInt("theme",0),artPalette);
            Bitmap image=mediaTile.render(this,artwork,colors);
            boolean liked=favorites.contains(t.uri.toString());
            int heart=liked?R.drawable.media_liked:R.drawable.media_heart;
            String likeLabel=liked?I18n.text("Убрать из избранного","Remove from favorites"):I18n.text("В избранное","Add to favorites");
            String source=!Online.supported(t.uri)?I18n.text("На устройстве","On device"):
                    t.uri.getHost().endsWith("soundcloud.com")?"SoundCloud":"YouTube";
            if(offline(t))source=I18n.text("Офлайн · ","Offline · ")+source;
            String artist=t.artist.isEmpty()?source:t.artist;
            MediaMetadata.Builder meta = new MediaMetadata.Builder()
                    .putString(MediaMetadata.METADATA_KEY_TITLE,t.title)
                    .putString(MediaMetadata.METADATA_KEY_ARTIST,artist)
                    .putString(MediaMetadata.METADATA_KEY_ALBUM,t.album.isEmpty()?source:t.album)
                    .putString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE,t.title)
                    .putString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE,artist)
                    .putString(MediaMetadata.METADATA_KEY_DISPLAY_DESCRIPTION,source)
                    .putLong(MediaMetadata.METADATA_KEY_DURATION,Math.max(0,t.duration))
                    .putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART,image);
            session.setMetadata(meta.build());
            session.setPlaybackState(new PlaybackState.Builder()
                    .setActions(PlaybackState.ACTION_PLAY_PAUSE | PlaybackState.ACTION_PLAY |
                        PlaybackState.ACTION_PAUSE | PlaybackState.ACTION_SKIP_TO_NEXT |
                        PlaybackState.ACTION_SKIP_TO_PREVIOUS | PlaybackState.ACTION_STOP | PlaybackState.ACTION_SEEK_TO)
                    .addCustomAction("veyr.favorite",likeLabel,heart)
                    .setState(loading ? PlaybackState.STATE_BUFFERING : active ? PlaybackState.STATE_PLAYING :
                        PlaybackState.STATE_PAUSED, prepared ? positionMillis() : 0, active ? 1f : 0f).build());
            session.setActive(true);
            PendingIntent open = PendingIntent.getActivity(this,0,new Intent(this,MainActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP),PendingIntent.FLAG_IMMUTABLE);
            session.setSessionActivity(open);
            Notification.Builder b = Build.VERSION.SDK_INT>=26 ? new Notification.Builder(this,CHANNEL) : new Notification.Builder(this);
            if(Build.VERSION.SDK_INT>=26)b.setColorized(true);
            Notification n = b.setSmallIcon(R.drawable.media_note)
                    .setColor(colors.accent).setLargeIcon(image)
                    .setCategory(Notification.CATEGORY_TRANSPORT).setShowWhen(false)
                    .setSubText(source)
                    .setContentTitle(t.title).setContentText(loading ? I18n.text("Загрузка…","Loading…") : artist)
                    .setContentIntent(open).setOnlyAlertOnce(true).setDeleteIntent(command("stop"))
                    .addAction(R.drawable.media_prev,I18n.text("Назад","Back"),command("prev"))
                    .addAction(active || loading ? R.drawable.media_pause : R.drawable.media_play,
                        active || loading ? I18n.text("Пауза","Pause") : I18n.text("Играть","Play"),command("toggle"))
                    .addAction(R.drawable.media_next,I18n.text("Далее","Next"),command("next"))
                    .addAction(heart,likeLabel,command("like"))
                    .setStyle(new Notification.MediaStyle().setMediaSession(session.getSessionToken())
                        .setShowActionsInCompactView(0,1,2)).build();
            if (active || loading) {
                if (!started) {
                    Intent intent = new Intent(this,PlaybackService.class);
                    if (Build.VERSION.SDK_INT >= 26) startForegroundService(intent);
                    else startService(intent);
                    started = true;
                }
                startForeground(1,n);
            } else {
                getSystemService(NotificationManager.class).notify(1,n);
            }
        } else {
            session.setActive(false);
            getSystemService(NotificationManager.class).cancel(1);
        }
        if (!active && !loading && started) {
            stopForeground(player==null ? STOP_FOREGROUND_REMOVE : STOP_FOREGROUND_DETACH);
            started = false;
            stopSelf();
        }
    }

    @Override public void onDestroy() {
        destroyed = true;
        revision++;
        handler.removeCallbacksAndMessages(null);
        for(Pending item:pending.values())item.cancel();
        pending.clear();
        lookups.shutdownNow();
        covers.shutdownNow();
        metadata.shutdownNow();
        libraryWorker.shutdownNow();
        copies.shutdownNow();
        Online active=downloading;if(active!=null)active.cancel();
        releasePlayer();
        abandonFocus();
        unregisterReceiver(noisy);
        session.release();
        getSystemService(NotificationManager.class).cancel(1);
        super.onDestroy();
    }

    void previousTrack(){
        List<Track> tracks=order();
        int pos=index<0?-1:tracks.indexOf(queue.get(index));
        if(pos>0) select(queue.indexOf(tracks.get(pos-1)),false,false);
        else if(prepared&&player!=null) seekTo(0);
    }

    void addTrack(Uri uri,int flags) {
        if(uri==null||!"content".equals(uri.getScheme())||queue.size()>=MAX_TRACKS)return;
        for(Track t:queue)if(t.uri.equals(uri))return;
        Track track=new Track(uri,I18n.text("Аудиофайл","Audio file"));
        if((flags&Intent.FLAG_GRANT_READ_URI_PERMISSION)!=0){
            try{getContentResolver().takePersistableUriPermission(uri,Intent.FLAG_GRANT_READ_URI_PERMISSION);track.persisted=true;}catch(SecurityException ignored){}
        }
        queue.add(track);
        libraryWorker.submit(()->{
            String name=I18n.text("Аудиофайл","Audio file");
            try(Cursor c=getContentResolver().query(uri,new String[]{OpenableColumns.DISPLAY_NAME},null,null,null)){
                if(c!=null&&c.moveToFirst()&&c.getString(0)!=null)name=clean(c.getString(0));
            }catch(Exception ignored){}
            Details d=readDetails(uri,false);
            final String fallback=name;
            handler.post(()->{
                if(destroyed||!queue.contains(track))return;
                if(track.title.equals(I18n.text("Аудиофайл","Audio file")))track.title=fallback;
                applyDetails(track,d);
                handler.removeCallbacks(libraryChanged);
                handler.postDelayed(libraryChanged,120);
            });
        });
    }

    private void restoreLibrary() {
        try {
            Set<String> allowed=new HashSet<>();
            for(UriPermission p:getContentResolver().getPersistedUriPermissions())if(p.isReadPermission())allowed.add(p.getUri().toString());
            JSONArray list=new JSONArray(getSharedPreferences("MainActivity",MODE_PRIVATE).getString("library","[]"));
            for(int i=0;i<list.length()&&queue.size()<MAX_TRACKS;i++){
                JSONObject o=list.getJSONObject(i);String key=o.getString("uri");

                Uri uri=Uri.parse(key);if(!Online.supported(uri) && (!"content".equals(uri.getScheme()) || (!allowed.contains(key)&&!cached(uri).isFile())))continue;
                Track t=new Track(uri,clean(o.optString("title",I18n.text("Аудиофайл","Audio file"))));
                t.artist=clean(o.optString("artist"));t.album=clean(o.optString("album"));t.duration=Math.max(0,o.optLong("duration"));t.persisted=true;
                t.preview=o.optString("preview","");
                t.lastListen=o.optLong("listen");t.plays=o.optInt("plays");
                if(o.optBoolean("lastPlayed"))lastPlayed=t;
                queue.add(t);if(o.optBoolean("favorite"))favorites.add(key);
            }
        }catch(Exception ignored){}
    }

    void saveLibrary() {
        JSONArray list=new JSONArray();
        for(Track t:queue)if(t.persisted){
            try{JSONObject o=new JSONObject();o.put("uri",t.uri.toString());o.put("title",t.title);o.put("artist",t.artist);
                if(t==lastPlayed)o.put("lastPlayed",true);
                o.put("preview",t.preview);o.put("listen",t.lastListen);o.put("plays",t.plays);
                o.put("album",t.album);o.put("duration",t.duration);o.put("favorite",favorites.contains(t.uri.toString()));list.put(o);
            }catch(Exception ignored){}
        }
        getSharedPreferences("MainActivity",MODE_PRIVATE).edit().putString("library",list.toString()).apply();
    }

    void removeTrack(Track t) {
        int pos=queue.indexOf(t);if(pos<0)return;
        if(pos==index){releasePlayer();abandonFocus();index=-1;revision++;if(artworkJob!=null)artworkJob.cancel(true);artwork=null;artPalette=null;failure="";}
        else if(pos<index)index--;
        if(lastPlayed==t)lastPlayed=null;
        removeOffline(t);queue.remove(pos);favorites.remove(t.uri.toString());
        if(t.persisted && !Online.supported(t.uri))try{getContentResolver().releasePersistableUriPermission(t.uri,Intent.FLAG_GRANT_READ_URI_PERMISSION);}catch(Exception ignored){}
        saveLibrary();refreshPlayer();
    }

    private String clean(String s) {
        if(s==null)return "";
        s=s.trim();return s.length()>250?s.substring(0,250):s;
    }

    private Details readDetails(Uri uri,boolean includeArt) {
        Details d=new Details();
        try(MediaMetadataRetrieverCompat r=new MediaMetadataRetrieverCompat()){
            r.value.setDataSource(this,uri);
            d.title=clean(r.value.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE));
            d.artist=clean(r.value.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST));
            d.album=clean(r.value.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM));
            try{d.duration=Long.parseLong(r.value.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION));}catch(Exception ignored){}
            if(includeArt){
                byte[] bytes=r.value.getEmbeddedPicture();
                decodeArt(d,bytes);
            }
        }catch(Exception|OutOfMemoryError ignored){}
        return d;
    }

    private static final class MediaMetadataRetrieverCompat implements AutoCloseable {
        final MediaMetadataRetriever value=new MediaMetadataRetriever();
        public void close(){try{value.release();}catch(Exception ignored){}}
    }

    private void applyDetails(Track track,Details d) {
        if(d.title!=null&&!d.title.isEmpty())track.title=d.title;
        if(d.artist!=null&&!d.artist.isEmpty())track.artist=d.artist;
        if(d.album!=null&&!d.album.isEmpty())track.album=d.album;
        if(d.duration>0)track.duration=d.duration;
    }

    private void releasePlayer(){
        seekGuardUntil=0;
        prepared=false;
        if(request!=null){request.cancel();request=null;}
        if(fragments!=null){fragments.close();fragments=null;}
        if(progressive!=null){progressive.close();progressive=null;}
        if(player!=null){player.release();player=null;}
    }

    private void loadCover(MediaPlayer owner, String url) {
        if (url.isEmpty()) return;
        covers.submit(()->{
            Details d=new Details();
            try { decodeArt(d,Online.cover(url)); }
            catch(Exception|OutOfMemoryError ignored){ return; }
            if(d.art==null)return;
            handler.post(()->{
                if(player!=owner || artwork!=null)return;
                artwork=d.art;
                artPalette=d.palette;
                refreshPlayer();
            });
        });
    }

    private List<Track> copiesList;
    void playPlaylist(List<Track> tracks,Track first,String name){
        origin=name;
        if(!tracks.contains(first)||!queue.contains(first))return;
        copiesList=new ArrayList<>(tracks);
        select(queue.indexOf(first),false,false);
    }

    String origin=I18n.text("Медиатека","Library");
    long sleepUntil;
    private final Runnable sleep=()->{sleepUntil=0;pause();refreshPlayer();};
    void setTimer(int minutes){
        handler.removeCallbacks(sleep);
        sleepUntil=minutes==0?0:SystemClock.elapsedRealtime()+minutes*60000L;
        if(minutes>0)handler.postDelayed(sleep,minutes*60000L);
    }
    void reorder(Track moved,Track before){
        List<Track> tracks=order();
        if(moved==before||!tracks.contains(moved)||!tracks.contains(before))return;
        Track current=index<0?null:queue.get(index);
        int target=tracks.indexOf(before);
        tracks.remove(moved);tracks.add(target,moved);
        index=queue.indexOf(current);
        if(tracks==queue)saveLibrary();
        if(listener!=null)listener.run();
    }
    void jump(Track t){if(queue.contains(t))select(queue.indexOf(t),false,false);}
    List<Track> order(){
        if(copiesList==null)return queue;
        copiesList.retainAll(queue);
        return copiesList;
    }

    boolean hasNext(){
        List<Track> tracks=order();
        return index>=0 && (tracks.indexOf(queue.get(index))+1<tracks.size()||shuffle&&tracks.size()>1||repeat==1);
    }

    void select(int target) { origin=I18n.text("Медиатека","Library");copiesList=null;select(target,false,false); }

    private void select(int target, boolean fallback, boolean nativeOnly) {
        select(target,fallback,nativeOnly,null,true);
    }

    private void select(int target,boolean fallback,boolean nativeOnly,FragmentAudio slice,boolean resume){
        if(target<0||target>=queue.size())return;
        if(!fallback && !nativeOnly)selectedAt=SystemClock.elapsedRealtime();
        releasePlayer(); abandonFocus(); index=target; failure="";
        if(slice==null && !fallback && !nativeOnly){artwork=null;artPalette=null;}
        Track track=queue.get(index);int serial=++revision;
        Online.Stream saved=recent.get(track.uri);
        if(valid(saved))track.cachedStream=saved;
        Pending candidate=pending.remove(track.uri);
        if(candidate!=null && (fallback || valid(track.cachedStream))){
            candidate.cancel();
            candidate=null;
        }
        final Pending ahead=candidate;
        if(!fallback && !nativeOnly)timing(valid(track.cachedStream)?"cached":ahead!=null?"pending":"cold");
        MediaPlayer fresh=new MediaPlayer();player=fresh;
        fresh.setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build());
        if(output!=null&&!fresh.setPreferredDevice(output))output=null;
        fresh.setOnPreparedListener(p->{
            if(player!=p)return;
            timing("prepared");
            prepared=true;
            p.setVolume(volumeLevel,volumeLevel);
            long measured=fragments!=null?fragments.duration:p.getDuration();
            if(measured>0 && !(soundCloud(track)&&offline(track)&&measured+1000<track.duration))
                track.duration=measured;
            if(slice!=null)seekGuardUntil=SystemClock.elapsedRealtime()+Math.max(0,slice.duration-slice.startMs-900);
            if(resume)startWithFocus();
            if(playing()){
                if(slice==null){track.plays++;track.lastListen=System.currentTimeMillis();}
                lastPlayed=track;
                timing("playing");
            }
            refreshPlayer();
            saveLibrary();
            if(copiesList==null)anticipateNext();
        });
        fresh.setOnCompletionListener(p->{
            if(player!=p)return;
            if(SystemClock.elapsedRealtime()<seekGuardUntil){
                seekGuardUntil=0;
                if(fragments!=null){
                    fail(I18n.text("SoundCloud прервал поток. Повтори воспроизведение.","SoundCloud interrupted the stream. Try playing again."));
                    return;
                }
                p.seekTo(0);
                notice(I18n.text("Поток не поддержал перемотку. Трек оставлен в начале.","This stream doesn’t support seeking. Playing from the start."));
                refreshPlayer();
                return;
            }
            advance(true);
        });
        fresh.setOnErrorListener((p,w,e)->{
            if(player==p)streamError(track,fallback);
            return true;
        });
        if(slice!=null)fragments=slice;
        try { refreshPlayer(); }
        catch (IllegalStateException e) { fail(); return; }
        if (artworkJob != null) artworkJob.cancel(true);
        fresh.setWakeMode(this,PowerManager.PARTIAL_WAKE_LOCK);
        fresh.setOnSeekCompleteListener(p->{if(p==player)refreshPlayer();});
        if(slice!=null){
            try{fresh.setDataSource(slice);fresh.prepareAsync();}
            catch(Exception e){fail(I18n.text("Не удалось перемотать поток SoundCloud","Couldn’t seek in the SoundCloud stream"));}
            return;
        }
        Uri source=offline(track)?Uri.fromFile(cached(track.uri)):track.uri;
        if (Online.supported(source)) {
            String preview=Online.youtubeCover(track.uri);
            if(preview.isEmpty())preview=track.preview;
            if(artwork==null)loadCover(fresh,preview);
            Online.Stream cached=track.cachedStream;
            if(valid(cached) && !fallback){
                prepareStream(fresh,track,cached,false,nativeOnly);
                return;
            }
            Online job = request = ahead==null ? new Online() : ahead.job;
            artworkJob = metadata.submit(()->{
                try {
                    boolean useJs=fallback && !Online.youtubeCover(track.uri).isEmpty();
                    Online.Stream found=null;
                    if(ahead!=null){
                        try{found=ahead.future.get();}
                        catch(ExecutionException ignored){ /* retry on explicit selection */ }
                    }
                    final Online.Stream stream=valid(found)?found:job.resolve(this,track.uri,useJs);
                    handler.post(()->{
                        if(player==fresh)prepareStream(fresh,track,stream,fallback,nativeOnly);
                    });
                } catch(Exception e) { handler.post(()->{if(player==fresh)fail(OnlineError.describe(e));}); }
            });
            return;
        }
        artworkJob = metadata.submit(()->{
            if(soundCloud(track)){
                try{OfflineAudio.normalize(cached(track.uri));}
                catch(Exception e){android.util.Log.w("Veyr","Offline audio repair failed",e);}
                handler.post(()->{
                    if(destroyed||player!=fresh)return;
                    try{fresh.setDataSource(this,source);fresh.prepareAsync();}catch(Exception e){fail();}
                });
            }
            Details d=readDetails(source,true);
            if(d.art==null&&Online.supported(track.uri))offlineArtwork(track,d);
            handler.post(()->{
                if(destroyed||serial!=revision||index<0||queue.get(index)!=track)return;
                if(soundCloud(track)&&d.duration+1000<track.duration)d.duration=0;
                applyDetails(track,d);artwork=d.art;artPalette=d.palette;saveLibrary();refreshPlayer();
            });
        });
        if(soundCloud(track))return;
        try{fresh.setDataSource(this,source);fresh.prepareAsync();}catch(Exception e){fail();}
    }

    private void prepareStream(MediaPlayer fresh,Track track,Online.Stream stream,boolean fallback,boolean nativeOnly){
        timing("stream URL ready");
        track.cachedStream=stream;
        recent.put(track.uri,stream);
        if(artwork==null && !stream.thumbnail.equals(Online.youtubeCover(track.uri)))
            loadCover(fresh,stream.thumbnail);
        if(stream.fragments && track.uri.getHost().endsWith("soundcloud.com")){
            artworkJob=metadata.submit(()->{
                try{
                    FragmentAudio source=new FragmentAudio(stream.url,stream.headers);
                    handler.post(()->{
                        if(player!=fresh){source.close();return;}
                        fragments=source;
                        timing("fragment playlist ready");
                        try{
                            fresh.setDataSource(source);
                            fresh.prepareAsync();
                        }catch(Exception e){fail(I18n.text("Ошибка подготовки M4A SoundCloud","Couldn’t prepare SoundCloud M4A"));}
                    });
                }catch(Exception e){
                    handler.post(()->{if(player==fresh)nativeStream(fresh,track,stream,fallback);});
                }
            });
            return;
        }
        if(stream.progressive && !nativeOnly && !fallback){
            try {
                ProgressiveAudio source=new ProgressiveAudio(stream.url,stream.headers);
                progressive=source;
                artworkJob=metadata.submit(()->{
                    try {
                        source.getSize(); // Never wait for an HTTP handshake on the UI thread.
                        handler.post(()->{
                            if(player!=fresh)return;
                            timing("range headers ready");
                            try {
                                fresh.setDataSource(source);
                                fresh.prepareAsync();
                            }catch(Exception e){streamError(track,false);}
                        });
                    } catch(Exception e){
                        handler.post(()->{
                            if(player!=fresh)return;
                            source.close();
                            progressive=null;
                            nativeStream(fresh,track,stream,false);
                        });
                    }
                });
                return;
            }catch(java.io.IOException ignored){ /* use platform streaming */ }
        }
        nativeStream(fresh,track,stream,fallback);
    }

    private void nativeStream(MediaPlayer fresh,Track track,Online.Stream stream,boolean fallback){
        timing("platform streaming");
        try {
            fresh.setDataSource(this,Uri.parse(stream.url),stream.headers);
            fresh.prepareAsync();
        }catch(Exception e){streamError(track,fallback);}
    }

    private void streamError(Track track,boolean fallback){
        Online.Stream old=track.cachedStream;
        if(!prepared && progressive!=null && valid(old)){
            select(index,false,true);
            return;
        }
        track.cachedStream=null;
        recent.remove(track.uri);
        if(!prepared && !fallback && old!=null && !old.javascript && !Online.youtubeCover(track.uri).isEmpty()){
            select(index,true,true);
        }else fail();
    }

    private void fail(){
        fail(Online.supported(queue.get(index).uri)
                ? I18n.text("Android не смог воспроизвести поток. Попробуй другой трек.","Android couldn’t play the stream. Try another track.")
                : I18n.text("Не удалось открыть аудиофайл","Couldn’t open audio file"));
    }

    private void fail(String reason){
        releasePlayer();
        abandonFocus();
        failure=reason;
        refreshPlayer();
    }

    void advance(boolean completed) {
        if(queue.isEmpty())return;
        if(completed&&repeat==2&&prepared&&player!=null){if(fragments!=null){reopenFragments(0,true);return;}player.seekTo(0);startWithFocus();refreshPlayer();return;}
        List<Track> tracks=order();
        if(tracks.isEmpty())return;
        int pos=index<0?-1:tracks.indexOf(queue.get(index));
        int target=pos+1;
        if(shuffle&&tracks.size()>1&&pos>=0){
            target=random.nextInt(tracks.size()-1);
            if(target>=pos)target++;
        }
        if(target>=tracks.size()){
            if(repeat==1)target=0;
            else{
                if(completed&&prepared&&player!=null){if(fragments!=null){reopenFragments(0,false);return;}player.seekTo(0);abandonFocus();refreshPlayer();}
                return;
            }
        }
        select(queue.indexOf(tracks.get(target)),false,false);
    }

    void togglePlayback() {
        if(queue.isEmpty())return;
        if(index<0){select(0);return;}
        if(player==null){select(index,false,false);return;}
        if(!prepared){stopTrack();return;}
        if(player.isPlaying()){player.pause();abandonFocus();}else startWithFocus();
        refreshPlayer();
    }

    private void startWithFocus() {
        if(!prepared||player==null||audioManager==null)return;
        int result;
        // Resume from a media action before requesting audio focus on Android 15+.
        if (!started) {
            resuming = true;
            try { refreshPlayer(); }
            catch (IllegalStateException e) { failure=I18n.text("Открой Veyr для продолжения","Open Veyr to continue"); return; }
            finally { resuming = false; }
        }
        if(Build.VERSION.SDK_INT>=26){
            if(focusRequest==null)focusRequest=new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                    .setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
                    .setOnAudioFocusChangeListener(focusListener,handler).build();
            result=audioManager.requestAudioFocus(focusRequest);
        }else result=audioManager.requestAudioFocus(focusListener,AudioManager.STREAM_MUSIC,AudioManager.AUDIOFOCUS_GAIN);
        focusHeld=result==AudioManager.AUDIOFOCUS_REQUEST_GRANTED;
        if(focusHeld){failure="";player.start();}
        else failure=I18n.text("Воспроизведение недоступно","Playback unavailable");
    }

    private void abandonFocus() {
        if(!focusHeld||audioManager==null)return;
        if(Build.VERSION.SDK_INT>=26&&focusRequest!=null)audioManager.abandonAudioFocusRequest(focusRequest);
        else audioManager.abandonAudioFocus(focusListener);
        focusHeld=false;
    }

    private void decodeArt(Details d,byte[] bytes) {
        if(bytes!=null&&bytes.length<=16*1024*1024) {
            BitmapFactory.Options opts=new BitmapFactory.Options();opts.inJustDecodeBounds=true;
            BitmapFactory.decodeByteArray(bytes,0,bytes.length,opts);
            int size=Math.max(opts.outWidth,opts.outHeight);
            if(size>0&&size<=32000){opts.inSampleSize=1;while(size/opts.inSampleSize>1024)opts.inSampleSize*=2;
                opts.inJustDecodeBounds=false;opts.inPreferredConfig=Bitmap.Config.ARGB_8888;
                d.art=BitmapFactory.decodeByteArray(bytes,0,bytes.length,opts);
                if(d.art!=null){Bitmap sample=Bitmap.createScaledBitmap(d.art,40,40,true);
                    int[] px=new int[1600];sample.getPixels(px,0,40,0,0,40,40);d.palette=ArtworkPalette.fromPixels(px);
                }
            }
        }
    }
}
