package com.takahide26.frost;

import android.Manifest;
import android.animation.ValueAnimator;
import android.graphics.*;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.RippleDrawable;
import android.content.res.ColorStateList;
import android.view.animation.DecelerateInterpolator;
import android.app.Activity;
import android.bluetooth.BluetoothDevice;
import android.content.Intent;
import android.content.ComponentName;
import android.content.Context;
import android.content.ServiceConnection;
import android.provider.Settings;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.*;
import android.view.*;
import android.widget.*;
import java.util.*;

public class MainActivity extends Activity implements BleController.Listener {
    private static final int BG=0xff10131b,PANEL=0xff151a24,LINE=0xff333d50,WHITE=0xfff4f6ff,MUTED=0xffa3acc2,ICE=0xff557cff,HEAT=0xffe58b91;
    private BleController ble;private Protocol.Status latest;private FrostService service;private boolean bound,overlayPermissionPending;
    private final ServiceConnection serviceConnection=new ServiceConnection(){
        @Override public void onServiceConnected(ComponentName n,IBinder b){service=((FrostService.LocalBinder)b).service();ble=service.controller();service.attach(MainActivity.this);service.autoScan(getPreferences(0).getBoolean("paused",false));}
        @Override public void onServiceDisconnected(ComponentName n){service=null;ble=null;state("Service disconnected",false);}
    };
    private TextView conn,scan,cold,hot,input,output,watts,amps,power,light,modeStatus,targetValue,notice,applyTarget,voltageValue,voltageHint;
    private final TextView[] mode=new TextView[5];private LinearLayout devices,targetPanel;
    private SeekBar target;private PresetBar voltage;private boolean linked,dragging,targetDirty,voltageDragging; private ThermalRail thermal; private TextView lightingLabel; private int renderedPower=-1,renderedLight=-1; private int renderedMode=-99; private boolean renderedEnabled; private int pendingMode; private long pendingUntil;
    private final Handler h=new Handler(Looper.getMainLooper());
    private final Map<String,TextView> seen=new HashMap<>();
    private long lastUpdate;private int chosenTarget=-25;
    private static final String[] MODES={"Eco","Standard","Balanced","Overclock","AI Control"};
    @Override public void onCreate(Bundle b){
        super.onCreate(b);getWindow().setStatusBarColor(BG);getWindow().setNavigationBarColor(BG);requestHighRefresh();
        build();bound=bindService(new Intent(this,FrostService.class),serviceConnection,Context.BIND_AUTO_CREATE);
        h.post(tick);
    }

