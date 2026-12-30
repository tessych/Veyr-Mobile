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

import android.content.*;
import tessych.veyr.mobile.PlaybackService.Track;
import static tessych.veyr.mobile.PlaybackService.MAX_TRACKS;

public final class MainActivity extends Activity {
    private static final int PICK = 41;
    private PlaybackService audio;
    private boolean foreground, seeking, backdrop=true, onlyFavorites;
    private int page, theme, settingsReturn;
    private ArtworkPalette palette = ArtworkPalette.veyr();
    private String query = "";
    private String importedTitle="";
    private boolean youtube = true;
    private Typeface displayFont;
    private int primaryFill, secondaryFill, primaryInk, secondaryInk;
    private Intent pendingFiles;
    private final ExecutorService searches = Executors.newFixedThreadPool(2);
    private Online search;
    private String status = "";
    private List<Track> results = Collections.emptyList();
    private LinearLayout copyBanner,listsBody;
    private static final int HOME=5;
    private Covers covers;
    private boolean combined=true,wavePlaying,foldingPlayer;
    private int searchKind,listSort,playerReturn=HOME;
    private String listQuery="";
    private Online secondSearch;
    private ImageView miniCover;
    private Icon miniPlay;
    private TextView miniTitle,miniArtist,timerLabel;
    private WaveSeekBar miniWave;
    private Track miniTrack;
    private Bitmap miniBitmap;
    private android.app.Dialog queueDialog;
    private LinearLayout queueBody;
    private CookieArt cookieArt;
    private Track shown;
    private Bitmap cover;

