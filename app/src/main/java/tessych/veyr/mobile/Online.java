package tessych.veyr.mobile;

import android.content.Context;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import org.json.*;
import java.io.*;
import java.util.*;
import java.util.zip.*;
import java.net.*;
import tessych.veyr.mobile.PlaybackService.Track;

/** Runs a pinned yt-dlp zipapp with the APK's native Python and QuickJS. */
final class Online {
    private static synchronized File runtime(Context context) throws IOException {
        File base = context.getNoBackupFilesDir();
        File root = new File(base, "python-0181-20261212-" + android.os.Build.CPU_ABI);
        File script = new File(root, "yt-dlp");
        File ready = new File(root, ".elf-links-v1");
        if (script.isFile() && ready.isFile()) return root;
        Properties aliases = new Properties();
        try (InputStream in = context.getAssets().open("python-links.properties")) {
            aliases.load(in);
        }
        // Earlier installs already contain the actual ELF targets and yt-dlp.
        if (!script.isFile()) unpackPython(context, root, aliases);
        File lib = new File(root, "usr/lib");
        for (String name : aliases.stringPropertyNames()) {
            File target = new File(lib, aliases.getProperty(name));
            File alias = new File(lib, name);
            if (!target.isFile()) throw new IOException("Missing library " + name);
            // Atomically replace the text files written by 0.3.0. Link targets are
            // checked and flattened at build time. Some filesystems disallow links.
            File temp = new File(lib, name + ".tmp");
            if (temp.exists() && !temp.delete()) throw new IOException("Temporary library");
            try {
                android.system.Os.link(target.getPath(),temp.getPath());
            } catch (android.system.ErrnoException e) {
                try (InputStream in = new FileInputStream(target);
                     OutputStream out = new FileOutputStream(temp)) {
                    copy(in,out,64000000);
                }
            }
            if (!temp.renameTo(alias)) throw new IOException("Library installation failed");
        }
        if (!ready.createNewFile() && !ready.isFile()) throw new IOException("Runtime marker");
        return root;
    }