    // Request a high-refresh mode at the current resolution; Android retains final control.
    private void requestHighRefresh(){
        Display display=getWindowManager().getDefaultDisplay();
        Display.Mode current=display.getMode(), best=current;
        for(Display.Mode candidate:display.getSupportedModes()){
            if(candidate.getPhysicalWidth()!=current.getPhysicalWidth()||candidate.getPhysicalHeight()!=current.getPhysicalHeight())continue;
            if(Math.abs(candidate.getRefreshRate()-120)<Math.abs(best.getRefreshRate()-120))best=candidate;
        }
        WindowManager.LayoutParams params=getWindow().getAttributes();
        params.preferredDisplayModeId=best.getModeId();getWindow().setAttributes(params);
    }
    private void setText(TextView view,String value){if(!value.contentEquals(view.getText()))view.setText(value);}
    private void icon(TextView t,String type,int color,boolean above){
        Drawable d=new Glyph(type,color);int size=dp(above?23:21);d.setBounds(0,0,size,size);
        if(above)t.setCompoundDrawables(null,d,null,null);else t.setCompoundDrawablesRelative(d,null,null,null);
        t.setCompoundDrawablePadding(dp(above?7:9));
    }
    private class Glyph extends Drawable{
        final String type;final Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);final int shade;
        Glyph(String type,int color){this.type=type;shade=color;}
        void line(Canvas c,float... pts){Path path=new Path();path.moveTo(pts[0],pts[1]);for(int i=2;i<pts.length;i+=2)path.lineTo(pts[i],pts[i+1]);c.drawPath(path,p);}
        @Override public void draw(Canvas c){
            c.save();c.translate(getBounds().left,getBounds().top);c.scale(getBounds().width()/24f,getBounds().height()/24f);
            p.setColor(shade);p.setStyle(Paint.Style.STROKE);p.setStrokeWidth(1.65f);p.setStrokeCap(Paint.Cap.ROUND);p.setStrokeJoin(Paint.Join.ROUND);
            switch(type){
                case "Input": case "Output":
                    line(c,3,17,3,21,21,21,21,17);
                    if(type.equals("Input")){line(c,12,3,12,16);line(c,7,11,12,16,17,11);}else{line(c,12,16,12,3);line(c,7,8,12,3,17,8);}break;
                case "Power":case "Voltage":line(c,14,2,4,14,11,14,10,22,20,10,13,10,14,2);break;
                case "Current":line(c,2,12,7,12,10,5,14,19,17,12,22,12);break;
                case "Eco":{Path leaf=new Path();leaf.moveTo(4,19);leaf.cubicTo(0,7,11,4,21,3);leaf.cubicTo(20,15,14,21,4,19);c.drawPath(leaf,p);line(c,3,22,15,10);break;}
                case "Standard":line(c,3,7,21,7);line(c,3,17,21,17);p.setStyle(Paint.Style.FILL);p.setColor(PANEL);c.drawCircle(8,7,3,p);c.drawCircle(15,17,3,p);p.setColor(shade);p.setStyle(Paint.Style.STROKE);c.drawCircle(8,7,3,p);c.drawCircle(15,17,3,p);break;
                case "Balanced":line(c,12,3,12,21);line(c,5,21,19,21);line(c,3,7,21,7);line(c,6,7,2,15,10,15,6,7);line(c,18,7,14,15,22,15,18,7);break;
                case "Overclock":c.drawArc(3,4,21,22,180,180,false,p);line(c,12,13,17,8);c.drawCircle(12,13,1,p);line(c,4,13,6,13);line(c,12,4,12,6);line(c,18,13,20,13);break;
                case "AI Control":c.drawRoundRect(6,6,18,18,2,2,p);c.drawRect(9,9,15,15,p);for(int i=8;i<=16;i+=4){line(c,i,2,i,6);line(c,i,18,i,22);line(c,2,i,6,i);line(c,18,i,22,i);}break;
                case "Bluetooth":line(c,12,2,19,8,5,19);line(c,5,5,19,16,12,22,12,2);break;
                case "Lighting":c.drawArc(5,2,19,16,130,280,false,p);line(c,8,14,9,18,15,18,16,14);line(c,10,21,14,21);break;
                case "Settings":c.drawCircle(12,12,8,p);c.drawCircle(12,12,3,p);for(int i=0;i<8;i++){c.save();c.rotate(i*45,12,12);line(c,12,1,12,4);c.restore();}break;
                case "Switch":c.drawArc(4,4,20,20,-50,280,false,p);line(c,12,2,12,11);break;
            }c.restore();
        }
        @Override public void setAlpha(int a){p.setAlpha(a);}
        @Override public void setColorFilter(ColorFilter f){p.setColorFilter(f);}
        @Override public int getOpacity(){return PixelFormat.TRANSLUCENT;}
    }
    // A visual scale, not a hardware operating limit. Keep exact values in the readouts.
    private class ThermalRail extends View{
        final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
        float coldValue,hotValue,coldGoal,hotGoal;
        boolean valid;ValueAnimator anim;LinearGradient gradient;
        ThermalRail(){super(MainActivity.this);setContentDescription("Temperature scale");}
        private float mapped(float n){return Math.max(0f,Math.min(1f,(n+40f)/120f));}
        void update(boolean available,float nextCold,float nextHot){
            if(!available){if(anim!=null)anim.cancel();if(valid){valid=false;invalidate();setContentDescription("Temperature unavailable");}return;}
            if(!valid){coldValue=coldGoal=nextCold;hotValue=hotGoal=nextHot;valid=true;invalidate();}
            else if(Math.abs(coldGoal-nextCold)>=.05f||Math.abs(hotGoal-nextHot)>=.05f){
                if(anim!=null)anim.cancel();float fromCold=coldValue,fromHot=hotValue;coldGoal=nextCold;hotGoal=nextHot;
                anim=ValueAnimator.ofFloat(0f,1f);anim.setDuration(280);anim.setInterpolator(new DecelerateInterpolator());
                anim.addUpdateListener(a->{float f=(Float)a.getAnimatedValue();coldValue=fromCold+(coldGoal-fromCold)*f;hotValue=fromHot+(hotGoal-fromHot)*f;postInvalidateOnAnimation();});anim.start();
            }
            setContentDescription(String.format(Locale.US,"Cold %.1f degrees, hot %.1f degrees",nextCold,nextHot));
        }
        @Override protected void onSizeChanged(int w,int h,int ow,int oh){
            if(w>dp(42))gradient=new LinearGradient(dp(21),0,w-dp(21),0,new int[]{0xff4288db,0xff8d85b0,0xffdc4d69},null,Shader.TileMode.CLAMP);
        }
        @Override protected void onDraw(Canvas c){
            float l=dp(21),r=getWidth()-dp(21),y=dp(10);if(r<=l)return;
            paint.setStyle(Paint.Style.FILL);paint.setColor(0xff29354b);paint.setShader(valid?gradient:null);
            c.drawRoundRect(l,y-dp(3),r,y+dp(3),dp(3),dp(3),paint);paint.setShader(null);
            paint.setColor(MUTED);paint.setTextSize(dp(11));paint.setTextAlign(Paint.Align.CENTER);
            c.drawText("−40°C",l,dp(34),paint);c.drawText("20°C",(l+r)/2,dp(34),paint);c.drawText("80°C",r,dp(34),paint);
            if(valid){float cx=l+(r-l)*mapped(coldValue),hx=l+(r-l)*mapped(hotValue);
                paint.setColor(0xff83ddf9);c.drawCircle(cx,y,dp(5),paint);
                paint.setColor(0xffff9389);if(Math.abs(cx-hx)<dp(9)){paint.setStyle(Paint.Style.STROKE);paint.setStrokeWidth(dp(2));c.drawCircle(hx,y,dp(6),paint);paint.setStyle(Paint.Style.FILL);}else c.drawCircle(hx,y,dp(5),paint);
            }
        }
        @Override protected void onDetachedFromWindow(){if(anim!=null)anim.cancel();super.onDetachedFromWindow();}
    }
    /** Native seek interaction/accessibility, custom drawing with accurately aligned detents. */
    private class PresetBar extends SeekBar {
        final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
        float visual;ValueAnimator transition;
        PresetBar(){super(MainActivity.this);setMax(3);setPadding(dp(22),0,dp(22),0);setSplitTrack(false);setContentDescription("Voltage preset: 5, 9, 12, 14 volts");}
        void snapVisual(int value){if(transition!=null)transition.cancel();visual=value;invalidate();}
        void animateTo(int n){if(getProgress()==n)return;if(transition!=null)transition.cancel();setProgress(n);transition=ValueAnimator.ofFloat(visual,n);transition.setDuration(180);transition.setInterpolator(new DecelerateInterpolator());transition.addUpdateListener(a->{visual=(Float)a.getAnimatedValue();postInvalidateOnAnimation();});transition.start();}
        @Override protected synchronized void onDraw(Canvas c){
            float l=getPaddingLeft(),r=getWidth()-getPaddingRight(),y=dp(15);if(r<=l)return;
            paint.setStyle(Paint.Style.FILL);paint.setColor(0xff344052);c.drawRoundRect(l,y-dp(3),r,y+dp(3),dp(3),dp(3),paint);
            float x=l+(r-l)*Math.max(0f,Math.min(3f,visual))/3f;
            if(isEnabled()){paint.setColor(0xff3267ff);c.drawRoundRect(l,y-dp(3),Math.max(l+dp(3),x),y+dp(3),dp(3),dp(3),paint);paint.setColor(WHITE);c.drawCircle(x,y,dp(7),paint);}
            String[] marks={"5V","9V","12V","14V"};paint.setTextSize(dp(11));paint.setTextAlign(Paint.Align.CENTER);
            for(int i=0;i<4;i++){float sx=l+(r-l)*i/3f;paint.setColor(i==getProgress()&&isEnabled()?WHITE:MUTED);c.drawCircle(sx,dp(29),dp(2),paint);c.drawText(marks[i],sx,dp(45),paint);}
        }
        @Override protected void onDetachedFromWindow(){if(transition!=null)transition.cancel();super.onDetachedFromWindow();}
    }
    private void metricDivider(LinearLayout row){View divider=new View(this);divider.setBackgroundColor(LINE);row.addView(divider,new LinearLayout.LayoutParams(dp(1),dp(39)));}
    private TextView metricWithIcon(LinearLayout parent,String label,String start){
        LinearLayout cell=row();cell.setPadding(dp(7),dp(13),dp(7),dp(13));
        TextView title=text(label,11,MUTED);icon(title,label,0xff839dff,false);title.setCompoundDrawablePadding(dp(5));title.setMaxLines(1);
        cell.addView(title,new LinearLayout.LayoutParams(-2,-2));
        TextView number=text(start,24,WHITE);number.setTypeface(Typeface.create("sans-serif-condensed",Typeface.BOLD_ITALIC));number.setMaxLines(1);
        number.setGravity(Gravity.END|Gravity.CENTER_VERTICAL);number.setAutoSizeTextTypeUniformWithConfiguration(14,24,1,android.util.TypedValue.COMPLEX_UNIT_SP);
        LinearLayout.LayoutParams n=new LinearLayout.LayoutParams(0,dp(34),1);n.leftMargin=dp(4);cell.addView(number,n);
        parent.addView(cell,new LinearLayout.LayoutParams(0,-2,1));return number;
    }
    private void menuItem(LinearLayout menu,PopupWindow popup,String glyph,String title,String subtitle,Runnable action){
        LinearLayout item=row();item.setGravity(Gravity.CENTER_VERTICAL);item.setPadding(dp(11),dp(11),dp(10),dp(11));item.setMinimumHeight(dp(58));
        item.setBackground(new RippleDrawable(ColorStateList.valueOf(0x28557cff),shape(0xff11151d,0,12),null));
        TextView mark=text("",15,ICE);icon(mark,glyph,0xff92aaff,false);item.addView(mark,new LinearLayout.LayoutParams(dp(37),dp(32)));
        LinearLayout labels=col();TextView name=text(title,15,WHITE);name.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));add(labels,name);
        if(!subtitle.isEmpty()){gap(labels,4);add(labels,text(subtitle,11,MUTED));}
        item.addView(labels,new LinearLayout.LayoutParams(0,-2,1));TextView arrow=text("›",22,MUTED);item.addView(arrow);
        item.setOnClickListener(v->{popup.dismiss();action.run();});add(menu,item);gap(menu,4);
    }
    private void settings(View anchor){
        LinearLayout menu=col();menu.setPadding(dp(9),dp(9),dp(9),dp(8));
        PopupWindow popup=new PopupWindow(menu,Math.min(dp(280),getResources().getDisplayMetrics().widthPixels-dp(24)),-2,true);
        popup.setBackgroundDrawable(shape(0xff0b0e13,0xff353e50,20));popup.setElevation(dp(12));popup.setOutsideTouchable(true);popup.setClippingEnabled(true);
        TextView title=text("Settings",17,WHITE);title.setTypeface(Typeface.DEFAULT,Typeface.BOLD);title.setPadding(dp(11),dp(7),dp(11),dp(9));add(menu,title);
        boolean hasLink=ble!=null&&ble.hasLink();boolean active=service!=null&&service.overlayActive();
        menuItem(menu,popup,"Bluetooth","Device",hasLink?"Disconnect":"Scan for cooler",()->scan.performClick());
        menuItem(menu,popup,"Settings","Game overlay",active?"Enabled · tap to stop":"Disabled · tap to enable",()->{if(service!=null&&service.overlayActive())service.disableOverlay();else enableOverlay();});
        menuItem(menu,popup,"Input","Release downloads","GitHub",()->startActivity(new Intent(Intent.ACTION_VIEW,Uri.parse("https://github.com/takahide26/Frost/releases"))));
        TextView version=text("FROST  ·  0.3.3-alpha",11,MUTED);version.setGravity(Gravity.CENTER);version.setPadding(0,dp(8),0,dp(6));add(menu,version);
        popup.showAsDropDown(anchor,0,dp(6),Gravity.END);
    }
    private void enableOverlay(){
        if(ble==null||service==null){Toast.makeText(this,"Frost is starting",Toast.LENGTH_SHORT).show();return;}
        if(!ble.permitted()){Toast.makeText(this,"Grant nearby devices permission and connect first",Toast.LENGTH_LONG).show();startScan();return;}
        if(!Settings.canDrawOverlays(this)){
            overlayPermissionPending=true;
            try{startActivityForResult(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,Uri.parse("package:"+getPackageName())),42);}
            catch(RuntimeException e){overlayPermissionPending=false;Toast.makeText(this,"Enable display over other apps in system settings",Toast.LENGTH_LONG).show();}
            return;
        }
        overlayPermissionPending=false;
        try{startForegroundService(new Intent(this,FrostService.class).setAction(FrostService.SHOW));}
        catch(RuntimeException e){Toast.makeText(this,"Unable to start game overlay",Toast.LENGTH_LONG).show();}
    }
    @Override protected void onResume(){super.onResume();if(overlayPermissionPending&&Settings.canDrawOverlays(this)){overlayPermissionPending=false;enableOverlay();}}
    private void pulse(View v){v.animate().cancel();v.setScaleX(.96f);v.setScaleY(.96f);v.animate().scaleX(1f).scaleY(1f).setDuration(180).setInterpolator(new DecelerateInterpolator()).start();}

    private int dp(float n){return Math.round(n*getResources().getDisplayMetrics().density);}
    private GradientDrawable shape(int fill,int stroke,int radius){GradientDrawable d=new GradientDrawable();d.setColor(fill);d.setCornerRadius(dp(radius));if(stroke!=0)d.setStroke(dp(1),stroke);return d;}
    private TextView text(String s,int size,int color){TextView t=new TextView(this);t.setText(s);t.setTextSize(size);t.setTextColor(color);t.setIncludeFontPadding(false);return t;}
    private TextView button(String s){TextView t=text(s,15,WHITE);t.setGravity(Gravity.CENTER);t.setMinHeight(dp(48));t.setPadding(dp(10),dp(10),dp(10),dp(10));t.setBackground(new RippleDrawable(ColorStateList.valueOf(0x33557cff),shape(PANEL,LINE,10),null));return t;}
    private LinearLayout col(){LinearLayout l=new LinearLayout(this);l.setOrientation(LinearLayout.VERTICAL);return l;}
    private LinearLayout row(){LinearLayout l=new LinearLayout(this);l.setOrientation(LinearLayout.HORIZONTAL);l.setGravity(Gravity.CENTER_VERTICAL);return l;}
    private void gap(LinearLayout l,int n){View v=new View(this);l.addView(v,new LinearLayout.LayoutParams(1,dp(n)));}
    private void add(LinearLayout l,View v){l.addView(v,new LinearLayout.LayoutParams(-1,-2));}
    private void weight(LinearLayout l,View v){LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(0,-2,1);p.setMargins(dp(3),0,dp(3),0);l.addView(v,p);}
    private LinearLayout panel(){LinearLayout l=col();l.setPadding(dp(12),dp(11),dp(12),dp(11));l.setBackground(shape(PANEL,LINE,12));return l;}
    private TextView metric(LinearLayout parent,String label,String start,int color){LinearLayout l=col();l.setPadding(dp(8),dp(9),dp(8),dp(9));add(l,text(label,12,MUTED));gap(l,6);TextView v=text(start,25,color);v.setTypeface(Typeface.create("sans-serif-light",Typeface.NORMAL));add(l,v);weight(parent,l);return v;}
    private void build(){
        ScrollView sc=new ScrollView(this);sc.setFillViewport(true);sc.setBackgroundColor(BG);sc.setVerticalScrollBarEnabled(false);
        LinearLayout main=col();main.setPadding(dp(14),dp(12),dp(14),dp(18));sc.addView(main);
        sc.setOnApplyWindowInsetsListener((v,insets)->{android.graphics.Insets i=Build.VERSION.SDK_INT>=30?insets.getInsets(WindowInsets.Type.systemBars()):null;if(i!=null)v.setPadding(i.left,i.top,i.right,i.bottom);else v.setPadding(0,insets.getSystemWindowInsetTop(),0,insets.getSystemWindowInsetBottom());return insets;});
        setContentView(sc);
        LinearLayout head=row();TextView slash=text("▰",27,ICE);head.addView(slash);TextView logo=text(" FROST",32,WHITE);logo.setTypeface(Typeface.create("sans-serif-black",Typeface.BOLD_ITALIC));logo.setLetterSpacing(.05f);head.addView(logo,new LinearLayout.LayoutParams(0,-2,1));TextView gear=text("",16,WHITE);gear.setGravity(Gravity.CENTER);gear.setPadding(dp(9),dp(9),dp(9),dp(9));icon(gear,"Settings",WHITE,false);gear.setContentDescription("Settings");gear.setOnClickListener(this::settings);head.addView(gear,new LinearLayout.LayoutParams(dp(48),dp(48)));add(main,head);gap(main,13);
        LinearLayout connection=panel();LinearLayout deviceRow=row();TextView bt=text("",14,ICE);icon(bt,"Bluetooth",ICE,false);deviceRow.addView(bt);
        LinearLayout deviceTitle=col();TextView name=text("X8 Pro",21,WHITE);name.setTypeface(Typeface.DEFAULT,Typeface.BOLD);add(deviceTitle,name);conn=text("Disconnected",12,MUTED);add(deviceTitle,conn);deviceRow.addView(deviceTitle,new LinearLayout.LayoutParams(0,-2,1));
        power=button("—");power.setContentDescription("Cooler power");deviceRow.addView(power,new LinearLayout.LayoutParams(dp(79),dp(48)));power.setOnClickListener(v->{if(latest!=null){pulse(v);send(Protocol.power(!latest.power));}});add(connection,deviceRow);
        scan=button("Scan cooler");LinearLayout.LayoutParams scanLayout=new LinearLayout.LayoutParams(-1,-2);scanLayout.topMargin=dp(8);connection.addView(scan,scanLayout);scan.setOnClickListener(v->{if(ble==null)return;if(ble.hasLink()){getPreferences(0).edit().putBoolean("paused",true).apply();ble.disconnect();}else startScan();});
        devices=col();add(connection,devices);add(main,connection);gap(main,20);
        LinearLayout temp=row();LinearLayout c=col();TextView cl=text("COLD SIDE",11,MUTED);cl.setLetterSpacing(.18f);add(c,cl);gap(c,8);cold=text("— °C",34,WHITE);cold.setTypeface(Typeface.create("sans-serif-condensed",Typeface.BOLD_ITALIC));cold.setMaxLines(1);cold.setAutoSizeTextTypeUniformWithConfiguration(20,34,1,android.util.TypedValue.COMPLEX_UNIT_SP);add(c,cold);temp.addView(c,new LinearLayout.LayoutParams(0,-2,1.15f));
        LinearLayout hotBox=col();TextView hl=text("HOT SIDE",11,MUTED);hl.setLetterSpacing(.14f);add(hotBox,hl);gap(hotBox,8);hot=text("— °C",34,WHITE);hot.setTypeface(Typeface.create("sans-serif-condensed",Typeface.BOLD_ITALIC));hot.setMaxLines(1);hot.setAutoSizeTextTypeUniformWithConfiguration(20,34,1,android.util.TypedValue.COMPLEX_UNIT_SP);add(hotBox,hot);temp.addView(hotBox,new LinearLayout.LayoutParams(0,-2,1));add(main,temp);gap(main,9);
        thermal=new ThermalRail();main.addView(thermal,new LinearLayout.LayoutParams(-1,dp(42)));gap(main,9);
        LinearLayout t=panel();t.setPadding(0,0,0,0);LinearLayout r1=row();watts=metricWithIcon(r1,"Power","— W");metricDivider(r1);amps=metricWithIcon(r1,"Current","— A");add(t,r1);View divider=new View(this);divider.setBackgroundColor(LINE);t.addView(divider,new LinearLayout.LayoutParams(-1,dp(1)));
        LinearLayout r2=row();input=metricWithIcon(r2,"Input","— V");metricDivider(r2);output=metricWithIcon(r2,"Output","— V");add(t,r2);add(main,t);gap(main,15);
        LinearLayout p=col();modeStatus=text("—",11,MUTED);modeStatus.setGravity(Gravity.END);add(p,modeStatus);gap(p,4);
        LinearLayout m=row();for(int j=0;j<5;j++){final int n=j+1;mode[j]=button(MODES[j]);mode[j].setTextSize(10);mode[j].setAutoSizeTextTypeUniformWithConfiguration(9,11,1,android.util.TypedValue.COMPLEX_UNIT_SP);mode[j].setPadding(dp(2),dp(10),dp(2),dp(10));mode[j].setMinHeight(dp(76));mode[j].setMaxLines(2);icon(mode[j],MODES[j],MUTED,true);weight(m,mode[j]);mode[j].setOnClickListener(v->{pulse(v);choose(n);});}add(p,m);gap(p,14);
        LinearLayout voltageCard=panel();
        LinearLayout voltageHeader=row();LinearLayout voltTitle=col();TextView voltageLabel=text("Voltage",17,WHITE);icon(voltageLabel,"Voltage",ICE,false);add(voltTitle,voltageLabel);TextView subtitle=text("Profile preset",11,MUTED);subtitle.setPadding(dp(30),dp(3),0,0);add(voltTitle,subtitle);voltageHeader.addView(voltTitle,new LinearLayout.LayoutParams(0,-2,1));voltageValue=text("— V",23,ICE);voltageValue.setTypeface(Typeface.create("sans-serif-condensed",Typeface.BOLD_ITALIC));voltageHeader.addView(voltageValue);add(voltageCard,voltageHeader);gap(voltageCard,9);
        voltage=new PresetBar();voltageCard.addView(voltage,new LinearLayout.LayoutParams(-1,dp(52)));
        voltageHint=text("Voltage follows selected cooling profile",12,MUTED);add(voltageCard,voltageHint);add(p,voltageCard);gap(p,8);
        voltage.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
            public void onStartTrackingTouch(SeekBar s){voltageDragging=true;}
            public void onStopTrackingTouch(SeekBar s){voltageDragging=false;if(latest!=null&&latest.power&&ble!=null&&ble.usable()&&s.isEnabled())choose(s.getProgress()+1);else render();}
            public void onProgressChanged(SeekBar s,int progress,boolean user){if(user){voltageHint.setVisibility(View.VISIBLE);voltage.snapVisual(progress);voltageValue.setText(Protocol.presetVoltage(progress+1)+" V");voltageHint.setText("Release to select "+MODES[progress]);if(!voltageDragging&&s.isEnabled()&&ble!=null&&ble.usable())choose(progress+1);}}
        });
        targetPanel=col();add(targetPanel,text("AI target temperature",13,MUTED));gap(targetPanel,8);targetValue=text("−25 °C",25,ICE);add(targetPanel,targetValue);
        target=new SeekBar(this);target.setMax(50);target.setProgress(0);target.setProgressTintList(android.content.res.ColorStateList.valueOf(ICE));target.setThumbTintList(android.content.res.ColorStateList.valueOf(ICE));add(targetPanel,target);
        target.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
            public void onStartTrackingTouch(SeekBar s){dragging=true;}
            public void onStopTrackingTouch(SeekBar s){dragging=false;}
            public void onProgressChanged(SeekBar s,int progress,boolean user){if(user){targetDirty=true;chosenTarget=progress-25;targetValue.setText(String.format(Locale.US,"%d °C",chosenTarget));}}
        });
        applyTarget=button("Apply target");add(targetPanel,applyTarget);applyTarget.setOnClickListener(v->{if(latest!=null&&latest.ai){send(Protocol.target(chosenTarget));targetDirty=false;}});targetPanel.setVisibility(View.GONE);add(p,targetPanel);
        notice=text("Connect a compatible cooler to enable controls.",12,MUTED);notice.setLineSpacing(dp(3),1);gap(p,8);add(p,notice);
        add(main,p);gap(main,14);
        LinearLayout l=panel();LinearLayout lr=row();lightingLabel=text("Lighting",17,WHITE);icon(lightingLabel,"Lighting",WHITE,false);lr.addView(lightingLabel,new LinearLayout.LayoutParams(0,-2,1));light=button("—");light.setContentDescription("Lighting");lr.addView(light,new LinearLayout.LayoutParams(dp(79),dp(48)));light.setOnClickListener(v->{if(latest!=null){pulse(v);send(Protocol.lighting(!latest.light));}});add(l,lr);add(main,l);gap(main,6);
        render();
    }
    private void startScan(){
        if(ble==null)return;
        if(!ble.permitted()){
            String[] p=Build.VERSION.SDK_INT>=31?new String[]{Manifest.permission.BLUETOOTH_SCAN,Manifest.permission.BLUETOOTH_CONNECT}:new String[]{Manifest.permission.ACCESS_FINE_LOCATION};
            requestPermissions(p,22);return;
        }
        if(!ble.enabled()){try{startActivityForResult(new Intent(android.bluetooth.BluetoothAdapter.ACTION_REQUEST_ENABLE),23);}catch(RuntimeException e){conn.setText("Enable Bluetooth in settings");}return;}
        getPreferences(0).edit().putBoolean("paused",false).apply();devices.removeAllViews();seen.clear();ble.scan();
    }
    @Override public void onRequestPermissionsResult(int r,String[] p,int[] g){super.onRequestPermissionsResult(r,p,g);if(r==22&&ble!=null&&ble.permitted())startScan();else if(r==22)conn.setText("Nearby devices permission required");}
    @Override protected void onActivityResult(int r,int c,Intent d){super.onActivityResult(r,c,d);if(r==23&&ble!=null&&ble.enabled())startScan();if(r==42&&overlayPermissionPending){overlayPermissionPending=false;if(Settings.canDrawOverlays(this))enableOverlay();}}
    @Override public void state(String s,boolean connected){linked=connected;conn.setText(s);conn.setTextColor(connected?0xff83dca5:MUTED);scan.setVisibility(connected?View.GONE:View.VISIBLE);scan.setText(s.startsWith("Scanning")?"Stop scan":ble!=null&&ble.hasLink()?"Disconnect":"Scan cooler");if(s.startsWith("Connecting")||s.startsWith("Connected")||s.startsWith("Discovering")||s.startsWith("Negotiating")||s.startsWith("Enabling")){devices.removeAllViews();seen.clear();}if(!connected){latest=null;lastUpdate=0;pendingMode=0;pendingUntil=0;voltageDragging=false;targetDirty=false;}render();}
    @Override public void found(BluetoothDevice d,int rssi){
        String addr=d.getAddress(),name=d.getName();if(name==null||name.isEmpty())name="BLE cooler";
        TextView tile=seen.get(addr);if(tile==null){tile=button(name);seen.put(addr,tile);gap(devices,7);add(devices,tile);tile.setOnClickListener(v->{devices.removeAllViews();seen.clear();ble.connect(d);});}
        tile.setText(name+"  •  "+rssi+" dBm\n"+addr);
    }
    @Override public void status(Protocol.Status s){boolean initial=latest==null;latest=s;lastUpdate=SystemClock.elapsedRealtime();if(pendingMode==s.mode&&s.power){pendingMode=0;pendingUntil=0;}
        if(!dragging&&(initial||!targetDirty||targetPanel.getVisibility()!=View.VISIBLE)){chosenTarget=Math.max(-25,Math.min(25,Math.round(s.target)));target.setProgress(chosenTarget+25);targetValue.setText(chosenTarget+" °C");}
        render();
    }
    private void choose(int n){
        if(ble==null||latest==null||!latest.power||!ble.usable())return;
        if(ble.command(Protocol.mode(n))){pendingMode=n;pendingUntil=SystemClock.elapsedRealtime()+8000;targetDirty=false;render();}
        else {pendingMode=0;pendingUntil=0;render();notice.setText("Command not sent · check connection");}
    }
    private void send(byte[] data){if(ble!=null&&ble.command(data)){notice.setText("Command sent · waiting for sensor confirmation");}else notice.setText("No fresh telemetry · command not sent");}
    private String fmt(float n,String unit){return String.format(Locale.US,"%.1f %s",n,unit);}
    private void render(){
        boolean valid=latest!=null&&lastUpdate>0&&SystemClock.elapsedRealtime()-lastUpdate<9000;
        setText(cold,valid?fmt(latest.cold,"°C"):"— °C");setText(hot,valid?fmt(latest.hot,"°C"):"— °C");setText(watts,valid?fmt(latest.watts,"W"):"— W");setText(amps,valid?fmt(latest.amps,"A"):"— A");setText(input,valid?fmt(latest.input,"V"):"— V");setText(output,valid?fmt(latest.output,"V"):"— V");thermal.update(valid,valid?latest.cold:0,valid?latest.hot:0);
        setText(power,!valid?"—":latest.power?"ON":"OFF");setText(light,!valid?"—":latest.light?"ON":"OFF");int powerState=!valid?0:latest.power?2:1;int lightState=!valid?0:latest.light?2:1;if(renderedPower!=powerState){renderedPower=powerState;power.setBackground(new RippleDrawable(ColorStateList.valueOf(0x44ffffff),shape(powerState==2?ICE:PANEL,LINE,24),null));power.setContentDescription("Cooler power "+power.getText());}if(renderedLight!=lightState){renderedLight=lightState;light.setBackground(new RippleDrawable(ColorStateList.valueOf(0x44ffffff),shape(lightState==2?ICE:PANEL,LINE,24),null));light.setContentDescription("Lighting "+light.getText());}
        int active=valid?latest.mode:0;
        boolean expired=pendingMode!=0&&SystemClock.elapsedRealtime()>=pendingUntil;
        if(expired||!valid||!latest.power){pendingMode=0;pendingUntil=0;}
        int shown=pendingMode!=0?pendingMode:active;
        modeStatus.setText(!valid?"—":!latest.power?"Off":pendingMode!=0?"Switching…":active>0?MODES[active-1]:"Unknown");
        boolean enabled=valid&&latest.power;if(renderedMode!=shown||renderedEnabled!=enabled){renderedMode=shown;renderedEnabled=enabled;for(int i=0;i<5;i++){boolean selected=enabled&&shown==i+1;mode[i].setBackground(new RippleDrawable(ColorStateList.valueOf(0x44ffffff),shape(selected?0xff17366c:PANEL,selected?ICE:LINE,10),null));mode[i].setTextColor(selected?WHITE:MUTED);icon(mode[i],MODES[i],selected?0xffabc5ff:MUTED,true);mode[i].setEnabled(enabled);mode[i].setAlpha(enabled?1f:.48f);}}
        power.setVisibility(valid?View.VISIBLE:View.GONE);scan.setVisibility(valid?View.GONE:View.VISIBLE);power.setEnabled(valid);light.setEnabled(valid);power.setAlpha(valid?1f:.5f);light.setAlpha(valid?1f:.5f);
        boolean preset=valid&&latest.power&&shown>=1&&shown<=4;
        voltage.setEnabled(preset);voltage.setAlpha(preset?1f:.45f);
        if(!voltageDragging){
            if(preset){voltage.animateTo(shown-1);voltageValue.setText(Protocol.presetVoltage(shown)+" V");voltageHint.setText("");voltageHint.setVisibility(View.GONE);}
            else{voltageHint.setVisibility(View.VISIBLE);voltage.setProgress(0);voltage.snapVisual(0);voltageValue.setText(valid&&latest.power&&shown==Protocol.AI?fmt(latest.output,"V"):"— V");voltageHint.setText(valid&&latest.power&&shown==Protocol.AI?"Automatically adjusted by AI":"Connect and power on the cooler");}
        }
        targetPanel.setVisibility(valid&&latest.power&&active==Protocol.AI&&shown==Protocol.AI?View.VISIBLE:View.GONE);
        if(!valid)notice.setText("Connect a compatible cooler to enable controls.");
        else if(expired)notice.setText("Profile not confirmed · showing device status.");
        else if(pendingMode!=0)notice.setText("Requesting "+MODES[pendingMode-1]+" · waiting for telemetry");
        else if(active==Protocol.OVERCLOCK&&latest.power)notice.setText("Overclock active · keep airflow clear and check for condensation.");
        else notice.setText("Controls follow the cooler's firmware limits.");
    }
    private final Runnable tick=new Runnable(){public void run(){if(!isFinishing()){render();h.postDelayed(this,1000);}}};
    @Override protected void onDestroy(){h.removeCallbacksAndMessages(null);if(service!=null)service.detach(this);if(bound){unbindService(serviceConnection);bound=false;}ble=null;service=null;super.onDestroy();}
}
