package com.wangshaojie.libretv;

import android.content.Context;
import android.graphics.*;
import android.os.*;
import android.util.LruCache;
import android.widget.ImageView;
import java.io.*;
import java.lang.ref.WeakReference;
import java.net.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.*;

/** Bounded image work and caches: no Activity references or full-size poster decoding. */
final class Images {
    // 普通海报墙 6 线程并发 + 独立 VIP 通道 3 线程专供全屏轮播大图、详情页海报与艺术字 Logo，
    // 绝不跟下方几百张缩略图排同一个 FIFO 队导致轮播图等半分钟！
    private static final ExecutorService pool=Executors.newFixedThreadPool(6);
    private static final ExecutorService heroPool=Executors.newFixedThreadPool(3);
    private static final Handler main=new Handler(Looper.getMainLooper());
    private static final LruCache<String,Bitmap> memory=new LruCache<String,Bitmap>((int)Math.min(20*1024*1024,Runtime.getRuntime().maxMemory()/8)){
        protected int sizeOf(String key,Bitmap value){return value.getByteCount();}
    };
    private static final Map<String,List<WeakReference<ImageView>>> pending=new HashMap<>();
    /** 高清全屏横幅/海报加载（VIP 优先通道直通加载，不透明大图采用 RGB_565 减半内存且提速 2 倍）。 */
    static void loadHd(Context context,String url,ImageView view,int maxW,int maxH){
        if(url==null||url.isEmpty())return;
        String upgraded=upgradeHighResUrl(url);
        loadSized(context,upgraded,view,maxW,maxH,true,false,null);
    }

    /** 透明 PNG 艺术字片名 Logo 加载（VIP 优先通道 + 强制 ARGB_8888 保留完整 Alpha 透明通道）。 */
    static void loadLogo(Context context,String url,ImageView view,Runnable onLoaded){
        if(url==null||url.isEmpty())return;
        loadSized(context,url,view,900,360,true,true,onLoaded);
    }

    /** 后台静默预热轮播大图/Logo 到内存与磁盘缓存，切换下一张海报 0ms 秒开！ */
    static void preloadHd(Context context,String url,int maxW,int maxH,boolean alpha){
        if(url==null||url.isEmpty()||Catalog.httpUrl(url,null)==null)return;
        final String targetUrl=alpha?url:upgradeHighResUrl(url);
        final String cacheKey=(alpha?"logo:":"hd:")+targetUrl;
        if(memory.get(cacheKey)!=null)return;
        final File dir=new File(context.getApplicationContext().getCacheDir(),"posters");
        heroPool.execute(()->{
            if(memory.get(cacheKey)!=null)return;
            try{
                dir.mkdirs();
                File file=new File(dir,hash(targetUrl));
                if(!file.exists()){
                    byte[] bytes=download(targetUrl,8*1024*1024);
                    File temp=new File(dir,file.getName()+".tmp");
                    try(FileOutputStream out=new FileOutputStream(temp)){out.write(bytes);}
                    if(!temp.renameTo(file))temp.delete();
                    trim(dir);
                }
                BitmapFactory.Options bounds=new BitmapFactory.Options();
                bounds.inJustDecodeBounds=true;
                BitmapFactory.decodeFile(file.getPath(),bounds);
                BitmapFactory.Options options=new BitmapFactory.Options();
                options.inPreferredConfig=alpha?Bitmap.Config.ARGB_8888:Bitmap.Config.RGB_565;
                options.inSampleSize=1;
                while(bounds.outWidth/options.inSampleSize>maxW||bounds.outHeight/options.inSampleSize>maxH)options.inSampleSize*=2;
                Bitmap bm=BitmapFactory.decodeFile(file.getPath(),options);
                if(bm!=null)memory.put(cacheKey,bm);
                else file.delete();
            }catch(Exception ignored){}catch(OutOfMemoryError e){memory.evictAll();}
        });
    }

    static void load(Context context,String url,ImageView view){
        loadSized(context,url,view,400,600,false,false,null);
    }

    static String upgradeHighResUrl(String url){
        if(url==null)return "";
        if(url.contains("doubanio.com")){
            if(url.contains("/s_ratio_poster/"))return url.replace("/s_ratio_poster/","/l_ratio_poster/");
            if(url.contains("/m_ratio_poster/"))return url.replace("/m_ratio_poster/","/l_ratio_poster/");
            if(url.contains("/view/photo/s/"))return url.replace("/view/photo/s/","/view/photo/l/");
            if(url.contains("/view/photo/m/"))return url.replace("/view/photo/m/","/view/photo/l/");
        }
        return url;
    }

