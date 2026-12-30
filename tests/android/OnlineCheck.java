package tessych.veyr.mobile.check;

import android.app.Instrumentation;
import android.content.Context;
import android.net.Uri;
import android.os.Bundle;
import java.io.*;
import java.lang.reflect.*;
import java.util.List;

/** Exercises the installed APK including native binaries. Never downloads audio. */
public final class OnlineCheck extends Instrumentation {
    @Override public void onCreate(Bundle args) { super.onCreate(args); start(); }

    private void report(String text) {
        Bundle status = new Bundle();
        status.putString("stream",text+"\n");
        sendStatus(1,status);
    }

    private static Method method(Class<?> cls,String name,Class<?>... types) throws Exception {
        Method m=cls.getDeclaredMethod(name,types);
        m.setAccessible(true);
        return m;
    }

    @Override public void onStart() {
        int failures=0;
        Context c=getTargetContext();
        try {
            Class<?> cls=c.getClassLoader().loadClass("tessych.veyr.mobile.Online");
            Constructor<?> ctor=cls.getDeclaredConstructor();
            ctor.setAccessible(true);
            File root=(File)method(cls,"runtime",Context.class).invoke(null,c);
            try (DataInputStream in=new DataInputStream(new FileInputStream(new File(root,"usr/lib/libz.so.1")))){
                if(in.readInt()!=0x7f454c46)throw new IOException("Missing zlib ELF");
            }
            String version=(String)method(cls,"run",Context.class,String[].class)
                    .invoke(ctor.newInstance(),c,new String[]{"--version"});
            if(!version.matches("[0-9.]+"))throw new IOException("Unexpected version");
            report("PASS zlib and yt-dlp "+version);
            for(boolean youtube:new boolean[]{true,false}){
                String source=youtube?"YouTube":"SoundCloud";
                try {
                    Object job=ctor.newInstance();
                    List<?> lists=(List<?>)method(cls,"searchLists",Context.class,String.class,boolean.class)
                            .invoke(job,c,"piano",youtube);
                    if(lists.isEmpty())throw new IOException("No playlists");
                    report("PASS "+source+" playlists "+lists.size());
                    List<?> hits=(List<?>)method(cls,"search",Context.class,String.class,boolean.class)
                            .invoke(job,c,"public domain classical",youtube);
                    if(hits.isEmpty())throw new IOException("No results");
                    report("PASS "+source+" search "+hits.size());
                    Object track=hits.get(0);
                    Field uri=track.getClass().getDeclaredField("uri");
                    uri.setAccessible(true);
                    method(cls,"resolve",Context.class,Uri.class).invoke(job,c,uri.get(track));
                    report("PASS "+source+" stream metadata");
                }catch(Exception e){
                    failures++;
                    report("FAIL "+source+" "+(e.getCause()==null?e:e.getCause()));
                }
            }
        }catch(Exception e){
            failures++;
            report("FAIL "+(e.getCause()==null?e:e.getCause()));
        }
        finish(failures==0?-1:0,new Bundle());
    }
}
