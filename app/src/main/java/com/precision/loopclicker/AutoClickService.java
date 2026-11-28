package com.precision.loopclicker;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import java.io.*;
import java.util.ArrayDeque;
import java.util.Arrays;

public final class AutoClickService {
    public interface GestureCompletion { void onFinished(boolean success, boolean expired); }
    private static volatile AutoClickService instance;
    private final Context context;
    private final Handler main=new Handler(Looper.getMainLooper());
    private final ArrayDeque<Batch> batches=new ArrayDeque<>();
    private volatile boolean ready;
    private volatile String lastError="در حال راه‌اندازی موتور Root";
    private volatile int targetX=270,targetY=480;
    private volatile Process process;
    private volatile BufferedWriter writer;
    private volatile boolean stopping;
    private volatile boolean starting;
    private volatile boolean restartAfterStop;

    private static final class Batch {
        final GestureCompletion[] callbacks;
        final boolean[] delivered;
        Batch(GestureCompletion[] c){callbacks=Arrays.copyOf(c,c.length);delivered=new boolean[c.length];}
    }
    private AutoClickService(Context c){context=c.getApplicationContext();}
    public static synchronized void initialize(Context c){
        if(instance==null)instance=new AutoClickService(c);
        instance.start();
    }
    public static AutoClickService getInstance(){return instance;}
    public boolean isServiceReady(){return ready;}
    public boolean isGestureInProgress(){synchronized(batches){return !batches.isEmpty();}}
    public int getTargetX(){return targetX;}
    public int getTargetY(){return targetY;}
    public String getLastRequestError(){return lastError;}
    public void setTarget(int x,int y){targetX=Math.max(0,Math.min(539,x));targetY=Math.max(0,Math.min(959,y));}

