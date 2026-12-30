package tessych.veyr.mobile;

import android.media.*;
import java.io.*;
import java.nio.ByteBuffer;
import java.security.MessageDigest;
import java.util.Arrays;

/** SoundCloud HLS stores a separate sidx for each segment. Android reports only the first. */
final class OfflineAudio {
    private static boolean fragmented(File file)throws IOException{
        try(RandomAccessFile in=new RandomAccessFile(file,"r")){
            int fragments=0;
            for(int i=0;i<64 && in.getFilePointer()+8<=in.length();i++){
                long start=in.getFilePointer();
                int size=in.readInt(),type=in.readInt();
                if(size<8||size>in.length()-start)return false;
                if(type==0x6d6f6f66 && ++fragments==2)return true;
                in.seek(start+size);
            }
            return false;
        }
    }

    private static final class Samples {
        int count;
        long last=-1;
        final MessageDigest hash;
        Samples()throws Exception{hash=MessageDigest.getInstance("SHA-256");}
        void read(MediaExtractor in,MediaMuxer out)throws IOException{
            ByteBuffer buf=ByteBuffer.allocateDirect(65536);
            MediaCodec.BufferInfo info=new MediaCodec.BufferInfo();
            in.selectTrack(0);
            do{
                if(Thread.currentThread().isInterrupted())throw new InterruptedIOException();
                buf.clear();
                int n=in.readSampleData(buf,0);
                long time=in.getSampleTime();
                if(n<=0||n>buf.capacity()||time<=last||++count>2000000)
                    throw new IOException("Invalid AAC sample");
                last=time;
                buf.position(0);buf.limit(n);
                hash.update(buf.duplicate());
                info.set(0,n,time,MediaCodec.BUFFER_FLAG_KEY_FRAME);
                if(out!=null)out.writeSampleData(0,buf,info);
            }while(in.advance());
        }
    }

    static synchronized long normalize(File file)throws Exception{
        if(!fragmented(file))return 0;
        File tmp=File.createTempFile("veyr-aac-",".m4a",file.getParentFile());
        MediaExtractor in=new MediaExtractor();
        try{
            in.setDataSource(file.getPath());
            MediaFormat format=in.getTrackFormat(0);
            if(in.getTrackCount()!=1||!"audio/mp4a-latm".equals(format.getString(MediaFormat.KEY_MIME)))
                return 0;
            Samples original=new Samples(),result=new Samples();
            MediaMuxer mux=new MediaMuxer(tmp.getPath(),MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
            try{
                mux.addTrack(format);
                mux.start();
                original.read(in,mux);
                mux.stop();
            }finally{mux.release();}
            MediaExtractor check=new MediaExtractor();
            long duration;
            try{
                check.setDataSource(tmp.getPath());
                duration=check.getTrackFormat(0).getLong(MediaFormat.KEY_DURATION);
                result.read(check,null);
            }finally{check.release();}
            if(original.count!=result.count||Math.abs(original.last-result.last)>50000
                    ||Math.abs(duration-original.last)>100000
                    ||!Arrays.equals(original.hash.digest(),result.hash.digest()))
                throw new IOException("AAC verification failed");
            if(!file.isFile()||!tmp.renameTo(file))throw new IOException("Cache replacement failed");
            android.util.Log.i("Veyr","Verified AAC samples="+result.count+" durationMs="+duration/1000);
            return duration/1000;
        }finally{in.release();tmp.delete();}
    }
}
