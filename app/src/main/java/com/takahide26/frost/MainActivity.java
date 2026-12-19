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
    private static final int BG=0xff000000,PANEL=0xff080d10,LINE=0xff24343b,WHITE=0xfff2f8fa,MUTED=0xff9aaab1,ICE=0xff55e4f4,HEAT=0xffff8490;
    private BleController ble;private Protocol.Status latest;private FrostService service;private boolean bound,overlayPermissionPending;
    private final ServiceConnection serviceConnection=new ServiceConnection(){
        @Override public void onServiceConnected(ComponentName n,IBinder b){service=((FrostService.LocalBinder)b).service();ble=service.controller();service.attach(MainActivity.this);service.autoScan(getPreferences(0).getBoolean("paused",false));}
        @Override public void onServiceDisconnected(ComponentName n){service=null;ble=null;state("Service disconnected",false);}
    };
    private TextView conn,scan,cold,hot,input,output,watts,amps,power,light,modeStatus,targetValue,notice,applyTarget,voltageValue,voltageHint;
    private final TextView[] mode=new TextView[5];private LinearLayout devices,targetPanel;
    private SeekBar target;private PresetBar voltage;private boolean linked,dragging,targetDirty,voltageDragging; private SignalChart thermal;  private int renderedPower=-1,renderedLight=-1; private int renderedMode=-99; private boolean renderedEnabled; private int pendingMode; private long pendingUntil;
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
    /** Rolling real-sample history: never invents points or bridges missing telemetry. */
    private class SignalChart extends View {
        final Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);
        final ArrayDeque<Sample> samples=new ArrayDeque<>();
        class Sample { final long at; final float cold,hot; Sample(long a,float c,float h){at=a;cold=c;hot=h;} }
        SignalChart(){super(MainActivity.this);setContentDescription("Temperature history, waiting for telemetry");}
        void record(long at,float c,float h){
            if(!samples.isEmpty()&&at==samples.peekLast().at)samples.removeLast();
            samples.addLast(new Sample(at,c,h));while(samples.size()>600)samples.removeFirst();postInvalidateOnAnimation();
        }
        void clear(){samples.clear();setContentDescription("Temperature history unavailable");invalidate();}
        void update(boolean valid,float c,float h){
            long now=SystemClock.elapsedRealtime();while(!samples.isEmpty()&&samples.peekFirst().at<now-60000)samples.removeFirst();
            setContentDescription(valid?String.format(Locale.US,"Last 60 seconds. Cold %.1f degrees, hot %.1f degrees",c,h):"Last 60 seconds. Waiting for fresh telemetry");postInvalidateOnAnimation();
        }
        void series(Canvas canvas,long now,float l,float r,float t,float b,float low,float high,boolean isCold,int color){
            Path path=new Path();Sample previous=null;float px=0,py=0;
            for(Sample s:samples){float v=isCold?s.cold:s.hot;float x=l+(r-l)*(s.at-(now-60000))/60000f;float y=b-(b-t)*(v-low)/(high-low);
                if(previous==null||s.at-previous.at>9000)path.moveTo(x,y);else path.lineTo(x,y);
                previous=s;px=x;py=y;}
            p.setColor(color);p.setStrokeWidth(dp(2));p.setStrokeCap(Paint.Cap.ROUND);p.setStrokeJoin(Paint.Join.ROUND);p.setStyle(Paint.Style.STROKE);
            canvas.drawPath(path,p);p.setStyle(Paint.Style.FILL);if(previous!=null)canvas.drawCircle(px,py,dp(3.5f),p);
        }
        @Override protected void onDraw(Canvas c){
            super.onDraw(c);long now=SystemClock.elapsedRealtime();float l=dp(34),r=getWidth()-dp(12),t=dp(12),b=getHeight()-dp(25);if(r<=l||b<=t)return;
            float low=-20,high=50;for(Sample s:samples){low=Math.min(low,(float)Math.floor(Math.min(s.cold,s.hot)/10)*10);high=Math.max(high,(float)Math.ceil(Math.max(s.cold,s.hot)/10)*10);}
            float step=high-low>100?20:10;low=(float)Math.floor(low/step)*step;high=(float)Math.ceil(high/step)*step;
            p.setTextSize(dp(10));p.setStrokeWidth(dp(1));p.setStyle(Paint.Style.FILL);
            for(float v=low;v<=high+.01f;v+=step){float y=b-(b-t)*(v-low)/(high-low);p.setColor(v==0?0xff344b54:0xff142329);c.drawLine(l,y,r,y,p);p.setColor(MUTED);p.setTextAlign(Paint.Align.RIGHT);c.drawText(String.format(Locale.US,"%.0f",v),l-dp(7),y+dp(3),p);}
            String[] times={"−60s","−30s","Now"};for(int n=0;n<3;n++){float x=l+(r-l)*n/2f;p.setColor(0xff142329);c.drawLine(x,t,x,b,p);p.setColor(MUTED);p.setTextAlign(n==0?Paint.Align.LEFT:n==2?Paint.Align.RIGHT:Paint.Align.CENTER);c.drawText(times[n],x,b+dp(17),p);}
            c.save();c.clipRect(l,t-dp(4),r+dp(4),b+dp(4));series(c,now,l,r,t,b,low,high,true,ICE);series(c,now,l,r,t,b,low,high,false,HEAT);c.restore();
            if(samples.isEmpty()){p.setColor(MUTED);p.setTextAlign(Paint.Align.CENTER);p.setTextSize(dp(12));c.drawText("Waiting for telemetry",(l+r)/2,(t+b)/2,p);}
        }
    }
    /** Native seek interaction/accessibility, custom drawing with accurately aligned detents. */
    private class PresetBar extends SeekBar {
        final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
        float visual;ValueAnimator transition;
        PresetBar(){super(MainActivity.this);setMax(3);setPadding(dp(22),0,dp(22),0);setSplitTrack(false);setContentDescription("Voltage preset: 5, 9, 12, 14 volts");}
        void snapVisual(int value){if(transition!=null)transition.cancel();visual=value;invalidate();}
        void animateTo(int n){if(getProgress()==n)return;if(transition!=null)transition.cancel();setProgress(n);transition=ValueAnimator.ofFloat(visual,n);transition.setDuration(180);transition.setInterpolator(new DecelerateInterpolator());transition.addUpdateListener(a->{visual=(Float)a.getAnimatedValue();postInvalidateOnAnimation();});transition.start();}
        @Override protected synchronized void onDraw(Canvas c){
            float l=getPaddingLeft(),r=getWidth()-getPaddingRight();if(r<=l)return;
            paint.setStyle(Paint.Style.FILL);paint.setStrokeCap(Paint.Cap.ROUND);
            float selected=l+(r-l)*Math.max(0f,Math.min(3f,visual))/3f;
            for(int n=0;n<=18;n++){float x=l+(r-l)*n/18f;boolean main=n%6==0;paint.setColor(main?0xff8ca8b2:0xff344b52);paint.setStrokeWidth(dp(main?2:1));c.drawLine(x,dp(main?12:19),x,dp(30),paint);}
            if(isEnabled()){paint.setColor(ICE);paint.setStrokeWidth(dp(4));c.drawLine(selected,dp(5),selected,dp(32),paint);}
            String[] marks={"5V","9V","12V","14V"};paint.setTextSize(dp(11));paint.setTextAlign(Paint.Align.CENTER);
            for(int n=0;n<4;n++){float x=l+(r-l)*n/3f;paint.setColor(n==getProgress()&&isEnabled()?ICE:MUTED);c.drawText(marks[n],x,dp(49),paint);}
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
        item.setBackground(new RippleDrawable(ColorStateList.valueOf(0x2855e4f4),shape(0xff080c0e,0,12),null));
        TextView mark=text("",15,ICE);icon(mark,glyph,0xff82d6df,false);item.addView(mark,new LinearLayout.LayoutParams(dp(37),dp(32)));
        LinearLayout labels=col();TextView name=text(title,15,WHITE);name.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));add(labels,name);
        if(!subtitle.isEmpty()){gap(labels,4);add(labels,text(subtitle,11,MUTED));}
        item.addView(labels,new LinearLayout.LayoutParams(0,-2,1));TextView arrow=text("›",22,MUTED);item.addView(arrow);
        item.setOnClickListener(v->{popup.dismiss();action.run();});add(menu,item);gap(menu,4);
    }
    private void settings(View anchor){
        LinearLayout menu=col();menu.setPadding(dp(9),dp(9),dp(9),dp(8));
        PopupWindow popup=new PopupWindow(menu,Math.min(dp(280),getResources().getDisplayMetrics().widthPixels-dp(24)),-2,true);
        popup.setBackgroundDrawable(shape(0xff080b0d,0xff283b42,20));popup.setElevation(dp(12));popup.setOutsideTouchable(true);popup.setClippingEnabled(true);
        TextView title=text("Settings",17,WHITE);title.setTypeface(Typeface.DEFAULT,Typeface.BOLD);title.setPadding(dp(11),dp(7),dp(11),dp(9));add(menu,title);
        boolean hasLink=ble!=null&&ble.hasLink();boolean active=service!=null&&service.overlayActive();
        menuItem(menu,popup,"Bluetooth","Device",hasLink?"Disconnect":"Scan for cooler",()->scan.performClick());
        menuItem(menu,popup,"Settings","Game overlay",active?"Enabled · tap to stop":"Disabled · tap to enable",()->{if(service!=null&&service.overlayActive())service.disableOverlay();else enableOverlay();});
        menuItem(menu,popup,"Input","Release downloads","GitHub",()->startActivity(new Intent(Intent.ACTION_VIEW,Uri.parse("https://github.com/takahide26/Frost/releases"))));
        TextView version=text("FROST  ·  0.4.0-alpha",11,MUTED);version.setGravity(Gravity.CENTER);version.setPadding(0,dp(8),0,dp(6));add(menu,version);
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
    private TextView button(String s){TextView t=text(s,15,WHITE);t.setGravity(Gravity.CENTER);t.setMinHeight(dp(48));t.setPadding(dp(10),dp(10),dp(10),dp(10));t.setBackground(new RippleDrawable(ColorStateList.valueOf(0x3355e4f4),shape(PANEL,LINE,10),null));return t;}
    private LinearLayout col(){LinearLayout l=new LinearLayout(this);l.setOrientation(LinearLayout.VERTICAL);return l;}
    private LinearLayout row(){LinearLayout l=new LinearLayout(this);l.setOrientation(LinearLayout.HORIZONTAL);l.setGravity(Gravity.CENTER_VERTICAL);return l;}
    private void gap(LinearLayout l,int n){View v=new View(this);l.addView(v,new LinearLayout.LayoutParams(1,dp(n)));}
    private void add(LinearLayout l,View v){l.addView(v,new LinearLayout.LayoutParams(-1,-2));}
    private void weight(LinearLayout l,View v){LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(0,-2,1);p.setMargins(dp(3),0,dp(3),0);l.addView(v,p);}
    private LinearLayout panel(){LinearLayout l=col();l.setPadding(dp(12),dp(11),dp(12),dp(11));l.setBackground(shape(PANEL,LINE,12));return l;}
    private TextView metric(LinearLayout parent,String label,String start,int color){LinearLayout l=col();l.setPadding(dp(8),dp(9),dp(8),dp(9));add(l,text(label,12,MUTED));gap(l,6);TextView v=text(start,25,color);v.setTypeface(Typeface.create("sans-serif-light",Typeface.NORMAL));add(l,v);weight(parent,l);return v;}
    private LinearLayout flowNode(){LinearLayout l=col();l.setGravity(Gravity.CENTER);l.setPadding(dp(3),dp(6),dp(3),dp(6));l.setBackground(shape(0xff080e10,0xff31535c,12));return l;}
    private TextView centerLabel(String label){TextView t=text(label,12,MUTED);t.setGravity(Gravity.CENTER);return t;}
    private TextView flowValue(String label,int size){TextView t=text(label,size,WHITE);t.setTypeface(Typeface.DEFAULT,Typeface.BOLD);t.setGravity(Gravity.CENTER);t.setMaxLines(1);t.setAutoSizeTextTypeUniformWithConfiguration(12,size,1,android.util.TypedValue.COMPLEX_UNIT_SP);return t;}
    private void flowArrow(LinearLayout l){TextView arrow=text("→",22,ICE);arrow.setGravity(Gravity.CENTER);l.addView(arrow,new LinearLayout.LayoutParams(dp(22),-2));}
    private LinearLayout dockControl(String label,String glyph,TextView state){LinearLayout l=row();l.setPadding(dp(8),dp(4),dp(6),dp(4));l.setBackground(shape(PANEL,LINE,14));TextView title=text(label,13,WHITE);icon(title,glyph,ICE,false);title.setCompoundDrawablePadding(dp(4));l.addView(title,new LinearLayout.LayoutParams(0,-2,1));state.setTextSize(13);state.setPadding(0,0,0,0);l.addView(state,new LinearLayout.LayoutParams(dp(50),dp(48)));l.setOnClickListener(v->{if(state.isEnabled())state.performClick();});return l;}
    private void build(){
        ScrollView sc=new ScrollView(this);sc.setFillViewport(true);sc.setBackgroundColor(BG);sc.setVerticalScrollBarEnabled(false);
        LinearLayout main=col();main.setPadding(dp(14),dp(12),dp(14),dp(18));sc.addView(main);
        sc.setOnApplyWindowInsetsListener((v,insets)->{android.graphics.Insets i=Build.VERSION.SDK_INT>=30?insets.getInsets(WindowInsets.Type.systemBars()):null;if(i!=null)v.setPadding(i.left,i.top,i.right,i.bottom);else v.setPadding(0,insets.getSystemWindowInsetTop(),0,insets.getSystemWindowInsetBottom());return insets;});
        setContentView(sc);
        LinearLayout head=row();TextView slash=text("❄",19,ICE);head.addView(slash);TextView logo=text(" FROST",23,WHITE);logo.setTypeface(Typeface.create("sans-serif-black",Typeface.BOLD));logo.setLetterSpacing(.035f);head.addView(logo,new LinearLayout.LayoutParams(-2,-2));
        View separator=new View(this);separator.setBackgroundColor(LINE);LinearLayout.LayoutParams sep=new LinearLayout.LayoutParams(dp(1),dp(32));sep.setMargins(dp(10),0,dp(10),0);head.addView(separator,sep);
        LinearLayout deviceTitle=col();TextView name=text("X8 Pro",16,WHITE);name.setTypeface(Typeface.DEFAULT,Typeface.BOLD);icon(name,"Bluetooth",ICE,false);name.setCompoundDrawablePadding(dp(4));add(deviceTitle,name);gap(deviceTitle,3);conn=text("Disconnected",11,MUTED);conn.setMaxLines(2);add(deviceTitle,conn);head.addView(deviceTitle,new LinearLayout.LayoutParams(0,-2,1));
        TextView gear=text("",16,WHITE);gear.setGravity(Gravity.CENTER);gear.setPadding(dp(9),dp(9),dp(9),dp(9));icon(gear,"Settings",WHITE,false);gear.setContentDescription("Settings");gear.setOnClickListener(this::settings);head.addView(gear,new LinearLayout.LayoutParams(dp(44),dp(48)));add(main,head);gap(main,7);
        LinearLayout connection=col();
        scan=button("Scan cooler");LinearLayout.LayoutParams scanLayout=new LinearLayout.LayoutParams(-1,-2);scanLayout.topMargin=dp(8);connection.addView(scan,scanLayout);scan.setOnClickListener(v->{if(ble==null)return;if(ble.hasLink()){getPreferences(0).edit().putBoolean("paused",true).apply();ble.disconnect();}else startScan();});
        devices=col();add(connection,devices);add(main,connection);gap(main,16);
        TextView chartTitle=text("Temperature  /  °C",13,MUTED);chartTitle.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));add(main,chartTitle);gap(main,9);
        LinearLayout readouts=row();cold=text("Cold  — °C",15,ICE);hot=text("Hot  — °C",15,HEAT);cold.setTypeface(Typeface.DEFAULT,Typeface.BOLD);hot.setTypeface(Typeface.DEFAULT,Typeface.BOLD);cold.setMaxLines(1);hot.setMaxLines(1);hot.setGravity(Gravity.END);readouts.addView(cold,new LinearLayout.LayoutParams(0,-2,1));readouts.addView(hot,new LinearLayout.LayoutParams(0,-2,1));add(main,readouts);
        thermal=new SignalChart();main.addView(thermal,new LinearLayout.LayoutParams(-1,dp(205)));gap(main,14);
        LinearLayout flow=row();
        LinearLayout source=flowNode();add(source,centerLabel("Input"));input=flowValue("— V",17);add(source,input);flow.addView(source,new LinearLayout.LayoutParams(0,dp(76),1));flowArrow(flow);
        LinearLayout chip=flowNode();chip.setBackground(shape(0xff09181c,0xff4898a5,12));watts=flowValue("— W",19);watts.setContentDescription("Power");icon(watts,"Power",ICE,false);watts.setCompoundDrawablePadding(dp(3));amps=flowValue("— A",14);amps.setContentDescription("Current");add(chip,watts);gap(chip,3);add(chip,amps);flow.addView(chip,new LinearLayout.LayoutParams(0,dp(82),1.18f));flowArrow(flow);
        LinearLayout sink=flowNode();add(sink,centerLabel("Output"));output=flowValue("— V",17);add(sink,output);flow.addView(sink,new LinearLayout.LayoutParams(0,dp(76),1));add(main,flow);gap(main,21);
        LinearLayout p=col();p.setPadding(dp(10),dp(12),dp(10),dp(12));p.setBackground(shape(0xff070b0d,LINE,22));
        LinearLayout modesHeader=row();TextView modeTitle=text("Cooling mode",13,MUTED);modesHeader.addView(modeTitle,new LinearLayout.LayoutParams(0,-2,1));modeStatus=text("—",12,ICE);modeStatus.setGravity(Gravity.END);modesHeader.addView(modeStatus);add(p,modesHeader);gap(p,10);
        LinearLayout m=row();m.setBackground(shape(0xff070b0d,LINE,18));m.setPadding(dp(3),dp(3),dp(3),dp(3));
        for(int k=0;k<5;k++){final int n=k+1;mode[k]=button(MODES[k]);mode[k].setTextSize(11);mode[k].setAutoSizeTextTypeUniformWithConfiguration(9,12,1,android.util.TypedValue.COMPLEX_UNIT_SP);mode[k].setPadding(dp(1),dp(7),dp(1),dp(7));mode[k].setMinHeight(dp(52));mode[k].setMaxLines(2);m.addView(mode[k],new LinearLayout.LayoutParams(0,dp(54),1));mode[k].setOnClickListener(v->{pulse(v);choose(n);});}add(p,m);gap(p,18);
        LinearLayout voltageCard=col();
        LinearLayout voltageHeader=row();TextView voltageLabel=text("Voltage",15,MUTED);icon(voltageLabel,"Voltage",ICE,false);voltageHeader.addView(voltageLabel,new LinearLayout.LayoutParams(0,-2,1));voltageValue=text("— V",26,ICE);voltageValue.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));voltageHeader.addView(voltageValue);add(voltageCard,voltageHeader);gap(voltageCard,8);
        voltage=new PresetBar();voltageCard.addView(voltage,new LinearLayout.LayoutParams(-1,dp(57)));
        voltageHint=text("Voltage follows selected cooling profile",12,MUTED);add(voltageCard,voltageHint);add(p,voltageCard);gap(p,8);
        voltage.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
            public void onStartTrackingTouch(SeekBar s){voltageDragging=true;}
            public void onStopTrackingTouch(SeekBar s){voltageDragging=false;if(latest!=null&&latest.power&&ble!=null&&ble.usable()&&s.isEnabled())choose(s.getProgress()+1);else render();}
            public void onProgressChanged(SeekBar s,int progress,boolean user){if(user){voltageHint.setVisibility(View.VISIBLE);voltage.snapVisual(progress);voltageValue.setText(String.format(Locale.US,"%.1f V",(float)Protocol.presetVoltage(progress+1)));voltageHint.setText("Release to select "+MODES[progress]);if(!voltageDragging&&s.isEnabled()&&ble!=null&&ble.usable())choose(progress+1);}}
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
        LinearLayout dock=row();
        power=button("—");power.setContentDescription("Cooler power");light=button("—");light.setContentDescription("Lighting");
        power.setOnClickListener(v->{if(latest!=null){pulse(v);send(Protocol.power(!latest.power));}});
        light.setOnClickListener(v->{if(latest!=null){pulse(v);send(Protocol.lighting(!latest.light));}});
        dock.addView(dockControl("Power","Switch",power),new LinearLayout.LayoutParams(0,-2,1));View space=new View(this);dock.addView(space,new LinearLayout.LayoutParams(dp(8),1));dock.addView(dockControl("Lighting","Lighting",light),new LinearLayout.LayoutParams(0,-2,1));add(main,dock);gap(main,8);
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
    @Override public void state(String s,boolean connected){linked=connected;conn.setText(s);conn.setTextColor(connected?0xff83dca5:MUTED);scan.setVisibility(connected?View.GONE:View.VISIBLE);scan.setText(s.startsWith("Scanning")?"Stop scan":ble!=null&&ble.hasLink()?"Disconnect":"Scan cooler");if(s.startsWith("Connecting")||s.startsWith("Connected")||s.startsWith("Discovering")||s.startsWith("Negotiating")||s.startsWith("Enabling")){devices.removeAllViews();seen.clear();}if(!connected){thermal.clear();latest=null;lastUpdate=0;pendingMode=0;pendingUntil=0;voltageDragging=false;targetDirty=false;}render();}
    @Override public void found(BluetoothDevice d,int rssi){
        String addr=d.getAddress(),name=d.getName();if(name==null||name.isEmpty())name="BLE cooler";
        TextView tile=seen.get(addr);if(tile==null){tile=button(name);seen.put(addr,tile);gap(devices,7);add(devices,tile);tile.setOnClickListener(v->{devices.removeAllViews();seen.clear();ble.connect(d);});}
        tile.setText(name+"  •  "+rssi+" dBm\n"+addr);
    }
    @Override public void status(Protocol.Status s){boolean initial=latest==null;latest=s;lastUpdate=SystemClock.elapsedRealtime();thermal.record(lastUpdate,s.cold,s.hot);if(pendingMode==s.mode&&s.power){pendingMode=0;pendingUntil=0;}
        if(!dragging&&(initial||!targetDirty||targetPanel.getVisibility()!=View.VISIBLE)){chosenTarget=Math.max(-25,Math.min(25,Math.round(s.target)));target.setProgress(chosenTarget+25);targetValue.setText(chosenTarget+" °C");}
        render();
    }
    private void choose(int n){
        if(ble==null||latest==null||!latest.power||!ble.usable())return;
        if(ble.command(Protocol.mode(n))){pendingMode=n;pendingUntil=SystemClock.elapsedRealtime()+8000;targetDirty=false;render();}
        else {pendingMode=0;pendingUntil=0;render();notice.setVisibility(View.VISIBLE);notice.setText("Command not sent · check connection");}
    }
    private void send(byte[] data){notice.setVisibility(View.VISIBLE);if(ble!=null&&ble.command(data)){notice.setText("Command sent · waiting for sensor confirmation");}else notice.setText("No fresh telemetry · command not sent");}
    private String fmt(float n,String unit){return String.format(Locale.US,"%.1f %s",n,unit);}
    private void render(){
        boolean valid=latest!=null&&lastUpdate>0&&SystemClock.elapsedRealtime()-lastUpdate<9000;
        setText(cold,valid?"Cold  "+fmt(latest.cold,"°C"):"Cold  — °C");setText(hot,valid?"Hot  "+fmt(latest.hot,"°C"):"Hot  — °C");setText(watts,valid?fmt(latest.watts,"W"):"— W");setText(amps,valid?fmt(latest.amps,"A"):"— A");setText(input,valid?fmt(latest.input,"V"):"— V");setText(output,valid?fmt(latest.output,"V"):"— V");watts.setContentDescription("Power "+watts.getText());amps.setContentDescription("Current "+amps.getText());thermal.update(valid,valid?latest.cold:0,valid?latest.hot:0);
        setText(power,!valid?"—":latest.power?"ON":"OFF");setText(light,!valid?"—":latest.light?"ON":"OFF");int powerState=!valid?0:latest.power?2:1;int lightState=!valid?0:latest.light?2:1;if(renderedPower!=powerState){renderedPower=powerState;power.setBackground(new RippleDrawable(ColorStateList.valueOf(0x44ffffff),shape(powerState==2?0xff103236:PANEL,powerState==2?ICE:LINE,12),null));power.setContentDescription("Cooler power "+power.getText());}if(renderedLight!=lightState){renderedLight=lightState;light.setBackground(new RippleDrawable(ColorStateList.valueOf(0x44ffffff),shape(lightState==2?0xff103236:PANEL,lightState==2?ICE:LINE,12),null));light.setContentDescription("Lighting "+light.getText());}
        int active=valid?latest.mode:0;
        boolean expired=pendingMode!=0&&SystemClock.elapsedRealtime()>=pendingUntil;
        if(expired||!valid||!latest.power){pendingMode=0;pendingUntil=0;}
        int shown=pendingMode!=0?pendingMode:active;
        setText(modeStatus,!valid?"—":!latest.power?"Off":pendingMode!=0?"Switching…":active>0?MODES[active-1]:"Unknown");
        boolean enabled=valid&&latest.power;if(renderedMode!=shown||renderedEnabled!=enabled){renderedMode=shown;renderedEnabled=enabled;for(int i=0;i<5;i++){boolean selected=enabled&&shown==i+1;mode[i].setBackground(new RippleDrawable(ColorStateList.valueOf(0x44ffffff),shape(selected?0xff123238:0xff070b0d,selected?ICE:0,14),null));mode[i].setTextColor(selected?ICE:MUTED);mode[i].setEnabled(enabled);mode[i].setAlpha(enabled?1f:.48f);}}
        power.setVisibility(View.VISIBLE);scan.setVisibility(valid?View.GONE:View.VISIBLE);power.setEnabled(valid);light.setEnabled(valid);power.setTextColor(powerState==2?ICE:WHITE);light.setTextColor(lightState==2?ICE:WHITE);power.setAlpha(valid?1f:.5f);light.setAlpha(valid?1f:.5f);
        boolean preset=valid&&latest.power&&shown>=1&&shown<=4;
        voltage.setEnabled(preset);voltage.setAlpha(preset?1f:.45f);
        if(!voltageDragging){
            if(preset){voltage.animateTo(shown-1);voltageValue.setText(String.format(Locale.US,"%.1f V",(float)Protocol.presetVoltage(shown)));voltageHint.setText("");voltageHint.setVisibility(View.GONE);}
            else{voltageHint.setVisibility(View.VISIBLE);voltage.setProgress(0);voltage.snapVisual(0);voltageValue.setText(valid&&latest.power&&shown==Protocol.AI?fmt(latest.output,"V"):"— V");voltageHint.setText(valid&&latest.power&&shown==Protocol.AI?"Automatically adjusted by AI":"Connect and power on the cooler");}
        }
        targetPanel.setVisibility(valid&&latest.power&&active==Protocol.AI&&shown==Protocol.AI?View.VISIBLE:View.GONE);
        if(!valid)notice.setText("Connect a compatible cooler to enable controls.");
        else if(expired)notice.setText("Profile not confirmed · showing device status.");
        else if(pendingMode!=0)notice.setText("Requesting "+MODES[pendingMode-1]+" · waiting for telemetry");
        else if(active==Protocol.OVERCLOCK&&latest.power)notice.setText("Overclock active · keep airflow clear and check for condensation.");
        else notice.setText("");
        notice.setVisibility(notice.length()==0?View.GONE:View.VISIBLE);
    }
    private final Runnable tick=new Runnable(){public void run(){if(!isFinishing()){render();h.postDelayed(this,1000);}}};
    @Override protected void onDestroy(){h.removeCallbacksAndMessages(null);if(service!=null)service.detach(this);if(bound){unbindService(serviceConnection);bound=false;}ble=null;service=null;super.onDestroy();}
}