    private static void unpackPython(Context context, File root, Properties aliases) throws IOException {
        File script = new File(root, "yt-dlp");
        File archive = new File(context.getApplicationInfo().nativeLibraryDir, "libpython.zip.so");
        try (ZipInputStream zip = new ZipInputStream(new FileInputStream(archive))) {
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                if (entry.isDirectory()) continue;
                if (entry.getName().startsWith("usr/lib/") &&
                        aliases.containsKey(entry.getName().substring(8))) continue;
                File file = new File(root, entry.getName());
                if (!file.getCanonicalPath().startsWith(root.getCanonicalPath()+"/")) throw new IOException();
                file.getParentFile().mkdirs();
                try (OutputStream out = new FileOutputStream(file)) { copy(zip, out, 64000000); }
            }
        }
        File tmp = new File(root, "script.tmp");
        try (InputStream in = context.getAssets().open("yt-dlp"); OutputStream out = new FileOutputStream(tmp)) {
            copy(in, out, 16000000);
        }
        if (!tmp.renameTo(script)) throw new IOException();
    }

    private static void copy(InputStream in, OutputStream out, int limit) throws IOException {
        byte[] buffer = new byte[16384];
        int n;
        while ((n = in.read(buffer)) != -1) {
            if ((limit -= n) < 0) throw new IOException();
            out.write(buffer, 0, n);
        }
    }

    private volatile Process running;
    private volatile boolean cancelled;
    void cancel() {
        cancelled = true;
        Process p = running;
        if (p != null) p.destroy();
    }

    private String run(Context c, String... args) throws IOException {
        return execute(c,false,args);
    }

    private String execute(Context c, boolean javascript, String... args) throws IOException {
        if(cancelled)throw new InterruptedIOException();
        File root;
        try { root = runtime(c); }
        catch (IOException | SecurityException e) {
            throw new OnlineError(I18n.text("Не удалось подготовить библиотеки yt-dlp. Проверь свободное место.","Couldn’t prepare yt-dlp. Check available storage."),e);
        }
        String bin = c.getApplicationInfo().nativeLibraryDir;
        List<String> cmd = new ArrayList<>(Arrays.asList(bin+"/libpython.so", "-X", "utf8",
                ExtractorFiles.entryPoint(root).getPath(), "--ignore-config", "--cache-dir", new File(c.getCacheDir(),"yt-dlp").getPath(),
                "--no-warnings",
                "--socket-timeout", "10", "--retries", "1", "--extractor-retries", "1",
                "--no-js-runtimes"));
        if (javascript) Collections.addAll(cmd,"--js-runtimes","quickjs:"+bin+"/libqjs.so");
        if(args.length==2 && args[0].equals("search-sets")){
            ByteArrayOutputStream script=new ByteArrayOutputStream();
            try(InputStream in=c.getAssets().open("search_sets.py")){copy(in,script,65536);}
            cmd.subList(3,cmd.size()).clear();
            Collections.addAll(cmd,"-c",script.toString("UTF-8"),ExtractorFiles.entryPoint(root).getPath(),
                    new File(c.getCacheDir(),"yt-dlp").getPath(),args[1]);
        }else Collections.addAll(cmd, args);
        ProcessBuilder pb = new ProcessBuilder(cmd).directory(root).redirectErrorStream(true);
        Map<String,String> env = pb.environment();
        env.put("HOME", root.toString());
        env.put("PYTHONHOME", root+"/usr");
        env.put("LD_LIBRARY_PATH", root+"/usr/lib");
        env.put("SSL_CERT_FILE", root+"/usr/etc/tls/cert.pem");
        env.put("TMPDIR", c.getCacheDir().toString());
        if (cancelled) throw new IOException();
        Process p;
        try { p = running = pb.start(); }
        catch (IOException | SecurityException e) {
            throw new OnlineError(I18n.text("Android не смог запустить yt-dlp.","Android couldn’t start yt-dlp."),e);
        }
        Handler timer = new Handler(Looper.getMainLooper());
        java.util.concurrent.atomic.AtomicBoolean expired = new java.util.concurrent.atomic.AtomicBoolean();
        Runnable timeout = ()->{ expired.set(true); p.destroy(); };
        // Extracting a stream may run QuickJS on the first request for a player version.
        timer.postDelayed(timeout, javascript ? 240000L : 90000L);
        try (InputStream in = p.getInputStream()) {
            if (cancelled) throw new IOException();
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            copy(in, out, 12000000);
            int code = p.waitFor();
            String output = out.toString("UTF-8").trim();
            if (cancelled) throw new InterruptedIOException();
            if (code!=0) throw OnlineError.fromOutput(output,code);
            return output;
        } catch (IOException e) {
            if (expired.get()) throw new OnlineError(I18n.text("Время ожидания ответа истекло.","The request timed out."),e);
            throw e;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException(e);
        } finally {
            timer.removeCallbacks(timeout);
            running = null;
            p.destroy();
        }
    }

    static boolean supported(Uri u) {
        String host = u.getHost();
        return "https".equals(u.getScheme()) && host != null &&
                (host.equals("youtube.com") || host.endsWith(".youtube.com") ||
                 host.equals("soundcloud.com") || host.endsWith(".soundcloud.com"));
    }

    boolean download(Context c,Uri uri,File temp)throws IOException{
        if(!supported(uri))throw new IOException("Unsupported source");
        execute(c,!youtubeCover(uri).isEmpty(),"--no-playlist","--quiet","--no-progress",
                "--no-part","--no-continue","--force-overwrites","--abort-on-unavailable-fragments",
                "--fixup","never","--downloader","m3u8:native","-f","ba[ext=m4a]/ba[ext=mp3]/ba",
                "-o",temp.getAbsolutePath(),"--",uri.toString());
        return temp.isFile()&&temp.length()>0;
    }

    static boolean playlist(String query){
        Uri u=Uri.parse(query);
        return supported(u)&&(u.getHost().endsWith("youtube.com")?
                u.getQueryParameter("list")!=null:u.getPath()!=null&&u.getPath().contains("/sets/"));
    }

    List<Track> searchLists(Context c,String term,boolean youtube)throws Exception{
        String output=youtube?run(c,"--flat-playlist","--playlist-end","12","--dump-json","--",
                "https://www.youtube.com/results?search_query="+Uri.encode(term)+"&sp=EgIQAw%3D%3D")
                :run(c,"search-sets",term);
        Map<String,Track> hits=new LinkedHashMap<>();
        for(String line:output.split("\n")){
            if(!line.startsWith("{"))continue;
            JSONObject item=new JSONObject(line);
            String url=item.optString("url","");
            if(!playlist(url))url=item.optString("webpage_url","");
            if(!playlist(url))continue;
            Track list=new Track(Uri.parse(url),item.optString("title",term));
            list.album=youtube?"YouTube":"SoundCloud";
            list.artist=item.isNull("uploader")?"":item.optString("uploader");
            hits.put(url,list);
        }
        return new ArrayList<>(hits.values());
    }

    List<Track> search(Context c, String query, boolean youtube) throws Exception {
        boolean collection=playlist(query);
        if(collection)youtube=Uri.parse(query).getHost().endsWith("youtube.com");
        String output=collection?run(c,"--flat-playlist","--yes-playlist","--playlist-end",
                String.valueOf(PlaybackService.MAX_TRACKS),"--dump-json","--",query):
                run(c,"--flat-playlist","--dump-json","--",(youtube?"ytsearch12:":"scsearch12:")+query);
        List<Track> tracks = new ArrayList<>();
        for (String line : output.split("\\n")) {
            if (!line.startsWith("{")) continue;
            JSONObject j = new JSONObject(line);
            String url = j.optString("webpage_url", "");
            if (!supported(Uri.parse(url))) url = j.optString("url","");
            if(!youtube && url.startsWith("https://api.soundcloud.com/") && j.optString("permalink_url").startsWith("https://soundcloud.com/"))
                url=j.getString("permalink_url");
            if (youtube && j.optString("id").matches("[a-zA-Z0-9_-]{11}"))
                url = "https://www.youtube.com/watch?v="+j.getString("id");
            Uri uri = Uri.parse(url);
            if (!supported(uri)) continue;
            Track t = new Track(uri, j.optString("title",query));
            t.artist = j.isNull("uploader") ? "" : j.optString("uploader");
            t.album = youtube ? "YouTube" : "SoundCloud";
            if (!youtube) {
                String image=j.optString("thumbnail","");
                JSONArray images=j.optJSONArray("thumbnails");
                if(image.isEmpty() && images!=null && images.length()>0)
                    image=images.getJSONObject(images.length()-1).optString("url","");
                if(image.startsWith("https://")) t.preview=image;
            }
            t.duration = (long)(1000*j.optDouble("duration",0));
            t.persisted = true;
            tracks.add(t);
        }
        if (tracks.isEmpty() && !output.isEmpty()) throw new JSONException("No valid entries");
        return tracks;
    }

    static final class Stream {
        final String url, thumbnail;
        final Map<String,String> headers = new HashMap<>();
        final long created = android.os.SystemClock.elapsedRealtime();
        final boolean javascript, progressive, fragments;
        long warmedAt=-30000L;

        void connect(){
            HttpURLConnection conn=null;
            try{
                conn=(HttpURLConnection)new URL(url).openConnection();
                conn.setRequestMethod("HEAD");
                conn.setConnectTimeout(4500);
                conn.setReadTimeout(4500);
                conn.setUseCaches(false);
                for(Map.Entry<String,String> h:headers.entrySet())
                    conn.setRequestProperty(h.getKey(),h.getValue());
                conn.setRequestProperty("Accept-Encoding","identity");
                conn.getResponseCode();
                try(InputStream body=conn.getInputStream()){ /* Release to the connection pool. */ }
            }catch(IOException ignored){
                if(conn!=null)conn.disconnect();
            }
        }
        Stream(JSONObject j, boolean javascript) throws Exception {
            this.javascript=javascript;
            url = j.getString("url");
            if (!url.startsWith("https://")) throw new IOException();
            thumbnail = j.optString("thumbnail");
            String ext=j.optString("ext");
            fragments="m4a".equals(ext) && j.optString("protocol").startsWith("m3u8")
                    && !j.optBoolean("is_live");
            progressive="https".equals(j.optString("protocol")) &&
                    ("m4a".equals(ext) || "mp3".equals(ext)) && !j.optBoolean("is_live");
            JSONObject h = j.optJSONObject("http_headers");
            if (h != null) for (String key : Arrays.asList("User-Agent","Referer","Origin","Accept","Accept-Language"))
                if (h.has(key)) headers.put(key,h.getString(key));
        }
    }

    static String youtubeCover(Uri uri) {
        if (!supported(uri) || !uri.getHost().endsWith("youtube.com")) return "";
        String id=uri.getQueryParameter("v");
        return id!=null && id.matches("[a-zA-Z0-9_-]{11}") ?
                "https://i.ytimg.com/vi/"+id+"/hqdefault.jpg" : "";
    }

    Stream resolve(Context c, Uri uri) throws Exception {
        return resolve(c,uri,false);
    }

    Stream resolve(Context c, Uri uri, boolean javascript) throws Exception {
        if (!supported(uri)) throw new IOException();
        String[] args={"--no-playlist", "-f",
                "ba[ext=m4a][protocol=https]/ba[protocol=https]/b[protocol=https]/ba[protocol^=m3u8]",
                "--print", "%(.{url,http_headers,thumbnail,protocol,ext,is_live})j", "--", uri.toString()};
        try {
            return new Stream(new JSONObject(execute(c,javascript,args)),javascript);
        } catch (OnlineError e) {
            if (cancelled || javascript || !e.retryWithJs || youtubeCover(uri).isEmpty()) throw e;
            return resolve(c,uri,true);
        }
    }

    static byte[] cover(String url) throws IOException {
        if (!url.startsWith("https://")) return null;
        HttpURLConnection conn = (HttpURLConnection)new URL(url).openConnection();
        conn.setConnectTimeout(6000);
        conn.setReadTimeout(6000);
        try (InputStream in = conn.getInputStream()) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            copy(in,out,4000000);
            return out.toByteArray();
        } finally { conn.disconnect(); }
    }
}
