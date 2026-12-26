package androidx.media3.datasource;

import java.io.*;
import java.util.*;
import android.net.Uri;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import androidx.media3.common.C;
public final class DefaultHttpDataSource implements DataSource{
 public static final AtomicInteger requests=new AtomicInteger();
 public static volatile CountDownLatch blocked,release;
 public static volatile int[] codes;
 public static void serve(int...statuses){ requests.set(0); codes=statuses; }
 private DataSpec spec;
 private final byte[] body="#EXTM3U\n#EXT-X-TARGETDURATION:10\n".getBytes();
 private int off;
 public long open(DataSpec s) throws IOException{
  spec=s;off=0;
  int i=requests.getAndIncrement();
  // Hold only speculative requests. The foreground load must still work.
  CountDownLatch gate=release;
  if(gate!=null && i<2){
    blocked.countDown();
    try {
      if(!gate.await(3,TimeUnit.SECONDS))throw new IOException("test timeout");
    } catch(InterruptedException cancelled) {throw new InterruptedIOException();}
  }
  int code=codes[Math.min(i,codes.length-1)];
  if(code<=0)throw new java.io.IOException("offline");
  if(code!=200)throw new HttpDataSource.InvalidResponseCodeException(code, "error",null,Collections.emptyMap(),s,new byte[0]);
  return body.length;
 }
 public int read(byte[] b,int p,int n){int len=Math.min(n,body.length-off);if(len==0)return C.RESULT_END_OF_INPUT; System.arraycopy(body,off,b,p,len);off+=len;return len;}
 public Uri getUri(){return spec==null?null:spec.uri;}
 public void addTransferListener(TransferListener t){}
 public void close(){}
 public static final class Factory implements DataSource.Factory {
 public Factory setConnectTimeoutMs(int n){return this;}
 public Factory setReadTimeoutMs(int n){return this;}
 public DataSource createDataSource(){return new DefaultHttpDataSource();}
 }
}