    private synchronized void start(){
        if(stopping||ready||process!=null||starting){Log.i("PrecisionAutoClick","Engine start skipped: stopping="+stopping+" ready="+ready+" process="+(process!=null)+" starting="+starting);return;}
        starting=true;
        Thread t=new Thread(()->{
            Process p=null;
            try{
                File bin=new File(context.getFilesDir(),"touch_engine");
                try(InputStream in=context.getAssets().open("touch_engine");OutputStream out=new FileOutputStream(bin)){
                    byte[] data=new byte[8192];int n;while((n=in.read(data))!=-1)out.write(data,0,n);
                }
                if(!bin.isFile()||bin.length()==0)throw new IOException("Native asset missing or empty");
                String path=bin.getAbsolutePath();
                String destination="/data/local/tmp/precision_loop_touch";
                String command="if ! cp '"+path+"' "+destination+"; then echo ERROR copy_failed; exit 31; fi; "+
                        "if ! chmod 700 "+destination+"; then echo ERROR chmod_failed; exit 32; fi; "+
                        "echo ENGINE_EXECUTING; ls -lZ "+destination+"; exec "+destination;
                Log.i("PrecisionAutoClick","Starting root engine; asset="+path+" bytes="+bin.length());
                p=new ProcessBuilder("su","-c",command).redirectErrorStream(true).start();
                process=p;
                BufferedWriter w=new BufferedWriter(new OutputStreamWriter(p.getOutputStream()));
                writer=w;
                BufferedReader reader=new BufferedReader(new InputStreamReader(p.getInputStream()));
                String line;
                while((line=reader.readLine())!=null){
                    Log.i("PrecisionAutoClick","Engine: "+line);
                    if("READY".equals(line)){ready=true;lastError="";if(restartAfterStop){try{w.write("QUIT\n");w.flush();p.destroy();}catch(Exception ignored){}}continue;}
                    if(line.startsWith("ERROR ")){lastError=line.substring(6);continue;}
                    if(line.startsWith("RESULT ")){
                        String[] values=line.split(" ");
                        if(values.length>=3)deliver(parseInt(values[1],-1),"1".equals(values[2]),false);
                    }else if("DONE".equals(line))finishBatch();
                }
                int exit=p.waitFor();
                if(!stopping)lastError="موتور Native متوقف شد؛ exit="+exit;
                Log.e("PrecisionAutoClick","Root engine exited: "+exit+" error="+lastError);
            }catch(Exception e){
                if(!stopping)lastError="راه‌اندازی موتور Root/uinput ناموفق: "+e;
                Log.e("PrecisionAutoClick","Root engine startup failed",e);
            }finally{
                ready=false;failAll();
                synchronized(AutoClickService.this){
                    if(process==p){process=null;writer=null;}
                    starting=false;
                    boolean restart=restartAfterStop&&!stopping;
                    restartAfterStop=false;
                    if(restart)start();
                }
            }
        },"RootTouchEngine");
        t.setDaemon(true);t.start();
    }
    private int parseInt(String s,int fallback){try{return Integer.parseInt(s);}catch(Exception e){return fallback;}}
    public boolean performClickBatchAtTargets(long[] targets,long cycleStart,long deadline,long hold,GestureCompletion[] callbacks){
        if(!ready||targets==null||callbacks==null||targets.length==0||targets.length!=callbacks.length||hold<=0||deadline<=cycleStart){
            lastError="موتور آماده نیست یا پارامترهای دسته کلیک نامعتبرند";return false;
        }
        long gap=targets.length>1?targets[1]-targets[0]:0;
        if(gap<0){lastError="ترتیب زمان کلیک نامعتبر است";return false;}
        for(int i=0;i<targets.length;i++){
            long expected;
            try{expected=Math.addExact(targets[0],Math.multiplyExact((long)i,gap));}
            catch(ArithmeticException e){lastError="سرریز زمان‌بندی";return false;}
            if(targets[i]!=expected||targets[i]<cycleStart||targets[i]>=deadline||hold>deadline-targets[i]||callbacks[i]==null){
                lastError="زمان کلیک یا مدت لمس خارج از مهلت چرخه است";return false;
            }
            if(i>0&&gap<hold){lastError="فاصله کلیک‌ها از مدت لمس کوتاه‌تر است؛ هم‌پوشانی لمس ممکن نیست";return false;}
        }
        Batch batch=new Batch(callbacks);
        synchronized(batches){
            try{
                BufferedWriter w=writer;
                if(!ready||w==null||process==null||!process.isAlive())return false;
                w.write("RUN "+targets[0]+" "+deadline+" "+targets.length+" "+gap+" "+hold+" "+targetX+" "+targetY+"\n");
                w.flush();
                batches.addLast(batch);
                lastError="";
                return true;
            }catch(IOException e){lastError="ارسال فرمان به موتور Native ناموفق بود";return false;}
        }
    }
    private void deliver(int index,boolean success,boolean expired){
        GestureCompletion callback=null;
        synchronized(batches){
            Batch b=batches.peekFirst();
            if(b==null||index<0||index>=b.callbacks.length||b.delivered[index])return;
            b.delivered[index]=true;callback=b.callbacks[index];
        }
        final GestureCompletion c=callback;
        if(c!=null)main.post(()->{try{c.onFinished(success,expired);}catch(Exception ignored){}});
    }
    private void finishBatch(){
        Batch b;
        synchronized(batches){b=batches.pollFirst();}
        if(b==null)return;
        for(int i=0;i<b.callbacks.length;i++)if(!b.delivered[i]){
            final GestureCompletion c=b.callbacks[i];
            if(c!=null)main.post(()->{try{c.onFinished(false,true);}catch(Exception ignored){}});
        }
    }
    private void failAll(){
        ArrayDeque<Batch> pending=new ArrayDeque<>();
        synchronized(batches){while(!batches.isEmpty())pending.add(batches.removeFirst());}
        for(Batch b:pending)for(int i=0;i<b.callbacks.length;i++)if(!b.delivered[i]){
            final GestureCompletion c=b.callbacks[i];
            if(c!=null)main.post(()->{try{c.onFinished(false,true);}catch(Exception ignored){}});
        }
    }
    public void cancelPendingScheduledClick(){
        synchronized(this){
            ready=false;
            restartAfterStop=true;
            Process p=process;
            try{if(writer!=null){writer.write("QUIT\n");writer.flush();}}catch(Exception ignored){}
            try{if(p!=null)p.destroy();}catch(Exception ignored){}
            failAll();
            if(p==null&&!starting){restartAfterStop=false;start();}
        }
    }
    public synchronized void shutdown(){
        stopping=true;ready=false;
        try{if(writer!=null){writer.write("QUIT\n");writer.flush();}}catch(Exception ignored){}
        try{if(process!=null)process.destroy();}catch(Exception ignored){}
        writer=null;process=null;failAll();
        if(instance==this)instance=null;
    }
}