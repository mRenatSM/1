package com.adaptivedpi;
import android.content.Context;
import org.json.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
final class RealityConfig {
 static JSONObject normalize(String raw)throws Exception{
  if(raw.length()>262144)throw new IOException("Конфигурация слишком большая");
  JSONObject out=new JSONObject(raw);
  if(out.has("outbounds")){
   JSONArray a=out.getJSONArray("outbounds");JSONObject selected=null;
   for(int i=0;i<a.length();i++){JSONObject x=a.getJSONObject(i);if("wireguard".equals(x.optString("protocol"))||"vless".equals(x.optString("protocol"))){if(selected!=null)throw new IOException("Несколько удалённых профилей");selected=x;}}
   if(selected==null)throw new IOException("Нет WireGuard/VLESS outbound");out=selected;
  }
  if("wireguard".equals(out.optString("protocol"))){JSONObject settings=out.getJSONObject("settings");if(settings.getString("secretKey").isEmpty()||settings.getJSONArray("address").length()==0||settings.getJSONArray("peers").length()!=1)throw new IOException("Неполный WireGuard профиль");settings.put("noKernelTun",true);}
  else if(!"vless".equals(out.optString("protocol"))||!"reality".equals(out.getJSONObject("streamSettings").optString("security")))throw new IOException("Требуется WireGuard или VLESS/REALITY");
  if(out.has("proxySettings")||out.has("sendThrough"))throw new IOException("Дополнительная маршрутизация не поддерживается");
  if(out.optJSONObject("streamSettings")!=null&&out.getJSONObject("streamSettings").has("sockopt")&&out.getJSONObject("streamSettings").getJSONObject("sockopt").has("dialerProxy"))throw new IOException("Внешняя цепочка прокси не поддерживается");
  return out;
 }
 static File write(Context context,String raw,int port)throws Exception{
  JSONObject out=normalize(raw);
  JSONObject inbound=new JSONObject().put("listen","127.0.0.1").put("port",port).put("protocol","socks").put("settings",new JSONObject().put("auth","noauth").put("udp",true));
  JSONObject config=new JSONObject().put("log",new JSONObject().put("loglevel","warning")).put("inbounds",new JSONArray().put(inbound)).put("outbounds",new JSONArray().put(out));
  File file=new File(context.getFilesDir(),"xray.json");try(FileOutputStream f=context.openFileOutput("xray.json",Context.MODE_PRIVATE)){f.write(config.toString().getBytes(StandardCharsets.UTF_8));}return file;
 }
}