    private final Runnable update = () -> {
        Track current = audio.index<0 ? null : audio.queue.get(audio.index);
        boolean newTrack=current!=shown;
        boolean changed = newTrack || cover!=audio.artwork;
        shown=current;
        cover=audio.artwork;
        if(queueBody!=null)refreshQueue();
        if(changed && page==0 || page!=0 && (miniPlay!=null)!=(current!=null)){
            seeking=false;render();
            if(cookieArt!=null&&motionEnabled()){cookieArt.setAlpha(.4f);cookieArt.animate().alpha(1).setDuration(230).start();}
        }
        else {refreshPlayer();refreshRows();if(listsBody!=null&&page!=DETAIL)refreshLists();}
    };
    private final ServiceConnection connection = new ServiceConnection() {
        public void onServiceConnected(ComponentName name,IBinder binder) {
            audio=((PlaybackService.LocalBinder)binder).service();
            audio.listener=update;
            audio.copyListener=copyUpdate;
            if(page==HOME&&audio.queue.isEmpty())page=0;
            audio.anticipateQueue();
            if (pendingFiles!=null) { importFiles(pendingFiles); pendingFiles=null; }
            shown=audio.index<0 ? null : audio.queue.get(audio.index);
            cover=audio.artwork;
            render();
        }
        public void onServiceDisconnected(ComponentName name) { finish(); }
    };
    private final Handler handler = new Handler(Looper.getMainLooper());
    private Typeface outlineSymbols, filledSymbols, regularFont, mediumFont, titleFont;
    private TextView title, subtitle, alternateSearch, elapsed, duration, count;
    private Icon play, previous, next, favorite, shuffleIcon, repeatIcon, cacheButton, listsButton;
    private SeekBar seek;
    private LinearLayout rows;
    private final Runnable tick = new Runnable() {
        @Override public void run() {
            refreshProgress();
            handler.postDelayed(this, 250);
        }
    };

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        covers=new Covers(this);
        lyricSymbols=Typeface.createFromAsset(getAssets(),"fonts/lyrics.ttf");
        outlineSymbols=Typeface.createFromAsset(getAssets(),"fonts/symbols-rounded.ttf");
        filledSymbols=Typeface.createFromAsset(getAssets(),"fonts/symbols-filled.ttf");
        regularFont=Typeface.createFromAsset(getAssets(),"fonts/google-sans-300.ttf");
        mediumFont=Typeface.createFromAsset(getAssets(),"fonts/google-sans-500.ttf");
        displayFont=Typeface.createFromAsset(getAssets(),"fonts/veyr-title.ttf");
        titleFont=Typeface.createFromAsset(getAssets(),"fonts/google-sans-700.ttf");
        setVolumeControlStream(AudioManager.STREAM_MUSIC);
        theme = getPreferences(MODE_PRIVATE).getInt("theme", 0);
        backdrop = getPreferences(MODE_PRIVATE).getBoolean("backdrop", true);
        if(state!=null){
            page=Math.max(0,Math.min(HOME,state.getInt("page")));
            playerReturn=state.getInt("playerReturn",HOME);
            if(playerReturn==2||playerReturn==0)playerReturn=HOME;
            query=state.getString("query","");
            listSort=state.getInt("listSort");
            searchKind=state.getInt("searchKind",0);
            importedTitle=state.getString("importedTitle","");
            listQuery=state.getString("listQuery","");
            listsReturn=state.getInt("listsReturn");
            listName=state.getString("listName","");
            listKind=state.getString("listKind",CUSTOM);
            settingsReturn=state.getInt("settingsReturn");
        }else if("playlists".equals(getIntent().getStringExtra("section")))page=LISTS;
        else page=HOME;
        bindService(new Intent(this,PlaybackService.class),connection,BIND_AUTO_CREATE);
    }

    @Override public void onConfigurationChanged(android.content.res.Configuration configuration) {
        super.onConfigurationChanged(configuration);
        render();
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        state.putInt("page", page);
        state.putInt("playerReturn",playerReturn);
        state.putString("query",query);
        state.putInt("listSort",listSort);
        state.putInt("searchKind",searchKind);
        state.putString("importedTitle",importedTitle);
        state.putString("listQuery",listQuery);
        state.putInt("listsReturn",listsReturn);
        state.putString("listName",listName);
        state.putString("listKind",listKind);
        state.putInt("settingsReturn",settingsReturn);
    }

    @Override protected void onStart() {
        super.onStart();
        foreground = true;
        handler.removeCallbacks(tick);
        handler.post(tick);
        refreshPlayer();
        if(cookieArt!=null)cookieArt.invalidate();
        if(play!=null)play.invalidate();
        if(seek!=null)seek.invalidate();
        if(miniWave!=null)miniWave.invalidate();
        if(getWindow()!=null)getWindow().getDecorView().invalidate();
    }

    @Override protected void onStop() {
        foreground = false;
        handler.removeCallbacks(tick);
        super.onStop();
    }

    @Override protected void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        if(audio!=null && audio.listener==update){audio.listener=null;audio.copyListener=null;}
        unbindService(connection);
        clearResults();
        covers.close();
        searches.shutdownNow();
        lyricWorker.shutdownNow();
        super.onDestroy();
    }

    private void clearResults() {
        if(search!=null)search.cancel();
        if(secondSearch!=null)secondSearch.cancel();
        secondSearch=null;search=null;
        status="";
        results=Collections.emptyList();
    }

    private List<String> history(){
        List<String> terms=new ArrayList<>();
        try{
            JSONArray a=new JSONArray(getPreferences(MODE_PRIVATE).getString("search-history","[]"));
            for(int i=0;i<a.length();i++)terms.add(a.getString(i));
        }catch(org.json.JSONException ignored){}
        return terms;
    }
    private void remember(String term,boolean remove){
        List<String> terms=history();
        terms.removeIf(t->term.equalsIgnoreCase(t));
        if(!remove)terms.add(0,term);
        getPreferences(MODE_PRIVATE).edit().putString("search-history",
                new JSONArray(terms.subList(0,Math.min(20,terms.size()))).toString()).apply();
    }
    private void historyRows(){
        List<String> terms=history();
        if(terms.isEmpty())return;
        add(rows,label(I18n.text("Недавние запросы","Recent searches"),16,palette.text,true),6);
        for(String term:terms){
            LinearLayout line=row();
            Track match=null;
            for(Track t:audio.queue)if((t.title+" "+t.artist).toLowerCase(Locale.ROOT).contains(term.toLowerCase(Locale.ROOT))){match=t;break;}
            if(match==null)line(line,new Icon("history","",palette.muted,Color.TRANSPARENT,20,null),36,44,8);
            else line(line,thumbnail(match,10),36,36,8);
            weight(line,single(term,14,palette.text,true));
            line(line,new Icon("close",I18n.text("Забыть запрос","Forget search"),palette.muted,Color.TRANSPARENT,17,v->{remember(term,true);refreshRows();}),44,44,0);
            line.setOnClickListener(v->{importedTitle="";query=term;render();lookup(youtube);});
            add(rows,line,3);
        }
    }
    private void lookup(boolean youtube){
        String term=query.trim();
        if(term.isEmpty()){toast(I18n.text("Введи название или исполнителя","Enter a title or artist"));return;}
        clearResults();
        remember(term,false);
        boolean collection=Online.playlist(term);
        boolean findLists=searchKind==2&&!collection;
        status=I18n.text("Поиск…","Search…");refreshRows();
        List<Track> yt=new ArrayList<>(),sc=new ArrayList<>();
        List<String> errors=new ArrayList<>();
        int[] remaining={combined&&!collection?2:1};
        Context context=getApplicationContext();
        for(int i=0;i<(combined&&!collection?2:1);i++){
            boolean useYT=i==0?youtube:!youtube;
            Online job=new Online();
            if(i==0)search=job;else secondSearch=job;
            String source=collection?I18n.text("Плейлист","Playlist"):useYT?"YouTube":"SoundCloud";
            searches.execute(()->{
                List<Track> found=new ArrayList<>();
                String problem=null;
                try{found.addAll(findLists?job.searchLists(context,term,useYT):job.search(context,term,useYT));}
                catch(Exception ex){problem=source+" · "+OnlineError.describe(ex);}
                String error=problem;
                handler.post(()->{
                    if(job!=search&&job!=secondSearch)return;
                    if(error!=null)errors.add(error);
                    (useYT?yt:sc).addAll(found);
                    List<Track> merged=new ArrayList<>();
                    for(int j=0;j<Math.max(yt.size(),sc.size());j++){
                        if(j<yt.size())merged.add(yt.get(j));
                        if(j<sc.size())merged.add(sc.get(j));
                    }
                    results=merged;
                    if(!collection&&!findLists)for(int j=0;j<Math.min(combined?1:2,found.size());j++)audio.anticipate(found.get(j));
                    status=(--remaining[0]>0?I18n.text("Ищу дальше · ","Searching for more · "):collection?I18n.text("Плейлист · ","Playlist · "):I18n.text("Нашлось · ","Found · "))+merged.size();
                    if(!errors.isEmpty())status+="\n"+TextUtils.join("\n",errors);
                    refreshRows();
                    if(remaining[0]==0||merged.size()==found.size())reveal(rows);
                });
            });
        }
    }

    private void resultFilters(LinearLayout parent){
        LinearLayout tabs=row();
        String[] types={I18n.text("Треки","Tracks"),I18n.text("Исполнители","Artists"),I18n.text("Плейлисты","Playlists")};
        for(int i=0;i<types.length;i++){
            int type=i;
            TextView tab=action(types[i],type==searchKind,v->{
                if(type==searchKind)return;
                boolean reload=type==2||searchKind==2;
                searchKind=type;
                if(reload)clearResults();
                render();
                if(reload&&!query.trim().isEmpty()&&!Online.playlist(query.trim()))lookup(youtube);
            });
            tab.setTextSize(13);tab.setPadding(0,0,0,0);weight(tabs,tab);
            if(i<2)line(tabs,new View(this),3,1,0);
        }
        add(parent,tabs,10);
    }

    private boolean groupedResults(List<Track> tracks){
        if(searchKind==0)return false;
        if(searchKind==1){
            Map<String,List<Track>> groups=new LinkedHashMap<>();
            for(Track t:tracks)groups.computeIfAbsent(artist(t),key->new ArrayList<>()).add(t);
            for(Map.Entry<String,List<Track>> group:groups.entrySet()){
                LinearLayout line=row();
                line(line,thumbnail(group.getValue().get(0),26),48,48,10);
                weight(line,single(group.getKey(),16,palette.text,true));
                line(line,label(trackCount(group.getValue().size()),13,palette.muted,false),-2,-2,0);
                line.setOnClickListener(v->{
                    LinearLayout box=column();
                    add(box,heading(group.getKey()),14);
                    android.app.Dialog dialog=sheet(box);
                    for(Track t:group.getValue()){
                        View item=resultRow(t,-1,false);
                        item.setOnClickListener(x->{dialog.dismiss();enqueue(t,true);});
                        add(box,item,6);
                    }
                });
                add(rows,line,10);
            }
            if(groups.isEmpty())add(rows,label(I18n.text("Нет исполнителей","No artists"),14,palette.muted,false),8);
        }else{
            int matches=0;
            for(String key:new TreeSet<>(offlineLists().getAll().keySet())){
                if(!key.toLowerCase(Locale.ROOT).contains(query.trim().toLowerCase(Locale.ROOT)))continue;
                add(rows,action(key,false,v->showList(CUSTOM,key)),6);matches++;
            }
            if(!status.isEmpty())for(Track list:tracks){
                LinearLayout item=row();
                item.setBackground(ripple(palette.surface,22));
                item.setPadding(dp(12),dp(10),dp(12),dp(10));
                line(item,new Icon("playlist",list.album,palette.accent,tonal(),22,null),44,44,10);
                LinearLayout info=column();
                add(info,label(list.title,16,palette.text,true),4);
                add(info,single(list.album+(list.artist.isEmpty()?"":" · "+list.artist),13,palette.muted,false),0);
                weight(item,info);
                item.setOnClickListener(v->{
                    clearResults();query=list.uri.toString();importedTitle=list.title;
                    render();lookup(youtube);
                });
                add(rows,item,6);
            }
            if(matches==0&&status.isEmpty())add(rows,label(I18n.text("Введи название и нажми «Найти» для поиска онлайн.","Enter a name and tap Search to look online."),14,palette.muted,false),8);
        }
        return true;
    }
    private void enqueue(Track t,boolean playNow) {
        int pos=0;
        while(pos<audio.queue.size()&&!audio.queue.get(pos).uri.equals(t.uri))pos++;
        if(pos==audio.queue.size()){
            if(pos>=MAX_TRACKS){Toast.makeText(this,I18n.text("Очередь заполнена","Queue is full"),Toast.LENGTH_SHORT).show();return;}
            audio.queue.add(t);
            audio.saveLibrary();
        }
        if(playNow){
            clearResults();searchKind=0;query="";onlyFavorites=false;
            audio.select(pos);navigate(0);
        } else {
            Toast.makeText(this,I18n.text("Трек в очереди","Track in queue"),Toast.LENGTH_SHORT).show();
            refreshRows();
        }
    }

    private int dp(float n) { return Math.round(n*getResources().getDisplayMetrics().density); }

    private GradientDrawable shape(int color, float radius) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(radius));
        return g;
    }

    private RippleDrawable ripple(int color, float radius) {
        return new RippleDrawable(ColorStateList.valueOf(0x33ffffff), shape(color, radius), shape(Color.WHITE, radius));
    }

    private LinearLayout column() {
        LinearLayout v = new LinearLayout(this);
        v.setOrientation(LinearLayout.VERTICAL);
        return v;
    }

    private LinearLayout row() {
        LinearLayout v = new LinearLayout(this);
        v.setOrientation(LinearLayout.HORIZONTAL);
        v.setGravity(Gravity.CENTER_VERTICAL);
        return v;
    }

    private TextView label(String value, float size, int color, boolean medium) {
        TextView t = new TextView(this);
        t.setText(value);
        t.setTextSize(size);
        t.setTextColor(color);
        t.setIncludeFontPadding(false);
        t.setTypeface(medium ? mediumFont : regularFont);
        return t;
    }

    private void add(LinearLayout parent, View v, float bottom) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1,-2);
        p.bottomMargin = dp(bottom);
        parent.addView(v,p);
    }

    private void line(LinearLayout parent, View v, int width, int height, int end) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(width<0?width:dp(width),height<0?height:dp(height));
        p.setMarginEnd(dp(end));
        parent.addView(v,p);
    }

    private void weight(LinearLayout parent, View v) {
        parent.addView(v,new LinearLayout.LayoutParams(0,-2,1));
    }

    private LinearLayout card() {
        LinearLayout c = column();
        c.setPadding(dp(14),dp(14),dp(14),dp(14));
        int surface = backdrop && audio.artwork != null ? 0xe8000000 | (palette.surface & 0xffffff) : palette.surface;
        c.setBackground(shape(surface,28));
        return c;
    }

    private void tactile(View v){
        if(motionEnabled())v.setStateListAnimator(android.animation.AnimatorInflater.loadStateListAnimator(this,R.animator.veyr_touch));
    }

    private void reveal(LinearLayout group){
        if(!motionEnabled()||group==null)return;
        for(int i=0;i<Math.min(7,group.getChildCount());i++){
            View child=group.getChildAt(i);
            if(child.getVisibility()==View.VISIBLE)PlayerMotion.enter(child,dp(14),i*28);
        }
    }

    private void fadeLabel(TextView label,int color,boolean focus){
        if(!motionEnabled()){label.setTextColor(color);return;}
        if(label.getTag() instanceof android.animation.ValueAnimator)
            ((android.animation.ValueAnimator)label.getTag()).cancel();
        android.animation.ValueAnimator fade=android.animation.ValueAnimator.ofArgb(label.getCurrentTextColor(),color);
        fade.setDuration(230);
        fade.addUpdateListener(a->label.setTextColor((Integer)a.getAnimatedValue()));
        label.setTag(fade);fade.start();
        label.setPivotX(0);
        label.animate().scaleX(focus?1.03f:1f).scaleY(focus?1.03f:1f)
                .setDuration(250).setInterpolator(PlayerMotion.EASE).start();
    }

    private TextView action(String value, boolean primary, View.OnClickListener click) {
        TextView t = label(value,14,primary?palette.onAccent:palette.text,true);
        t.setGravity(Gravity.CENTER);
        t.setMinimumHeight(dp(48));
        t.setPadding(dp(14),dp(12),dp(14),dp(12));
        t.setBackground(ripple(primary?palette.accent:palette.elevated,24));
        t.setClickable(true);
        t.setFocusable(true);
        t.setOnClickListener(click);
        tactile(t);
        return t;
    }

    private void choosePalette() {
        palette=MediaTile.palette(this,theme,audio.artPalette);
    }

    private void render() {
        if(audio==null)return;
        choosePalette();
        chooseContainers();
        listsBody=null;
        miniPlay=null;miniCover=null;miniTrack=null;miniBitmap=null;miniWave=null;
        title=subtitle=alternateSearch=elapsed=duration=count=null;
        seek=null; play=previous=next=favorite=shuffleIcon=repeatIcon=cacheButton=listsButton=null; rows=null;cookieArt=null;lyricsPanel=null;
        LinearLayout root = column();
        root.setBackground(new Backdrop(backdrop ? audio.artwork : null,palette.background));
        root.setOnApplyWindowInsetsListener((v,insets) -> {
            if (Build.VERSION.SDK_INT >= 30) {
                Insets bars = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                Insets ime = insets.getInsets(WindowInsets.Type.ime());
                root.setPadding(bars.left,bars.top,bars.right,Math.max(bars.bottom,ime.bottom));
            }
            return insets;
        });
        if (Build.VERSION.SDK_INT >= 30) getWindow().setDecorFitsSystemWindows(false);
        getWindow().setStatusBarColor(Color.TRANSPARENT);
        getWindow().setNavigationBarColor(Color.TRANSPARENT);
        getWindow().getDecorView().setSystemUiVisibility(0);
        root.setClipToPadding(true);

        LinearLayout tools = row();
        tools.setPadding(dp(12),dp(6),dp(12),dp(4));
        if(page!=0&&page!=HOME) {
            Icon close=new Icon(page==1?"panelClose":"back",I18n.text("Назад","Back"),palette.accent,tonal(),22,v->onBackPressed());
            line(tools,close,48,44,8);
        }
        if(page==0&&audio.index>=0){
            line(tools,new Icon("down",I18n.text("Свернуть плеер","Minimize player"),palette.accent,tonal(),23,v->navigate(HOME)),46,44,4);
            line(tools,new Icon("queue",I18n.text("Очередь воспроизведения","Play queue"),palette.accent,tonal(),23,v->showQueue()),46,44,0);
        }
        if(page==HOME)line(tools,label("Veyr",23,palette.accent,true),-2,44,0);
        View spacer=new View(this);tools.addView(spacer,new LinearLayout.LayoutParams(0,1,1));
        if(page==1 || (page==0 && audio.index<0)) {
            Icon addIcon=new Icon("add",I18n.text("Добавить аудиофайлы","Add audio files"),palette.accent,tonal(),22,v->pickFiles());
            line(tools,addIcon,48,44,5);
        }
        if(page==0||page==1||page==HOME){
            line(tools,new Icon("playlist",I18n.text("Плейлисты","Playlists"),palette.accent,tonal(),23,v->openLists()),48,44,5);
        }
        if(page!=2) {
            Icon settings=new Icon("settings",I18n.text("Настройки","Settings"),palette.accent,tonal(),22,v->{settingsReturn=page;navigate(2);});
            line(tools,settings,48,44,5);
        }
        if(page==0||page==HOME) {
            Icon drawer=new Icon("panel",I18n.text("Открыть очередь и медиатеку","Open queue and library"),primaryInk,primaryFill,24,v->navigate(1));
            line(tools,drawer,48,44,0);
        }
        add(root,tools,0);
        addDownloads(root);

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setVerticalScrollBarEnabled(false);
        int limit=dp(page==0 && audio.index>=0?1280:760);
        LinearLayout content=new LinearLayout(this){
            @Override protected void onMeasure(int w,int h){
                super.onMeasure(MeasureSpec.makeMeasureSpec(Math.min(limit,MeasureSpec.getSize(w)),
                        MeasureSpec.EXACTLY),h);
            }
        };
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(16),dp(4),dp(16),dp(16));
        scroll.addView(content,new FrameLayout.LayoutParams(-1,-2,Gravity.CENTER_HORIZONTAL));
        root.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));
        if (page==0 && audio.index>=0) {
            content.setGravity(Gravity.CENTER_VERTICAL);
            buildPlayer(content);
        } else if(page==0) {
            content.setGravity(Gravity.CENTER_VERTICAL);
            buildIdle(content);
        } else if (page==1) buildLibrary(content);
        else if(page==LISTS||page==DETAIL)buildLists(content);
        else if(page==HOME)buildHome(content);
        else buildSettings(content);
        attachMini(root);
        setContentView(root);
        root.requestApplyInsets();
        if(!foldingPlayer&&(page!=0||audio.index<0))reveal(listsBody!=null?listsBody:content);
        refreshPlayer();
    }

    @Override public void onBackPressed() {
        if(page==HOME)super.onBackPressed();
        else if(page!=0)navigate(page==DETAIL?LISTS:page==LISTS?listsReturn:page==2?settingsReturn:HOME);
        else if(lyricsOpen)toggleLyrics();
        else if(audio.index>=0)navigate(playerReturn);
        else super.onBackPressed();
    }

    private int mix(int base,int tint,float ratio) {
        return Color.rgb(Math.round(Color.red(base)*(1-ratio)+Color.red(tint)*ratio),
                Math.round(Color.green(base)*(1-ratio)+Color.green(tint)*ratio),
                Math.round(Color.blue(base)*(1-ratio)+Color.blue(tint)*ratio));
    }
    private int tonal() {return mix(palette.elevated,palette.accent,.19f);}

    // MediaAccentService._container / _onContainer, dark theme.
    private int tone(float cap,float value,int against,double target) {
        float[] hsv=new float[3];
        Color.colorToHSV(palette.accent,hsv);
        hsv[1]=Math.min(hsv[1],cap);
        hsv[2]=value;
        int seed=Color.HSVToColor(hsv);
        if(ArtworkPalette.contrast(seed,against)>=target)return seed;
        int toward=value>.9f?Color.WHITE:palette.text;
        float low=0,high=1;
        for(int i=0;i<10;i++){
            float mid=(low+high)/2;
            if(ArtworkPalette.contrast(mix(seed,toward,mid),against)>=target)high=mid;
            else low=mid;
        }
        return mix(seed,toward,high);
    }

    private void chooseContainers(){
        if(theme==1 && Build.VERSION.SDK_INT>=31){
            primaryFill=getColor(android.R.color.system_accent1_700);
            secondaryFill=getColor(android.R.color.system_accent2_700);
            primaryInk=getColor(android.R.color.system_accent1_100);
            secondaryInk=getColor(android.R.color.system_accent2_100);
        }else if(theme==0 && audio.artPalette!=null && palette.accent!=ArtworkPalette.veyr().accent){
            primaryFill=tone(.55f,.42f,palette.elevated,1.25);
            secondaryFill=tone(.22f,.30f,palette.elevated,1.08);
            primaryInk=tone(.30f,.95f,primaryFill,4.5);
            secondaryInk=tone(.12f,.95f,secondaryFill,4.5);
        }else{
            primaryFill=0xff4f378b;primaryInk=0xffeaddff;
            secondaryFill=0xff4a4458;secondaryInk=0xffe8def8;
        }
    }

    private RippleDrawable segment(int fill,boolean first,boolean last){
        float left=dp(first?26:6),right=dp(last?26:6);
        GradientDrawable bg=shape(fill,0);
        bg.setCornerRadii(new float[]{left,left,right,right,right,right,left,left});
        return new RippleDrawable(ColorStateList.valueOf(0x33ffffff),bg,null);
    }

    private boolean motionEnabled(){
        if(Build.VERSION.SDK_INT>=26)return android.animation.ValueAnimator.areAnimatorsEnabled();
        return android.provider.Settings.Global.getFloat(getContentResolver(),
                android.provider.Settings.Global.ANIMATOR_DURATION_SCALE,1)>0;
    }

    private void navigate(int destination) {
        if(destination==HOME&&audio.queue.isEmpty())destination=0;
        if(page==destination)return;
        int previousPage=page;
        boolean expanding=destination==0, folding=page==0&&!expanding;
        if(expanding&&page!=2)playerReturn=page;
        View source=expanding?miniCover:cookieArt;
        RectF from=PlayerMotion.bounds(source);
        float angle=cookieArt==null?0:(float)cookieArt.spin;
        Bitmap art=audio.artwork;
        ViewGroup holder=findViewById(android.R.id.content);
        View old=holder.getChildAt(0);
        foldingPlayer=folding;
        page=destination;render();
        foldingPlayer=false;
        if(!motionEnabled())return;
        if(holder.getChildCount()==0)return;
        View panel=holder.getChildAt(0);
        if(expanding||folding){
            View target=expanding?cookieArt:miniCover;
            if(old!=null&&from!=null&&target!=null){
                old.animate().cancel();
                holder.getOverlay().add(old);
                old.animate().setStartDelay(0).alpha(0).setDuration(330)
                    .setInterpolator(new android.view.animation.PathInterpolator(.32f,0,.25f,1))
                    .withEndAction(()->holder.getOverlay().remove(old)).start();
                if(art!=null){
                    source.setAlpha(0);
                    PlayerMotion.move(holder,target,from,art,expanding,audio.playing(),angle);
                }
            }else PlayerMotion.enter(panel,dp(expanding?38:-12),0);
        }else{
            panel.setTranslationX(dp(previousPage==DETAIL||destination==HOME?-34:52));
            panel.setAlpha(.35f);
            panel.animate().translationX(0).alpha(1).setInterpolator(PlayerMotion.EASE).setDuration(300).start();
        }
    }

    private Typeface lyricSymbols;
    private boolean lyricsOpen;
    private LyricsPanel lyricsPanel;
    private final ExecutorService lyricWorker=Executors.newSingleThreadExecutor();
    private Future<?> lyricJob;
    private String lyricKey;
    private Lyrics lyrics;

    private void toggleLyrics(){
        lyricsOpen=!lyricsOpen;
        render();
        if(motionEnabled())PlayerMotion.enter(lyricsOpen?lyricsPanel:cookieArt,dp(24),0);
    }

    private final class LyricsPanel extends LinearLayout {
        final ScrollView scroll=new ScrollView(MainActivity.this);
        final LinearLayout lines=column();
        final String key;
        int delay,active=-1;
        boolean following=true;
        TextView offset;
        final SharedPreferences prefs=getSharedPreferences("lyrics-offsets",MODE_PRIVATE);

        LyricsPanel(Track track){
            super(MainActivity.this);
            setOrientation(VERTICAL);
            setGravity(Gravity.CENTER);
            key=track.uri.toString();
            delay=prefs.getInt(key,0);
            if(!key.equals(lyricKey)){
                if(lyricJob!=null)lyricJob.cancel(true);
                lyricJob=null;
                lyricKey=key;
                lyrics=null;
            }
            if(lyrics!=null){display();return;}
            TextView loading=label(I18n.text("Ищу текст в LRCLIB…","Searching LRCLIB for lyrics…"),16,palette.muted,true);
            loading.setGravity(Gravity.CENTER);
            add(this,loading,0);
            if(lyricJob!=null)return;
            String title=track.title,artist=track.artist;
            long duration=track.duration;
            String requested=key;
            lyricJob=lyricWorker.submit(()->{
                Lyrics result;
                try{result=Lyrics.find(title,artist,duration);}
                catch(Exception e){
                    result=new Lyrics("","");
                    result.message=I18n.text("Не удалось загрузить текст из LRCLIB","Couldn’t load lyrics from LRCLIB");
                }
                Lyrics found=result;
                handler.post(()->{
                    if(isDestroyed()||!requested.equals(lyricKey))return;
                    lyricJob=null;
                    lyrics=found;
                    if(lyricsPanel!=null)lyricsPanel.display();
                });
            });
        }

        void display(){
            removeAllViews();
            if(lyrics.lines.isEmpty()){
                TextView status=label(lyrics.message,18,palette.muted,true);
                status.setGravity(Gravity.CENTER);
                add(this,status,16);
                addView(action(I18n.text("Повторить поиск","Try again"),false,v->{lyrics=null;render();}));
                return;
            }
            scroll.setVerticalScrollBarEnabled(false);
            scroll.setOnTouchListener((v,event)->{
                if(event.getActionMasked()==MotionEvent.ACTION_DOWN)v.getParent().requestDisallowInterceptTouchEvent(true);
                if(event.getActionMasked()==MotionEvent.ACTION_MOVE)following=false;
                return false;
            });
            scroll.addView(lines);
            if(motionEnabled())PlayerMotion.enter(scroll,dp(16),0);
            addView(scroll,new LinearLayout.LayoutParams(-1,0,1));
            for(Lyrics.Line item:lyrics.lines){
                TextView row=label(item.text,lyrics.synced?22:19,lyrics.synced?palette.muted:palette.text,true);
                row.setPadding(dp(12),dp(10),dp(12),dp(10));
                row.setLineSpacing(dp(4),1);
                if(lyrics.synced)row.setOnClickListener(v->{
                    if(audio.prepared){
                        following=true;
                        if(!audio.seekLine(Math.max(0,item.time+delay))){
                            toast(I18n.text("Строка за пределами доступной перемотки","This line is outside the seekable range"));
                            return;
                        }
                        highlight(item.time+delay,true);
                    }
                });
                add(lines,row,0);
            }
            TextView credit=label("LRCLIB",12,palette.muted,true);
            credit.setGravity(Gravity.CENTER);
            if(!lyrics.synced){add(this,credit,0);return;}
            LinearLayout bar=row();
            bar.setGravity(Gravity.CENTER);
            weight(bar,credit);
            line(bar,new Icon("minus",I18n.text("Уменьшить задержку текста","Decrease lyrics delay"),palette.accent,tonal(),20,v->shift(delay-500)),44,44,2);
            offset=label("",14,palette.text,true);
            offset.setGravity(Gravity.CENTER);
            offset.setContentDescription(I18n.text("Сбросить задержку текста","Reset lyrics delay"));
            offset.setOnClickListener(v->shift(0));
            line(bar,offset,68,44,2);
            line(bar,new Icon("add",I18n.text("Увеличить задержку текста","Increase lyrics delay"),palette.accent,tonal(),20,v->shift(delay+500)),44,44,8);
            line(bar,new Icon("locate",I18n.text("К текущей строке","Current line"),primaryInk,primaryFill,20,v->{following=true;sync();}),44,44,0);
            add(this,bar,0);
            updateOffset();
            scroll.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob)->{
                int pad=Math.max(0,(b-t)/2-dp(24));
                if(lines.getPaddingTop()!=pad)lines.setPadding(0,pad,0,pad);
                scroll.post(()->{if(lyricsPanel==this)sync();});
            });
        }

        void updateOffset(){offset.setText(String.format(Locale.getDefault(),I18n.text("%.1f с","%.1f s"),delay/1000f));}

        void shift(int value){
            delay=Math.max(-30000,Math.min(30000,value));
            prefs.edit().putInt(key,delay).apply();
            updateOffset();
            following=true;
            sync();
        }

        void sync(){
            highlight(audio.prepared&&audio.player!=null?audio.positionMillis():0,true);
        }

        void highlight(int position,boolean force){
            if(offset==null)return;
            int next=lyrics.active(position-delay);
            if(active==next&&!force)return;
            if(active>=0&&active!=next)fadeLabel((TextView)lines.getChildAt(active),palette.muted,false);
            active=next;
            if(active>=0)fadeLabel((TextView)lines.getChildAt(active),palette.accent,true);
            if(!following)return;
            View target=lines.getChildAt(Math.max(active,0));
            int y=target.getTop()+(target.getHeight()-scroll.getHeight())/2;
            if(motionEnabled()&&!force)scroll.smoothScrollTo(0,y);else scroll.scrollTo(0,y);
        }
    }

    private void buildPlayer(LinearLayout content) {
        int avail=(int)(getResources().getDisplayMetrics().widthPixels/getResources().getDisplayMetrics().density);
        int viewport=getResources().getConfiguration().screenHeightDp;
        int body=Math.min(1280,avail)-32;
        boolean wide=body>=580 && !(viewport>720 && viewport>body*1.16);
        boolean shortScreen=wide?viewport<500:viewport<780;
        int gap=shortScreen?16:Math.max(24,Math.min(40,Math.round(Math.min(body,viewport)*.035f)));
        int columnWidth=wide?(body-gap)/2:Math.min(680,body);
        int side=Math.min(columnWidth,Math.max(220,Math.min(wide?620:660,Math.round(viewport*(wide?.68f:.47f)))));
        // Reserve space for the controls before scaling the artwork on compact phones.
        if(!wide)side=Math.min(side,Math.max(160,viewport-(shortScreen?430:472)-(columnWidth<320?52:0)));
        LinearLayout layout=wide?row():column();
        layout.setGravity(Gravity.CENTER);
        if(lyricsOpen)lyricsPanel=new LyricsPanel(audio.queue.get(audio.index));
        else {cookieArt=new CookieArt();cookieArt.setOnTouchListener(swipe(false));}
        LinearLayout.LayoutParams art=new LinearLayout.LayoutParams(dp(side),dp(side));
        art.gravity=Gravity.CENTER;
        if(wide)art.setMarginEnd(dp(gap));else art.bottomMargin=dp(gap);
        if(lyricsOpen)art.width=dp(columnWidth);
        layout.addView(lyricsOpen?lyricsPanel:cookieArt,art);

        LinearLayout deck=column();
        deck.setGravity(Gravity.CENTER_HORIZONTAL);
        Track current=audio.queue.get(audio.index);
        String host=current.uri.getHost();
        String provider=!Online.supported(current.uri)?I18n.text("На устройстве","On device"):
                host.endsWith("soundcloud.com")?"SoundCloud":"YouTube";
        LinearLayout source=row();
        source.setGravity(Gravity.CENTER);
        line(source,label(I18n.text("Источник","Source"),14,palette.muted,false),-2,-2,12);
        TextView badge=label(provider,14,secondaryInk,true);
        badge.setPadding(dp(16),dp(7),dp(16),dp(7));
        badge.setBackground(ripple(secondaryFill,22));
        badge.setOnClickListener(v->navigate(1));
        line(source,badge,-2,-2,0);
        add(deck,source,shortScreen?12:24);
        title=label("",wide?36:Math.max(28,Math.min(40,Math.round(columnWidth*.06f))),palette.accent,true);
        title.setTypeface(displayFont);title.setGravity(Gravity.CENTER);
        title.setMaxLines(3);title.setEllipsize(TextUtils.TruncateAt.END);
        add(deck,title,4);
        subtitle=label("",14,palette.muted,false);subtitle.setGravity(Gravity.CENTER);
        subtitle.setMaxLines(2);subtitle.setEllipsize(TextUtils.TruncateAt.END);
        add(deck,subtitle,shortScreen?12:24);
        alternateSearch=action(I18n.text("Найти на YouTube","Search YouTube"),true,v->{
            clearResults();
            query=current.title;
            combined=false;youtube=true;
            onlyFavorites=false;
            navigate(1);
            lookup(true);
        });
        alternateSearch.setVisibility(View.GONE);
        add(deck,alternateSearch,12);

        seek=new WaveSeekBar();seek.setMax(1000);seek.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        seek.setPadding(dp(8),0,dp(8),0);seek.setContentDescription(I18n.text("Позиция воспроизведения","Playback position"));
        GradientDrawable thumb=shape(Color.TRANSPARENT,0);thumb.setSize(dp(16),dp(28));
        seek.setThumb(thumb);seek.setThumbOffset(dp(8));
        seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar bar,int value,boolean user) {
                if(user && audio.prepared && audio.player!=null && elapsed!=null) elapsed.setText(formatTime((long)audio.totalMillis()*value/1000));
            }
            public void onStartTrackingTouch(SeekBar bar){
                seeking=true;
                if(motionEnabled())bar.animate().scaleY(1.25f).setDuration(130).start();
            }
            public void onStopTrackingTouch(SeekBar bar){seeking=false;if(motionEnabled())PlayerMotion.settle(bar); if(audio.prepared&&audio.player!=null) audio.seekTo((int)((long)audio.totalMillis()*bar.getProgress()/1000));}
        });
        deck.addView(seek,new LinearLayout.LayoutParams(-1,dp(40)));
        LinearLayout times=row();elapsed=label("0:00",12,palette.muted,false);weight(times,elapsed);
        duration=label("0:00",12,palette.muted,false);line(times,duration,-2,-2,0);add(deck,times,shortScreen?8:16);

        LinearLayout controls=row();
        previous=new Icon("previous",I18n.text("Предыдущий трек","Previous track"),primaryInk,primaryFill,28,v->audio.previousTrack());
        play=new Icon("play",I18n.text("Воспроизведение","Playback"),secondaryInk,secondaryFill,37,v->audio.togglePlayback());
        next=new Icon("next",I18n.text("Следующий трек","Next track"),primaryInk,primaryFill,28,v->audio.advance(false));
        transportButton(controls,previous,1,8);transportButton(controls,play,2,8);transportButton(controls,next,1,0);
        add(deck,controls,shortScreen?8:16);

        LinearLayout options=row();options.setGravity(Gravity.CENTER);
        shuffleIcon=new Icon("shuffle",I18n.text("Случайный порядок","Shuffle"),audio.shuffle?palette.onAccent:palette.accent,audio.shuffle?palette.accent:tonal(),21,v->{audio.shuffle=!audio.shuffle;saveSettings();refreshPlayer();});
        repeatIcon=new Icon("repeat",I18n.text("Повтор","Repeat"),audio.repeat>0?palette.onAccent:palette.accent,audio.repeat>0?palette.accent:tonal(),21,v->{audio.repeat=(audio.repeat+1)%3;saveSettings();refreshPlayer();});
        favorite=new Icon("heart",I18n.text("В избранное","Add to favorites"),palette.accent,tonal(),21,v->toggleFavorite());
        Icon volume=new Icon("volume",I18n.text("Громкость","Volume"),palette.accent,tonal(),21,v->showVolume());
        volume.setBackground(segment(palette.elevated,false,true));
        volume.color=palette.muted;
        Icon lyricButton=new Icon("lyrics",lyricsOpen?I18n.text("Скрыть текст песни","Hide lyrics"):I18n.text("Текст песни","Lyrics"),
                lyricsOpen?primaryInk:palette.muted,tonal(),21,v->toggleLyrics());
        lyricButton.setSelected(lyricsOpen);
        lyricButton.setBackground(segment(lyricsOpen?primaryFill:palette.elevated,true,lyricsOpen));
        cacheButton=new Icon("download",I18n.text("Скачать в кэш","Download"),palette.accent,tonal(),21,v->{
            if(audio.offline(current)){toast(I18n.text("Трек уже доступен офлайн","Track is already available offline"));return;}
            audio.cacheTracks(Collections.singletonMap(current,current.uri),false);
        });
        listsButton=new Icon("newList",I18n.text("Добавить в плейлист","Add to playlist"),palette.accent,tonal(),22,v->choosePlaylists(current));
        boolean split=columnWidth<320;
        int w=Math.min(56,(columnWidth-(split?6:12))/(split?4:7));
        line(options,lyricButton,w,48,2);
        line(options,shuffleIcon,w,48,2);line(options,repeatIcon,w,48,2);
        line(options,favorite,w,48,split?0:2);
        if(split){
            add(deck,options,4);
            options=row();options.setGravity(Gravity.CENTER);
        }
        line(options,cacheButton,w,48,2);
        line(options,listsButton,w,48,2);
        line(options,volume,w,48,0);
        add(deck,options,0);

        if(wide)layout.addView(deck,new LinearLayout.LayoutParams(0,-2,1));
        else layout.addView(deck,new LinearLayout.LayoutParams(dp(columnWidth),-2));
        add(content,layout,0);
    }

    private void transportButton(LinearLayout parent,Icon button,float weight,int gap){
        LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(0,dp(getResources().getConfiguration().screenHeightDp<500?56:64),weight);
        p.setMarginEnd(dp(gap));parent.addView(button,p);
        button.setBackground(ripple(weight==2?secondaryFill:primaryFill,32));
        button.pressWeight=weight;
    }

    private android.app.Dialog sheet(LinearLayout box){
        android.app.Dialog dialog=new android.app.Dialog(this);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        ScrollView scroll=new ScrollView(this);
        scroll.setVerticalScrollBarEnabled(false);
        box.setPadding(dp(22),dp(20),dp(22),dp(20));
        scroll.addView(box);
        dialog.setContentView(scroll);
        Window w=dialog.getWindow();
        w.setBackgroundDrawable(shape(palette.surface,32));
        w.setDimAmount(.52f);
        w.setGravity(Gravity.BOTTOM|Gravity.CENTER_HORIZONTAL);
        w.setWindowAnimations(motionEnabled()?R.style.VeyrSheetMotion:0);
        dialog.show();
        if(motionEnabled())box.post(()->{if(box.isAttachedToWindow())reveal(box);});
        WindowManager.LayoutParams params=w.getAttributes();
        params.y=dp(16);
        params.width=Math.min(dp(480),getResources().getDisplayMetrics().widthPixels-dp(24));
        w.setAttributes(params);
        return dialog;
    }

    private String deviceName(AudioDeviceInfo d){
        switch(d.getType()){
            case AudioDeviceInfo.TYPE_BUILTIN_SPEAKER:return I18n.text("Динамик телефона","Phone speaker");
            case AudioDeviceInfo.TYPE_WIRED_HEADSET:
            case AudioDeviceInfo.TYPE_WIRED_HEADPHONES:return I18n.text("Проводные наушники","Wired headphones");
            case AudioDeviceInfo.TYPE_BLUETOOTH_A2DP:
            case AudioDeviceInfo.TYPE_BLE_HEADSET:
            case AudioDeviceInfo.TYPE_BLE_SPEAKER:return "Bluetooth · "+d.getProductName();
            case AudioDeviceInfo.TYPE_USB_DEVICE:
            case AudioDeviceInfo.TYPE_USB_HEADSET:
            case AudioDeviceInfo.TYPE_USB_ACCESSORY:return "USB · "+d.getProductName();
            case AudioDeviceInfo.TYPE_HDMI:return "HDMI · "+d.getProductName();
            case AudioDeviceInfo.TYPE_HEARING_AID:return I18n.text("Слуховой аппарат","Hearing aid");
            default:return null;
        }
    }

    private void showVolume(){
        LinearLayout box=column(),head=row(),devices=column();
        AudioManager manager=(AudioManager)getSystemService(AUDIO_SERVICE);
        int start=Math.round(audio.volumeLevel*100);
        TextView value=label(start+" %",18,palette.accent,true);
        weight(head,label(I18n.text("Громкость","Volume"),23,palette.text,true));
        line(head,value,-2,-2,0);
        add(box,head,14);
        SeekBar slider=new SeekBar(this);
        slider.setContentDescription(I18n.text("Громкость плеера","Player volume"));
        slider.setMax(100);
        slider.setPadding(dp(10),dp(10),dp(10),dp(10));
        android.graphics.drawable.ClipDrawable fill=new android.graphics.drawable.ClipDrawable(
                shape(primaryFill,18),Gravity.LEFT,android.graphics.drawable.ClipDrawable.HORIZONTAL);
        android.graphics.drawable.LayerDrawable bar=new android.graphics.drawable.LayerDrawable(
                new Drawable[]{shape(tonal(),18),fill});
        bar.setId(0,android.R.id.background);
        bar.setId(1,android.R.id.progress);
        slider.setProgressDrawable(bar);
        slider.setProgressTintList(null);
        slider.setSplitTrack(false);
        GradientDrawable thumb=shape(palette.accent,6);
        thumb.setSize(dp(8),dp(36));
        slider.setThumb(thumb);
        slider.setThumbTintList(ColorStateList.valueOf(palette.accent));
        slider.setProgress(start);
        slider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
            public void onProgressChanged(SeekBar b,int p,boolean user){
                value.setText(p+" %");
                audio.volumeLevel=p/100f;
                if(audio.prepared&&audio.player!=null)audio.player.setVolume(audio.volumeLevel,audio.volumeLevel);
            }
            public void onStartTrackingTouch(SeekBar b){
                if(motionEnabled())value.animate().scaleX(1.16f).scaleY(1.16f).setDuration(145).start();
            }
            public void onStopTrackingTouch(SeekBar b){if(motionEnabled())PlayerMotion.settle(value);}
        });
        LinearLayout levels=row();
        int[] saved={start>0?start:60};
        Icon mute=new Icon("volume",I18n.text("Выключить или вернуть звук","Mute or unmute"),palette.accent,tonal(),22,v->{
            if(slider.getProgress()>0){saved[0]=slider.getProgress();slider.setProgress(0,motionEnabled());}
            else slider.setProgress(saved[0],motionEnabled());
        });
        line(levels,mute,48,48,4);
        levels.addView(slider,new LinearLayout.LayoutParams(0,dp(56),1));
        add(box,levels,18);
        add(box,label(I18n.text("Вывод звука","Audio output"),16,palette.text,true),10);
        add(box,devices,10);
        add(box,action(I18n.text("Настройки Bluetooth","Bluetooth settings"),false,v->{
            try{startActivity(new Intent(android.provider.Settings.ACTION_BLUETOOTH_SETTINGS));}
            catch(Exception e){toast(I18n.text("Настройки Bluetooth недоступны","Bluetooth settings unavailable"));}
        }),0);
        AudioDeviceCallback callback=new AudioDeviceCallback(){
            void refresh(){
                devices.removeAllViews();
                List<AudioDeviceInfo> choices=new ArrayList<>();
                choices.add(null);
                for(AudioDeviceInfo d:manager.getDevices(AudioManager.GET_DEVICES_OUTPUTS))
                    if(deviceName(d)!=null)choices.add(d);
                if(audio.output!=null&&!choices.contains(audio.output))audio.route(null);
                for(AudioDeviceInfo d:choices){
                    boolean selected=Objects.equals(audio.output,d);
                    String name=d==null?I18n.text("Автоматически","Automatic"):deviceName(d);
                    TextView button=action((selected?"✓   ":"")+name,selected,v->{
                        if(!audio.route(d))toast(I18n.text("Android не разрешил смену выхода","Android couldn’t switch audio output"));
                        refresh();
                    });
                    button.setGravity(Gravity.START|Gravity.CENTER_VERTICAL);
                    add(devices,button,5);
                }
                AudioDeviceInfo actual=audio.playing()?audio.player.getRoutedDevice():null;
                if(actual!=null&&deviceName(actual)!=null)
                    add(devices,label(I18n.text("Сейчас · ","Now · ")+deviceName(actual),13,palette.muted,false),0);
            }
            @Override public void onAudioDevicesAdded(AudioDeviceInfo[] d){refresh();}
            @Override public void onAudioDevicesRemoved(AudioDeviceInfo[] d){refresh();}
        };
        callback.onAudioDevicesAdded(null);
        android.app.Dialog dialog=sheet(box);
        manager.registerAudioDeviceCallback(callback,handler);
        MediaPlayer owner=audio.player;
        AudioRouting.OnRoutingChangedListener listener=r->callback.onAudioDevicesAdded(null);
        if(owner!=null)owner.addOnRoutingChangedListener(listener,handler);
        dialog.setOnDismissListener(d->{
            manager.unregisterAudioDeviceCallback(callback);
            if(owner!=null&&audio.player==owner)owner.removeOnRoutingChangedListener(listener);
            getPreferences(MODE_PRIVATE).edit().putFloat("volume",slider.getProgress()/100f).apply();
        });
    }

    private void toast(String message){Toast.makeText(this,message,Toast.LENGTH_SHORT).show();}

    private ImageView thumbnail(Track track,int radius){
        ImageView image=new ImageView(this);
        image.setScaleType(ImageView.ScaleType.CENTER_CROP);
        image.setBackground(shape(tonal(),radius));
        image.setClipToOutline(true);
        image.setImageResource(R.drawable.media_note);
        image.setImageTintList(null);
        if(track!=null){
            if(audio.index>=0&&audio.queue.get(audio.index)==track&&audio.artwork!=null)
                image.setImageBitmap(audio.artwork);
            else covers.bind(image,track,null);
        }
        return image;
    }

    private TextView single(String text,float size,int color,boolean bold){
        TextView t=label(text,size,color,bold);
        t.setSingleLine();t.setEllipsize(TextUtils.TruncateAt.END);
        return t;
    }

    private LinearLayout rail(LinearLayout parent,String name){
        if(!name.isEmpty())add(parent,label(name,19,palette.text,true),12);
        HorizontalScrollView pane=new HorizontalScrollView(this);
        pane.setHorizontalScrollBarEnabled(false);
        LinearLayout strip=row();pane.addView(strip);
        add(parent,pane,20);
        return strip;
    }

    private void album(LinearLayout strip,Track t,String name,String by,boolean circle,View.OnClickListener click){
        LinearLayout tile=column();
        int w=circle?104:132;
        ImageView img=thumbnail(t,circle?64:22);
        tile.addView(img,new LinearLayout.LayoutParams(dp(w),dp(w)));
        TextView top=single(name,15,palette.text,true);top.setPadding(0,dp(9),0,0);
        TextView sub=single(by,12,palette.muted,false);
        if(circle){top.setGravity(Gravity.CENTER);sub.setGravity(Gravity.CENTER);}
        add(tile,top,4);add(tile,sub,0);
        tactile(tile);tile.setOnClickListener(click);
        line(strip,tile,w,-2,12);
    }

    private void startList(List<Track> tracks,Track first,String name){
        if(tracks.isEmpty())return;
        audio.playPlaylist(tracks,first,name);
        navigate(0);
    }

    private void trackRail(LinearLayout parent,String name,List<Track> tracks){
        if(tracks.isEmpty())return;
        if(tracks.size()==1){
            Track t=tracks.get(0);
            LinearLayout single=row();
            single.setPadding(dp(10),dp(10),dp(12),dp(10));
            single.setBackground(ripple(palette.surface,22));
            line(single,thumbnail(t,16),58,58,12);
            LinearLayout info=column();
            add(info,single(t.title,16,palette.text,true),5);
            add(info,single(artist(t),13,palette.muted,false),0);
            weight(single,info);
            line(single,new Icon("play","",palette.accent,tonal(),20,null),42,42,0);
            single.setOnClickListener(v->startList(tracks,t,name));
            add(parent,label(name,19,palette.text,true),10);
            add(parent,single,18);
            return;
        }
        LinearLayout strip=rail(parent,name);
        for(Track t:tracks.subList(0,Math.min(12,tracks.size())))
            album(strip,t,t.title,artist(t),false,v->startList(tracks,t,name));
    }

    private void buildHome(LinearLayout content){
        LinearLayout head=row();
        weight(head,heading(I18n.text("Для тебя","For you")));
        line(head,new Icon("search",I18n.text("Поиск","Search"),primaryInk,primaryFill,23,v->navigate(1)),50,48,0);
        add(content,head,18);
        if(audio.queue.isEmpty()){
            add(content,label(I18n.text("Добавь музыку, чтобы собрать первый микс.","Add music to create your first mix."),16,palette.muted,false),16);
            add(content,action(I18n.text("Найти музыку","Find music"),true,v->navigate(1)),8);
            add(content,action(I18n.text("Добавить файлы","Add files"),false,v->pickFiles()),0);return;
        }
        List<Track> recent=new ArrayList<>(),mix=new ArrayList<>(audio.queue);
        for(Track t:mix)if(t.lastListen>0)recent.add(t);
        recent.sort((a,b)->Long.compare(b.lastListen,a.lastListen));
        Map<String,Integer> scores=new HashMap<>();
        for(Track t:mix)if(!t.artist.isEmpty())scores.put(t.artist,scores.getOrDefault(t.artist,0)+t.plays+(audio.favorites.contains(t.uri.toString())?3:0));
        Collections.shuffle(mix,new Random(System.currentTimeMillis()/86400000));
        mix.sort((a,b)->Integer.compare(rank(b,scores),rank(a,scores)));
        if(mix.size()>25)mix=new ArrayList<>(mix.subList(0,25));
        final List<Track> daily=mix;
        LinearLayout hero=row();
        hero.setBackground(new GradientDrawable(GradientDrawable.Orientation.TL_BR,new int[]{primaryFill,secondaryFill}));
        ((GradientDrawable)hero.getBackground()).setCornerRadius(dp(30));
        hero.setPadding(dp(18),dp(18),dp(14),dp(18));
        LinearLayout info=column();
        add(info,label(I18n.text("Микс дня","Daily mix"),23,primaryInk,true),5);
        add(info,single(trackCount(daily.size())+I18n.text(" · Из медиатеки"," · From library"),13,primaryInk,false),16);
        info.addView(new Icon("play",I18n.text("Слушать микс","Play mix"),palette.onAccent,palette.accent,28,v->startList(daily,daily.get(0),I18n.text("Микс дня","Daily mix"))),new LinearLayout.LayoutParams(dp(52),dp(48)));
        weight(hero,info);
        FrameLayout stack=new FrameLayout(this);
        stack.setClipChildren(false);
        stack.addView(new Orbit(),new FrameLayout.LayoutParams(-1,-1));
        int n=Math.min(daily.size(),3);
        for(int i=n-1;i>=0;i--){
            ImageView img=thumbnail(daily.get(i),n==1?52:22);
            img.setRotation(i*9-6);img.setTranslationX(dp(i*8));img.setTranslationY(dp(-i*4));
            stack.addView(img,new FrameLayout.LayoutParams(dp(88),dp(88),Gravity.CENTER));
            if(motionEnabled()){
                img.setScaleX(.68f);img.setScaleY(.68f);
                img.setRotation(-22);
                img.animate().rotation(i*9-6).scaleX(1).scaleY(1).setStartDelay(70+(n-i)*40)
                        .setDuration(510).setInterpolator(new android.view.animation.OvershootInterpolator(.8f)).start();
            }
        }
        line(hero,stack,122,122,0);
        tactile(hero);hero.setOnClickListener(v->startList(daily,daily.get(0),I18n.text("Микс дня","Daily mix")));
        add(content,hero,22);
        trackRail(content,I18n.text("Недавно слушали","Recently played"),recent);
        if(recent.isEmpty())trackRail(content,I18n.text("В медиатеке","In library"),new ArrayList<>(audio.queue));
        if(audio.queue.size()>1)trackRail(content,I18n.text("Избранное","Favorites"),playlist(LIKES,""));
        List<String> keys=new ArrayList<>(offlineLists().getAll().keySet());
        Collections.sort(keys);
        if(!keys.isEmpty()){
            LinearLayout strip=rail(content,I18n.text("Мои плейлисты","My playlists"));
            for(String key:keys){
                List<Track> tracks=playlist(CUSTOM,key);
                album(strip,tracks.isEmpty()?null:tracks.get(0),key,trackCount(tracks.size()),false,v->showList(CUSTOM,key));
                bindCustom((ImageView)((LinearLayout)strip.getChildAt(strip.getChildCount()-1)).getChildAt(0),key);
            }
        }
        if(!scores.isEmpty()&&audio.queue.size()>1){
            List<String> artists=new ArrayList<>(scores.keySet());
            artists.sort((a,b)->Integer.compare(scores.get(b),scores.get(a)));
            LinearLayout strip=rail(content,I18n.text("Исполнители","Artists"));
            for(String name:artists.subList(0,Math.min(12,artists.size()))){
                List<Track> songs=new ArrayList<>();
                for(Track t:audio.queue)if(name.equals(t.artist))songs.add(t);
                album(strip,songs.get(0),name,trackCount(songs.size()),true,v->showList("artist",name));
            }
        }
        if(audio.queue.size()>1)trackRail(content,I18n.text("Скачанные","Downloads"),playlist(SAVED,""));
        add(content,action(I18n.text("Все плейлисты","All playlists"),false,v->openLists()),8);
        add(content,action(I18n.text("Добавить аудиофайлы","Add audio files"),false,v->pickFiles()),0);
    }

    private final class Orbit extends View{
        final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
        final Path path=new Path();
        Orbit(){super(MainActivity.this);paint.setStyle(Paint.Style.STROKE);paint.setStrokeWidth(dp(2));}
        @Override protected void onDraw(Canvas canvas){
            boolean run=foreground&&isShown()&&motionEnabled();
            double time=run?SystemClock.uptimeMillis()*.00045:0;
            float mid=getWidth()/2f;
            paint.setColor(primaryInk);paint.setAlpha(120);
            path.rewind();
            for(int j=0;j<160;j++){
                double a=j*Math.PI/80;
                double r=mid*(.88+.045*Math.sin(12*a+time*2)+.035*Math.cos(5*a-time));
                float x=mid+(float)(r*Math.cos(a)),y=mid+(float)(r*Math.sin(a));
                if(j==0)path.moveTo(x,y);else path.lineTo(x,y);
            }
            path.close();canvas.drawPath(path,paint);
            if(run)postInvalidateDelayed(33);
        }
    }

    private int rank(Track t,Map<String,Integer> scores){
        return Math.min(t.plays,8)+(audio.favorites.contains(t.uri.toString())?5:0)+Math.min(5,scores.getOrDefault(t.artist,0));
    }

    private void attachMini(LinearLayout root){
        if(page==0||audio.index<0)return;
        LinearLayout panel=column();
        panel.setPadding(dp(12),dp(6),dp(10),dp(3));
        panel.setBackground(shape(mix(palette.surface,palette.accent,.12f),26));
        LinearLayout body=row();
        miniCover=thumbnail(audio.queue.get(audio.index),15);
        line(body,miniCover,44,44,10);
        LinearLayout text=column();
        miniTitle=single("",15,palette.text,true);miniArtist=single("",12,palette.muted,false);
        add(text,miniTitle,3);add(text,miniArtist,0);weight(body,text);
        miniPlay=new Icon("play",I18n.text("Играть","Play"),primaryInk,primaryFill,25,v->audio.togglePlayback());
        line(body,miniPlay,48,46,3);
        line(body,new Icon("queue",I18n.text("Очередь","Queue"),palette.accent,Color.TRANSPARENT,22,v->showQueue()),44,46,0);
        add(panel,body,0);
        miniWave=new WaveSeekBar();miniWave.setMax(1000);miniWave.setThumb(null);
        miniWave.setEnabled(false);miniWave.setPadding(dp(8),0,dp(8),0);
        miniWave.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        panel.addView(miniWave,new LinearLayout.LayoutParams(-1,dp(14)));
        panel.setOnClickListener(v->navigate(0));
        panel.setOnTouchListener(swipe(true));
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);
        lp.setMargins(dp(12),dp(4),dp(12),dp(8));root.addView(panel,lp);
    }

    private View.OnTouchListener swipe(boolean mini){
        return new View.OnTouchListener(){
            float x,y;
            int axis;
            final int slop=ViewConfiguration.get(MainActivity.this).getScaledTouchSlop();
            @Override public boolean onTouch(View view,MotionEvent event){
                float dx=event.getRawX()-x,dy=event.getRawY()-y;
                switch(event.getActionMasked()){
                    case MotionEvent.ACTION_DOWN:
                        x=event.getRawX();y=event.getRawY();axis=0;
                        view.animate().cancel();view.setAlpha(1f);
                        view.getParent().requestDisallowInterceptTouchEvent(true);
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        if(axis==0&&Math.max(Math.abs(dx),Math.abs(dy))>slop)
                            axis=Math.abs(dx)>Math.abs(dy)?1:2;
                        if(axis==0||!motionEnabled())return true;
                        if(axis==1){
                            view.setTranslationX(DragLimit.offset(dx,dp(mini?20:32)));
                        }else{
                            float pull=mini?Math.min(0,dy):Math.max(0,dy);
                            float amount=DragLimit.offset(pull,dp(mini?16:28));
                            view.setTranslationY(amount);
                            if(!mini){
                                float scale=1-.055f*Math.abs(amount)/dp(28);
                                view.setScaleX(scale);view.setScaleY(scale);
                            }
                        }
                        return true;
                    case MotionEvent.ACTION_CANCEL:
                        PlayerMotion.settle(view);return true;
                    case MotionEvent.ACTION_UP:
                        if(axis==2&&mini&&dy<-dp(38)){navigate(0);return true;}
                        if(axis==2&&!mini&&dy>dp(60)){navigate(HOME);return true;}
                        PlayerMotion.settle(view);
                        if(axis==1&&Math.abs(dx)>dp(58)){
                            if(dx<0)audio.advance(false);else audio.previousTrack();
                        }else if(axis==2&&!mini&&dy<-dp(65))showQueue();
                        else if(axis==0&&Math.abs(dx)+Math.abs(dy)<dp(15))view.performClick();
                        return true;
                    default:return true;
                }
            }
        };
    }

    private void updateMini(){
        if(miniPlay==null||audio.index<0)return;
        Track t=audio.queue.get(audio.index);
        if(miniTrack!=null&&miniTrack!=t&&motionEnabled()){
            PlayerMotion.enter(miniTitle,dp(9),0);PlayerMotion.enter(miniArtist,dp(8),45);
        }
        if(miniTrack!=t||miniBitmap!=audio.artwork){
            miniTrack=t;miniBitmap=audio.artwork;
            miniCover.setTag(null);
            if(miniBitmap!=null)miniCover.setImageBitmap(miniBitmap);
            else {miniCover.setImageResource(R.drawable.media_note);covers.bind(miniCover,t,null);}
            if(motionEnabled()){miniCover.setAlpha(.3f);miniCover.animate().alpha(1).setDuration(220).start();}
        }
        miniTitle.setText(t.title);miniArtist.setText(artist(t));
        boolean loading=audio.player!=null&&!audio.prepared;
        String prior=miniPlay.glyph;
        miniPlay.glyph=loading?"close":audio.playing()?"pause":"play";
        miniPlay.setContentDescription(loading?I18n.text("Отменить загрузку","Cancel download"):audio.playing()?I18n.text("Пауза","Pause"):I18n.text("Играть","Play"));
        if(!prior.equals(miniPlay.glyph)&&miniPlay.isLaidOut()&&motionEnabled())PlayerMotion.pop(miniPlay);
        miniPlay.invalidate();
    }
    private void showTimer(){
        LinearLayout box=column();
        add(box,heading(I18n.text("Таймер сна","Sleep timer")),14);
        android.app.Dialog dialog=sheet(box);
        for(int minutes:new int[]{15,30,45,60,90,0}){
            add(box,action(minutes==0?I18n.text("Выключить таймер","Turn off timer"):minutes+I18n.text(" мин"," min"),false,v->{
                audio.setTimer(minutes);
                dialog.dismiss();updateTimer();if(timerLabel!=null&&motionEnabled())PlayerMotion.pop(timerLabel);
                toast(minutes==0?I18n.text("Таймер выключен","Timer off"):I18n.text("Пауза через ","Pause in ")+minutes+I18n.text(" мин"," min"));
            }),6);
        }
    }

    private void updateTimer(){
        if(timerLabel==null)return;
        long left=audio.sleepUntil-SystemClock.elapsedRealtime();
        timerLabel.setText(left>0?formatTime(left+999):I18n.text("Таймер","Timer"));
        timerLabel.setContentDescription(left>0?I18n.text("Таймер сна · ","Sleep timer · ")+formatTime(left+999):I18n.text("Таймер сна","Sleep timer"));
    }

    private void showQueue(){
        if(audio.index<0)return;
        LinearLayout box=column();
        LinearLayout head=row();
        weight(head,heading(I18n.text("Очередь","Queue")));
        line(head,new Icon("close",I18n.text("Закрыть","Close"),palette.muted,tonal(),20,v->queueDialog.dismiss()),44,44,0);
        add(box,head,8);
        add(box,single(I18n.text("Из подборки · ","From mix · ")+audio.origin,14,palette.muted,false),12);
        queueBody=column();
        ScrollView viewport=new ScrollView(this);
        viewport.addView(queueBody);
        viewport.setOnTouchListener((v,e)->{
            if(e.getActionMasked()==MotionEvent.ACTION_DOWN)v.getParent().requestDisallowInterceptTouchEvent(true);
            return false;
        });
        int height=getResources().getConfiguration().screenHeightDp;
        box.addView(viewport,new LinearLayout.LayoutParams(-1,dp(Math.min(540,Math.max(112,height-350)))));
        LinearLayout controls=row();
        Icon random=new Icon("shuffle",I18n.text("Перемешать","Shuffle"),audio.shuffle?primaryInk:palette.muted,audio.shuffle?primaryFill:tonal(),21,null);
        random.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
        random.setOnClickListener(v->{
            audio.shuffle=!audio.shuffle;saveSettings();refreshPlayer();
            random.color=audio.shuffle?primaryInk:palette.muted;
            random.setBackground(ripple(audio.shuffle?primaryFill:tonal(),24));
        });
        line(controls,random,54,48,6);
        timerLabel=action(I18n.text("Таймер","Timer"),false,v->showTimer());
        updateTimer();weight(controls,timerLabel);
        line(controls,new View(this),6,1,0);
        Icon loop=new Icon(audio.repeat==2?"repeatOne":"repeat",I18n.text("Повтор","Repeat"),audio.repeat>0?primaryInk:palette.muted,audio.repeat>0?primaryFill:tonal(),21,null);
        loop.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
        loop.setOnClickListener(v->{
            audio.repeat=(audio.repeat+1)%3;saveSettings();refreshPlayer();
            loop.glyph=audio.repeat==2?"repeatOne":"repeat";loop.color=audio.repeat>0?primaryInk:palette.muted;
            loop.setBackground(ripple(audio.repeat>0?primaryFill:tonal(),24));
        });
        line(controls,loop,54,48,0);add(box,controls,0);
        queueDialog=sheet(box);
        queueDialog.setOnDismissListener(d->{queueDialog=null;queueBody=null;timerLabel=null;});
        refreshQueue();reveal(queueBody);
    }

    private void refreshQueue(){
        if(queueBody==null)return;
        if(audio.index<0){queueDialog.dismiss();return;}
        queueBody.removeAllViews();
        Track current=audio.queue.get(audio.index);
        List<Track> order=audio.order();
        int pos=order.indexOf(current);
        add(queueBody,label(I18n.text("Сейчас","Now"),13,palette.accent,true),6);
        View now=trackRow(audio.index,true);
        now.setOnClickListener(v->{queueDialog.dismiss();navigate(0);});
        add(queueBody,now,14);
        add(queueBody,label(I18n.text("Далее · ","Next · ")+Math.max(0,order.size()-pos-1),14,palette.muted,true),6);
        for(int i=pos+1;i<order.size();i++){
            Track track=order.get(i);
            LinearLayout item=row();
            item.setPadding(dp(4),dp(6),0,dp(6));
            line(item,thumbnail(track,12),42,42,10);
            LinearLayout text=column();
            add(text,single(track.title,15,palette.text,true),3);
            add(text,single(artist(track),12,palette.muted,false),0);
            weight(item,text);
            item.setOnClickListener(v->audio.jump(track));
            Icon drag=new Icon("drag",I18n.text("Перетащить ","Drag ")+track.title,palette.muted,Color.TRANSPARENT,23,null);
            drag.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
            drag.setOnTouchListener((v,e)->{
                if(e.getActionMasked()==MotionEvent.ACTION_DOWN){
                    return item.startDragAndDrop(ClipData.newPlainText("Veyr",""),new View.DragShadowBuilder(item),track,0);
                }
                return true;
            });
            line(item,drag,48,48,0);
            item.setOnDragListener((v,e)->{
                if(!(e.getLocalState() instanceof Track))return false;
                switch(e.getAction()){
                    case DragEvent.ACTION_DRAG_ENTERED:
                        v.setBackground(shape(tonal(),14));
                        if(motionEnabled())v.animate().translationX(dp(8)).setDuration(120).start();
                        break;
                    case DragEvent.ACTION_DRAG_EXITED:
                    case DragEvent.ACTION_DRAG_ENDED:v.setBackground(null);if(motionEnabled()&&v.getTranslationX()!=0)PlayerMotion.settle(v);break;
                    case DragEvent.ACTION_DROP:
                        Track moved=(Track)e.getLocalState();
                        v.post(()->audio.reorder(moved,track));break;
                }
                return true;
            });
            add(queueBody,item,2);
        }
    }
    private void buildIdle(LinearLayout content) {
        Icon note=new Icon("note","",palette.accent,Color.TRANSPARENT,44,null);
        LinearLayout.LayoutParams icon=new LinearLayout.LayoutParams(dp(48),dp(48));
        icon.gravity=Gravity.CENTER;
        icon.bottomMargin=dp(12);
        content.addView(note,icon);
        TextView heading=label(I18n.text("Найти музыку","Find music"),28,palette.text,true);
        heading.setTypeface(titleFont);
        heading.setGravity(Gravity.CENTER);
        add(content,heading,12);
        if(getResources().getConfiguration().screenHeightDp>=420){
            TextView hint=label(I18n.text("Найди трек, чтобы воспроизвести его или добавить в очередь.","Find a track to play or add to the queue."),14,palette.muted,false);
            hint.setGravity(Gravity.CENTER);
            hint.setPadding(dp(16),0,dp(16),0);
            add(content,hint,16);
        }
        buildSearch(content);

        count=label("",12,palette.muted,false);add(content,count,8);
        rows=column();add(content,rows,0);refreshRows();
    }


    private void buildSearch(LinearLayout parent){
        LinearLayout form=card();
        form.setBackground(shape(palette.surface,20));
        if(page==1)add(form,label(I18n.text("Найти музыку","Find music"),14,palette.text,true),8);
        LinearLayout field=row();
        GradientDrawable outline=shape(palette.background,24);
        field.setBackground(outline);
        field.setPadding(dp(12),0,dp(5),0);
        Icon searchIcon=new Icon("search","",palette.muted,Color.TRANSPARENT,20,null);
        line(field,searchIcon,28,48,6);
        EditText filter=new EditText(this);
        filter.setSingleLine(true);
        filter.setTextSize(14);
        filter.setTypeface(regularFont);
        filter.setTextColor(palette.text);
        filter.setHintTextColor(palette.muted);
        filter.setHint(searchKind==2?I18n.text("Название или ссылка на плейлист","Playlist name or link"):I18n.text("Трек или ссылка на плейлист","Track or playlist link"));
        filter.setText(query);
        filter.setBackgroundColor(Color.TRANSPARENT);
        filter.setPadding(0,dp(12),0,dp(12));
        filter.setInputType(android.text.InputType.TYPE_CLASS_TEXT);
        filter.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH);
        filter.setOnFocusChangeListener((v,focus)->outline.setStroke(dp(2),focus?palette.accent:Color.TRANSPARENT));
        weight(field,filter);
        Icon clear=new Icon("close",I18n.text("Очистить поиск","Clear search"),palette.muted,Color.TRANSPARENT,18,v->filter.setText(""));
        line(field,clear,48,48,0);
        add(form,field,8);

        LinearLayout providers=row();
        TextView[] buttons={action(I18n.text("Все","All"),false,null),action("YouTube",false,null),action("SoundCloud",false,null)};
        Runnable restyle=()->{
            for(int i=0;i<3;i++){
                boolean on=i==(combined?0:youtube?1:2);
                buttons[i].setSelected(on);buttons[i].setTextColor(on?primaryInk:palette.muted);
                buttons[i].setBackground(segment(on?primaryFill:palette.elevated,i==0||on,i==2||on));
            }
        };
        for(int i=0;i<3;i++){
            int pos=i;
            TextView tab=buttons[i];tab.setTextSize(13);tab.setPadding(0,0,0,0);
            tab.setOnClickListener(v->{
                combined=pos==0;youtube=pos!=2;restyle.run();clearResults();refreshRows();
                if(motionEnabled())PlayerMotion.pop(v);
            });
            providers.addView(tab,new LinearLayout.LayoutParams(0,-2,i==0?.65f:i==1?1f:1.3f));
            if(i<2)line(providers,new View(this),2,1,0);
        }
        restyle.run();
        TextView find=action(I18n.text("Найти","Search"),true,v->{
            ((android.view.inputmethod.InputMethodManager)getSystemService(INPUT_METHOD_SERVICE))
                    .hideSoftInputFromWindow(filter.getWindowToken(),0);
            filter.clearFocus();
            lookup(youtube);
        });
        filter.setOnEditorActionListener((v,id,event)->{
            if(id!=android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH)return false;
            if(find.isEnabled())find.performClick();
            return true;
        });
        Runnable sync=()->{
            boolean ready=!query.trim().isEmpty();
            clear.setVisibility(query.isEmpty()?View.GONE:View.VISIBLE);
            find.setEnabled(ready);
            find.setAlpha(ready?1f:.48f);
        };
        sync.run();
        filter.addTextChangedListener(new TextWatcher(){
            public void beforeTextChanged(CharSequence s,int start,int count,int after){}
            public void onTextChanged(CharSequence s,int start,int before,int count){
                clearResults();importedTitle="";query=s.toString();sync.run();refreshRows();
            }
            public void afterTextChanged(Editable e){}
        });
        if(getResources().getConfiguration().screenWidthDp>=425 &&
                getResources().getConfiguration().fontScale<=1.1f){
            LinearLayout actions=row();
            weight(actions,providers);
            line(actions,new View(this),8,1,0);
            line(actions,find,-2,-2,0);
            add(form,actions,0);
        }else{
            add(form,providers,8);
            add(form,find,0);
        }
        add(parent,form,12);
        resultFilters(parent);
        parent.setFocusableInTouchMode(true);
        parent.requestFocus();
    }

    private void buildLibrary(LinearLayout content) {
        if(query.isEmpty())audio.anticipateQueue();
        buildSearch(content);
        LinearLayout tabs=row();
        TextView all=action(I18n.text("Очередь","Queue"),!onlyFavorites,v->{clearResults();searchKind=0;query="";onlyFavorites=false;render();});
        TextView likes=action(I18n.text("Избранное","Favorites"),onlyFavorites,v->{clearResults();searchKind=0;query="";onlyFavorites=true;render();});
        LinearLayout.LayoutParams a=new LinearLayout.LayoutParams(0,-2,1);a.setMarginEnd(dp(4));tabs.addView(all,a);weight(tabs,likes);add(content,tabs,12);
        LinearLayout shortcuts=row();
        weight(shortcuts,action(I18n.text("Плейлисты","Playlists"),false,v->openLists()));
        if(!audio.queue.isEmpty()){
            line(shortcuts,new View(this),4,1,0);
            weight(shortcuts,action(I18n.text("Офлайн","Offline"),false,v->offlineList()));
        }
        add(content,shortcuts,10);
        count=label("",12,palette.muted,false);add(content,count,8);
        rows=column();add(content,rows,0);refreshRows();
    }

    private void refreshRows() {
        if(rows==null||count==null) return;
        rows.removeAllViews(); int matches=0;
        boolean idle=searchKind!=2 && page==0 && status.isEmpty() && (query.trim().isEmpty() || audio.queue.isEmpty());
        count.setVisibility(idle?View.GONE:View.VISIBLE);
        if(idle)return;
        if(!status.isEmpty()){
            count.setText(status);
            if(status.startsWith(I18n.text("Поиск","Search"))||status.startsWith(I18n.text("Ищу дальше","Searching for more"))){
                ProgressBar waiting=new ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal);
                waiting.setIndeterminate(true);
                waiting.setIndeterminateTintList(ColorStateList.valueOf(palette.accent));
                add(rows,waiting,8);
            }
            if(!results.isEmpty()&&Online.playlist(query.trim()))
                add(rows,action(I18n.text("Скачать плейлист · ","Download playlist · ")+results.size(),true,v->downloadPlaylist()),8);
            if(!Online.playlist(query.trim())&&groupedResults(results))return;
            for(Track track:results)add(rows,resultRow(track,-1,false),6);
            return;
        }
        if(searchKind==2){
            count.setText(I18n.text("Мои плейлисты","My playlists"));
            groupedResults(Collections.emptyList());return;
        }
        if(page==0 && audio.queue.isEmpty()){count.setText("");return;}
        if(page==1&&query.isEmpty()&&!onlyFavorites)historyRows();
        String needle=query.trim().toLowerCase(Locale.ROOT);
        if(page==1&&!needle.isEmpty()){
            List<Track> found=new ArrayList<>();
            for(Track t:audio.queue)if((t.title+" "+t.artist).toLowerCase(Locale.ROOT).contains(needle))found.add(t);
            if(groupedResults(found)){count.setText(I18n.text("Медиатека","Library"));return;}
        }
        for(int i=0;i<audio.queue.size();i++) {
            Track t=audio.queue.get(i);
            if(page==1&&onlyFavorites&&!audio.favorites.contains(t.uri.toString()))continue;
            if(!(t.title+" "+t.artist+" "+t.album).toLowerCase(Locale.ROOT).contains(needle)) continue;
            add(rows,trackRow(i,true),6); matches++;
        }
        count.setText(matches+" / "+audio.queue.size()+I18n.text(" треков"," tracks"));
        if(matches==0) {
            LinearLayout empty=card(); add(empty,label(audio.queue.isEmpty()?I18n.text("Здесь пока пусто","Nothing here yet"):I18n.text("Ничего не найдено","Nothing found"),20,palette.text,true),8);
            add(empty,label(audio.queue.isEmpty()?I18n.text("Добавь аудиофайлы через системный выбор файлов.","Use the system file picker to add audio files."):I18n.text("Попробуй другое название или переключись на все треки.","Try another name or switch to all tracks."),14,palette.muted,false),0);
            add(rows,empty,0);
        }
    }

    private View trackRow(int position,boolean actions) {
        return resultRow(audio.queue.get(position),position,actions);
    }

    private View resultRow(Track track,int position,boolean actions) {
        boolean active=actions&&position==audio.index;
        LinearLayout row=row(); row.setPadding(dp(8),dp(6),dp(8),dp(6));
        GradientDrawable tile=shape(active?secondaryFill:palette.surface,18);
        tile.setStroke(dp(1),mix(palette.surface,palette.muted,.20f));
        row.setBackground(new RippleDrawable(ColorStateList.valueOf(0x33ffffff),tile,null));
        line(row,thumbnail(track,13),44,44,12);
        LinearLayout text=column();
        TextView name=label(track.title,15,palette.text,true); name.setSingleLine();name.setEllipsize(TextUtils.TruncateAt.END);
        TextView by=label((actions&&audio.offline(track)?I18n.text("✓ Офлайн  ·  ","✓ Offline  ·  "):"")+artist(track)+(!actions?" · "+track.album:"")+(track.duration>0?"  •  "+formatTime(track.duration):""),12,palette.muted,false);
        by.setSingleLine();by.setEllipsize(TextUtils.TruncateAt.END);add(text,name,5);add(text,by,0);weight(row,text);
        row.setOnClickListener(v->{if(actions){audio.select(position);navigate(0);}else enqueue(track,true);});
        if(actions) {
            Icon more=new Icon("more",I18n.text("Действия","Actions"),palette.muted,Color.TRANSPARENT,18,v->trackMenu(position));
            line(row,more,44,44,0);
        } else {
            line(row,new Icon("download",I18n.text("Скачать в кэш","Download"),palette.accent,tonal(),18,v->{
                Track chosen=null;
                for(Track t:audio.queue)if(t.uri.equals(track.uri)){chosen=t;break;}
                if(chosen==null){
                    if(audio.queue.size()>=MAX_TRACKS){toast(I18n.text("Очередь заполнена","Queue is full"));return;}
                    audio.queue.add(track);
                    audio.saveLibrary();
                    chosen=track;
                }
                audio.cacheTracks(Collections.singletonMap(chosen,chosen.uri),false);
            }),42,44,4);
            line(row,new Icon("add",I18n.text("В очередь","Add to queue"),palette.accent,tonal(),18,v->enqueue(track,false)),44,44,0);
        }
        tactile(row);row.setFocusable(true); return row;
    }

    private void downloadPlaylist(){
        if(results.isEmpty())return;
        Map<Track,Uri> selected=new LinkedHashMap<>();
        JSONArray ids=new JSONArray();
        for(Track result:results){
            Track track=null;
            for(Track t:audio.queue)if(t.uri.equals(result.uri)){track=t;break;}
            if(track==null){
                if(audio.queue.size()>=MAX_TRACKS)continue;
                track=result;
                audio.queue.add(track);
            }
            if(!selected.containsKey(track))ids.put(track.uri.toString());
            selected.put(track,track.uri);
        }
        if(selected.isEmpty()){toast(I18n.text("Очередь заполнена","Queue is full"));return;}
        String key=!importedTitle.isEmpty()?importedTitle:results.get(0).album+" · "+results.get(0).title;
        String base=key;
        for(int i=2;offlineLists().contains(key)&&!ids.toString().equals(offlineLists().getString(key,""));i++)
            key=base+" ("+i+")";
        offlineLists().edit().putString(key,ids.toString()).apply();
        audio.saveLibrary();
        audio.cacheTracks(selected,false);
        clearResults();searchKind=0;query="";onlyFavorites=false;
        listsReturn=1;showList(CUSTOM,key);
    }

    private SharedPreferences offlineLists(){
        return getSharedPreferences("offline-playlists",MODE_PRIVATE);
    }

    private static final int LISTS=3,DETAIL=4;
    private static final String SAVED="saved",LIKES="likes",CUSTOM="custom";
    private int listsReturn;
    private String listKind=CUSTOM,listName="";
    private ProgressBar copyWheel;
    private TextView copyCaption,copyTrack;
    private Icon copyDismiss;
    private final Runnable copyUpdate=()->{
        refreshCopies();
        updateTrackActions();
        if(listsBody!=null)refreshLists();
    };

    private void addDownloads(LinearLayout root){
        copyBanner=row();
        copyBanner.setPadding(dp(14),dp(9),dp(10),dp(9));
        copyBanner.setBackground(shape(tonal(),24));
        copyWheel=new ProgressBar(this,null,android.R.attr.progressBarStyleSmall);
        copyWheel.setIndeterminate(true);
        copyWheel.setIndeterminateTintList(ColorStateList.valueOf(palette.accent));
        line(copyBanner,copyWheel,30,30,14);
        LinearLayout labels=column();
        copyCaption=label("",14,palette.text,true);
        copyCaption.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        copyTrack=label("",13,palette.muted,false);
        copyTrack.setSingleLine();copyTrack.setEllipsize(TextUtils.TruncateAt.END);
        add(labels,copyCaption,2);add(labels,copyTrack,0);weight(copyBanner,labels);
        copyDismiss=new Icon("close",I18n.text("Скрыть результат","Hide result"),palette.muted,Color.TRANSPARENT,18,v->{
            audio.copyStatus="";refreshCopies();
        });
        line(copyBanner,copyDismiss,42,40,0);
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);
        lp.setMargins(dp(16),dp(4),dp(16),dp(10));
        root.addView(copyBanner,lp);
        refreshCopies();
    }

    private void refreshCopies(){
        if(copyBanner==null||audio==null)return;
        boolean appear=copyBanner.getVisibility()!=View.VISIBLE&&!audio.copyStatus.isEmpty();
        copyBanner.setVisibility(audio.copyStatus.isEmpty()?View.GONE:View.VISIBLE);
        if(appear&&motionEnabled())PlayerMotion.enter(copyBanner,-dp(18),0);
        if(!TextUtils.equals(copyTrack.getText(),audio.copyTitle)&&motionEnabled())PlayerMotion.enter(copyTrack,dp(7),0);
        copyCaption.setText(audio.copyStatus);
        copyTrack.setText(audio.copyTitle);
        copyTrack.setVisibility(audio.copyTitle.isEmpty()?View.GONE:View.VISIBLE);
        copyWheel.setVisibility(audio.copying?View.VISIBLE:View.GONE);
        copyDismiss.setVisibility(audio.copying?View.GONE:View.VISIBLE);
    }

    private void openLists(){
        listsReturn=page;
        navigate(LISTS);
    }

    private void showList(String kind,String name){
        if(page!=LISTS&&page!=DETAIL)listsReturn=page;
        listKind=kind;listName=name;listQuery="";listSort=0;
        if(page==DETAIL)render();else navigate(DETAIL);
    }

    private List<Track> playlist(String kind,String name){
        List<Track> items=new ArrayList<>();
        if("artist".equals(kind)){for(Track t:audio.queue)if(name.equals(t.artist))items.add(t);return items;}
        if(CUSTOM.equals(kind)){
            Map<String,Track> library=new HashMap<>();
            for(Track t:audio.queue)library.put(t.uri.toString(),t);
            try{
                JSONArray ids=new JSONArray(offlineLists().getString(name,"[]"));
                for(int i=0;i<ids.length();i++){
                    Track t=library.get(ids.optString(i));
                    if(t!=null)items.add(t);
                }
            }catch(org.json.JSONException ignored){}
        }else for(Track t:audio.queue){
            if(SAVED.equals(kind)?audio.offline(t):audio.favorites.contains(t.uri.toString()))items.add(t);
        }
        return items;
    }

    private TextView heading(String text){
        TextView view=label(text,30,palette.text,true);
        view.setTypeface(titleFont);
        return view;
    }

    private void buildLists(LinearLayout content){
        listsBody=column();
        add(content,listsBody,0);
        refreshLists();
    }

    private String trackCount(int n){
        int last=n%10;
        if(!I18n.russian())return n+(n==1?" track":" tracks");
        return n+(n%100>=11&&n%100<=14?I18n.text(" треков"," tracks"):last==1?I18n.text(" трек"," track"):last>=2&&last<=4?I18n.text(" трека"," tracks"):I18n.text(" треков"," tracks"));
    }

    private void refreshLists(){
        listsBody.removeAllViews();
        if(page==DETAIL){buildDetail();return;}
        add(listsBody,heading(I18n.text("Плейлисты","Playlists")),18);
        add(listsBody,action(I18n.text("Найти плейлист","Find a playlist"),false,v->{
            clearResults();query="";importedTitle="";searchKind=2;onlyFavorites=false;navigate(1);
        }),12);
        LinearLayout smart=row();
        weight(smart,collection(SAVED,I18n.text("Скачанные","Downloads"),"done",primaryFill,primaryInk));
        line(smart,new View(this),8,1,0);
        weight(smart,collection(LIKES,I18n.text("Избранное","Favorites"),"heartFilled",secondaryFill,secondaryInk));
        add(listsBody,smart,24);
        LinearLayout bar=row();
        weight(bar,label(I18n.text("Мои плейлисты","My playlists"),19,palette.text,true));
        line(bar,new Icon("newList",I18n.text("Создать плейлист","Create playlist"),primaryInk,primaryFill,24,v->playlistEditor(null)),50,44,0);
        add(listsBody,bar,12);
        Set<String> keys=new TreeSet<>(offlineLists().getAll().keySet());
        if(keys.isEmpty()){
            LinearLayout box=card();
            add(box,label(I18n.text("Первый плейлист","First playlist"),18,palette.text,true),6);
            add(box,label(I18n.text("Собери подборку из очереди или найди плейлист по ссылке.","Create a playlist from the queue or paste a playlist link."),14,palette.muted,false),16);
            add(box,action(I18n.text("Создать плейлист","Create playlist"),true,v->playlistEditor(null)),0);
            add(listsBody,box,10);
        }
        for(String key:keys){
            List<Track> tracks=playlist(CUSTOM,key);
            int saved=0;
            for(Track t:tracks)if(audio.offline(t))saved++;
            LinearLayout tile=row();
            tile.setPadding(dp(12),dp(12),dp(10),dp(12));
            tile.setBackground(ripple(palette.surface,24));
            ImageView tileCover=thumbnail(tracks.isEmpty()?null:tracks.get(0),16);
            bindCustom(tileCover,key);line(tile,tileCover,52,52,12);
            LinearLayout text=column();
            TextView title=label(key,17,palette.text,true);
            title.setMaxLines(2);title.setEllipsize(TextUtils.TruncateAt.END);
            add(text,title,4);
            add(text,label(trackCount(tracks.size())+I18n.text("  ·  Офлайн ","  ·  Offline ")+saved+"/"+tracks.size(),13,palette.muted,false),0);
            weight(tile,text);
            line(tile,new Icon("chevron","",palette.muted,Color.TRANSPARENT,22,null),28,42,0);
            tactile(tile);tile.setOnClickListener(v->showList(CUSTOM,key));
            add(listsBody,tile,8);
        }

    }

    private LinearLayout collection(String kind,String name,String glyph,int fill,int ink){
        LinearLayout tile=column();
        tile.setPadding(dp(15),dp(16),dp(12),dp(16));
        tile.setBackground(ripple(fill,26));
        tile.addView(new Icon(glyph,"",ink,Color.TRANSPARENT,29,null),new LinearLayout.LayoutParams(dp(32),dp(32)));
        TextView title=label(name,17,ink,true);
        title.setPadding(0,dp(15),0,0);
        add(tile,title,4);
        add(tile,label(trackCount(playlist(kind,name).size()),13,ink,false),0);
        tactile(tile);tile.setOnClickListener(v->showList(kind,name));
        return tile;
    }

    private static final int PICK_COVER=95;
    private SharedPreferences listImages(){return getSharedPreferences("playlist-images",MODE_PRIVATE);}
    private void bindCustom(ImageView image,String name){
        String uri=listImages().getString(name,null);
        if(uri!=null)covers.bind(image,null,Uri.parse(uri));
    }

    private void pickCover(){
        Intent i=new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("image/*").addCategory(Intent.CATEGORY_OPENABLE);
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION|Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        try{startActivityForResult(i,PICK_COVER);}catch(Exception e){toast(I18n.text("Выбор обложки недоступен","Cover picker unavailable"));}
    }

    private void buildDetail(){
        List<Track> tracks=playlist(listKind,listName);
        long total=0;
        Map<Track,Uri> pending=new LinkedHashMap<>();
        for(Track t:tracks){
            if(!audio.offline(t))pending.put(t,t.uri);
            total+=Math.max(0,t.duration);
        }
        FrameLayout hero=new FrameLayout(this);
        hero.setBackground(shape(tonal(),30));hero.setClipToOutline(true);
        Track first=tracks.isEmpty()?null:tracks.get(0);
        ImageView haze=thumbnail(first,0);
        if(CUSTOM.equals(listKind))bindCustom(haze,listName);
        haze.setAlpha(.46f);
        if(Build.VERSION.SDK_INT>=31)haze.setRenderEffect(RenderEffect.createBlurEffect(dp(24),dp(24),Shader.TileMode.CLAMP));
        hero.addView(haze,new FrameLayout.LayoutParams(-1,-1));
        ImageView cover=thumbnail(first,24);
        if(CUSTOM.equals(listKind)){
            bindCustom(cover,listName);
            cover.setOnClickListener(v->pickCover());cover.setContentDescription(I18n.text("Изменить обложку","Change cover"));
        }
        hero.addView(cover,new FrameLayout.LayoutParams(dp(158),dp(158),Gravity.CENTER));
        if(CUSTOM.equals(listKind)){
            FrameLayout.LayoutParams edit=new FrameLayout.LayoutParams(dp(44),dp(44),Gravity.END|Gravity.BOTTOM);
            edit.setMargins(0,0,dp(10),dp(10));
            hero.addView(new Icon("image",I18n.text("Изменить обложку","Change cover"),primaryInk,primaryFill,20,v->pickCover()),edit);
        }
        LinearLayout.LayoutParams size=new LinearLayout.LayoutParams(-1,dp(198));
        size.bottomMargin=dp(16);listsBody.addView(hero,size);
        add(listsBody,heading(listName),6);
        add(listsBody,label(trackCount(tracks.size())+(total>0?"  ·  "+(total/60000)+I18n.text(" мин"," min"):"")+I18n.text("  ·  Офлайн ","  ·  Offline ")+(tracks.size()-pending.size())+"/"+tracks.size(),14,palette.muted,false),16);
        List<Track> sorted=new ArrayList<>(tracks);
        java.text.Collator collator=java.text.Collator.getInstance(new Locale("ru"));
        Comparator<Track> comparator=listSort<=2?(a,b)->collator.compare(a.title,b.title):
                listSort<=4?(a,b)->collator.compare(a.artist,b.artist):Comparator.comparingLong(t->t.duration);
        if(listSort>0)sorted.sort(listSort%2==0?comparator.reversed():comparator);
        LinearLayout controls=row();
        TextView playList=action(I18n.text("Слушать","Listen"),true,v->startList(sorted,sorted.get(0),listName));
        playList.setPadding(dp(3),0,dp(3),0);
        playList.setEnabled(!tracks.isEmpty());playList.setAlpha(tracks.isEmpty()?.5f:1);
        weight(controls,playList);
        line(controls,new View(this),5,1,0);
        Icon random=new Icon("shuffle",I18n.text("Перемешать плейлист","Shuffle playlist"),palette.accent,tonal(),21,v->{
            List<Track> mixed=new ArrayList<>(sorted);Collections.shuffle(mixed);
            if(!mixed.isEmpty())startList(mixed,mixed.get(0),listName);
        });
        line(controls,random,46,46,5);
        if(!pending.isEmpty()){
            Icon get=new Icon("download",I18n.text("Скачать оставшиеся треки","Download remaining tracks"),palette.accent,tonal(),22,v->audio.cacheTracks(pending,false));
            get.setEnabled(!audio.copying);get.setAlpha(audio.copying?.45f:1);
            line(controls,get,46,46,5);
        }
        if(CUSTOM.equals(listKind)){
            line(controls,new Icon("edit",I18n.text("Изменить плейлист","Edit playlist"),palette.accent,tonal(),22,v->playlistEditor(listName)),46,46,5);
            line(controls,new Icon("delete",I18n.text("Удалить плейлист","Delete playlist"),palette.muted,tonal(),20,v->deleteList()),46,46,0);
        }
        add(listsBody,controls,16);
        if(tracks.isEmpty()){
            add(listsBody,label(SAVED.equals(listKind)?I18n.text("Скачанные треки появятся здесь.","Downloaded tracks will appear here."):LIKES.equals(listKind)?I18n.text("Нажми на сердце в плеере, чтобы сохранить трек.","Tap the heart in the player to save a track."):I18n.text("Добавь треки через кнопку редактирования.","Tap Edit to add tracks."),16,palette.muted,false),12);
            return;
        }
        LinearLayout searchBar=row();
        EditText input=new EditText(this);input.setSingleLine();input.setHint(I18n.text("Искать в списке","Search list"));
        input.setTextSize(15);input.setTextColor(palette.text);input.setHintTextColor(palette.muted);
        input.setPadding(dp(16),dp(12),dp(16),dp(12));input.setBackground(shape(palette.surface,24));
        input.setText(listQuery);weight(searchBar,input);
        line(searchBar,new View(this),6,1,0);
        line(searchBar,new Icon("sort",I18n.text("Сортировка","Sort"),palette.accent,tonal(),22,v->sortMenu()),48,48,0);
        add(listsBody,searchBar,14);
        LinearLayout items=column();add(listsBody,items,0);
        Runnable filter=()->{
            items.removeAllViews();
            for(Track track:sorted){
                if(!(track.title+" "+track.artist).toLowerCase(Locale.ROOT).contains(listQuery.toLowerCase(Locale.ROOT)))continue;
                View item=trackRow(audio.queue.indexOf(track),true);
                item.setOnClickListener(v->startList(sorted,track,listName));
                add(items,item,6);
            }
            if(items.getChildCount()==0)add(items,label(I18n.text("Нет совпадений","No matches"),15,palette.muted,false),0);
        };
        input.addTextChangedListener(new TextWatcher(){
            public void beforeTextChanged(CharSequence s,int start,int count,int after){}
            public void afterTextChanged(Editable e){}
            public void onTextChanged(CharSequence s,int start,int before,int count){listQuery=s.toString();filter.run();}
        });
        filter.run();
    }

    private void sortMenu(){
        LinearLayout box=column();
        add(box,label(I18n.text("Сортировка","Sort"),22,palette.text,true),12);
        android.app.Dialog dialog=sheet(box);
        String[] labels={I18n.text("Порядок плейлиста","Playlist order"),I18n.text("Название · А–Я","Title · A–Z"),I18n.text("Название · Я–А","Title · Z–A"),I18n.text("Исполнитель · А–Я","Artist · A–Z"),I18n.text("Исполнитель · Я–А","Artist · Z–A"),I18n.text("Сначала короткие","Shortest first"),I18n.text("Сначала длинные","Longest first")};
        for(int i=0;i<labels.length;i++){
            int mode=i;
            add(box,action(labels[i],listSort==i,v->{dialog.dismiss();listSort=mode;refreshLists();reveal(listsBody);}),5);
        }
    }

    private void deleteList(){
        LinearLayout box=column();
        add(box,label(I18n.text("Удалить «","Delete «")+listName+"»?",20,palette.text,true),8);
        add(box,label(I18n.text("Треки останутся в медиатеке и кэше.","Tracks will stay in your library and offline storage."),14,palette.muted,false),16);
        android.app.Dialog dialog=sheet(box);
        add(box,action(I18n.text("Удалить плейлист","Delete playlist"),true,v->{
            dialog.dismiss();listImages().edit().remove(listName).apply();offlineLists().edit().remove(listName).apply();navigate(LISTS);
        }),8);
        add(box,action(I18n.text("Отмена","Cancel"),false,v->dialog.dismiss()),0);
    }


    private void playlistEditor(String previousName){
        LinearLayout box=column();
        add(box,label(previousName==null?I18n.text("Новый плейлист","New playlist"):I18n.text("Изменить плейлист","Edit playlist"),21,palette.text,true),12);
        EditText name=new EditText(this);
        name.setHint(I18n.text("Название","Title"));
        name.setSingleLine();
        name.setTextColor(palette.text);
        name.setHintTextColor(palette.muted);
        name.setPadding(dp(16),dp(14),dp(16),dp(14));
        name.setBackground(shape(tonal(),20));
        if(previousName!=null)name.setText(previousName);
        add(box,name,10);
        Set<Track> chosen=new LinkedHashSet<>();
        if(previousName!=null)chosen.addAll(playlist(CUSTOM,previousName));
        android.app.Dialog dialog=sheet(box);
        TextView save=action(I18n.text("Сохранить","Save"),true,v->{
            String key=name.getText().toString().trim();
            if(key.isEmpty()){toast(I18n.text("Введи название","Enter a name"));return;}
            if(!key.equals(previousName)&&offlineLists().contains(key)){toast(I18n.text("Такое название уже есть","That name is already taken"));return;}
            JSONArray ids=new JSONArray();
            for(Track t:chosen)ids.put(t.uri.toString());
            SharedPreferences.Editor edit=offlineLists().edit();
            if(previousName!=null&&!previousName.equals(key)){
                edit.remove(previousName);
                String uri=listImages().getString(previousName,null);
                if(uri!=null)listImages().edit().remove(previousName).putString(key,uri).apply();
            }
            edit.putString(key,ids.toString()).apply();
            dialog.dismiss();
            showList(CUSTOM,key);
        });
        add(box,save,12);
        if(audio.queue.isEmpty())add(box,label(I18n.text("Добавь музыку в очередь, чтобы выбрать треки.","Add music to the queue to select tracks."),14,palette.muted,false),0);
        else add(box,label(I18n.text("Треки из очереди","Tracks from queue"),14,palette.muted,true),6);
        for(Track t:audio.queue){
            CheckBox check=new CheckBox(this);
            check.setText(t.title);
            check.setTextColor(palette.text);
            check.setButtonTintList(ColorStateList.valueOf(palette.accent));
            check.setMinHeight(dp(48));
            check.setChecked(chosen.contains(t));
            check.setOnCheckedChangeListener((b,on)->{
                if(on)chosen.add(t);else chosen.remove(t);
                save.setText(I18n.text("Сохранить · ","Save · ")+chosen.size());
            });
            add(box,check,2);
        }
    }

    private void offlineList(){
        LinearLayout box=column();
        Map<Track,Uri> local=new LinkedHashMap<>(),cached=new LinkedHashMap<>();
        List<Track> online=new ArrayList<>();
        for(Track t:audio.queue){
            if(onlyFavorites&&!audio.favorites.contains(t.uri.toString()))continue;
            if(audio.offline(t))cached.put(t,t.uri);
            else if(Online.supported(t.uri))online.add(t);
            else local.put(t,t.uri);
        }
        add(box,label(onlyFavorites?I18n.text("Избранное","Favorites"):I18n.text("Очередь","Queue"),22,palette.text,true),10);
        add(box,label(I18n.text("Доступно офлайн · ","Available offline · ")+cached.size()+I18n.text(" из "," of ")+(cached.size()+local.size()+online.size()),14,palette.muted,false),16);
        android.app.Dialog dialog=sheet(box);
        add(box,action(I18n.text("Плейлисты","Playlists"),false,v->{dialog.dismiss();openLists();}),10);
        if(!local.isEmpty())add(box,action(I18n.text("Сохранить аудиофайлы · ","Save audio files · ")+local.size(),true,v->{
            dialog.dismiss();audio.cacheTracks(local,false);
        }),10);
        if(!online.isEmpty()){
            add(box,action(I18n.text("Скачать в кэш · ","Download · ")+online.size(),true,v->{
                dialog.dismiss();
                Map<Track,Uri> tracks=new LinkedHashMap<>();
                for(Track t:online)tracks.put(t,t.uri);
                audio.cacheTracks(tracks,false);
            }),10);
        }
        if(!cached.isEmpty())add(box,action(I18n.text("Удалить копии из кэша","Remove downloaded copies"),false,v->{
            dialog.dismiss();audio.cacheTracks(cached,true);
        }),0);
    }

    private Set<String> containingLists(Track track){
        Set<String> names=new LinkedHashSet<>();
        String uri=track.uri.toString();
        for(Map.Entry<String,?> entry:offlineLists().getAll().entrySet()){
            try{
                JSONArray ids=new JSONArray((String)entry.getValue());
                for(int i=0;i<ids.length();i++)if(uri.equals(ids.optString(i))){
                    names.add(entry.getKey());break;
                }
            }catch(org.json.JSONException ignored){}
        }
        return names;
    }

    private void updateTrackActions(){
        if(cacheButton==null||audio.index<0||audio.index>=audio.queue.size())return;
        Track track=audio.queue.get(audio.index);
        boolean cached=audio.offline(track);
        boolean busy=audio.copying&&audio.copyTrack==track;
        cacheButton.glyph=cached?"done":"download";
        cacheButton.setSelected(cached);
        cacheButton.setContentDescription(cached?I18n.text("Скачано для офлайна","Downloaded for offline use"):busy?I18n.text("Скачивание","Downloading"):I18n.text("Скачать в кэш","Download"));
        cacheButton.color=cached?primaryInk:palette.muted;
        cacheButton.setBackground(segment(cached?primaryFill:palette.elevated,cached,cached));
        cacheButton.setAlpha(audio.copying&&!cached?.5f:1f);
        cacheButton.invalidate();
        int size=containingLists(track).size();
        boolean member=size>0;
        listsButton.setSelected(member);
        listsButton.setContentDescription(member?I18n.text("Выбрать плейлисты, отмечено ","Select playlists, selected ")+size:I18n.text("Добавить в плейлист","Add to playlist"));
        listsButton.color=member?primaryInk:palette.muted;
        listsButton.setBackground(segment(member?primaryFill:palette.elevated,member,member));
        listsButton.invalidate();
    }

    private void choosePlaylists(Track track){
        LinearLayout box=column(),choices=column();
        add(box,label(I18n.text("В плейлисты","Add to playlists"),23,palette.text,true),6);
        TextView caption=label(track.title,14,palette.muted,false);
        caption.setMaxLines(2);caption.setEllipsize(TextUtils.TruncateAt.END);
        add(box,caption,16);
        Set<String> original=containingLists(track);
        Set<String> selected=new LinkedHashSet<>(original);
        Set<String> names=new TreeSet<>(offlineLists().getAll().keySet());
        EditText name=new EditText(this);
        name.setHint(I18n.text("Новый плейлист","New playlist"));
        name.setSingleLine();
        name.setTextColor(palette.text);name.setHintTextColor(palette.muted);
        name.setPadding(dp(16),dp(12),dp(12),dp(12));
        name.setBackground(shape(tonal(),22));
        LinearLayout create=row();
        weight(create,name);
        line(create,new View(this),6,1,0);
        add(box,create,12);
        android.app.Dialog dialog=sheet(box);
        TextView save=action(I18n.text("Готово · ","Done · ")+selected.size(),true,v->{
            if(!audio.queue.contains(track)){dialog.dismiss();toast(I18n.text("Трек удалён из медиатеки","Track removed from library"));return;}
            String typed=name.getText().toString().trim();
            if(!typed.isEmpty()){names.add(typed);selected.add(typed);}
            SharedPreferences prefs=offlineLists();
            SharedPreferences.Editor edit=prefs.edit();
            String key=track.uri.toString();
            try{
                for(String list:names){
                    boolean add=selected.contains(list);
                    if(add==original.contains(list))continue;
                    JSONArray ids=new JSONArray(prefs.getString(list,"[]"));
                    if(add)ids.put(key);
                    else for(int i=ids.length()-1;i>=0;i--)if(key.equals(ids.optString(i)))ids.remove(i);
                    edit.putString(list,ids.toString());
                }
            }catch(org.json.JSONException e){toast(I18n.text("Не удалось прочитать плейлист","Couldn’t read playlist"));return;}
            edit.apply();
            dialog.dismiss();
            updateTrackActions();
            if(listsBody!=null)refreshLists();
            toast(selected.isEmpty()?I18n.text("Трек убран из плейлистов","Track removed from playlists"):I18n.text("Сохранено в плейлистах · ","Saved to playlists · ")+selected.size());
        });
        Runnable rebuild=()->{
            choices.removeAllViews();
            for(String list:names){
                CheckBox check=new CheckBox(this);
                check.setText(list);check.setTypeface(mediumFont);check.setTextSize(16);
                check.setTextColor(palette.text);check.setButtonTintList(ColorStateList.valueOf(palette.accent));
                check.setPadding(dp(10),dp(8),dp(8),dp(8));check.setMinHeight(dp(50));
                check.setChecked(selected.contains(list));
                check.setBackground(ripple(check.isChecked()?tonal():palette.elevated,18));
                check.setOnCheckedChangeListener((b,on)->{
                    if(on)selected.add(list);else selected.remove(list);
                    b.setBackground(ripple(on?tonal():palette.elevated,18));
                    save.setText(I18n.text("Готово · ","Done · ")+selected.size());
                });
                add(choices,check,5);
            }
            save.setText(I18n.text("Готово · ","Done · ")+selected.size());
        };
        line(create,new Icon("add",I18n.text("Создать и отметить","Create and select"),primaryInk,primaryFill,22,v->{
            String value=name.getText().toString().trim();
            if(value.isEmpty()){name.requestFocus();name.setError(I18n.text("Введи название","Enter a name"));return;}
            names.add(value);selected.add(value);name.setText("");rebuild.run();
        }),48,48,0);
        add(box,save,12);
        ScrollView scroll=new ScrollView(this){
            @Override protected void onMeasure(int w,int h){
                int max=getResources().getDisplayMetrics().heightPixels*2/5;
                super.onMeasure(w,MeasureSpec.makeMeasureSpec(max,MeasureSpec.AT_MOST));
            }
        };
        scroll.addView(choices);
        scroll.setOnTouchListener((v,event)->{
            if(event.getActionMasked()==MotionEvent.ACTION_DOWN)v.getParent().requestDisallowInterceptTouchEvent(true);
            return false;
        });
        add(box,scroll,0);rebuild.run();
    }

    private void trackMenu(int position) {
        if(position<0||position>=audio.queue.size())return;
        Track track=audio.queue.get(position);
        String key=track.uri.toString();
        boolean liked=audio.favorites.contains(key),cached=audio.offline(track);
        LinearLayout box=column();
        add(box,label(track.title,20,palette.text,true),16);
        android.app.Dialog dialog=sheet(box);
        String label=cached?I18n.text("Удалить из кэша","Remove download"):Online.supported(track.uri)?I18n.text("Скачать в кэш","Download"):I18n.text("Сохранить офлайн","Save offline");
        add(box,action(label,true,v->{
            dialog.dismiss();
            audio.cacheTracks(Collections.singletonMap(track,track.uri),cached);
        }),8);
        add(box,action(I18n.text("В плейлисты","Add to playlists"),false,v->{dialog.dismiss();choosePlaylists(track);}),8);
        add(box,action(liked?I18n.text("Убрать из избранного","Remove from favorites"):I18n.text("В избранное","Add to favorites"),false,v->{
            dialog.dismiss();
            if(liked)audio.favorites.remove(key);else audio.favorites.add(key);
            audio.saveLibrary();audio.updateSession();render();
        }),8);
        add(box,action(I18n.text("Удалить из медиатеки","Remove from library"),false,v->{dialog.dismiss();audio.removeTrack(track);}),0);
    }

    private void buildSettings(LinearLayout content) {
        add(content,label(I18n.text("Оформление","Appearance"),24,palette.text,true),14);
        LinearLayout appearance=card();
        add(appearance,label(I18n.text("Цвета интерфейса","Interface colors"),14,palette.muted,false),14);
        String[] themes={I18n.text("От обложки","From artwork"),I18n.text("Material You • система","Material You • System"),I18n.text("Фирменная палитра Veyr","Veyr palette")};
        for(int i=0;i<themes.length;i++){
            final int mode=i;
            TextView choice=action((theme==i?"●  ":"○  ")+themes[i],theme==i,v->{theme=mode;saveSettings();audio.updateSession();render();});
            if(i==1&&Build.VERSION.SDK_INT<31){choice.setEnabled(false);choice.setAlpha(.42f);}
            add(appearance,choice,8);
        }
        Switch bg=new Switch(this); bg.setText(I18n.text("Размытый фон обложки","Blurred artwork background"));bg.setTextColor(palette.text);bg.setTextSize(14);
        bg.setChecked(backdrop);bg.setMinimumHeight(dp(48));bg.setEnabled(true);
        bg.setThumbTintList(ColorStateList.valueOf(palette.accent));
        bg.setOnCheckedChangeListener((b,c)->{backdrop=c;saveSettings();render();});
        add(appearance,bg,0); add(content,appearance,12);

    }

    private void saveSettings() {
        getPreferences(MODE_PRIVATE).edit().putInt("theme",theme).putBoolean("backdrop",backdrop).putInt("repeat",audio.repeat).putBoolean("shuffle",audio.shuffle).apply();
    }

    private void toggleFavorite() {
        if(audio.index<0||audio.index>=audio.queue.size()) return;
        audio.toggleLike();
        if(favorite!=null&&motionEnabled())PlayerMotion.pop(favorite);
    }

    private String artist(Track t) {return t.artist.isEmpty()?I18n.text("Неизвестный исполнитель","Unknown artist"):t.artist;}

    private void pickFiles() {
        Intent i=new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.setType("audio/*");i.addCategory(Intent.CATEGORY_OPENABLE);i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE,true);
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION|Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        try {startActivityForResult(i,PICK);}catch(Exception e){Toast.makeText(this,I18n.text("Выбор файлов недоступен","File picker unavailable"),Toast.LENGTH_SHORT).show();}
    }

    @Override protected void onActivityResult(int request,int result,Intent data) {
        super.onActivityResult(request,result,data);
        if(request==PICK_COVER&&result==RESULT_OK&&data!=null&&data.getData()!=null){
            Uri uri=data.getData();
            if(!"content".equals(uri.getScheme()))return;
            try{
                getContentResolver().takePersistableUriPermission(uri,Intent.FLAG_GRANT_READ_URI_PERMISSION);
                listImages().edit().putString(listName,uri.toString()).apply();
                if(listsBody!=null)refreshLists();
            }catch(SecurityException ex){toast(I18n.text("Нет доступа к обложке","Can’t access cover"));}
            return;
        }
        if(request!=PICK||result!=RESULT_OK||data==null)return;
        if(audio==null){pendingFiles=data;return;}
        importFiles(data);
    }

    private void importFiles(Intent data) {
        clearResults();searchKind=0;query="";onlyFavorites=false;
        audio.addTrack(data.getData(),data.getFlags());
        ClipData clips=data.getClipData();
        if(clips!=null)for(int i=0;i<clips.getItemCount()&&audio.queue.size()<MAX_TRACKS;i++)audio.addTrack(clips.getItemAt(i).getUri(),data.getFlags());
        audio.saveLibrary();page=1;render();
    }

    private void refreshPlayer() {
        if(audio==null)return;
        updateMini();
        boolean active=audio.index>=0&&audio.index<audio.queue.size();
        boolean playing=audio.prepared&&audio.player!=null&&audio.player.isPlaying();
        if(title!=null)title.setText(active?audio.queue.get(audio.index).title:"");
        if(subtitle!=null)subtitle.setText(!audio.failure.isEmpty()?audio.failure:active?(audio.player!=null&&!audio.prepared?I18n.text("Загрузка…","Loading…"):artist(audio.queue.get(audio.index))+(audio.queue.get(audio.index).album.isEmpty()?"":" · "+audio.queue.get(audio.index).album)):"");
        if(alternateSearch!=null){
            boolean offer=active && OnlineError.DRM.equals(audio.failure)
                    && Online.youtubeCover(audio.queue.get(audio.index).uri).isEmpty();
            alternateSearch.setVisibility(offer?View.VISIBLE:View.GONE);
        }
        if(wavePlaying!=playing){
            wavePlaying=playing;
            if(seek!=null)seek.invalidate();
            if(miniWave!=null)miniWave.invalidate();
        }
        if(cookieArt!=null)cookieArt.setPlaying(playing);
        if(play!=null){
            String oldGlyph=play.glyph;
            boolean loading=audio.player!=null && !audio.prepared;
            play.glyph=loading?"close":playing?"pause":"play";
            play.setContentDescription(loading?I18n.text("Отменить загрузку","Cancel download"):playing?I18n.text("Пауза","Pause"):I18n.text("Воспроизведение","Playback"));
            if(!oldGlyph.equals(play.glyph)&&play.isLaidOut()&&motionEnabled())PlayerMotion.pop(play);
            play.invalidate();
        }
        if(previous!=null){previous.setEnabled(audio.index>0||audio.prepared);previous.setAlpha(previous.isEnabled()?1f:.45f);}
        if(next!=null){next.setEnabled(active&&audio.hasNext());next.setAlpha(next.isEnabled()?1f:.45f);}
        updateTrackActions();
        if(favorite!=null){
            boolean liked=active&&audio.favorites.contains(audio.queue.get(audio.index).uri.toString());
            favorite.setBackground(segment(liked?primaryFill:palette.elevated,liked,liked));
            favorite.color=liked?primaryInk:palette.muted;
            favorite.glyph=active&&audio.favorites.contains(audio.queue.get(audio.index).uri.toString())?"heartFilled":"heart";favorite.setEnabled(active);favorite.setAlpha(active?1f:.45f);favorite.invalidate();}
        if(shuffleIcon!=null){shuffleIcon.color=audio.shuffle?primaryInk:palette.muted;shuffleIcon.setBackground(segment(audio.shuffle?primaryFill:palette.elevated,audio.shuffle,audio.shuffle));shuffleIcon.invalidate();shuffleIcon.setContentDescription(audio.shuffle?I18n.text("Случайный порядок включён","Shuffle on"):I18n.text("Случайный порядок выключен","Shuffle off"));}
        if(repeatIcon!=null){repeatIcon.color=audio.repeat>0?primaryInk:palette.muted;repeatIcon.setBackground(segment(audio.repeat>0?primaryFill:palette.elevated,audio.repeat>0,audio.repeat>0));repeatIcon.glyph=audio.repeat==2?"repeatOne":"repeat";repeatIcon.invalidate();repeatIcon.setContentDescription(audio.repeat==2?I18n.text("Повтор трека","Repeat track"):audio.repeat==1?I18n.text("Повтор очереди","Repeat queue"):I18n.text("Повтор выключен","Repeat off"));}
        if(seek!=null)seek.setEnabled(audio.prepared);
        refreshProgress();
    }

    private void refreshProgress() {
        if(audio==null)return;
        updateTimer();
        if(miniWave!=null){
            int total=audio.prepared?audio.totalMillis():0;
            miniWave.setProgress(total>0?(int)(audio.positionMillis()*1000L/total):0);
        }
        if(seek==null||elapsed==null||duration==null)return;
        if(!audio.prepared||audio.player==null){if(audio.fragmentOpening())return;if(!seeking)seek.setProgress(0);elapsed.setText("0:00");duration.setText("0:00");return;}
        int total=audio.totalMillis(),pos=audio.positionMillis();
        if(lyricsPanel!=null)lyricsPanel.highlight(pos,false);
        if(!seeking){seek.setProgress(total>0?(int)(1000L*pos/total):0);elapsed.setText(formatTime(pos));}
        duration.setText(formatTime(total));
    }

    private String formatTime(long ms) {
        long seconds=Math.max(0,ms/1000);return String.format(Locale.ROOT,"%d:%02d",seconds/60,seconds%60);
    }

    /** Tiny blurred crop, so the background never requires a full-screen texture. */
    private static final class Backdrop extends Drawable {
        final Bitmap tiny;
        final int base;
        final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG|Paint.FILTER_BITMAP_FLAG);
        Backdrop(Bitmap bitmap,int base){
            this.base=base;
            tiny=bitmap==null?null:blur(bitmap);
            ColorMatrix colors=new ColorMatrix();
            colors.setSaturation(.8f);
            colors.postConcat(new ColorMatrix(new float[]{
                1,0,0,0,-64, 0,1,0,0,-64, 0,0,1,0,-64, 0,0,0,1,0}));
            paint.setColorFilter(new ColorMatrixColorFilter(colors));
            // 70% artwork below a 30% surface tint.
            paint.setAlpha(125);
        }

        private static Bitmap blur(Bitmap source){
            int side=Math.min(source.getWidth(),source.getHeight());
            Bitmap crop=Bitmap.createBitmap(source,(source.getWidth()-side)/2,(source.getHeight()-side)/2,side,side);
            int n=32;
            Bitmap reduced=Bitmap.createScaledBitmap(crop,n,n,true);
            int[] pixels=new int[n*n],out=new int[n*n];
            reduced.getPixels(pixels,0,n,0,0,n,n);
            // Separable box passes give a soft backdrop even before RenderEffect (API 31).
            for(int pass=0;pass<6;pass++){
                for(int y=0;y<n;y++)for(int x=0;x<n;x++){
                    int red=0,green=0,blue=0;
                    for(int k=-3;k<=3;k++){
                        int i=Math.max(0,Math.min(n-1,x+k));
                        int c=pixels[y*n+i];
                        red+=Color.red(c); green+=Color.green(c); blue+=Color.blue(c);
                    }
                    out[x*n+y]=Color.rgb(red/7,green/7,blue/7);
                }
                int[] tmp=pixels; pixels=out; out=tmp;
            }
            return Bitmap.createBitmap(pixels,n,n,Bitmap.Config.ARGB_8888);
        }

        @Override public void draw(Canvas canvas){
            Rect b=getBounds();
            canvas.drawColor(base);
            if(tiny==null)return;
            int half=Math.round(Math.max(b.width(),b.height())*.55f);
            int x=b.centerX(),y=b.centerY();
            canvas.drawBitmap(tiny,null,new Rect(x-half,y-half,x+half,y+half),paint);
        }
        @Override public void setAlpha(int alpha){}
        @Override public void setColorFilter(ColorFilter filter){}
        @Override public int getOpacity(){return PixelFormat.OPAQUE;}
    }

    /** Existing Material Symbols Rounded from the Linux checkout (same glyphs and fill axis). */
    private final class Icon extends View {
        float pressWeight;
        android.animation.ValueAnimator press;
        @Override protected void drawableStateChanged(){
            super.drawableStateChanged();
            if(pressWeight==0){
                if(isClickable()&&isAttachedToWindow()&&motionEnabled()){
                    float scale=isPressed()?.88f:1f;
                    animate().scaleX(scale).scaleY(scale).setStartDelay(0)
                        .setInterpolator(isPressed()?PlayerMotion.EASE:new android.view.animation.OvershootInterpolator(1.6f))
                        .setDuration(isPressed()?95:245).start();
                }
                return;
            }
            if(!(getLayoutParams() instanceof LinearLayout.LayoutParams))return;
            LinearLayout.LayoutParams params=(LinearLayout.LayoutParams)getLayoutParams();
            float target=pressWeight*(isPressed()?1.2f:1f);
            if(press!=null)press.cancel();
            if(!motionEnabled()){params.weight=pressWeight;requestLayout();return;}
            press=android.animation.ValueAnimator.ofFloat(params.weight,target);
            press.setDuration(155);
            press.addUpdateListener(a->{params.weight=(float)a.getAnimatedValue();requestLayout();});
            press.start();
        }
        String glyph;
        int color;
        final int size;
        final Paint p=new Paint(Paint.ANTI_ALIAS_FLAG|Paint.SUBPIXEL_TEXT_FLAG);
        Icon(String glyph,String description,int color,int fill,int size,OnClickListener listener){
            super(MainActivity.this);this.glyph=glyph;this.color=color;this.size=size;
            if(!description.isEmpty())setContentDescription(description);
            if(listener!=null){
                setBackground(ripple(fill,24));setOnClickListener(listener);setFocusable(true);setClickable(true);
                setAccessibilityDelegate(new View.AccessibilityDelegate(){
                    @Override public void onInitializeAccessibilityNodeInfo(View host,android.view.accessibility.AccessibilityNodeInfo info){
                        super.onInitializeAccessibilityNodeInfo(host,info);info.setClassName("android.widget.Button");
                    }
                });
            }else if(fill!=Color.TRANSPARENT)setBackground(shape(fill,20));
            else setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        }
        @Override protected void onDraw(Canvas c){
            super.onDraw(c);
            String value=symbol(glyph);
            p.setTypeface((glyph.equals("queue")||glyph.equals("down")||glyph.equals("drag")||glyph.equals("sort")||glyph.equals("image")||glyph.equals("history")||glyph.equals("playlist")||glyph.equals("newList")||glyph.equals("edit")||glyph.equals("delete")||glyph.equals("done")||glyph.equals("chevron")||glyph.equals("download")||glyph.equals("lyrics")||glyph.equals("minus")||glyph.equals("locate"))?lyricSymbols:isFilled(glyph)?filledSymbols:outlineSymbols);p.setTextSize(dp(size));p.setColor(color);
            boolean caching=this==cacheButton&&audio.copying&&audio.index>=0&&audio.copyTrack==audio.queue.get(audio.index);
            if(caching||(this==play||this==miniPlay)&&"close".equals(glyph)){
                boolean animate=foreground&&motionEnabled();
                float cx=getWidth()/2f,cy=getHeight()/2f,r=dp(caching?15:20);
                float angle=animate?(SystemClock.uptimeMillis()%1000)*.36f:-90;
                p.setStyle(Paint.Style.STROKE);p.setStrokeWidth(dp(3));p.setStrokeCap(Paint.Cap.ROUND);
                c.drawArc(cx-r,cy-r,cx+r,cy+r,angle,252,false,p);
                p.setStyle(Paint.Style.FILL);p.setTextSize(dp(caching?16:22));
                if(animate&&isShown())postInvalidateOnAnimation();
            }
            p.setTextAlign(Paint.Align.CENTER);
            Paint.FontMetrics fm=p.getFontMetrics();
            c.drawText(value,getWidth()/2f,getHeight()/2f-(fm.ascent+fm.descent)/2,p);
        }
    }

    private String symbol(String name){
        switch(name){
            case "queue":return "\ue05f";
            case "down":return "\ue5cf";
            case "drag":return "\ue25d";
            case "sort":return "\ue164";
            case "image":return "\ue3f4";
            case "history":return "\ue889";
            case "playlist":return "\ue03d";
            case "newList":return "\ue03b";
            case "edit":return "\ue3c9";
            case "delete":return "\ue872";
            case "done":return "\ue9aa";
            case "chevron":return "\ue5cc";
            case "download":return "\ue2c4";
            case "lyrics":return "\uec0b";
            case "minus":return "\ue15b";
            case "locate":return "\ue55c";
            case "play":return "\ue037";
            case "pause":return "\ue034";
            case "previous":return "\ue045";
            case "next":return "\ue044";
            case "heart":case "heartFilled":return "\ue87d";
            case "add":return "\ue145";
            case "disc":return "\ue019";
            case "library":return "\ue030";
            case "settings":return "\ue8b8";
            case "note":return "\ue405";
            case "more":return "\ue5d4";
            case "shuffle":return "\ue043";
            case "repeat":return "\ue040";
            case "repeatOne":return "\ue041";
            case "close":return "\ue5cd";
            case "search":return "\ue8b6";
            case "back":return "\ue5c4";
            case "volume":return "\ue050";
            case "panel":return "\uf704";
            case "panelClose":return "\uf705";
            default:return "\ue405";
        }
    }

    private boolean isFilled(String glyph){
        return glyph.equals("play")||glyph.equals("pause")||glyph.equals("previous")||glyph.equals("next")||glyph.equals("heartFilled")||glyph.equals("note");
    }

    /** Same circle-to-cookie Fourier profile and 30 s rotation used in Linux Veyr. */
    private final class CookieArt extends View {
        final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG|Paint.FILTER_BITMAP_FLAG);
        final Path mask=new Path();
        final BitmapShader texture;
        final Matrix matrix=new Matrix();
        float maskSide;
        double maskMorph=-1;
        long last=0;
        double morph=0, spin=0;
        boolean playing;
        CookieArt(){
            super(MainActivity.this);setContentDescription(I18n.text("Обложка трека","Track cover"));
            texture=audio.artwork==null?null:new BitmapShader(audio.artwork,Shader.TileMode.CLAMP,Shader.TileMode.CLAMP);
        }
        void setPlaying(boolean value){if(playing!=value){playing=value;last=0;invalidate();}}
        @Override protected void onDraw(Canvas c){
            long now=SystemClock.uptimeMillis();
            double dt=last==0?0:Math.min(250,now-last);last=now;
            double target=playing?1:0;
            morph+=Math.copySign(Math.min(Math.abs(target-morph),dt/240),target-morph);
            boolean animations=motionEnabled();
            if(!animations)morph=target;
            if(playing&&animations)spin=(spin+dt*2*Math.PI/30000)%(2*Math.PI);
            float side=Math.min(getWidth(),getHeight()), cx=getWidth()/2f, cy=getHeight()/2f;
            // The profile is static between play/pause morphs. Rotate its canvas and
            // counter-rotate the shader so the photo itself stays upright.
            if(maskMorph!=morph||maskSide!=side){
                maskSide=side;maskMorph=morph;
                mask.rewind();
                for(int i=0;i<240;i++){
                    double a=-Math.PI+2*Math.PI*i/240;
                    double r=CookieProfile.radius(a,0,morph)*side;
                    float x=cx+(float)(Math.cos(a)*r),y=cy+(float)(Math.sin(a)*r);
                    if(i==0)mask.moveTo(x,y);else mask.lineTo(x,y);
                }
                mask.close();
            }
            float rotation=(float)Math.toDegrees(spin);
            c.save();c.rotate(rotation,cx,cy);
            if(texture!=null&&audio.artwork!=null){
                float scale=Math.max(side/audio.artwork.getWidth(),side/audio.artwork.getHeight());
                matrix.setScale(scale,scale);matrix.postTranslate(cx-audio.artwork.getWidth()*scale/2,cy-audio.artwork.getHeight()*scale/2);
                matrix.postRotate(-rotation,cx,cy);
                texture.setLocalMatrix(matrix);paint.setShader(texture);c.drawPath(mask,paint);paint.setShader(null);
                c.restore();
            }else{
                paint.setColor(tonal());c.drawPath(mask,paint);c.restore();
                paint.setColor(palette.accent);paint.setTypeface(filledSymbols);paint.setTextSize(side*.24f);
                paint.setTextAlign(Paint.Align.CENTER);Paint.FontMetrics fm=paint.getFontMetrics();
                c.drawText(symbol("note"),cx,cy-(fm.ascent+fm.descent)/2,paint);
            }
            if(foreground&&animations&&(playing||Math.abs(target-morph)>.001)&&isShown())postInvalidateOnAnimation();
        }
    }

    /** Native SeekBar semantics with Linux Veyr's resting rail, sinusoid and pill handle. */
    private final class WaveSeekBar extends SeekBar {
        final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
        final Path wave=new Path();
        int waveWidth,waveHeight;
        WaveSeekBar(){super(MainActivity.this);}
        @Override protected synchronized void onDraw(Canvas c){
            float left=getPaddingLeft(),right=getWidth()-getPaddingRight(),mid=getHeight()/2f;
            float x=left+(right-left)*getProgress()/Math.max(1,getMax());
            paint.setStyle(Paint.Style.STROKE);paint.setStrokeWidth(dp(4));paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setColor(mix(palette.surface,palette.accent,.28f));c.drawLine(Math.min(right,x+dp(7)),mid,right,mid,paint);
            paint.setColor(palette.accent);
            boolean animate=foreground && wavePlaying && motionEnabled();
            float period=dp(22);
            float shift=animate?(float)((SystemClock.uptimeMillis()*.0018)%(2*Math.PI)/(2*Math.PI)*period):0;
            if(animate&&isShown())postInvalidateOnAnimation();
            if(waveWidth!=getWidth()||waveHeight!=getHeight()){
                waveWidth=getWidth();waveHeight=getHeight();
                wave.rewind();wave.moveTo(left-period,mid);
                float amplitude=dp(1.8f),step=Math.max(1,dp(1));
                for(float p=left-period;p<=right+step;p+=step)
                    wave.lineTo(p,mid+(float)(amplitude*Math.sin((p-left)*2*Math.PI/period)));
            }
            if(x>left+dp(5)){
                c.save();c.clipRect(left,0,x-dp(5),getHeight());c.translate(shift,0);c.drawPath(wave,paint);c.restore();
            }
            paint.setStyle(Paint.Style.FILL);
            c.drawRoundRect(x-dp(2.5f),mid-dp(isPressed()?14:8),x+dp(2.5f),mid+dp(isPressed()?14:8),dp(2.5f),dp(2.5f),paint);
        }
    }
}
