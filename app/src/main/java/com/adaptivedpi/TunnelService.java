package com.adaptivedpi;
import java.lang.Process;
import android.app.*;import android.content.*;import android.net.VpnService;import android.os.*;import android.util.Log;import hev.htproxy.TProxyService;import java.io.*;import java.net.*;import java.util.*;import javax.net.ssl.HttpsURLConnection;
public class TunnelService extends VpnService {
 private static volatile String state="Отключено"; static String connectionState(){return state;} private volatile long lastNativeLog; private String server; private boolean selective; private ArrayList<String> allowedApps; private static final int PORT=1080; private static final String[][] PROFILES={{},{"--split","1"},{"--disorder","1"},{"--tlsrec","1+s"}};
 private static final StringBuilder journal=new StringBuilder(); private volatile boolean cancelled; private volatile Process core; private ParcelFileDescriptor tun; private boolean tunnelStarted; private Thread worker; private final Object lock=new Object();
 static synchronized String status(){return journal.toString();} static synchronized void clearJournal(){journal.setLength(0);} static synchronized void note(String s){if(s.length()>512)s=s.substring(0,512);journal.append(s).append('\n');if(journal.length()>8192)journal.delete(0,journal.length()-6144);}
 @Override public int onStartCommand(Intent intent,int flags,int id){if(intent==null){stopSelf();return START_NOT_STICKY;}if(worker!=null)return START_NOT_STICKY;state="Проверка подключения"; NotificationManager nm=getSystemService(NotificationManager.class);nm.createNotificationChannel(new NotificationChannel("run","Подключение",NotificationManager.IMPORTANCE_LOW));PendingIntent pi=PendingIntent.getActivity(this,0,new Intent(this,MainActivity.class),PendingIntent.FLAG_IMMUTABLE);startForeground(1,new Notification.Builder(this,"run").setSmallIcon(android.R.drawable.stat_sys_warning).setContentTitle("AdaptiveDPI").setContentText("Проверка / подключение").setContentIntent(pi).build());boolean vpn=intent.getBooleanExtra("vpn",false);String url=intent.getStringExtra("url");server=intent.getStringExtra("server");selective=intent.getBooleanExtra("selective",false);allowedApps=intent.getStringArrayListExtra("allowedApps");worker=new Thread(()->runEngine(vpn,url));worker.start();return START_NOT_STICKY;}
 private void runEngine(boolean vpn,String target) {
  try {
   URL url=new URL(target);
   if(!"https".equals(url.getProtocol()))throw new IOException("Допускается только HTTPS");
   boolean remote=server!=null&&!server.trim().isEmpty();
   Bandit bandit=new Bandit(getSharedPreferences(remote?"bandit-remote-v5":"bandit-local-v5",0));
   int chosen=chooseProfile(url,remote,bandit);
   if(cancelled)return;
   if(vpn) {
    synchronized(lock) {
     if(cancelled)return;
     File conf=new File(getFilesDir(),"tunnel.yml");
     try(FileWriter w=new FileWriter(conf)) {w.write("tunnel:\n  mtu: 1280\n  ipv4: 198.18.0.1\n  ipv6: 'fd00::1'\nsocks5:\n  address: 127.0.0.1\n  port: 1080\n  udp: 'udp'\nmisc:\n  log-level: warn\n");}
     Builder builder=new Builder().setSession("AdaptiveDPI").setMtu(1280).addAddress("198.18.0.1",32).addRoute("0.0.0.0",0).addDnsServer("1.1.1.1");
     if(remote){builder.addAddress("fd00::1",128).addRoute("::",0);}else note("IPv6 в локальном режиме отключён");
     if(selective){
      if(allowedApps==null||allowedApps.isEmpty())throw new IOException("Не выбраны приложения");
      int count=0;
      for(String pkg:new LinkedHashSet<>(allowedApps)){if(pkg.equals(getPackageName()))continue;try{builder.addAllowedApplication(pkg);count++;}catch(android.content.pm.PackageManager.NameNotFoundException e){note("Приложение не установлено: "+pkg);}}
      if(count==0)throw new IOException("Нет доступных выбранных приложений");
      note("VPN только для выбранных приложений: "+count);
     }else{builder.addDisallowedApplication(getPackageName());note("VPN для всех приложений, кроме AdaptiveDPI");}
     tun=builder.establish();
     if(tun==null)throw new IOException("VPN не создан");
     tunnelStarted=TProxyService.TProxyStartService(conf.getAbsolutePath(),tun.getFd());
     if(!tunnelStarted)throw new IOException("Туннель не запущен");
    }
    note("VPN запущен. Проверка SOCKS5 не подтверждает работу всего VPN.");
   }else note("SOCKS5: 127.0.0.1:1080");
   int failures=0; int rescans=0; state="Подключено — SOCKS5 проверен";
   while(!cancelled) {
    Thread.sleep(90000);
    if(cancelled)return;
    if(vpn&&!TProxyService.TProxyIsRunning())throw new IOException("Туннель остановился");
    double quality=0;
    if(core!=null&&core.isAlive())quality=measure(url);
    bandit.reward(chosen,quality);
    if(quality<0.60) {failures++;state="Ограниченная доступность";} else {failures=0;state="Подключено — SOCKS5 проверен";}
    if(core==null||!core.isAlive()||failures>=2) {
     if(rescans++>=1)throw new IOException("Повторная проверка не помогла. Подключение остановлено."); state="Повторная проверка"; note("Соединение нестабильно. Повторная проверка профилей.");
     stopCore();
     chosen=chooseProfile(url,remote,bandit);
     failures=0;
    }
   }
  }catch(Exception|LinkageError e){if(!cancelled)note("Ошибка: "+e.getClass().getSimpleName()+": "+e.getMessage());}
  finally{state="Отключено";cleanup();stopSelf();}
 }
 private int chooseProfile(URL url,boolean remote,Bandit bandit)throws Exception {
  List<Integer> order=remote?Collections.singletonList(PROFILES.length):bandit.order(PROFILES.length);
  int best=-1; double bestScore=-1;
  for(int n:order){
   if(cancelled)throw new InterruptedException();
   note("Проверка профиля "+n);
   double score=0;
   try{startCore(n);score=measure(url);}catch(Exception e){if(cancelled)throw e;note("Профиль "+n+": "+e.getClass().getSimpleName());}finally{stopCore();}
   bandit.reward(n,score);
   if(score>bestScore&&score>0){best=n;bestScore=score;}
  }
  if(best<0||bestScore<0.60)throw new IOException("Недостаточная доступность ресурсов. Попробуйте другой режим или удалённый профиль.");
  startCore(best);
  note("Выбран профиль "+best+"; оценка "+Math.round(bestScore*100)+"% (SOCKS5)");
  return best;
 }
 private double measure(URL target)throws InterruptedException {
  LinkedHashSet<String> urls=new LinkedHashSet<>();
  urls.add(target.toExternalForm());urls.add("https://www.youtube.com/");urls.add("https://telegram.org/");
  int ok=0;long total=0;
  for(String address:urls){
   if(cancelled||Thread.currentThread().isInterrupted())throw new InterruptedException();
   long begin=SystemClock.elapsedRealtime();
   try{probe(new URL(address));ok++;long ms=SystemClock.elapsedRealtime()-begin;total+=ms;note("HTTPS OK: "+new URL(address).getHost()+" "+ms+" мс");}
   catch(IOException e){note("HTTPS FAIL: "+address+" "+e.getClass().getSimpleName());}
  }
  // Availability has priority over latency; website checks are not MTProto tests.
  return ok==0?0:((double)ok/urls.size())*(0.85+0.15/(1.0+total/(ok*5000.0)));
 }
 private void startCore(int profile)throws Exception{synchronized(lock){if(cancelled)throw new InterruptedException();List<String> args=new ArrayList<>(Arrays.asList(new File(getApplicationInfo().nativeLibraryDir,"libciadpi.so").getAbsolutePath(),"--ip","127.0.0.1","--port",String.valueOf(PORT)));if(profile==PROFILES.length){File config=RealityConfig.write(this,server,PORT);args=new ArrayList<>(Arrays.asList(new File(getApplicationInfo().nativeLibraryDir,"libxray.so").getAbsolutePath(),"run","-c",config.getAbsolutePath()));}else Collections.addAll(args,PROFILES[profile]);Process p=new ProcessBuilder(args).redirectErrorStream(true).start();core=p;new Thread(()->{try(BufferedReader r=new BufferedReader(new InputStreamReader(p.getInputStream()))){String s;while((s=r.readLine())!=null)if(profile!=PROFILES.length && SystemClock.elapsedRealtime()-lastNativeLog>=5000){lastNativeLog=SystemClock.elapsedRealtime();note("Ядро: "+s);}}catch(IOException ignored){}}).start();}for(int i=0;i<25;i++){if(cancelled||core==null||!core.isAlive())throw new IOException("Ядро не работает");try(Socket s=new Socket()){s.connect(new InetSocketAddress("127.0.0.1",PORT),200);return;}catch(IOException e){Thread.sleep(100);}}throw new IOException("Порт не открыт");}
 private void probe(URL url)throws IOException{HttpsURLConnection c=(HttpsURLConnection)url.openConnection(new Proxy(Proxy.Type.SOCKS,new InetSocketAddress("127.0.0.1",PORT)));try{c.setConnectTimeout(3500);c.setReadTimeout(3500);c.setInstanceFollowRedirects(false);c.setUseCaches(false);int code=c.getResponseCode();if(code<200||code>=400)throw new IOException("HTTP "+code);}finally{c.disconnect();}}
 private void stopCore(){synchronized(lock){Process p=core;core=null;if(p!=null){p.destroyForcibly();try{p.waitFor(2,java.util.concurrent.TimeUnit.SECONDS);}catch(InterruptedException ignored){}}}}
 private void cleanup(){synchronized(lock){if(tunnelStarted){try{TProxyService.TProxyStopService();}catch(LinkageError e){note(e.toString());}tunnelStarted=false;}if(tun!=null){try{tun.close();}catch(IOException ignored){}tun=null;}stopCore();new File(getFilesDir(),"xray.json").delete();new File(getFilesDir(),"tunnel.yml").delete();}}
 @Override public void onDestroy(){cancelled=true;state="Отключено";if(worker!=null)worker.interrupt();cleanup();note("Остановлено");super.onDestroy();} @Override public void onRevoke(){stopSelf();}
}
