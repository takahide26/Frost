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
    private TextView conn,scan,input,output,watts,amps,modeStatus,targetValue,notice,applyTarget,rulerLabel; private Integer pendingTarget,queuedTarget;private long targetUntil;private boolean targetCanceled;private FrameLayout controlSlot;
    private TextView sessionTime,sessionCold,sessionHot,sessionAvg,sessionEnergy,sessionReset;
    private final TextView[] mode=new TextView[5];private LinearLayout devices;private ModeStrip modeStrip;private DockSwitch power,light;
    private RulerBar target,voltage;private boolean linked,dragging,targetDirty,voltageDragging; private SignalChart thermal;  private int renderedPower=-1,renderedLight=-1; private int renderedMode=-99; private boolean renderedEnabled; private int pendingMode; private long pendingUntil; private boolean renderedPending; private long errorUntil; private String errorMessage="";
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
                case "Reset":c.drawArc(4,4,20,20,-90,300,false,p);line(c,12,1,12,5,16,5);break;
            }c.restore();
        }
        @Override public void setAlpha(int a){p.setAlpha(a);}
        @Override public void setColorFilter(ColorFilter f){p.setColorFilter(f);}
        @Override public int getOpacity(){return PixelFormat.TRANSLUCENT;}
    }
    /** The first sample sits at 0s. After 60s, show the latest 60s without fabricating data. */
    private class SignalChart extends View {
        final Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);
        final ArrayDeque<Sample> samples=new ArrayDeque<>();
        long origin=-1;boolean fresh;float latestCold,latestHot;String coldBadge="",hotBadge="";
        class Sample { final long at; final float cold,hot; Sample(long a,float c,float h){at=a;cold=c;hot=h;} }
        SignalChart(){super(MainActivity.this);setContentDescription("Temperature history, waiting for telemetry");}
        long windowStart(long now){return origin<0?now:Math.max(origin,now-60000);}
        void record(long at,float c,float h){
            if(origin<0)origin=at;
            if(!samples.isEmpty()&&at==samples.peekLast().at)samples.removeLast();
            samples.addLast(new Sample(at,c,h));while(samples.size()>600)samples.removeFirst();postInvalidateOnAnimation();
        }
        void clear(){samples.clear();origin=-1;fresh=false;setContentDescription("Temperature history unavailable");invalidate();}
        void update(boolean valid,float c,float h){
            fresh=valid;latestCold=c;latestHot=h;if(valid){coldBadge=String.format(Locale.US,"%.1f°C Cold",c);hotBadge=String.format(Locale.US,"%.1f°C Hot",h);}long start=windowStart(SystemClock.elapsedRealtime());
            while(!samples.isEmpty()&&samples.peekFirst().at<start)samples.removeFirst();
            setContentDescription(valid?String.format(Locale.US,"60 second temperature chart. Cold %.1f degrees, hot %.1f degrees",c,h):"Temperature history. Waiting for fresh telemetry");postInvalidateOnAnimation();
        }
        float y(float value,float t,float b,float low,float high){return b-(b-t)*(value-low)/(high-low);}
        void fillSegment(Canvas c,Path line,float firstX,float lastX,float bottom,float top,int color){
            Path area=new Path(line);area.lineTo(lastX,bottom);area.lineTo(firstX,bottom);area.close();
            p.setStyle(Paint.Style.FILL);p.setShader(new LinearGradient(0,top,0,bottom,(color&0x00ffffff)|0x50000000,color&0x00ffffff,Shader.TileMode.CLAMP));c.drawPath(area,p);p.setShader(null);
        }
        void series(Canvas c,long start,float l,float r,float t,float b,float low,float high,boolean isCold,int color){
            Path path=new Path(),segment=new Path();Sample previous=null;float px=0,py=0,firstX=0;
            for(Sample s:samples){float v=isCold?s.cold:s.hot,x=l+(r-l)*(s.at-start)/60000f,yy=y(v,t,b,low,high);
                if(previous==null||s.at-previous.at>9000){if(previous!=null)fillSegment(c,segment,firstX,px,b,t,color);segment.reset();segment.moveTo(x,yy);path.moveTo(x,yy);firstX=x;}
                else{path.lineTo(x,yy);segment.lineTo(x,yy);}previous=s;px=x;py=yy;}
            if(previous!=null)fillSegment(c,segment,firstX,px,b,t,color);
            p.setColor(color);p.setStrokeWidth(dp(2.2f));p.setStrokeCap(Paint.Cap.ROUND);p.setStrokeJoin(Paint.Join.ROUND);p.setStyle(Paint.Style.STROKE);c.drawPath(path,p);p.setStyle(Paint.Style.FILL);if(previous!=null)c.drawCircle(px,py,dp(3.8f),p);
        }
        void badge(Canvas c,float x,float midpoint,float right,String value,String label,int color){
            float h=dp(26);RectF box=new RectF(x,midpoint-h/2,right,midpoint+h/2);
            p.setStyle(Paint.Style.FILL);p.setColor((color&0xffffff)|0x16000000);c.drawRoundRect(box,dp(7),dp(7),p);
            p.setStyle(Paint.Style.STROKE);p.setStrokeWidth(dp(1));p.setColor(color);c.drawRoundRect(box,dp(7),dp(7),p);
            p.setStyle(Paint.Style.FILL);p.setTextAlign(Paint.Align.CENTER);p.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));p.setTextSize(dp(11.5f));c.drawText(value,box.centerX(),midpoint+dp(4),p);p.setTypeface(Typeface.DEFAULT);
        }
        @Override protected void onDraw(Canvas c){
            super.onDraw(c);long start=windowStart(SystemClock.elapsedRealtime());float l=dp(28),r=getWidth()-dp(86),t=dp(9),b=getHeight()-dp(23);if(r<=l||b<=t)return;
            float low=-20,high=50;for(Sample s:samples){low=Math.min(low,(float)Math.floor(Math.min(s.cold,s.hot)/10)*10);high=Math.max(high,(float)Math.ceil(Math.max(s.cold,s.hot)/10)*10);}
            float step=high-low>100?20:10;low=(float)Math.floor(low/step)*step;high=(float)Math.ceil(high/step)*step;
            p.setTextSize(dp(11));p.setStrokeWidth(dp(1));p.setStyle(Paint.Style.FILL);p.setTypeface(Typeface.DEFAULT);
            for(float v=low;v<=high+.01f;v+=step){float yy=y(v,t,b,low,high);p.setColor(v==0?0xff344b54:0xff18282d);c.drawLine(l,yy,r,yy,p);p.setColor(MUTED);p.setTextAlign(Paint.Align.RIGHT);c.drawText(Integer.toString((int)v),l-dp(6),yy+dp(4),p);}
            String[] times={"0s","30s","60s"};for(int n=0;n<3;n++){float xx=l+(r-l)*n/2f;p.setColor(n==0?0xff45626b:0xff18282d);c.drawLine(xx,t,xx,b,p);p.setColor(MUTED);p.setTextAlign(Paint.Align.CENTER);c.drawText(times[n],xx,b+dp(17),p);}
            c.save();c.clipRect(l,t-dp(4),r+dp(4),b+dp(4));series(c,start,l,r,t,b,low,high,false,HEAT);series(c,start,l,r,t,b,low,high,true,ICE);c.restore();
            if(fresh){float a=Math.max(t+dp(13),Math.min(b-dp(13),y(latestHot,t,b,low,high))),d=Math.max(t+dp(13),Math.min(b-dp(13),y(latestCold,t,b,low,high)));
                if(Math.abs(a-d)<dp(29)){float mid=(a+d)/2;float top=Math.max(t+dp(13),Math.min(b-dp(42),mid-dp(15)));if(a<=d){a=top;d=top+dp(29);}else{d=top;a=top+dp(29);}}
                badge(c,r+dp(6),a,getWidth()-dp(1),hotBadge,"Hot",HEAT);
                badge(c,r+dp(6),d,getWidth()-dp(1),coldBadge,"Cold",ICE);
            }else if(samples.isEmpty()){p.setColor(MUTED);p.setTextAlign(Paint.Align.CENTER);p.setTextSize(dp(12));c.drawText("Waiting for telemetry",(l+r)/2,(t+b)/2,p);}
            if(fresh&&origin>=0&&SystemClock.elapsedRealtime()-origin>=60000&&isShown()&&hasWindowFocus())postInvalidateOnAnimation();
        }
    }
    /** Native seek interaction/accessibility, custom drawing with accurately aligned detents. */
    private class RulerBar extends SeekBar {
        final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);final boolean temperature;
        float visual,downVisual;ValueAnimator transition;OnSeekBarChangeListener listener;float downX;int downPreset;boolean moved,tracking;int animationTarget=-1;
        RulerBar(boolean temperature){super(MainActivity.this);this.temperature=temperature;setMax(temperature?50:3);setPadding(dp(6),0,dp(6),0);setSplitTrack(false);setContentDescription(temperature?"AI target temperature, minus 25 to plus 25 Celsius":"Voltage presets: 5, 9, 12, 14 volts");}
        float clamp(float n){return Math.max(0f,Math.min(getMax(),n));}
        void snapVisual(int value){if(transition!=null)transition.cancel();visual=value;postInvalidateOnAnimation();}
        void animateTo(int n){
            if(getProgress()!=n)setProgress(n);
            if(transition!=null&&transition.isRunning()&&animationTarget==n)return;
            if(transition!=null)transition.cancel();animationTarget=n;
            if(Math.abs(visual-n)<.001f){visual=n;postInvalidateOnAnimation();return;}
            transition=ValueAnimator.ofFloat(visual,(float)n);transition.setDuration(220);transition.setInterpolator(new DecelerateInterpolator(1.65f));
            transition.addUpdateListener(v->{visual=(Float)v.getAnimatedValue();postInvalidateOnAnimation();});transition.start();
        }
        @Override public void setOnSeekBarChangeListener(OnSeekBarChangeListener l){listener=l;super.setOnSeekBarChangeListener(l);}
        float spacing(){return temperature?Math.max(dp(10),getWidth()/25f):Math.max(dp(45),getWidth()/4.8f);}
        String rulerValue(int n){return temperature?(n-25)+"°C":Protocol.presetVoltage(n+1)+"V";}
        void selectTouch(int next){next=Math.max(0,Math.min(getMax(),next));if(next!=getProgress()){setProgress(next);if(listener!=null)listener.onProgressChanged(this,next,true);}}
        void dragTo(float touch){visual=clamp(downVisual+(downX-touch)/spacing());selectTouch(Math.round(visual));postInvalidateOnAnimation();}
        void cancelTracking(){
            if(!tracking)return;tracking=false;setProgress(downPreset);animateTo(downPreset);if(getParent()!=null)getParent().requestDisallowInterceptTouchEvent(false);
            if(temperature){targetCanceled=true;if(listener!=null)listener.onStopTrackingTouch(this);}
            else{voltageDragging=false;render();}
        }
        @Override public boolean onTouchEvent(MotionEvent e){
            if(!isEnabled()){cancelTracking();return false;}
            switch(e.getActionMasked()){
                case MotionEvent.ACTION_DOWN:
                    if(transition!=null)transition.cancel();downX=e.getX();downVisual=visual;downPreset=getProgress();moved=false;tracking=true;
                    if(temperature)targetCanceled=false;
                    getParent().requestDisallowInterceptTouchEvent(true);if(listener!=null)listener.onStartTrackingTouch(this);return true;
                case MotionEvent.ACTION_MOVE:
                    if(!tracking)return false;if(Math.abs(e.getX()-downX)>dp(4))moved=true;
                    if(moved)dragTo(e.getX());return true;
                case MotionEvent.ACTION_UP:
                    if(!tracking)return false;
                    if(moved)dragTo(e.getX());else selectTouch(Math.round(clamp(visual+(e.getX()-getWidth()/2f)/spacing())));
                    tracking=false;animateTo(getProgress());if(listener!=null)listener.onStopTrackingTouch(this);getParent().requestDisallowInterceptTouchEvent(false);performClick();return true;
                case MotionEvent.ACTION_CANCEL:cancelTracking();return true;
            }return true;
        }
        @Override public boolean performClick(){super.performClick();return true;}
        @Override protected synchronized void onDraw(Canvas c){
            float center=getWidth()/2f,step=spacing();int sub=temperature?1:6,majorEvery=temperature?5:6;
            paint.setStyle(Paint.Style.FILL);paint.setStrokeCap(Paint.Cap.ROUND);paint.setTextSize(dp(12));paint.setTextAlign(Paint.Align.CENTER);paint.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));
            c.save();c.clipRect(dp(6),0,getWidth()-dp(6),getHeight());
            for(int n=0;n<=getMax()*sub;n++){float x=center+(n/(float)sub-visual)*step;boolean major=n%majorEvery==0;paint.setColor(major?0xff8baab3:0xff42616a);paint.setStrokeWidth(dp(major?2:1));c.drawLine(x,dp(major?10:17),x,dp(29),paint);}
            String current=isEnabled()?rulerValue(getProgress()):(temperature?"—°C":"— V");
            paint.setTextSize(dp(14));float centerHalf=paint.measureText(current)/2f;paint.setTextSize(dp(12));
            for(int n=0;n<=getMax();n+=temperature?5:1){
                if(n==getProgress())continue;float x=center+(n-visual)*step;String label=rulerValue(n);float half=paint.measureText(label)/2f;
                if(x-half<dp(6)||x+half>getWidth()-dp(6)||Math.abs(x-center)<centerHalf+half+dp(6))continue;
                paint.setColor(MUTED);c.drawText(label,x,dp(49),paint);
            }
            c.restore();
            if(isEnabled()){paint.setColor(0x3055e4f4);paint.setStrokeWidth(dp(8));c.drawLine(center,dp(4),center,dp(31),paint);paint.setColor(ICE);paint.setStrokeWidth(dp(4));c.drawLine(center,dp(4),center,dp(31),paint);}
            paint.setTextSize(dp(14));paint.setColor(isEnabled()?ICE:MUTED);c.drawText(current,center,dp(49),paint);
        }
        @Override protected void onDetachedFromWindow(){if(transition!=null)transition.cancel();super.onDetachedFromWindow();}
    }
    private class ModeStrip extends LinearLayout {
        final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);float visual=-1;int destination=-1;boolean pending;ValueAnimator motion;
        ModeStrip(){super(MainActivity.this);setOrientation(HORIZONTAL);setGravity(Gravity.CENTER_VERTICAL);setWillNotDraw(false);}
        void selectMode(int mode,boolean enabled,boolean waiting){
            int slot=!enabled||mode<Protocol.ECO||mode>Protocol.AI?-1:mode-1;
            boolean stateChanged=pending!=waiting;pending=waiting;
            if(destination==slot){if(stateChanged)invalidate();return;}
            destination=slot;if(motion!=null)motion.cancel();
            if(slot<0||visual<0){visual=slot;invalidate();return;}
            motion=ValueAnimator.ofFloat(visual,(float)slot);motion.setDuration(240);motion.setInterpolator(new DecelerateInterpolator(1.7f));
            motion.addUpdateListener(v->{visual=(Float)v.getAnimatedValue();postInvalidateOnAnimation();});motion.start();
        }
        @Override protected void onDraw(Canvas canvas){
            super.onDraw(canvas);if(visual<0)return;
            float w=(getWidth()-getPaddingLeft()-getPaddingRight())/5f;if(w<dp(10))return;
            float x=getPaddingLeft()+w*visual;RectF box=new RectF(x+dp(1),getPaddingTop()+dp(1),x+w-dp(1),getHeight()-getPaddingBottom()-dp(1));
            paint.setStyle(Paint.Style.FILL);paint.setColor(pending?0xff10282d:0xff0c343a);canvas.drawRoundRect(box,dp(13),dp(13),paint);
            paint.setStyle(Paint.Style.STROKE);paint.setStrokeWidth(dp(3));paint.setColor(0x2455e4f4);canvas.drawRoundRect(box,dp(13),dp(13),paint);
            paint.setStrokeWidth(dp(1));paint.setColor(pending?0xff659da4:ICE);canvas.drawRoundRect(box,dp(13),dp(13),paint);paint.setStyle(Paint.Style.FILL);
        }
        @Override protected void onDetachedFromWindow(){if(motion!=null)motion.cancel();super.onDetachedFromWindow();}
    }
    private class DockSwitch extends TextView {
        final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);int state;float thumb;ValueAnimator motion;
        DockSwitch(){super(MainActivity.this);setGravity(Gravity.CENTER);setMinHeight(dp(48));setClickable(true);}
        void updateState(int value){
            if(state==value)return;state=value;if(motion!=null)motion.cancel();float to=value==2?1f:0f;
            motion=ValueAnimator.ofFloat(thumb,to);motion.setDuration(170);motion.setInterpolator(new DecelerateInterpolator());motion.addUpdateListener(v->{thumb=(Float)v.getAnimatedValue();postInvalidateOnAnimation();});motion.start();invalidate();
        }
        @Override protected void onDraw(Canvas c){
            float w=dp(38),h=dp(22),x=(getWidth()-w)/2f,y=(getHeight()-h)/2f;RectF track=new RectF(x,y,x+w,y+h);
            paint.setStyle(Paint.Style.FILL);paint.setColor(state==2?0xff17606b:0xff18262c);c.drawRoundRect(track,h/2,h/2,paint);
            paint.setStyle(Paint.Style.STROKE);paint.setStrokeWidth(dp(1));paint.setColor(state==2?ICE:0xff3c5159);c.drawRoundRect(track,h/2,h/2,paint);
            paint.setStyle(Paint.Style.FILL);paint.setColor(state==2?ICE:state==0?0xff526369:0xff9aaab1);c.drawCircle(x+h/2+thumb*(w-h),y+h/2,dp(7),paint);
        }
        @Override public CharSequence getAccessibilityClassName(){return "android.widget.Switch";}
        @Override public void onInitializeAccessibilityNodeInfo(android.view.accessibility.AccessibilityNodeInfo info){super.onInitializeAccessibilityNodeInfo(info);info.setCheckable(true);info.setChecked(state==2);}
        @Override protected void onDetachedFromWindow(){if(motion!=null)motion.cancel();super.onDetachedFromWindow();}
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
        menuItem(menu,popup,"Bluetooth","Device",scan.getText().toString(),()->scan.performClick());
        menuItem(menu,popup,"Settings","Game overlay",active?"Enabled · tap to stop":"Disabled · tap to enable",()->{if(service!=null&&service.overlayActive())service.disableOverlay();else enableOverlay();});
        menuItem(menu,popup,"Input","Release downloads","GitHub",()->startActivity(new Intent(Intent.ACTION_VIEW,Uri.parse("https://github.com/takahide26/Frost/releases"))));
        menuItem(menu,popup,"Bluetooth","BLE diagnostics","Copy AI mode and target status",()->copyDiagnostics());
        TextView version=text("FROST  ·  0.4.12-alpha",11,MUTED);version.setGravity(Gravity.CENTER);version.setPadding(0,dp(8),0,dp(6));add(menu,version);
        popup.showAsDropDown(anchor,0,dp(6),Gravity.END);
    }
    private void copyDiagnostics(){
        Protocol.Status s=latest;
        String report="FROST 0.4.12-alpha\n"+(s==null?"No telemetry":String.format(Locale.US,"mode=%d rawMode=%d rawAi=%d power=%s ai=%s target=%.2f voltageSet=%.2f output=%.2f pendingMode=%d queuedTarget=%s pendingTarget=%s ageMs=%d",s.mode,s.rawMode,s.rawAi,s.power,s.ai,s.target,s.voltageSet,s.output,pendingMode,queuedTarget,pendingTarget,SystemClock.elapsedRealtime()-lastUpdate));
        android.content.ClipboardManager clipboard=(android.content.ClipboardManager)getSystemService(Context.CLIPBOARD_SERVICE);if(clipboard!=null){clipboard.setPrimaryClip(android.content.ClipData.newPlainText("Frost diagnostics",report));Toast.makeText(this,"Diagnostics copied",Toast.LENGTH_SHORT).show();}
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
    /** Input/output chevrons and chip pins, matching the Signal concept. */
    private class CircuitShape extends Drawable {
        final int type;final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
        CircuitShape(int type){this.type=type;}
        @Override public void draw(Canvas c){Rect q=getBounds();float l=q.left+dp(1),r=q.right-dp(1),t=q.top+dp(1),b=q.bottom-dp(1);
            if(r-l<dp(20)||b-t<dp(20))return;
            paint.setStyle(Paint.Style.FILL);paint.setColor(0xff081115);paint.setPathEffect(null);
            if(type==1){
                float top=t+dp(9),bottom=b-dp(9);paint.setColor(0xff91adb3);
                for(int k=1;k<=5;k++){float x=l+(r-l)*k/6f;c.drawRect(x-dp(1.6f),t,x+dp(1.6f),top+dp(1),paint);c.drawRect(x-dp(1.6f),bottom-dp(1),x+dp(1.6f),b,paint);}
                RectF box=new RectF(l,top,r,bottom);paint.setColor(0xff07181c);c.drawRoundRect(box,dp(10),dp(10),paint);paint.setStyle(Paint.Style.STROKE);paint.setStrokeWidth(dp(1.7f));paint.setColor(ICE);c.drawRoundRect(box,dp(10),dp(10),paint);
            }else{
                float tip=dp(12);Path path=new Path();if(type==0){path.moveTo(l,t);path.lineTo(r-tip,t);path.lineTo(r,(t+b)/2);path.lineTo(r-tip,b);path.lineTo(l,b);}
                else{path.moveTo(l+tip,t);path.lineTo(r,t);path.lineTo(r,b);path.lineTo(l+tip,b);path.lineTo(l,(t+b)/2);}path.close();
                paint.setPathEffect(new CornerPathEffect(dp(9)));c.drawPath(path,paint);paint.setStyle(Paint.Style.STROKE);paint.setStrokeWidth(dp(1.3f));paint.setColor(0xff73bdc9);c.drawPath(path,paint);
            }
            paint.setPathEffect(null);paint.setStyle(Paint.Style.FILL);
        }
        @Override public void setAlpha(int a){paint.setAlpha(a);}
        @Override public void setColorFilter(ColorFilter f){paint.setColorFilter(f);}
        @Override public int getOpacity(){return PixelFormat.TRANSLUCENT;}
    }
    private LinearLayout flowNode(){LinearLayout l=col();l.setGravity(Gravity.CENTER);l.setPadding(dp(3),dp(6),dp(3),dp(6));l.setBackground(shape(0xff080e10,0xff31535c,12));return l;}
    private TextView centerLabel(String label){TextView t=text(label,12,MUTED);t.setGravity(Gravity.CENTER);return t;}
    private TextView flowValue(String label,int size){TextView t=text(label,size,WHITE);t.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));t.setGravity(Gravity.CENTER);t.setMaxLines(1);t.setAutoSizeTextTypeUniformWithConfiguration(14,size,1,android.util.TypedValue.COMPLEX_UNIT_SP);return t;}
    private void flowArrow(LinearLayout l){View arrow=new View(this){final Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);@Override protected void onDraw(Canvas c){float y=getHeight()/2f,r=getWidth()-dp(3);p.setColor(ICE);p.setStrokeWidth(dp(1.8f));p.setStrokeCap(Paint.Cap.ROUND);c.drawLine(dp(2),y,r,y,p);c.drawLine(r-dp(6),y-dp(5),r,y,p);c.drawLine(r-dp(6),y+dp(5),r,y,p);}};l.addView(arrow,new LinearLayout.LayoutParams(dp(22),dp(40)));}
    private LinearLayout dockControl(String label,String glyph,DockSwitch state){
        LinearLayout l=row();l.setPadding(dp(10),0,dp(5),0);l.setBackground(shape(PANEL,LINE,14));
        TextView title=text(label,14,WHITE);title.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));icon(title,glyph,ICE,false);title.setCompoundDrawablePadding(dp(6));title.setMaxLines(1);
        l.addView(title,new LinearLayout.LayoutParams(0,-2,1));l.addView(state,new LinearLayout.LayoutParams(dp(48),dp(48)));
        l.setOnClickListener(v->{if(state.isEnabled())state.performClick();});return l;
    }
    private void sessionDivider(LinearLayout card){
        View line=new View(this);line.setBackgroundColor(LINE);card.addView(line,new LinearLayout.LayoutParams(-1,dp(1)));
    }
    private void sessionMetricDivider(LinearLayout r){
        View line=new View(this);line.setBackgroundColor(LINE);r.addView(line,new LinearLayout.LayoutParams(dp(1),dp(34)));
    }
    private TextView sessionMetric(LinearLayout r,String label,int color){
        LinearLayout cell=col();cell.setGravity(Gravity.CENTER);cell.setPadding(dp(3),0,dp(3),0);
        TextView title=text(label,11,MUTED);title.setGravity(Gravity.CENTER);title.setMaxLines(1);
        title.setAutoSizeTextTypeUniformWithConfiguration(9,11,1,android.util.TypedValue.COMPLEX_UNIT_SP);
        cell.addView(title,new LinearLayout.LayoutParams(-1,dp(18)));
        TextView value=text("—",19,color);value.setGravity(Gravity.CENTER);value.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));value.setMaxLines(1);
        value.setAutoSizeTextTypeUniformWithConfiguration(13,19,1,android.util.TypedValue.COMPLEX_UNIT_SP);
        cell.addView(value,new LinearLayout.LayoutParams(-1,dp(26)));
        r.addView(cell,new LinearLayout.LayoutParams(0,-2,1));return value;
    }
    private LinearLayout sessionCard(){
        LinearLayout card=col();card.setPadding(dp(12),dp(3),dp(12),dp(10));card.setBackground(shape(PANEL,LINE,18));
        LinearLayout header=row();TextView title=text("Session monitor",14,WHITE);title.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));icon(title,"Current",ICE,false);title.setCompoundDrawablePadding(dp(6));title.setMaxLines(1);title.setGravity(Gravity.CENTER_VERTICAL);
        header.addView(title,new LinearLayout.LayoutParams(0,dp(44),1));
        sessionTime=text("0m 00s",12,MUTED);sessionTime.setMaxLines(1);header.addView(sessionTime,new LinearLayout.LayoutParams(-2,-2));
        sessionReset=text("",14,ICE);sessionReset.setGravity(Gravity.CENTER);Drawable resetIcon=new Glyph("Reset",ICE);resetIcon.setBounds(0,0,dp(20),dp(20));sessionReset.setCompoundDrawables(null,resetIcon,null,null);sessionReset.setPadding(0,dp(12),0,0);sessionReset.setContentDescription("Reset session statistics");sessionReset.setBackground(new RippleDrawable(ColorStateList.valueOf(0x2255e4f4),null,shape(WHITE,0,12)));
        header.addView(sessionReset,new LinearLayout.LayoutParams(dp(44),dp(44)));
        sessionReset.setOnClickListener(v->{if(service!=null){service.resetSession();renderSession();}});
        add(card,header);sessionDivider(card);gap(card,10);
        LinearLayout metrics=row();sessionCold=sessionMetric(metrics,"Lowest cold",ICE);sessionMetricDivider(metrics);sessionHot=sessionMetric(metrics,"Peak hot",HEAT);sessionMetricDivider(metrics);sessionAvg=sessionMetric(metrics,"Avg. power",WHITE);add(card,metrics);gap(card,10);sessionDivider(card);gap(card,8);
        LinearLayout energy=row();TextView energyLabel=text("Energy used · est.",12,MUTED);energy.addView(energyLabel,new LinearLayout.LayoutParams(0,-2,1));
        sessionEnergy=text("— Wh",16,WHITE);sessionEnergy.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));energy.addView(sessionEnergy,new LinearLayout.LayoutParams(-2,-2));add(card,energy);
        return card;
    }
    private String sessionDuration(long ms){
        long sec=ms/1000,hours=sec/3600,mins=sec/60%60;
        return hours>0?String.format(Locale.US,"%dh %02dm %02ds",hours,mins,sec%60):String.format(Locale.US,"%dm %02ds",mins,sec%60);
    }
    private void renderSession(){
        if(sessionTime==null)return;
        SessionStats stats=service==null?null:service.sessionStats();boolean has=stats!=null&&stats.hasData();
        setText(sessionTime,sessionDuration(has?stats.activeMillis():0));
        setText(sessionCold,has?String.format(Locale.US,"%.1f°C",stats.lowestCold()):"— °C");
        setText(sessionHot,has?String.format(Locale.US,"%.1f°C",stats.peakHot()):"— °C");
        setText(sessionAvg,has?String.format(Locale.US,"%.1f W",stats.averageWatts()):"— W");
        setText(sessionEnergy,has?String.format(Locale.US,"%.1f Wh",stats.energyWh()):"— Wh");
        sessionReset.setEnabled(has);sessionReset.setAlpha(has?1f:.4f);
    }
    private void build(){
        ScrollView sc=new ScrollView(this);sc.setFillViewport(true);sc.setBackgroundColor(BG);sc.setVerticalScrollBarEnabled(false);
        LinearLayout main=col();main.setPadding(dp(16),dp(8),dp(16),dp(12));sc.addView(main);
        sc.setOnApplyWindowInsetsListener((v,insets)->{android.graphics.Insets i=Build.VERSION.SDK_INT>=30?insets.getInsets(WindowInsets.Type.systemBars()):null;if(i!=null)v.setPadding(i.left,i.top,i.right,i.bottom);else v.setPadding(0,insets.getSystemWindowInsetTop(),0,insets.getSystemWindowInsetBottom());return insets;});
        setContentView(sc);
        final boolean compact=getResources().getConfiguration().screenWidthDp<360;
        LinearLayout head=row();TextView slash=text("❄",compact?16:18,ICE);head.addView(slash);TextView logo=text(" FROST",compact?18:22,WHITE);logo.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));logo.setLetterSpacing(.025f);head.addView(logo,new LinearLayout.LayoutParams(-2,-2));
        View separator=new View(this);separator.setBackgroundColor(LINE);LinearLayout.LayoutParams sep=new LinearLayout.LayoutParams(dp(1),dp(32));sep.setMargins(dp(compact?6:10),0,dp(compact?6:10),0);head.addView(separator,sep);
        LinearLayout deviceTitle=col();TextView name=text("X8 Pro",15,WHITE);name.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));icon(name,"Bluetooth",ICE,false);name.setCompoundDrawablePadding(dp(4));name.setMaxLines(1);name.setAutoSizeTextTypeUniformWithConfiguration(10,15,1,android.util.TypedValue.COMPLEX_UNIT_SP);deviceTitle.addView(name,new LinearLayout.LayoutParams(-1,dp(23)));gap(deviceTitle,2);conn=text("Disconnected",12,MUTED);conn.setMaxLines(2);conn.setEllipsize(android.text.TextUtils.TruncateAt.END);add(deviceTitle,conn);head.addView(deviceTitle,new LinearLayout.LayoutParams(0,-2,1));
        scan=text("Connect",11,ICE);scan.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));scan.setGravity(Gravity.CENTER);scan.setMaxLines(1);scan.setAutoSizeTextTypeUniformWithConfiguration(9,11,1,android.util.TypedValue.COMPLEX_UNIT_SP);scan.setPadding(dp(3),0,dp(3),0);
        scan.setBackground(new RippleDrawable(ColorStateList.valueOf(0x3355e4f4),new android.graphics.drawable.InsetDrawable(shape(0xff0a161b,0xff38565f,16),0,dp(8),0,dp(8)),null));
        LinearLayout.LayoutParams scanLayout=new LinearLayout.LayoutParams(dp(compact?74:83),dp(48));scanLayout.leftMargin=dp(4);head.addView(scan,scanLayout);scan.setOnClickListener(v->{if(ble==null)return;if(ble.hasLink()){getPreferences(0).edit().putBoolean("paused",true).apply();ble.disconnect();}else startScan();});
        TextView gear=text("",16,WHITE);gear.setGravity(Gravity.CENTER);gear.setPadding(dp(9),dp(9),dp(9),dp(9));icon(gear,"Settings",WHITE,false);gear.setContentDescription("Settings");gear.setOnClickListener(this::settings);head.addView(gear,new LinearLayout.LayoutParams(dp(compact?40:44),dp(48)));add(main,head);gap(main,4);
        devices=col();add(main,devices);gap(main,10);
        TextView chartTitle=text("Temperature (°C)",14,WHITE);chartTitle.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));add(main,chartTitle);gap(main,2);
        thermal=new SignalChart();main.addView(thermal,new LinearLayout.LayoutParams(-1,dp(234)));gap(main,10);
        LinearLayout flow=row();
        LinearLayout source=flowNode();source.setBackground(new CircuitShape(0));source.setPadding(dp(3),dp(7),dp(13),dp(7));add(source,centerLabel("Input"));input=flowValue("— V",19);add(source,input);flow.addView(source,new LinearLayout.LayoutParams(0,dp(60),1));flowArrow(flow);
        LinearLayout chip=row();chip.setBackground(new CircuitShape(1));chip.setPadding(dp(10),dp(12),dp(8),dp(12));
        TextView bolt=text("ϟ",26,ICE);bolt.setGravity(Gravity.CENTER);bolt.setTypeface(Typeface.DEFAULT,Typeface.BOLD);chip.addView(bolt,new LinearLayout.LayoutParams(dp(25),-1));View chipLine=new View(this);chipLine.setBackgroundColor(0xff54727a);LinearLayout.LayoutParams chipSep=new LinearLayout.LayoutParams(dp(1),dp(34));chipSep.setMargins(dp(4),0,dp(4),0);chip.addView(chipLine,chipSep);
        LinearLayout reading=col();reading.setGravity(Gravity.CENTER);watts=flowValue("— W",19);amps=flowValue("— A",19);add(reading,watts);gap(reading,2);add(reading,amps);chip.addView(reading,new LinearLayout.LayoutParams(0,-2,1));flow.addView(chip,new LinearLayout.LayoutParams(0,dp(82),1.35f));flowArrow(flow);
        LinearLayout sink=flowNode();sink.setBackground(new CircuitShape(2));sink.setPadding(dp(13),dp(7),dp(3),dp(7));add(sink,centerLabel("Output"));output=flowValue("— V",19);add(sink,output);flow.addView(sink,new LinearLayout.LayoutParams(0,dp(60),1));add(main,flow);gap(main,12);
        LinearLayout p=col();p.setPadding(dp(12),dp(12),dp(12),dp(8));p.setBackground(shape(0xff05090b,LINE,20));TextView controlTitle=text("Cooling mode",13,MUTED);controlTitle.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));LinearLayout controlHeading=row();controlHeading.addView(controlTitle,new LinearLayout.LayoutParams(0,dp(20),1));controlTitle.setGravity(Gravity.CENTER_VERTICAL);rulerLabel=text("Voltage preset",12,MUTED);rulerLabel.setGravity(Gravity.END|Gravity.CENTER_VERTICAL);controlHeading.addView(rulerLabel,new LinearLayout.LayoutParams(-2,dp(20)));add(p,controlHeading);gap(p,6);
        modeStatus=text("",11,ICE);modeStatus.setVisibility(View.GONE);
        ModeStrip m=new ModeStrip();modeStrip=m;m.setBackground(shape(0xff05090b,LINE,17));m.setPadding(dp(3),dp(3),dp(3),dp(3));
        for(int k=0;k<MODES.length;k++){final int n=k+1;mode[k]=button(MODES[k]);mode[k].setTextSize(12);mode[k].setAutoSizeTextTypeUniformWithConfiguration(10,12,1,android.util.TypedValue.COMPLEX_UNIT_SP);mode[k].setPadding(dp(1),dp(7),dp(1),dp(7));mode[k].setMinHeight(dp(46));mode[k].setMaxLines(2);mode[k].setBackground(new RippleDrawable(ColorStateList.valueOf(0x2255e4f4),null,shape(WHITE,0,14)));m.addView(mode[k],new LinearLayout.LayoutParams(0,dp(46),1));mode[k].setOnClickListener(v->choose(n));}add(p,m);gap(p,8);
        controlSlot=new FrameLayout(this);p.addView(controlSlot,new LinearLayout.LayoutParams(-1,dp(55)));
        voltage=new RulerBar(false);controlSlot.addView(voltage,new FrameLayout.LayoutParams(-1,-1));
        voltage.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
            public void onStartTrackingTouch(SeekBar s){voltageDragging=true;}
            public void onStopTrackingTouch(SeekBar s){voltageDragging=false;if(latest!=null&&latest.power&&ble!=null&&ble.usable()&&s.isEnabled())choose(s.getProgress()+1);else render();}
            public void onProgressChanged(SeekBar s,int progress,boolean user){if(user){voltage.postInvalidateOnAnimation();if(!voltageDragging&&s.isEnabled()&&ble!=null&&ble.usable()){voltage.animateTo(progress);choose(progress+1);}}}
        });
        target=new RulerBar(true);
        target.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
            public void onStartTrackingTouch(SeekBar s){dragging=true;targetDirty=true;queuedTarget=null;}
            public void onStopTrackingTouch(SeekBar s){dragging=false;if(targetCanceled){targetDirty=false;if(pendingTarget!=null){chosenTarget=pendingTarget;target.animateTo(chosenTarget+25);}else syncTarget();render();}else applyAiTarget(s.getProgress()-25);}
            public void onProgressChanged(SeekBar s,int progress,boolean user){if(user){chosenTarget=progress-25;target.postInvalidateOnAnimation();if(!dragging){target.animateTo(progress);applyAiTarget(chosenTarget);}}}
        });
        controlSlot.addView(target,new FrameLayout.LayoutParams(-1,-1));target.setVisibility(View.GONE);
        notice=text("",12,MUTED);notice.setMaxLines(2);notice.setGravity(Gravity.CENTER_VERTICAL);notice.setPadding(0,dp(5),0,dp(2));notice.setVisibility(View.GONE);p.addView(notice,new LinearLayout.LayoutParams(-1,-2));
        add(main,p);gap(main,10);
        LinearLayout dock=row();
        power=new DockSwitch();power.setContentDescription("Cooler power");light=new DockSwitch();light.setContentDescription("Lighting");
        power.setOnClickListener(v->{if(latest!=null){if(latest.power)queuedTarget=null;send(Protocol.power(!latest.power));}});
        light.setOnClickListener(v->{if(latest!=null){send(Protocol.lighting(!latest.light));}});
        dock.addView(dockControl("Power","Switch",power),new LinearLayout.LayoutParams(0,-2,1));View space=new View(this);dock.addView(space,new LinearLayout.LayoutParams(dp(8),1));dock.addView(dockControl("Lighting","Lighting",light),new LinearLayout.LayoutParams(0,-2,1));add(main,dock);gap(main,10);add(main,sessionCard());gap(main,8);
        render();
    }
    private boolean aiReady(){return latest!=null&&latest.power&&latest.ai&&pendingMode==0&&ble!=null&&ble.usable()&&SystemClock.elapsedRealtime()-lastUpdate<9000;}
    private void syncTarget(){if(latest==null)return;chosenTarget=Math.max(-25,Math.min(25,Math.round(latest.target)));target.animateTo(chosenTarget+25);}
    private void applyAiTarget(int next){
        targetDirty=false;
        int safe=Math.max(-25,Math.min(25,next));
        if(!aiReady()){
            if(pendingMode==Protocol.AI&&latest!=null&&latest.power&&ble!=null&&ble.usable()&&SystemClock.elapsedRealtime()<pendingUntil){queuedTarget=safe;chosenTarget=safe;target.animateTo(safe+25);render();return;}
            queuedTarget=null;showError("Target not sent · AI not confirmed");syncTarget();render();return;
        }
        queuedTarget=null;
        if(pendingTarget!=null&&pendingTarget==safe){render();return;}
        if(pendingTarget==null&&Math.abs(latest.target-safe)<.5f){syncTarget();render();return;}
        if(ble.command(Protocol.target(safe))){chosenTarget=safe;pendingTarget=safe;targetUntil=SystemClock.elapsedRealtime()+8000;}
        else{pendingTarget=null;showError("Target not sent · check connection");syncTarget();}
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
    @Override public void state(String s,boolean connected){linked=connected;conn.setText(s);conn.setTextColor(connected?0xff83dca5:MUTED);scan.setText(s.startsWith("Scanning")?"Stop scan":ble!=null&&ble.hasLink()?"Disconnect":"Connect");if(s.startsWith("Connecting")||s.startsWith("Connected")||s.startsWith("Discovering")||s.startsWith("Negotiating")||s.startsWith("Enabling")){devices.removeAllViews();seen.clear();}if(!connected){thermal.clear();errorUntil=0;pendingTarget=null;queuedTarget=null;targetUntil=0;dragging=false;latest=null;lastUpdate=0;pendingMode=0;pendingUntil=0;voltageDragging=false;targetDirty=false;}render();}
    @Override public void found(BluetoothDevice d,int rssi){
        String addr=d.getAddress(),name=d.getName();if(name==null||name.isEmpty())name="BLE cooler";
        TextView tile=seen.get(addr);if(tile==null){tile=button(name);seen.put(addr,tile);gap(devices,7);add(devices,tile);tile.setOnClickListener(v->{devices.removeAllViews();seen.clear();ble.connect(d);});}
        tile.setText(name+"  •  "+rssi+" dBm\n"+addr);
    }
    @Override public void status(Protocol.Status s){boolean initial=latest==null;latest=s;lastUpdate=SystemClock.elapsedRealtime();thermal.record(lastUpdate,s.cold,s.hot);if(pendingMode==s.mode&&s.power){pendingMode=0;pendingUntil=0;}
        if(pendingTarget!=null&&s.ai&&Math.abs(s.target-pendingTarget)<.5f){pendingTarget=null;targetUntil=0;}if(!s.ai||!s.power){pendingTarget=null;targetUntil=0;}if(!s.power)queuedTarget=null;
        if(queuedTarget!=null&&!dragging&&aiReady()){int next=queuedTarget;queuedTarget=null;applyAiTarget(next);return;}
        if(!dragging&&pendingTarget==null&&queuedTarget==null)syncTarget();
        render();
    }
    private void choose(int n){
        if(ble==null||latest==null||!latest.power||!ble.usable())return;
        if(n==pendingMode||(pendingMode==0&&n==latest.mode)){render();return;}
        if(ble.command(Protocol.mode(n))){pendingMode=n;pendingUntil=SystemClock.elapsedRealtime()+8000;targetDirty=false;pendingTarget=null;queuedTarget=null;targetUntil=0;dragging=false;errorUntil=0;render();}
        else {pendingMode=0;pendingUntil=0;showError("Command not sent · check connection");render();}
    }
    private void showError(String s){errorMessage=s;errorUntil=SystemClock.elapsedRealtime()+3500;}
    private void send(byte[] data){if(ble==null||!ble.command(data)){showError("No fresh telemetry · command not sent");render();}}
    private String fmt(float n,String unit){return String.format(Locale.US,"%.1f %s",n,unit);}
    private void render(){
        renderSession();
        boolean valid=latest!=null&&lastUpdate>0&&SystemClock.elapsedRealtime()-lastUpdate<9000;
        setText(watts,valid?fmt(latest.watts,"W"):"— W");setText(amps,valid?fmt(latest.amps,"A"):"— A");setText(input,valid?fmt(latest.input,"V"):"— V");setText(output,valid?fmt(latest.output,"V"):"— V");watts.setContentDescription("Power "+watts.getText());amps.setContentDescription("Current "+amps.getText());thermal.update(valid,valid?latest.cold:0,valid?latest.hot:0);
        setText(power,!valid?"—":latest.power?"ON":"OFF");setText(light,!valid?"—":latest.light?"ON":"OFF");int powerState=!valid?0:latest.power?2:1;int lightState=!valid?0:latest.light?2:1;if(renderedPower!=powerState){renderedPower=powerState;power.updateState(powerState);power.setContentDescription("Cooler power "+power.getText());}if(renderedLight!=lightState){renderedLight=lightState;light.updateState(lightState);light.setContentDescription("Lighting "+light.getText());}
        int active=valid?latest.mode:0;
        boolean expired=pendingMode!=0&&SystemClock.elapsedRealtime()>=pendingUntil;
        if(expired)showError(queuedTarget!=null?"AI not confirmed · target not sent":"Profile not confirmed · device status restored");if(expired||!valid||!latest.power){pendingMode=0;pendingUntil=0;queuedTarget=null;}
        int shown=pendingMode!=0?pendingMode:active;
        
        boolean enabled=valid&&latest.power;modeStrip.selectMode(shown,enabled,pendingMode!=0);if(renderedMode!=shown||renderedEnabled!=enabled||renderedPending!=(pendingMode!=0)){renderedMode=shown;renderedEnabled=enabled;renderedPending=pendingMode!=0;for(int i=0;i<5;i++){boolean selected=enabled&&shown==i+1;mode[i].setSelected(selected);mode[i].setTextColor(selected?(renderedPending?ICE:WHITE):MUTED);mode[i].setTypeface(Typeface.create(selected?"sans-serif-medium":"sans-serif",Typeface.NORMAL));mode[i].setContentDescription(MODES[i]+(selected?(renderedPending?", awaiting device":", active"):""));mode[i].setEnabled(enabled);mode[i].setAlpha(enabled?1f:.48f);}}
        power.setVisibility(View.VISIBLE);power.setEnabled(valid);light.setEnabled(valid);power.setTextColor(powerState==2?ICE:WHITE);light.setTextColor(lightState==2?ICE:WHITE);power.setAlpha(valid?1f:.5f);light.setAlpha(valid?1f:.5f);
        boolean aiShown=valid&&latest.power&&shown==Protocol.AI;
        boolean aiActive=aiShown&&aiReady();
        if(!aiShown)queuedTarget=null;
        boolean preset=valid&&latest.power&&shown>=1&&shown<=4;
        if(pendingTarget!=null&&(!aiShown||SystemClock.elapsedRealtime()>=targetUntil)){
            if(aiShown)showError("Target not confirmed · restoring device value");
            pendingTarget=null;targetUntil=0;if(!dragging)syncTarget();
        }
        voltage.setVisibility(aiShown?View.GONE:View.VISIBLE);target.setVisibility(aiShown?View.VISIBLE:View.GONE);
        voltage.setEnabled(preset);voltage.setAlpha(preset?1f:.45f);target.setEnabled(aiShown);target.setAlpha(aiShown?1f:.45f);
        setText(rulerLabel,aiShown?(queuedTarget!=null||pendingTarget!=null||!aiActive?"AI target · pending":"AI target"):pendingMode!=0?"Preset · pending":"Voltage preset");
        if(aiShown){
            if(!dragging&&pendingTarget==null&&queuedTarget==null)syncTarget();
            target.setContentDescription("AI target "+(target.getProgress()-25)+" degrees Celsius");
            target.postInvalidateOnAnimation();
        }else{
            if(!voltageDragging){if(preset)voltage.animateTo(shown-1);else{voltage.setProgress(0);voltage.snapVisual(0);}}
            voltage.setContentDescription(preset?"Voltage preset "+Protocol.presetVoltage(voltage.getProgress()+1)+" volts":"Voltage preset unavailable");
            voltage.postInvalidateOnAnimation();
        }
        String message="";
        if(SystemClock.elapsedRealtime()<errorUntil)message=errorMessage;
        else if(!valid)message="Connect a compatible cooler to enable controls.";
        else if(active==Protocol.OVERCLOCK&&latest.power)message="Overclock active · keep airflow clear and check for condensation.";
        setText(notice,message);notice.setVisibility(message.isEmpty()?View.GONE:View.VISIBLE);

    }
    private final Runnable tick=new Runnable(){public void run(){if(!isFinishing()){render();h.postDelayed(this,1000);}}};
    @Override protected void onDestroy(){h.removeCallbacksAndMessages(null);if(service!=null)service.detach(this);if(bound){unbindService(serviceConnection);bound=false;}ble=null;service=null;super.onDestroy();}
}
