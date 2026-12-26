package cn.jiankan.livetv;

import java.util.*;
import java.io.*;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import android.net.Uri;
import androidx.media3.common.C;
import androidx.media3.common.PlaybackException;
import androidx.media3.datasource.*;
import androidx.media3.exoplayer.source.*;
import androidx.media3.exoplayer.upstream.*;
/** The parser and load policy are from Media3. No actual HTTP or TV required. */
public class OpeningPlaylistTest{
 static final String channel="https://example.invalid/live.m3u8";
 static final Uri uri=Uri.parse(channel);
 static final DefaultLoadErrorHandlingPolicy baseline=new DefaultLoadErrorHandlingPolicy();
 static int pass;
 static void require(boolean yes,String what) {if(!yes)throw new AssertionError(what);pass++;}
 static DataSpec.Builder request(){return new DataSpec.Builder().setUri(uri).setFlags(DataSpec.FLAG_ALLOW_GZIP);}
 static int count(){return DefaultHttpDataSource.requests.get();}
 static long retry(DefaultLoadErrorHandlingPolicy policy,DataSpec spec,Uri actual,int kind,IOException err,int ordinal){
  return retry(policy,spec,actual,kind,err,ordinal,12);
 }
 static long retry(DefaultLoadErrorHandlingPolicy policy,DataSpec spec,Uri actual,int kind,IOException err,int ordinal,long id){
  LoadEventInfo e=new LoadEventInfo(id,spec,actual,Collections.emptyMap(),2000,40,0);
  return policy.getRetryDelayMsFor(new LoadErrorHandlingPolicy.LoadErrorInfo(e,new MediaLoadData(kind),err,ordinal));
 }
 static IOException response(int status,DataSpec spec){
  return new HttpDataSource.InvalidResponseCodeException(status,"error",null,Collections.emptyMap(),spec,new byte[0]);
 }
 static void watchdog(){
  DefaultHttpDataSource.serve(200);
  OpeningPlaylist p=new OpeningPlaylist(channel);
  DataSpec req=request().build();
  require(p.pendingFailure()==0&&!OpeningPlaylist.connectionError(0),"silent decoder timeout");
  for(int type:new int[]{C.DATA_TYPE_MANIFEST,C.DATA_TYPE_MEDIA}){
   for(int code:new int[]{401,403,404,410,429,408,500,502,503,504}){
    IOException error=response(code,req);
    long delay=retry(p,req,uri,type,error,2);
    require(delay==retry(baseline,req,uri,type,error,2),"changed refresh retry "+code);
    require(p.pendingFailure()==code,"lost pending HTTP "+code);
    require(OpeningPlaylist.connectionError(p.pendingFailure())==(code==408||code>=500),"classification "+code);
    p.onLoadTaskConcluded(12);
    require(p.pendingFailure()==0,"completed retry retained "+code);
   }
  }
  for(int reason:new int[]{PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT,
                          PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED}){
   IOException error=new HttpDataSource.HttpDataSourceException(req,reason,HttpDataSource.HttpDataSourceException.TYPE_READ);
   retry(p,req,uri,C.DATA_TYPE_MEDIA,error,1);
   require(OpeningPlaylist.connectionError(p.pendingFailure()),"transport error lost "+reason);
   retry(p,req,uri,C.DATA_TYPE_MEDIA,new IOException("unclassified"),2);
   require(p.pendingFailure()==0,"new failure inherited network classification");
   retry(p,req,uri,C.DATA_TYPE_UNKNOWN,error,1);
   require(p.pendingFailure()==0,"unrelated request affected playback");
  }
  retry(p,req,uri,C.DATA_TYPE_MEDIA,response(503,req),1,17);
  retry(p,req,uri,C.DATA_TYPE_MANIFEST,response(403,req),1,18);
  require(p.pendingFailure()==403,"refusal hidden by another task");
  retry(p,req,uri,C.DATA_TYPE_MEDIA,response(429,req),1,19);
  require(p.pendingFailure()==429,"rate limit hidden by another task");
  p.onLoadTaskConcluded(19);
  require(p.pendingFailure()==403,"unrelated task cleared refusal");
  p.onLoadTaskConcluded(18);
  require(p.pendingFailure()==503,"unrelated task cleared retry");
  p.cancel();
  require(p.pendingFailure()==0,"retired session retained network errors");
  require(retry(p,req,uri,C.DATA_TYPE_MEDIA,response(503,req),3)==C.TIME_UNSET&&p.pendingFailure()==0,
      "late callback resurrected a retired session");
 }
 static long attempt(OpeningPlaylist p,DataSource remote,DataSpec spec,Uri actual,int type,int number)throws IOException{
   try{remote.open(spec);return -1;}
   catch(IOException e){return retry(p,spec,actual,type,e,number);}
   finally{remote.close();}
 }
 static void throughMedia3(int code)throws Exception{
    DefaultHttpDataSource.serve(code);
    OpeningPlaylist p=new OpeningPlaylist(channel);
    ParsingLoadable<Integer> load=new ParsingLoadable<>(p.createDataSource(C.DATA_TYPE_MANIFEST),uri,C.DATA_TYPE_MANIFEST,(u,in)->1);
    int count=code==429?1:2;
    for(int i=1;i<=count;i++){
     try{load.load();throw new AssertionError("unexpected success");}
     catch(IOException e){
      require(e instanceof HttpDataSource.InvalidResponseCodeException,"unexpected exception "+e);
      require(load.getUri().equals(uri),"Unexpected URI");
      long delay=retry(p,load.dataSpec,load.getUri(),load.type,e,i);
      require(delay==(i==count?C.TIME_UNSET:0),"retry "+code+" "+i+" had "+delay);
     }
    }
    require(count()==(code==429?1:2),"loading total "+count());
 }
 static void alwaysReject(int code)throws Exception{
   DefaultHttpDataSource.serve(code);
   OpeningPlaylist p=new OpeningPlaylist(channel);
   DataSource d=p.createDataSource(C.DATA_TYPE_MANIFEST);
   DataSpec req=request().build();
   long delay=attempt(p,d,req,uri,C.DATA_TYPE_MANIFEST,1);
   if(code==429) require(delay==C.TIME_UNSET&&count()==1,"rate limit");
   else{
     require(delay==0&&count()==1,"first refusal "+code+" count="+count());
     delay=attempt(p,d,req,uri,C.DATA_TYPE_MANIFEST,2);
     require(delay==C.TIME_UNSET&&count()==2,"second refusal "+code);
   }
   IOException error=new HttpDataSource.InvalidResponseCodeException(code,"error",null,Collections.emptyMap(),req,new byte[0]);
   System.out.println("HTTP "+code+": regular Media3 delays "+retry(baseline,req,uri,4,error,1)+"/"+retry(baseline,req,uri,4,error,2)+"/"+retry(baseline,req,uri,4,error,3)+" ms, stop after "+count()+" total GETs incl prefetch");
 }
 static void compared(int[] statuses,long[] delays,DataSpec req,Uri actual)throws Exception{
   DefaultHttpDataSource.serve(statuses);
   OpeningPlaylist p=new OpeningPlaylist(channel);
   DataSource d=p.createDataSource(C.DATA_TYPE_MANIFEST);
   for(int i=0;i<delays.length;i++){
    long got=attempt(p,d,req,actual,4,i+1);
    require(got==delays[i],"unexpected "+got+" expected "+delays[i]+" status "+Arrays.toString(statuses));
   }
 }
 static void cancellations() throws Exception {
   DefaultHttpDataSource.serve(200);
   DefaultHttpDataSource.blocked=new CountDownLatch(2);
   DefaultHttpDataSource.release=new CountDownLatch(1);
   OpeningPlaylist a=new OpeningPlaylist(channel), b=new OpeningPlaylist(channel);
   try {
     require(DefaultHttpDataSource.blocked.await(2,TimeUnit.SECONDS),"worker pool did not fill");
     OpeningPlaylist selected=new OpeningPlaylist(channel);
     DataSource foreground=selected.createDataSource(C.DATA_TYPE_MANIFEST);
     require(count()==2,"only two speculative workers");
     require(foreground.open(request().build())>0 && count()==3,"busy workers blocked final station");
     foreground.close();
     selected.cancel();
     a.cancel();a.cancel();
     require(!a.matches(channel),"closed request can be reused");
     DataSource abandoned=a.createDataSource(C.DATA_TYPE_MANIFEST);
     try {
       abandoned.open(request().build());
       throw new AssertionError("retired player opened a new HTTP request");
     } catch(InterruptedIOException expected) {
       require(count()==3,"old station retried");
       require(retry(a,request().build(),uri,C.DATA_TYPE_MANIFEST,expected,1)==C.TIME_UNSET,"scheduled a retired request");
     } finally {abandoned.close();}
     require(a.recheck(uri,0)==null && count()==3,"stale refresh");
   } finally {
     a.cancel();b.cancel();DefaultHttpDataSource.release.countDown();
   }
 }
 public static void main(String[] ignored){
  try{
   for(int code:new int[]{401,403,404,410,429}){alwaysReject(code);throughMedia3(code);}
   DataSpec spec=request().build();
   for(int code:new int[]{0,400,408,500,502,503,504}){
    compared(new int[]{code},new long[]{0,1000,2000},spec,uri);
   }
   compared(new int[]{403,200},new long[]{0,-1},spec,uri);
   compared(new int[]{403,503,403,403},new long[]{0,1000,2000,C.TIME_UNSET},spec,uri);
   compared(new int[]{401,404,404},new long[]{0,1000,C.TIME_UNSET},spec,uri);
   compared(new int[]{403,429},new long[]{0,C.TIME_UNSET},spec,uri);
   compared(new int[]{429},new long[]{C.TIME_UNSET},spec,uri);
   compared(new int[]{200,403,403},new long[]{-1,1000,2000},spec,uri);
   compared(new int[]{403},new long[]{0,1000,2000},spec,Uri.parse(channel+"?other"));
   for(DataSpec variant:new DataSpec[]{request().setUri(channel+"?other").build(),
       request().setHttpMethod(DataSpec.HTTP_METHOD_POST).build(),request().setLength(12).build(),
       request().setPosition(5).build(),request().setFlags(0).build(),request().setKey("x").build(),
       request().setUriPositionOffset(10).build(),request().setHttpBody(new byte[]{1}).build(),
       request().setHttpRequestHeaders(Collections.singletonMap("Test","1")).build(),
       request().setCustomData("x").build()}){
      compared(new int[]{403},new long[]{0,1000,2000},variant,uri);
   }
   DefaultHttpDataSource.serve(403);
   OpeningPlaylist p=new OpeningPlaylist(channel);
   DataSource d=p.createDataSource(C.DATA_TYPE_MANIFEST);
   require(attempt(p,d,spec,uri,4,1)==0,"failed origin");
   require(attempt(p,d,request().build(),uri,4,2)==1000,"different DataSpec");
   require(attempt(p,p.createDataSource(C.DATA_TYPE_MEDIA),spec,uri,C.DATA_TYPE_MEDIA,2)==1000,"media retry altered");
   watchdog();
   cancellations();
   System.out.println("Passed "+pass+" checks against actual Media3 classes, mocked HTTP/Android");
   System.exit(0);
  }catch(Throwable e){e.printStackTrace();System.exit(1);}
 }
}
