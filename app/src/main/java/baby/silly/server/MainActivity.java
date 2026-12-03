package baby.silly.server;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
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
import android.view.WindowInsetsController;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import org.json.JSONArray;
import org.json.JSONObject;
import java.util.LinkedHashSet;
import java.util.Set;

/** Native Android UI; HTTP, streaming, catalog and tunnel state remain in Rust. */
public final class MainActivity extends Activity {
    private static final int PICK=41, NOTIFY=42;
    private static final int INK=0xff081421, MUTED=0xff2f4b60, BLUE=0xff0877e8,
            WHITE=0xffffffff, GREEN=0xff13764e, ERROR=0xff9c283d, BLACK=0xff111214;
    private final Handler handler=new Handler(Looper.getMainLooper());
    private LinearLayout videos,battery;
    private TextView status,detail,counts,viewers,urlNote;
    private View statusDot;
    private ProgressBar progress;
    private Action toggle;
    private String oldVideos="", currentState="offline";
    private int currentLimit=8;
    private final Runnable poll=new Runnable(){@Override public void run(){refresh();handler.postDelayed(this,1000);}};
    private int dp(float x){return Math.round(x*getResources().getDisplayMetrics().density);}
    private boolean compact(){
        return getResources().getConfiguration().screenWidthDp < 355
                || getResources().getConfiguration().fontScale > 1.25f;
    }
    private GradientDrawable rounded(int color,int radius){
        GradientDrawable d=new GradientDrawable();d.setColor(color);d.setCornerRadius(dp(radius));return d;
    }
    private LinearLayout column(){LinearLayout l=new LinearLayout(this);l.setOrientation(LinearLayout.VERTICAL);return l;}
    private LinearLayout row(){LinearLayout l=new LinearLayout(this);l.setOrientation(LinearLayout.HORIZONTAL);l.setGravity(Gravity.CENTER_VERTICAL);return l;}
    private LinearLayout.LayoutParams fill(){return new LinearLayout.LayoutParams(-1,-2);}
    private LinearLayout.LayoutParams weighted(){return new LinearLayout.LayoutParams(0,-2,1);}
    private TextView text(String s,int size,int color,boolean bold){
        TextView t=new TextView(this);
        t.setText(s);t.setTextSize(size);t.setTextColor(color);
        t.setIncludeFontPadding(false);
        if(bold)t.setTypeface(Typeface.create("sans-serif",Typeface.BOLD));
        return t;
    }
    private void append(LinearLayout parent,View child,int bottom){
        LinearLayout.LayoutParams p=fill();p.bottomMargin=dp(bottom);parent.addView(child,p);
    }
    private void space(LinearLayout parent,int height){parent.addView(new View(this),new LinearLayout.LayoutParams(-1,dp(height)));}
    private void divider(LinearLayout parent){
        View line=new View(this);line.setBackgroundColor(0xbfffffff);
        LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(-1,dp(1));
        p.topMargin=dp(12);p.bottomMargin=dp(12);parent.addView(line,p);
    }
    private LinearLayout card(){
        LinearLayout c=column();c.setPadding(dp(16),dp(16),dp(16),dp(16));
        GradientDrawable d=new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,new int[]{0x70ffffff,0xb8ffffff});
        d.setCornerRadius(dp(22));d.setStroke(dp(1),0xd9ffffff);c.setBackground(d);
        return c;
    }
    private ImageView icon(int resource,int color,int size){
        ImageView i=new ImageView(this);i.setImageResource(resource);i.setImageTintList(ColorStateList.valueOf(color));
        i.setScaleType(ImageView.ScaleType.FIT_CENTER);
        i.setLayoutParams(new LinearLayout.LayoutParams(dp(size),dp(size)));
        i.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);return i;
    }
    private FrameLayout circleIcon(int resource,int background,int color,int circle,int glyph){
        FrameLayout f=new FrameLayout(this);f.setBackground(rounded(background,circle));
        ImageView image=icon(resource,color,glyph);
        f.addView(image,new FrameLayout.LayoutParams(dp(glyph),dp(glyph),Gravity.CENTER));
        return f;
    }
    private void addIcon(LinearLayout parent,int resource,int circle,int glyph,int margin){
        FrameLayout f=circleIcon(resource,BLUE,WHITE,circle,glyph);
        LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(dp(circle),dp(circle));p.rightMargin=dp(margin);
        parent.addView(f,p);
    }

    /** Single accessible, keyboard-focusable action with centered label/icon and no platform elevation. */
    private final class Action extends LinearLayout {
        private final TextView label;
        private final ImageView glyph;
        Action(String title,int resource,int bg,int fg,boolean left,Runnable click){
            super(MainActivity.this);
            setOrientation(HORIZONTAL);setGravity(left?Gravity.CENTER_VERTICAL:Gravity.CENTER);
            setPadding(dp(left?0:8),dp(9),dp(8),dp(9));setMinimumHeight(dp(48));
            setBackground(new RippleDrawable(ColorStateList.valueOf(0x220877e8),rounded(bg,26),rounded(WHITE,26)));
            setClickable(true);setFocusable(true);
            setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
            setOnClickListener(v->click.run());
            glyph=icon(resource==0?R.drawable.ic_silly_add:resource,fg,18);
            LinearLayout.LayoutParams ip=new LinearLayout.LayoutParams(dp(18),dp(18));ip.rightMargin=dp(6);
            addView(glyph,ip);
            label=text(title,14,fg,true);label.setGravity(Gravity.CENTER_VERTICAL);
            label.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            addView(label,new LinearLayout.LayoutParams(-2,-2));
            update(title,resource);setElevation(0);
        }
        void update(String title,int resource){
            if(!title.contentEquals(label.getText()))label.setText(title);
            if(resource!=0){glyph.setVisibility(VISIBLE);glyph.setImageResource(resource);}
            else glyph.setVisibility(GONE);
            setContentDescription(title);
        }
        @Override public CharSequence getAccessibilityClassName(){return Button.class.getName();}
        @Override public void setEnabled(boolean enabled){super.setEnabled(enabled);setAlpha(enabled?1f:.45f);}
    }
    private Action action(String title,int resource,int bg,int fg,boolean left,Runnable click){
        return new Action(title,resource,bg,fg,left,click);
    }
    private View removeAction(String title,long id){
        FrameLayout f=circleIcon(R.drawable.ic_silly_delete,0xbfffffff,MUTED,34,18);
        f.setBackground(new RippleDrawable(ColorStateList.valueOf(0x220877e8),rounded(0xbfffffff,24),rounded(WHITE,24)));
        f.setMinimumHeight(dp(48));f.setMinimumWidth(dp(48));f.setClickable(true);f.setFocusable(true);
        f.setContentDescription("Remover "+title);f.setOnClickListener(v->work(()->NativeBridge.remove(id)));
        return f;
    }

    /** Draws a static sky gradient behind the entire window, including system bars. */
    private final class Sky extends View {
        private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
        private Shader sky,glowRight,glowLeft;
        private float skyHeight;
        Sky(){super(MainActivity.this);setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);}
        @Override protected void onSizeChanged(int w,int h,int oldw,int oldh){
            if(w<=0||h<=0)return;
            skyHeight=Math.min(h,dp(630));
            sky=new LinearGradient(0,0,0,skyHeight,new int[]{0xff107cd8,0xff79b9e9,0xffc1d9ed,0xfff2f4f8},
                    new float[]{0f,.27f,.60f,1f},Shader.TileMode.CLAMP);
            glowRight=new RadialGradient(w*.94f,skyHeight*.31f,w*.72f,new int[]{0xa6e1f2ff,0x00e1f2ff},null,Shader.TileMode.CLAMP);
            glowLeft=new RadialGradient(w*.14f,skyHeight*.63f,w*.75f,new int[]{0x9ef4f8ff,0x00f4f8ff},null,Shader.TileMode.CLAMP);
        }
        @Override protected void onDraw(Canvas canvas){
            super.onDraw(canvas);canvas.drawColor(0xfff2f4f8);
            if(sky==null)return;
            for(Shader shader:new Shader[]{sky,glowRight,glowLeft}){
                paint.setShader(shader);canvas.drawRect(0,0,getWidth(),skyHeight,paint);
            }
            paint.setShader(null);
        }
    }

    @Override public void onCreate(Bundle state){
        super.onCreate(state);
        getWindow().setDecorFitsSystemWindows(false);
        getWindow().setStatusBarColor(Color.TRANSPARENT);
        getWindow().setNavigationBarColor(Color.TRANSPARENT);
        getWindow().setStatusBarContrastEnforced(false);
        getWindow().setNavigationBarContrastEnforced(false);
        WindowInsetsController controller=getWindow().getInsetsController();
        if(controller!=null)controller.setSystemBarsAppearance(
                WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS,
                WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS|WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS);
        FrameLayout root=new FrameLayout(this);
        root.addView(new Sky(),new FrameLayout.LayoutParams(-1,-1));
        FrameLayout safe=new FrameLayout(this);
        root.addView(safe,new FrameLayout.LayoutParams(-1,-1));
        LinearLayout content=column();
        // Horizontal margins belong to a separate container and never depend on inset delivery.
        int available=Math.max(dp(200),getResources().getDisplayMetrics().widthPixels-dp(36));
        FrameLayout.LayoutParams contentParams=new FrameLayout.LayoutParams(Math.min(dp(620),available),-1,Gravity.TOP|Gravity.CENTER_HORIZONTAL);
        contentParams.leftMargin=dp(18);contentParams.rightMargin=dp(18);
        safe.addView(content,contentParams);
        safe.setOnApplyWindowInsetsListener((v,insets)->{
            android.graphics.Insets bars=insets.getInsets(WindowInsets.Type.systemBars()|WindowInsets.Type.displayCutout());
            safe.setPadding(bars.left,bars.top,bars.right,bars.bottom);
            int width=Math.min(dp(620),safe.getWidth()-bars.left-bars.right-dp(36));
            if(width>0&&contentParams.width!=width){contentParams.width=width;content.setLayoutParams(contentParams);}
            return insets;
        });
        safe.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob)->{
            int width=Math.min(dp(620),r-l-safe.getPaddingLeft()-safe.getPaddingRight()-dp(36));
            if(width>0&&contentParams.width!=width){contentParams.width=width;content.setLayoutParams(contentParams);}
        });

        ScrollView scroll=new ScrollView(this);scroll.setFillViewport(true);scroll.setClipToPadding(false);
        scroll.setVerticalScrollBarEnabled(false);
        LinearLayout page=column();page.setPadding(0,dp(20),0,dp(18));
        scroll.addView(page,new ScrollView.LayoutParams(-1,-2));
        content.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));
        ImageView mark=new ImageView(this);mark.setImageResource(R.drawable.silly_mark);
        mark.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        LinearLayout.LayoutParams markParams=new LinearLayout.LayoutParams(dp(44),dp(44));markParams.bottomMargin=dp(13);
        page.addView(mark,markParams);
        TextView heading=text("Silly Server",31,INK,true);
        heading.setLetterSpacing(-.025f);append(page,heading,22);

        battery=card();append(battery,text("Otimização de bateria ativa",17,INK,true),5);
        append(battery,text("Permita que o servidor continue em segundo plano.",13,MUTED,false),5);
        Action adjust=action("Ajustar bateria",0,Color.TRANSPARENT,BLUE,true,this::batterySettings);
        battery.addView(adjust,new LinearLayout.LayoutParams(-2,-2));append(page,battery,12);

        LinearLayout connection=card(),head=row(),headText=column();
        addIcon(head,R.drawable.ic_silly_lock,38,19,10);
        append(headText,text("Túnel HTTPS",18,INK,true),4);
        LinearLayout stateRow=row();
        statusDot=new View(this);statusDot.setBackground(rounded(MUTED,10));
        LinearLayout.LayoutParams dotParams=new LinearLayout.LayoutParams(dp(7),dp(7));dotParams.rightMargin=dp(6);
        stateRow.addView(statusDot,dotParams);
        status=text("Servidor parado",14,MUTED,false);stateRow.addView(status,weighted());
        append(headText,stateRow,0);head.addView(headText,weighted());append(connection,head,12);
        progress=new ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal);
        progress.setIndeterminate(true);progress.setIndeterminateTintList(ColorStateList.valueOf(BLUE));
        progress.setProgressBackgroundTintList(ColorStateList.valueOf(0x70ffffff));
        progress.setBackground(rounded(0x80ffffff,4));progress.setClipToOutline(true);
        progress.setContentDescription("Conectando ao túnel HTTPS");progress.setVisibility(View.GONE);
        LinearLayout.LayoutParams progressParams=new LinearLayout.LayoutParams(-1,dp(5));progressParams.bottomMargin=dp(12);
        connection.addView(progress,progressParams);
        detail=text("",14,INK,false);detail.setTextIsSelectable(true);
        detail.setPadding(dp(11),dp(10),dp(11),dp(10));detail.setBackground(rounded(0x94ffffff,13));append(connection,detail,10);
        urlNote=text("A URL muda ao reiniciar o túnel.",13,MUTED,false);append(connection,urlNote,0);
        divider(connection);
        viewers=text("",16,INK,true);append(connection,viewers,4);
        append(connection,text("Estimativa dos últimos 90 segundos.",13,MUTED,false),5);
        LinearLayout limitRow=compact()?column():row();
        counts=text("",14,MUTED,false);
        limitRow.addView(counts,compact()?fill():weighted());
        Action limit=action("Alterar limite",0,Color.TRANSPARENT,BLUE,false,this::limitDialog);
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-2,-2);lp.gravity=Gravity.END;
        limitRow.addView(limit,lp);append(connection,limitRow,0);
        append(page,connection,18);
        append(page,text("Vídeos MP4",23,INK,true),12);
        videos=column();append(page,videos,0);

        LinearLayout dock=compact()?column():row();
        dock.setPadding(dp(5),dp(5),dp(5),dp(5));
        GradientDrawable dockBg=rounded(0xeaffffff,28);dockBg.setStroke(dp(1),WHITE);
        dock.setBackground(dockBg);dock.setElevation(dp(10));dock.setClipChildren(false);
        content.setClipChildren(false);content.setClipToPadding(false);
        toggle=action("Iniciar Servidor",R.drawable.ic_silly_play,BLACK,WHITE,false,this::toggle);
        Action add=action("Adicionar MP4",R.drawable.ic_silly_add,0xfff0f2f5,INK,false,this::pick);
        if(compact()){
            LinearLayout.LayoutParams primary=fill();primary.bottomMargin=dp(5);dock.addView(toggle,primary);dock.addView(add,fill());
        }else{
            LinearLayout.LayoutParams primary=new LinearLayout.LayoutParams(0,-2,1.25f);primary.rightMargin=dp(5);
            dock.addView(toggle,primary);dock.addView(add,weighted());
        }
        LinearLayout.LayoutParams dockParams=fill();dockParams.bottomMargin=dp(10);content.addView(dock,dockParams);
        setContentView(root);safe.requestApplyInsets();refresh();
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
        String next=s.optString("state","offline");boolean changed=!next.equals(currentState);
        currentState=next;currentLimit=s.optInt("limit",8);
        boolean online="online".equals(next),connecting="connecting".equals(next),running=online||connecting;
        if(changed||toggle.getContentDescription()==null){
            toggle.update(running?"Parar Servidor":"Iniciar Servidor",running?R.drawable.ic_silly_close:R.drawable.ic_silly_play);
        }
        int indicator;
        switch(next){
            case "online":status.setText("Online");indicator=GREEN;break;
            case "connecting":status.setText("Conectando");indicator=BLUE;break;
            case "error":status.setText("Erro");indicator=ERROR;break;
            default:status.setText("Servidor parado");indicator=MUTED;
        }
        if(changed){status.setTextColor(indicator);statusDot.setBackground(rounded(indicator,10));}
        progress.setVisibility(connecting?View.VISIBLE:View.GONE);
        String address=s.optString("detail");
        if(!address.contentEquals(detail.getText()))detail.setText(address);
        detail.setVisibility(address.isEmpty()?View.GONE:View.VISIBLE);
        urlNote.setVisibility(online?View.VISIBLE:View.GONE);
        viewers.setText("Espectadores recentes: "+s.optInt("viewers",0));
        counts.setText(s.optInt("active",0)+" de "+currentLimit+" transferências em andamento");
        JSONArray docs=s.optJSONArray("videos");if(docs==null)docs=new JSONArray();
        String serialized=docs.toString();if(serialized.equals(oldVideos))return;oldVideos=serialized;
        videos.removeAllViews();
        if(docs.length()==0){LinearLayout c=card();append(c,text("Nenhum MP4 selecionado.",15,MUTED,false),0);append(videos,c,12);}
        for(int i=0;i<docs.length();i++){
            JSONObject doc=docs.optJSONObject(i);if(doc==null)continue;
            long id=doc.optLong("id");String name=doc.optString("name","Vídeo MP4"),link=doc.optString("link");
            LinearLayout c=card(),line=row(),meta=column();
            line.setGravity(Gravity.TOP);
            addIcon(line,R.drawable.ic_silly_play,36,20,10);
            TextView nameView=text(name,16,INK,true);nameView.setBreakStrategy(android.graphics.text.LineBreaker.BREAK_STRATEGY_SIMPLE);
            append(meta,nameView,3);
            if(doc.optBoolean("missing"))append(meta,text("Arquivo não encontrado",13,ERROR,false),3);
            Action copy=action("Copiar Link MP4",R.drawable.ic_silly_copy,Color.TRANSPARENT,BLUE,true,()->copy(link));
            copy.setEnabled(!link.isEmpty());
            meta.addView(copy,fill());line.addView(meta,weighted());
            View remove=removeAction(name,id);LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(dp(48),dp(48));p.leftMargin=dp(4);
            line.addView(remove,p);append(c,line,0);append(videos,c,12);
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