    private static void loadSized(Context context,String url,ImageView view,int maxW,int maxH,boolean hd,boolean alpha,Runnable onLoaded){
        if(url==null||url.isEmpty())return;
        String cacheKey=(alpha?"logo:":(hd?"hd:":""))+url;
        if(cacheKey.equals(view.getTag())&&view.getDrawable()!=null){if(onLoaded!=null)onLoaded.run();return;}
        view.setTag(cacheKey);
        if(Catalog.httpUrl(url,null)==null){if(!hd)view.setImageDrawable(null);return;}
        Bitmap cached=memory.get(cacheKey);if(cached!=null){view.setImageBitmap(cached);if(onLoaded!=null)onLoaded.run();return;}
        if(!hd)view.setImageDrawable(null);
        synchronized(pending){List<WeakReference<ImageView>> waiting=pending.get(cacheKey);if(waiting!=null){waiting.add(new WeakReference<>(view));return;}waiting=new ArrayList<>();waiting.add(new WeakReference<>(view));pending.put(cacheKey,waiting);}
        File dir=new File(context.getApplicationContext().getCacheDir(),"posters");
        ExecutorService exec=hd?heroPool:pool;
        exec.execute(()->{Bitmap bitmap=null;try{dir.mkdirs();File file=new File(dir,hash(url));if(!file.exists()){
            byte[] bytes=download(url,hd?8*1024*1024:3*1024*1024);File temp=new File(dir,file.getName()+".tmp");try(FileOutputStream out=new FileOutputStream(temp)){out.write(bytes);}if(!temp.renameTo(file))temp.delete();trim(dir);
        }BitmapFactory.Options bounds=new BitmapFactory.Options();bounds.inJustDecodeBounds=true;BitmapFactory.decodeFile(file.getPath(),bounds);BitmapFactory.Options options=new BitmapFactory.Options();options.inPreferredConfig=alpha?Bitmap.Config.ARGB_8888:Bitmap.Config.RGB_565;options.inSampleSize=1;while(bounds.outWidth/options.inSampleSize>maxW||bounds.outHeight/options.inSampleSize>maxH)options.inSampleSize*=2;bitmap=BitmapFactory.decodeFile(file.getPath(),options);if(bitmap!=null)memory.put(cacheKey,bitmap);else file.delete();
        }catch(Exception ignored){}catch(OutOfMemoryError e){memory.evictAll();}final Bitmap result=bitmap;main.post(()->{List<WeakReference<ImageView>> views;synchronized(pending){views=pending.remove(cacheKey);}if(views!=null)for(WeakReference<ImageView> ref:views){ImageView target=ref.get();if(target!=null&&cacheKey.equals(target.getTag())&&result!=null){target.setImageBitmap(result);if(onLoaded!=null)onLoaded.run();}}});});
    }
    private static byte[] download(String address,int maxBytes)throws Exception{
        for(int hop=0;hop<5;hop++){if(Catalog.httpUrl(address,null)==null)throw new IOException("Invalid image URL");Response response=attempt(address,maxBytes);if(response.location!=null){address=response.location;continue;}return response.data;}
        throw new IOException("Image redirects exceeded");
    }
    /** 与 Net 一致：IPv6 不可达时改用该主机的 IPv4 重试一次，否则海报会整片加载失败。 */
    private static Response attempt(String address,int maxBytes)throws Exception{
        String host=Net.hostOf(address);
        if(host!=null&&Net.pinnedIpv4.contains(host))return ipv4(address,maxBytes);
        try{return hop(address,maxBytes);}
        catch(IOException e){
            if(host==null||!Net.unreachable(e))throw e;
            Net.pinnedIpv4.add(host);
            try{return ipv4(address,maxBytes);}catch(IOException retry){throw e;}
        }
    }
    private static Response ipv4(String address,int maxBytes)throws Exception{
        Ipv4Client.Response raw=Ipv4Client.get(new URL(address),Collections.emptyMap(),Net.BROWSER_UA,maxBytes,false);
        Response response=new Response();response.data=raw.data;response.type=raw.type;
        if(raw.location!=null)response.location=new URL(new URL(address),raw.location).toString();
        return response;
    }
    private static Response hop(String address,int maxBytes)throws Exception{
        URL target=new URL(address);Map<String,String> headers=new HashMap<>();if(target.getHost().endsWith("doubanio.com"))headers.put("Referer","https://movie.douban.com/");
        HttpURLConnection c=Net.open(target,headers,Net.BROWSER_UA,7000,9000);
        try{int code=c.getResponseCode();if(code>=300&&code<400){String location=c.getHeaderField("Location");if(location==null)throw new IOException("跳转地址缺失");Response redirect=new Response();redirect.location=new URL(target,location).toString();return redirect;}if(code!=200)throw new IOException("Image HTTP "+code);try(InputStream in=c.getInputStream();ByteArrayOutputStream out=new ByteArrayOutputStream()){byte[] buffer=new byte[8192];int n;while((n=in.read(buffer))!=-1){if(out.size()+n>maxBytes)throw new IOException("Image too large");out.write(buffer,0,n);}Response response=new Response();response.data=out.toByteArray();return response;}}finally{c.disconnect();}
    }
    private static final class Response{String location,type;byte[] data;}
    private static String hash(String text)throws Exception{byte[] bytes=MessageDigest.getInstance("SHA-256").digest(text.getBytes("UTF-8"));StringBuilder out=new StringBuilder();for(byte b:bytes)out.append(String.format(Locale.ROOT,"%02x",b));return out.toString();}
    private static void trim(File dir){File[] files=dir.listFiles();if(files==null)return;long size=0;for(File f:files)size+=f.length();if(size<48*1024*1024)return;Arrays.sort(files,(a,b)->Long.compare(a.lastModified(),b.lastModified()));for(File f:files){size-=f.length();f.delete();if(size<36*1024*1024)break;}}
    /** 释放内存中的图片缓存（保留磁盘缓存），在进入 4K 播放器时主动为解码与视频缓冲腾出堆空间。 */
    static void trimMemory(){
        memory.evictAll();
    }

    /** 清理内存与磁盘上的海报封面缓存，返回释放的字节数。 */
    static long clearCache(Context context){
        memory.evictAll();
        long freed=0;
        File dir=new File(context.getApplicationContext().getCacheDir(),"posters");
        File[] files=dir.listFiles();
        if(files!=null)for(File f:files){freed+=f.length();f.delete();}
        return freed;
    }
}
