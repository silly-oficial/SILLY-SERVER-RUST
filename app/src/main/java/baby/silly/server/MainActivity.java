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
    private static final int PICK=41, NOTIFY=42, BATTERY=43;
    private static final int INK=0xff081421, MUTED=0xff2f4b60, BLUE=0xff0877e8,
            WHITE=0xffffffff, GREEN=0xff13764e, ERROR=0xff9c283d, BLACK=0xff111214;
    private final Handler handler=new Handler(Looper.getMainLooper());
    private LinearLayout videos,battery;
    private TextView status,detail,counts,viewers,urlNote;
    private View statusDot;
    private ProgressBar progress;
    private Button toggle;
    private String oldVideos="", currentState="offline";
    private int currentLimit=8;
    private final Runnable poll=new Runnable(){@Override public void run(){refresh();refreshBattery();handler.postDelayed(this,1000);}};
    private final Runnable batteryRecheck=this::refreshBattery;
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

    /** Standard framework button: no subclass, default theme shadow, or custom view constructor. */
    private Button action(String title,int resource,int bg,int fg,boolean left,Runnable click){
        Button button=new Button(this);
        button.setAllCaps(false);button.setTextSize(14);button.setTextColor(fg);
        button.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));
        button.setGravity(left?Gravity.CENTER_VERTICAL|Gravity.START:Gravity.CENTER);
        button.setIncludeFontPadding(false);
        button.setMinimumHeight(dp(48));button.setMinHeight(dp(48));
        button.setMinimumWidth(0);button.setMinWidth(0);
        button.setPadding(dp(left?0:8),dp(9),dp(8),dp(9));
        button.setStateListAnimator(null);button.setElevation(0);
        button.setBackgroundTintList(null);
        button.setBackground(new RippleDrawable(ColorStateList.valueOf(0x220877e8),rounded(bg,26),rounded(WHITE,26)));
        button.setCompoundDrawablePadding(dp(6));
        updateAction(button,title,resource,fg);
        button.setOnClickListener(v->click.run());
        return button;
    }
    // Inline vector + label: the complete group is centered, not an icon pinned to the edge.
    private Button dockAction(String title,int resource,boolean primary,Runnable click){
        Button b=action(title,0,Color.TRANSPARENT,primary?WHITE:INK,false,click);
        b.setMinHeight(dp(50));b.setMinimumHeight(dp(50));
        b.setPadding(dp(9),dp(10),dp(9),dp(10));
        b.setTextSize(14);b.setLetterSpacing(0);
        b.setGravity(Gravity.CENTER);
        b.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));
        GradientDrawable surface=new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                primary?new int[]{0xff263647,0xff101820}:new int[]{0xffffffff,0xffe5edf5});
        surface.setCornerRadius(dp(25));
        surface.setStroke(dp(1),primary?0xff344454:0xffdbe5ed);
        b.setBackground(new RippleDrawable(ColorStateList.valueOf(primary?0x30ffffff:0x220877e8),surface,rounded(WHITE,25)));
        b.setOutlineProvider(android.view.ViewOutlineProvider.BACKGROUND);
        b.setElevation(dp(primary?4:2));
        b.setOutlineAmbientShadowColor(0xff62768a);b.setOutlineSpotShadowColor(0xff536a80);
        updateDockAction(b,title,resource,primary?WHITE:INK);
        return b;
    }
    private void updateDockAction(Button b,String title,int resource,int color){
        android.graphics.drawable.Drawable glyph=getDrawable(resource);
        if(glyph!=null){
            glyph=glyph.mutate();glyph.setTint(color);glyph.setBounds(0,0,dp(19),dp(19));
            android.text.SpannableString label=new android.text.SpannableString("\uFFFC\u2002"+title);
            label.setSpan(new android.text.style.ImageSpan(glyph,android.text.style.DynamicDrawableSpan.ALIGN_CENTER),
                    0,1,android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            b.setText(label);
        }else b.setText(title);
        b.setContentDescription(title);
    }
    private void updateAction(Button button,String title,int resource,int color){
        button.setText(title);
        button.setContentDescription(title);
        android.graphics.drawable.Drawable glyph=null;
        if(resource!=0){
            glyph=getDrawable(resource);
            if(glyph!=null){glyph=glyph.mutate();glyph.setTint(color);glyph.setBounds(0,0,dp(18),dp(18));}
        }
        button.setCompoundDrawablesRelative(glyph,null,null,null);
    }
    private View removeAction(String title,long id){
        FrameLayout f=circleIcon(R.drawable.ic_silly_delete,0xbfffffff,MUTED,34,18);
        f.setBackground(new RippleDrawable(ColorStateList.valueOf(0x220877e8),rounded(0xbfffffff,24),rounded(WHITE,24)));
        f.setMinimumHeight(dp(48));f.setMinimumWidth(dp(48));f.setClickable(true);f.setFocusable(true);
        f.setContentDescription("Remover "+title);f.setOnClickListener(v->work(()->NativeBridge.remove(id)));
        return f;
    }

    @Override public void onCreate(Bundle state){
        super.onCreate(state);
        getWindow().setDecorFitsSystemWindows(false);
        getWindow().setStatusBarColor(Color.TRANSPARENT);
        getWindow().setNavigationBarColor(Color.TRANSPARENT);
        getWindow().setStatusBarContrastEnforced(false);
        getWindow().setNavigationBarContrastEnforced(false);
        FrameLayout root=new FrameLayout(this);
        root.setBackgroundColor(0xfff2f4f8);
        View sky=new View(this);
        GradientDrawable gradient=new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0xff107cd8,0xff79b9e9,0xffc1d9ed,0xfff2f4f8});
        sky.setBackground(gradient);sky.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        root.addView(sky,new FrameLayout.LayoutParams(-1,dp(630),Gravity.TOP));
        FrameLayout safe=new FrameLayout(this);
        root.addView(safe,new FrameLayout.LayoutParams(-1,-1));
        LinearLayout content=column();
        // MATCH_PARENT plus margins is measured by FrameLayout; no layout changes
        // from a layout listener and no dependency on the device's reported display width.
        FrameLayout.LayoutParams contentParams=new FrameLayout.LayoutParams(-1,-1,Gravity.TOP|Gravity.CENTER_HORIZONTAL);
        contentParams.leftMargin=dp(18);contentParams.rightMargin=dp(18);
        safe.addView(content,contentParams);
        safe.setOnApplyWindowInsetsListener((v,insets)->{
            // This callback runs with the view attached to its window. Never call
            // PhoneWindow.getInsetsController() before decor creation: Android 36
            // can throw NullPointerException before returning a controller.
            applySystemBarAppearance(v);
            android.graphics.Insets bars=insets.getInsets(WindowInsets.Type.systemBars()|WindowInsets.Type.displayCutout());
            safe.setPadding(bars.left,bars.top,bars.right,bars.bottom);
            return insets;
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

        battery=card();append(battery,text("Mantenha o app funcionando",17,INK,true),6);
        append(battery,text("Permita que o app continue compartilhando vídeos mesmo com a tela apagada.",14,MUTED,false),6);
        Button adjust=action("Ajustar bateria",0,Color.TRANSPARENT,BLUE,true,this::batterySettings);
        battery.addView(adjust,new LinearLayout.LayoutParams(-2,-2));
        Button hide=action("Já ajustei / ocultar aviso",0,Color.TRANSPARENT,MUTED,true,()->{
            getPreferences(MODE_PRIVATE).edit().putBoolean("battery_notice_dismissed",true).apply();
            refreshBattery();
        });
        battery.addView(hide,new LinearLayout.LayoutParams(-2,-2));append(page,battery,12);
        battery.setVisibility(View.GONE);

        LinearLayout connection=card(),head=row(),headText=column();
        addIcon(head,R.drawable.ic_silly_lock,38,19,10);
        append(headText,text("Acesso pela internet",18,INK,true),4);
        LinearLayout stateRow=row();
        statusDot=new View(this);statusDot.setBackground(rounded(MUTED,10));
        LinearLayout.LayoutParams dotParams=new LinearLayout.LayoutParams(dp(7),dp(7));dotParams.rightMargin=dp(6);
        stateRow.addView(statusDot,dotParams);
        status=text("Desligado",14,MUTED,false);stateRow.addView(status,weighted());
        append(headText,stateRow,0);head.addView(headText,weighted());append(connection,head,12);
        progress=new ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal);
        progress.setIndeterminate(true);progress.setIndeterminateTintList(ColorStateList.valueOf(BLUE));
        progress.setBackground(rounded(0x80ffffff,4));
        progress.setContentDescription("Preparando o acesso");progress.setVisibility(View.GONE);
        LinearLayout.LayoutParams progressParams=new LinearLayout.LayoutParams(-1,dp(5));progressParams.bottomMargin=dp(12);
        connection.addView(progress,progressParams);
        detail=text("",14,INK,false);detail.setTextIsSelectable(true);
        detail.setPadding(dp(11),dp(10),dp(11),dp(10));detail.setBackground(rounded(0x94ffffff,13));append(connection,detail,10);
        urlNote=text("Os links mudam quando você liga o servidor novamente.",13,MUTED,false);append(connection,urlNote,0);
        divider(connection);
        viewers=text("",16,INK,true);append(connection,viewers,4);
        append(connection,text("Estimativa de quem acessou nos últimos 90 segundos.",13,MUTED,false),5);
        LinearLayout limitRow=compact()?column():row();
        counts=text("",14,MUTED,false);
        limitRow.addView(counts,compact()?fill():weighted());
        Button limit=action("Mudar limite",0,Color.TRANSPARENT,BLUE,false,this::limitDialog);
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-2,-2);lp.gravity=Gravity.END;
        limitRow.addView(limit,lp);append(connection,limitRow,0);
        append(page,connection,18);
        append(page,text("Vídeos",23,INK,true),12);
        videos=column();append(page,videos,0);

        LinearLayout dock=compact()?column():row();
        dock.setPadding(dp(7),dp(7),dp(7),dp(7));
        GradientDrawable dockBg=new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0xfaffffff,0xf1e9f1f8});
        dockBg.setCornerRadius(dp(30));dockBg.setStroke(dp(1),WHITE);
        dock.setBackground(dockBg);dock.setElevation(dp(7));
        dock.setOutlineProvider(android.view.ViewOutlineProvider.BACKGROUND);
        dock.setOutlineAmbientShadowColor(0xff8495a6);dock.setOutlineSpotShadowColor(0xff687e91);
        dock.setClipChildren(false);dock.setClipToPadding(false);
        content.setClipChildren(false);content.setClipToPadding(false);
        safe.setClipChildren(false);safe.setClipToPadding(false);
        root.setClipChildren(false);root.setClipToPadding(false);
        toggle=dockAction("Ligar servidor",R.drawable.ic_silly_power,true,this::toggle);
        Button add=dockAction("Adicionar vídeo",R.drawable.ic_silly_add,false,this::pick);
        if(compact()){
            LinearLayout.LayoutParams primary=fill();primary.bottomMargin=dp(5);dock.addView(toggle,primary);dock.addView(add,fill());
        }else{
            LinearLayout.LayoutParams primary=new LinearLayout.LayoutParams(0,-2,1.05f);primary.rightMargin=dp(7);
            dock.addView(toggle,primary);dock.addView(add,weighted());
        }
        LinearLayout.LayoutParams dockParams=fill();dockParams.bottomMargin=dp(14);content.addView(dock,dockParams);
        setContentView(root);
        safe.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override public void onViewAttachedToWindow(View view) {
                applySystemBarAppearance(view);
                view.requestApplyInsets();
            }
            @Override public void onViewDetachedFromWindow(View view) {}
        });
        if(safe.isAttachedToWindow()) {
            applySystemBarAppearance(safe);
            safe.requestApplyInsets();
        }
        refresh();
    }
    private void applySystemBarAppearance(View view){
        if(!view.isAttachedToWindow())return;
        WindowInsetsController controller=view.getWindowInsetsController();
        if(controller!=null)controller.setSystemBarsAppearance(
                WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS,
                WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS|WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS);
    }
    @Override protected void onResume(){super.onResume();refreshBattery();if(NativeBridge.isReady())NativeBridge.IO.execute(NativeBridge::validate);handler.removeCallbacks(poll);handler.post(poll);}
    @Override protected void onPause(){handler.removeCallbacks(poll);handler.removeCallbacks(batteryRecheck);super.onPause();}
    @Override public void onWindowFocusChanged(boolean hasFocus){
        super.onWindowFocusChanged(hasFocus);
        if(hasFocus&&battery!=null){
            refreshBattery();handler.removeCallbacks(batteryRecheck);handler.postDelayed(batteryRecheck,600);
        }
    }
    private void refreshBattery(){
        if(battery==null)return;
        PowerManager manager=getSystemService(PowerManager.class);
        boolean exempt=manager!=null&&manager.isIgnoringBatteryOptimizations(getPackageName());
        boolean dismissed=getPreferences(MODE_PRIVATE).getBoolean("battery_notice_dismissed",false);
        int visibility=exempt||dismissed?View.GONE:View.VISIBLE;
        if(battery.getVisibility()!=visibility)battery.setVisibility(visibility);
    }
    private void batterySettings(){
        try{startActivityForResult(new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,Uri.parse("package:"+getPackageName())),BATTERY);}
        catch(Exception e){
            try{startActivityForResult(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS),BATTERY);}
            catch(Exception ignored){notice("Abra os ajustes de bateria do Android.");}
        }
    }
    private void refresh(){
        JSONObject s=NativeBridge.state();
        String next=s.optString("state","offline");boolean changed=!next.equals(currentState);
        currentState=next;currentLimit=s.optInt("limit",8);
        boolean online="online".equals(next),connecting="connecting".equals(next),running=online||connecting;
        if(changed||toggle.getContentDescription()==null){
            updateDockAction(toggle,running?"Desligar servidor":"Ligar servidor",running?R.drawable.ic_silly_stop:R.drawable.ic_silly_power,WHITE);
        }
        int indicator;
        switch(next){
            case "online":status.setText("Ligado");indicator=GREEN;break;
            case "connecting":status.setText("Ligando…");indicator=BLUE;break;
            case "error":status.setText("Não foi possível ligar");indicator=ERROR;break;
            default:status.setText("Desligado");indicator=MUTED;
        }
        if(changed){status.setTextColor(indicator);statusDot.setBackground(rounded(indicator,10));}
        progress.setVisibility(connecting?View.VISIBLE:View.GONE);
        String address=s.optString("detail");
        if("error".equals(next)&&NativeBridge.isReady())address="Confira sua internet e tente ligar novamente.";
        if(!address.contentEquals(detail.getText()))detail.setText(address);
        detail.setVisibility(address.isEmpty()?View.GONE:View.VISIBLE);
        urlNote.setVisibility(online?View.VISIBLE:View.GONE);
        viewers.setText("Pessoas que assistiram recentemente: "+s.optInt("viewers",0));
        counts.setText("Envios ativos: "+s.optInt("active",0)+" de "+currentLimit);
        JSONArray docs=s.optJSONArray("videos");if(docs==null)docs=new JSONArray();
        String serialized=docs.toString();if(serialized.equals(oldVideos))return;oldVideos=serialized;
        videos.removeAllViews();
        if(docs.length()==0){LinearLayout c=card();append(c,text("Nenhum vídeo adicionado.",15,MUTED,false),0);append(videos,c,12);}
        for(int i=0;i<docs.length();i++){
            JSONObject doc=docs.optJSONObject(i);if(doc==null)continue;
            long id=doc.optLong("id");String name=doc.optString("name","Vídeo MP4"),link=doc.optString("link");
            LinearLayout c=card(),line=row(),meta=column();
            line.setGravity(Gravity.TOP);
            addIcon(line,R.drawable.ic_silly_play,36,20,10);
            TextView nameView=text(name,16,INK,true);nameView.setBreakStrategy(android.graphics.text.LineBreaker.BREAK_STRATEGY_SIMPLE);
            append(meta,nameView,3);
            if(doc.optBoolean("missing"))append(meta,text("Vídeo indisponível",13,ERROR,false),3);
            Button copy=action("Copiar link",R.drawable.ic_silly_copy,Color.TRANSPARENT,BLUE,true,()->copy(link));
            copy.setEnabled(!link.isEmpty());copy.setAlpha(link.isEmpty()?.45f:1f);
            meta.addView(copy,fill());line.addView(meta,weighted());
            View remove=removeAction(name,id);LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(dp(48),dp(48));p.leftMargin=dp(4);
            line.addView(remove,p);append(c,line,0);append(videos,c,12);
        }
    }
    private void pick(){
        if(!NativeBridge.isReady()){notice(NativeBridge.initializationError());return;}
        Intent i=new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("video/mp4").addCategory(Intent.CATEGORY_OPENABLE)
                .putExtra(Intent.EXTRA_ALLOW_MULTIPLE,true)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION|Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        try{startActivityForResult(i,PICK);}catch(Exception e){notice("Não foi possível abrir seus arquivos.");}
    }
    @Override protected void onActivityResult(int request,int result,Intent data){
        super.onActivityResult(request,result,data);
        if(request==BATTERY){
            refreshBattery();handler.removeCallbacks(batteryRecheck);handler.postDelayed(batteryRecheck,600);
            return;
        }
        if(request!=PICK||result!=RESULT_OK||data==null)return;
        Set<String> uris=new LinkedHashSet<>();
        if(data.getData()!=null)uris.add(data.getData().toString());
        ClipData clip=data.getClipData();
        if(clip!=null)for(int j=0;j<clip.getItemCount();j++){Uri uri=clip.getItemAt(j).getUri();if(uri!=null)uris.add(uri.toString());}
        if(uris.isEmpty())return;
        work(()->{
            int added=0;String last="";
            for(String uri:uris){last=NativeBridge.add(uri);if("MP4 adicionado.".equals(last))added++;}
            NativeBridge.validate();return uris.size()==1?friendly(last):added+" de "+uris.size()+" vídeos adicionados.";
        });
    }
    private void limitDialog(){
        if(!NativeBridge.isReady()){notice(NativeBridge.initializationError());return;}
        EditText input=new EditText(this);input.setInputType(InputType.TYPE_CLASS_NUMBER);input.setText(Integer.toString(currentLimit));input.setSelectAllOnFocus(true);
        AlertDialog dialog=new AlertDialog.Builder(this).setTitle("Quantos envios ao mesmo tempo?").setMessage("Escolha de 1 a 32. Um número menor pode ajudar em conexões mais lentas.").setView(input)
                .setNegativeButton("Cancelar",null).setPositiveButton("Salvar",null).create();
        dialog.setOnShowListener(d->dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
            int n;try{n=Integer.parseInt(input.getText().toString());}catch(NumberFormatException e){n=0;}
            if(n<1||n>32){input.setError("Informe um valor de 1 a 32");return;}
            final int value=n;work(()->NativeBridge.setLimit(value));dialog.dismiss();
        }));dialog.show();
    }
    private void toggle(){
        if(!NativeBridge.isReady()){notice(NativeBridge.initializationError());return;}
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
        catch(RuntimeException e){notice("Não foi possível ligar o servidor.");}
    }
    private void copy(String link){
        if(link.isEmpty())return;
        ClipData clip=ClipData.newPlainText("Link do vídeo",link);PersistableBundle extra=new PersistableBundle();
        extra.putBoolean("android.content.extra.IS_SENSITIVE",true);clip.getDescription().setExtras(extra);
        getSystemService(ClipboardManager.class).setPrimaryClip(clip);notice("Link copiado.");
    }
    private interface Operation{String run();}
    private void work(Operation op){NativeBridge.IO.execute(()->{
        String result=op.run();runOnUiThread(()->{if(!isDestroyed()){notice(result);refresh();}});
    });}
    private String friendly(String message){
        if(message==null)return "";
        return message.replace("MP4 adicionado.","Vídeo adicionado.")
                .replace("Arquivo já está na lista.","Esse vídeo já foi adicionado.")
                .replace("Removido da lista.","Vídeo removido.")
                .replace("Limite salvo.","Limite atualizado.");
    }
    private void notice(String message){if(message!=null&&!message.isEmpty())Toast.makeText(this,friendly(message),Toast.LENGTH_SHORT).show();}
}
