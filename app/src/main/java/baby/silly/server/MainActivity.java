package baby.silly.server;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PersistableBundle;
import android.os.PowerManager;
import android.provider.Settings;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import org.json.JSONArray;
import org.json.JSONObject;
import java.util.LinkedHashSet;
import java.util.Set;

/** Native Android widget and intent adapter. All domain state and commands use the Rust bridge. */
public final class MainActivity extends Activity {
    private static final int PICK=41,NOTIFY=42;
    private static final int INK=0xff081421,MUTED=0xff2f4b60,BLUE=0xff0877e8,WHITE=0xffffffff;
    private final Handler handler=new Handler(Looper.getMainLooper());
    private LinearLayout videos,battery;
    private TextView status,detail,counts,viewers;
    private Button toggle;
    private String oldVideos="", currentState="offline";
    private int currentLimit=8;
    private final Runnable poll=new Runnable(){@Override public void run(){refresh();handler.postDelayed(this,1000);}};
    private int dp(float x){return Math.round(x*getResources().getDisplayMetrics().density);}
    private GradientDrawable rounded(int color,int radius){GradientDrawable d=new GradientDrawable();d.setColor(color);d.setCornerRadius(dp(radius));return d;}
    private LinearLayout column(){LinearLayout l=new LinearLayout(this);l.setOrientation(LinearLayout.VERTICAL);return l;}
    private LinearLayout row(){LinearLayout l=new LinearLayout(this);l.setOrientation(LinearLayout.HORIZONTAL);l.setGravity(Gravity.CENTER_VERTICAL);return l;}
    private LinearLayout.LayoutParams fill(){return new LinearLayout.LayoutParams(-1,-2);}
    private LinearLayout.LayoutParams weighted(){return new LinearLayout.LayoutParams(0,-2,1);}
    private TextView text(String s,int size,int color,boolean bold){
        TextView t=new TextView(this);t.setText(s);t.setTextSize(size);t.setTextColor(color);
        if(bold)t.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));return t;
    }
    private Button button(String label,int color,int fg,Runnable click){
        Button b=new Button(this);b.setText(label);b.setAllCaps(false);b.setTextColor(fg);b.setTextSize(14);
        b.setBackground(rounded(color,24));b.setMinHeight(dp(48));b.setPadding(dp(12),dp(8),dp(12),dp(8));
        b.setOnClickListener(v->click.run());return b;
    }
    private void append(LinearLayout parent,View child,int bottom){
        LinearLayout.LayoutParams p=fill();p.bottomMargin=dp(bottom);parent.addView(child,p);
    }
    private LinearLayout card(){
        LinearLayout c=column();c.setPadding(dp(16),dp(14),dp(16),dp(14));
        GradientDrawable d=rounded(0xccffffff,22);d.setStroke(dp(1),WHITE);c.setBackground(d);return c;
    }
    @Override public void onCreate(Bundle state){
        super.onCreate(state);
        getWindow().setStatusBarColor(Color.TRANSPARENT);
        getWindow().setNavigationBarColor(Color.TRANSPARENT);
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
        LinearLayout root=column();
        root.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0xff107cd8,0xffb9d7ed,0xfff2f4f8,0xfff2f4f8}));
        root.setOnApplyWindowInsetsListener((v,insets)->{
            android.graphics.Insets bars=insets.getInsets(WindowInsets.Type.systemBars()|WindowInsets.Type.displayCutout());
            root.setPadding(bars.left+dp(18),bars.top+dp(10),bars.right+dp(18),bars.bottom+dp(10));
            return WindowInsets.CONSUMED;
        });
        ScrollView scroll=new ScrollView(this);scroll.setFillViewport(true);
        LinearLayout page=column();page.setPadding(0,dp(12),0,dp(12));scroll.addView(page);
        root.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));
        ImageView icon=new ImageView(this);icon.setImageResource(R.drawable.silly_mark);icon.setContentDescription("SILLY SERVER");
        page.addView(icon,new LinearLayout.LayoutParams(dp(48),dp(48)));
        TextView heading=text("SILLY SERVER",31,INK,true);append(page,heading,18);
        battery=card();append(battery,text("Otimização de bateria ativa",17,INK,true),4);
        append(battery,text("Permita que o servidor continue em segundo plano.",14,MUTED,false),8);
        append(battery,button("Ajustar bateria",0xffeaf3ff,BLUE,this::batterySettings),0);append(page,battery,12);
        LinearLayout connection=card();
        append(connection,text("Túnel HTTPS",19,INK,true),4);
        status=text("Servidor parado",15,MUTED,true);append(connection,status,8);
        detail=text("",14,INK,false);detail.setTextIsSelectable(true);append(connection,detail,12);
        viewers=text("",17,INK,true);append(connection,viewers,4);
        append(connection,text("Estimativa dos últimos 90 segundos.",13,MUTED,false),8);
        LinearLayout limitRow=row();counts=text("",14,MUTED,false);limitRow.addView(counts,weighted());
        limitRow.addView(button("Alterar limite",0xffeaf3ff,BLUE,this::limitDialog),new LinearLayout.LayoutParams(-2,-2));
        append(connection,limitRow,0);append(page,connection,16);
        append(page,text("Vídeos MP4",23,INK,true),10);
        videos=column();append(page,videos,0);
        LinearLayout actions=row();actions.setPadding(dp(5),dp(5),dp(5),dp(5));actions.setBackground(rounded(0xddffffff,28));
        toggle=button("Iniciar Servidor",0xff111214,WHITE,this::toggle);
        LinearLayout.LayoutParams primary=new LinearLayout.LayoutParams(0,-2,1.25f);primary.rightMargin=dp(5);
        actions.addView(toggle,primary);actions.addView(button("Adicionar MP4",0xfff0f2f5,INK,this::pick),weighted());
        root.addView(actions,fill());setContentView(root);root.requestApplyInsets();refresh();
    }
    @Override protected void onResume(){super.onResume();refreshBattery();NativeBridge.IO.execute(NativeBridge::validate);handler.removeCallbacks(poll);handler.post(poll);}
    @Override protected void onPause(){handler.removeCallbacks(poll);super.onPause();}
    private void refreshBattery(){
        boolean exempt=getSystemService(PowerManager.class).isIgnoringBatteryOptimizations(getPackageName());
        battery.setVisibility(exempt?View.GONE:View.VISIBLE);
    }
    private void batterySettings(){
        try{startActivity(new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,Uri.parse("package:"+getPackageName())));}
        catch(Exception e){notice("Abra os ajustes de bateria do Android.");}
    }
    private void refresh(){
        JSONObject s=NativeBridge.state();
        currentState=s.optString("state","offline");currentLimit=s.optInt("limit",8);
        boolean running="online".equals(currentState)||"connecting".equals(currentState);
        toggle.setText(running?"Parar Servidor":"Iniciar Servidor");
        switch(currentState){
            case "online":status.setText("Online");status.setTextColor(0xff13764e);break;
            case "connecting":status.setText("Conectando…");status.setTextColor(BLUE);break;
            case "error":status.setText("Erro");status.setTextColor(0xff9c283d);break;
            default:status.setText("Servidor parado");status.setTextColor(MUTED);
        }
        String address=s.optString("detail");
        detail.setText("online".equals(currentState)?address+"\nA URL muda ao reiniciar o túnel.":address);
        detail.setVisibility(address.isEmpty()?View.GONE:View.VISIBLE);
        viewers.setText("Espectadores recentes: "+s.optInt("viewers",0));
        counts.setText(s.optInt("active",0)+" de "+currentLimit+" transferências em andamento");
        JSONArray docs=s.optJSONArray("videos");if(docs==null)docs=new JSONArray();
        String serialized=docs.toString();if(serialized.equals(oldVideos))return;oldVideos=serialized;
        videos.removeAllViews();
        if(docs.length()==0){LinearLayout c=card();append(c,text("Nenhum MP4 selecionado.",15,MUTED,false),0);append(videos,c,12);}
        for(int i=0;i<docs.length();i++){
            JSONObject doc=docs.optJSONObject(i);if(doc==null)continue;
            long id=doc.optLong("id");String name=doc.optString("name","Vídeo MP4"),link=doc.optString("link");
            LinearLayout c=card(), line=row(), meta=column();
            append(meta,text(name,17,INK,true),4);
            if(doc.optBoolean("missing"))append(meta,text("Arquivo não encontrado",13,0xff9c283d,false),4);
            Button copy=button("Copiar Link MP4",0xffeaf3ff,BLUE,()->copy(link));copy.setEnabled(!link.isEmpty());
            append(meta,copy,0);line.addView(meta,weighted());
            Button remove=button("Remover",0xfff0f2f5,MUTED,()->work(()->NativeBridge.remove(id)));
            LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(-2,-2);p.leftMargin=dp(8);line.addView(remove,p);
            append(c,line,0);append(videos,c,12);
        }
    }
    private void pick(){
        Intent i=new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("video/mp4").addCategory(Intent.CATEGORY_OPENABLE)
                .putExtra(Intent.EXTRA_ALLOW_MULTIPLE,true)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION|Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        try{startActivityForResult(i,PICK);}catch(Exception e){notice("Seletor de arquivos indisponível.");}
    }
    @Override protected void onActivityResult(int request,int result,Intent data){
        super.onActivityResult(request,result,data);
        if(request!=PICK||result!=RESULT_OK||data==null)return;
        Set<String> uris=new LinkedHashSet<>();
        if(data.getData()!=null)uris.add(data.getData().toString());
        ClipData clip=data.getClipData();
        if(clip!=null)for(int j=0;j<clip.getItemCount();j++){Uri uri=clip.getItemAt(j).getUri();if(uri!=null)uris.add(uri.toString());}
        if(uris.isEmpty())return;
        work(()->{
            int added=0;String last="";
            for(String uri:uris){last=NativeBridge.add(uri);if("MP4 adicionado.".equals(last))added++;}
            NativeBridge.validate();return uris.size()==1?last:added+" MP4 adicionado(s). "+last;
        });
    }
    private void limitDialog(){
        EditText input=new EditText(this);input.setInputType(InputType.TYPE_CLASS_NUMBER);input.setText(Integer.toString(currentLimit));input.setSelectAllOnFocus(true);
        AlertDialog dialog=new AlertDialog.Builder(this).setTitle("Limite de transmissões (1 a 32)").setView(input)
                .setNegativeButton("Cancelar",null).setPositiveButton("Salvar",null).create();
        dialog.setOnShowListener(d->dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
            int n;try{n=Integer.parseInt(input.getText().toString());}catch(NumberFormatException e){n=0;}
            if(n<1||n>32){input.setError("Informe um valor de 1 a 32");return;}
            final int value=n;work(()->NativeBridge.setLimit(value));dialog.dismiss();
        }));dialog.show();
    }
    private void toggle(){
        if("online".equals(currentState)||"connecting".equals(currentState)){
            NativeBridge.stop();stopService(new Intent(this,ServerService.class));refresh();return;
        }
        if(Build.VERSION.SDK_INT>=33&&checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED){
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS},NOTIFY);
        }else startServer();
    }
    @Override public void onRequestPermissionsResult(int request,String[] permissions,int[] grants){
        super.onRequestPermissionsResult(request,permissions,grants);if(request==NOTIFY)startServer();
    }
    private void startServer(){
        try{startForegroundService(new Intent(this,ServerService.class));}
        catch(RuntimeException e){notice("Não foi possível iniciar o serviço.");}
    }
    private void copy(String link){
        if(link.isEmpty())return;
        ClipData clip=ClipData.newPlainText("Link MP4",link);PersistableBundle extra=new PersistableBundle();
        extra.putBoolean("android.content.extra.IS_SENSITIVE",true);clip.getDescription().setExtras(extra);
        getSystemService(ClipboardManager.class).setPrimaryClip(clip);notice("Link MP4 copiado.");
    }
    private interface Operation{String run();}
    private void work(Operation op){NativeBridge.IO.execute(()->{
        String result=op.run();runOnUiThread(()->{if(!isDestroyed()){notice(result);refresh();}});
    });}
    private void notice(String message){if(message!=null&&!message.isEmpty())Toast.makeText(this,message,Toast.LENGTH_SHORT).show();}
}
