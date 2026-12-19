package com.takahide26.frost;

import android.app.*;
import android.bluetooth.BluetoothDevice;
import android.content.*;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.*;
import android.provider.Settings;
import android.view.*;
import android.widget.*;
import java.util.*;

/** One GATT session shared by the Activity and the optional game overlay. */
public final class FrostService extends Service implements BleController.Listener {
    static final String SHOW="com.takahide26.frost.SHOW_OVERLAY", STOP="com.takahide26.frost.STOP_OVERLAY";
    private static final String CHANNEL="frost_game_overlay";
    private static final int BLUE=0xff557cff, WHITE=0xfff4f6ff, MUTED=0xffa3acc2, BG=0xff141923, LINE=0xff38435b;
    private final Handler handler=new Handler(Looper.getMainLooper());
    private final LocalBinder binder=new LocalBinder();
    private final Map<BluetoothDevice,Integer> found=new LinkedHashMap<>();
    private BleController ble;
    private BleController.Listener screen;
    private Protocol.Status latest;
    private final SessionStats sessionStats=new SessionStats();
    private String sessionDevice="";
    private String state="Disconnected";
    private boolean connected,overlay,expanded,autoStarted;
    private long lastUpdate;
    private WindowManager wm;
    private WindowManager.LayoutParams lp;
    private View floating;
    private TextView detail, power, lights, message;private BubbleView bubble;
    private long bubbleEpoch=-1L;
    private final TextView[] modes=new TextView[5];
    private final String[] names={"Eco\n5V","Standard\n9V","Balanced\n12V","Overclock\n14V","AI Control"};
    private final OverlayPending pending=new OverlayPending();
    private int posX=0,posY=0;
    
    public final class LocalBinder extends Binder { FrostService service(){return FrostService.this;} }
    @Override public void onCreate(){super.onCreate();ble=new BleController(this,this);}
    @Override public IBinder onBind(Intent intent){return binder;}
    BleController controller(){return ble;}
    SessionStats sessionStats(){return sessionStats;}
    void resetSession(){sessionStats.reset();}
    boolean overlayActive(){return overlay;}
    void attach(BleController.Listener listener){
        screen=listener;listener.state(state,connected);
        if(!connected)for(Map.Entry<BluetoothDevice,Integer> item:found.entrySet())listener.found(item.getKey(),item.getValue());
        if(fresh())listener.status(latest);
    }
    void detach(BleController.Listener listener){if(screen==listener)screen=null;}
    void autoScan(boolean paused){
        if(autoStarted)return;autoStarted=true;
        if(!paused&&ble.permitted()&&ble.enabled()&&!ble.hasLink())ble.scan();
    }
    private boolean fresh(){return latest!=null&&ble.usable()&&SystemClock.elapsedRealtime()-lastUpdate<9000;}
    @Override public void state(String value,boolean link){
        state=value;connected=link;
        if(!link){sessionStats.pause();latest=null;lastUpdate=0;pending.clear();bubbleEpoch=-1L;handler.removeCallbacks(bubbleFlip);}
        if(value.startsWith("Scanning")||value.startsWith("Connecting")||link)found.clear();
        if(screen!=null)screen.state(value,link);
        refresh();
    }
    @Override public void found(BluetoothDevice device,int rssi){
        found.put(device,rssi);if(screen!=null)screen.found(device,rssi);
    }
    @Override public void status(Protocol.Status value){
        latest=value;lastUpdate=SystemClock.elapsedRealtime();
        String address=ble.address();if(!address.isEmpty()&&!address.equals(sessionDevice)){if(!sessionDevice.isEmpty())sessionStats.reset();sessionDevice=address;}
        sessionStats.record(lastUpdate,value.power,value.cold,value.hot,value.watts);
        pending.observe(value.power,value.light,value.mode,lastUpdate);
        if(screen!=null)screen.status(value);refresh();
    }
    @Override public int onStartCommand(Intent intent,int flags,int id){
        if(intent!=null&&SHOW.equals(intent.getAction())){
            if(!Settings.canDrawOverlays(this)||!ble.permitted()){stopSelf();return START_NOT_STICKY;}
            try{startForeground(8403,notification());overlay=true;show(false);handler.removeCallbacks(tick);handler.post(tick);}
            catch(RuntimeException e){android.util.Log.w("FrostOverlay","Cannot start overlay",e);disableOverlay();Toast.makeText(this,"Overlay unavailable",Toast.LENGTH_SHORT).show();}
        }else if(intent!=null&&STOP.equals(intent.getAction()))disableOverlay();
        return START_NOT_STICKY;
    }
    private Notification notification(){
        NotificationManager nm=getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel(CHANNEL,"Frost game overlay",NotificationManager.IMPORTANCE_LOW));
        PendingIntent open=PendingIntent.getActivity(this,1,new Intent(this,MainActivity.class),PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT);
        PendingIntent stop=PendingIntent.getService(this,2,new Intent(this,FrostService.class).setAction(STOP),PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT);
        return new Notification.Builder(this,CHANNEL).setSmallIcon(R.drawable.ic_frost)
            .setContentTitle("FROST overlay").setContentText("Cooler controls available while gaming")
            .setContentIntent(open).setOngoing(true).addAction(new Notification.Action.Builder(null,"Stop overlay",stop).build()).build();
    }
    void disableOverlay(){
        overlay=false;handler.removeCallbacks(tick);handler.removeCallbacks(bubbleFlip);bubbleEpoch=-1L;removeFloating();stopForeground(STOP_FOREGROUND_REMOVE);stopSelf();
    }
    private int dp(float n){return Math.round(n*getResources().getDisplayMetrics().density);}
    private GradientDrawable shape(int color,int border,int radius){
        GradientDrawable g=new GradientDrawable();g.setColor(color);g.setCornerRadius(dp(radius));if(border!=0)g.setStroke(dp(1),border);return g;
    }
    private TextView text(String value,int size,int color){
        TextView v=new TextView(this);v.setText(value);v.setTextSize(size);v.setTextColor(color);v.setGravity(Gravity.CENTER);v.setIncludeFontPadding(false);return v;
    }
    private TextView button(String value){
        TextView v=text(value,13,WHITE);v.setMinHeight(dp(42));v.setPadding(dp(8),dp(7),dp(8),dp(7));v.setBackground(shape(0xff15191f,0xff303640,12));return v;
    }
    private LinearLayout row(){LinearLayout r=new LinearLayout(this);r.setGravity(Gravity.CENTER_VERTICAL);return r;}
    private void add(LinearLayout parent,View v){parent.addView(v,new LinearLayout.LayoutParams(-1,-2));}
    private void weight(LinearLayout row,View v){LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(0,-2,1);p.setMargins(dp(2),dp(2),dp(2),dp(2));row.addView(v,p);}
    private int displayWidth(){return wm.getDefaultDisplay().getWidth();}
    private int displayHeight(){return wm.getDefaultDisplay().getHeight();}
    private void clamp(int w,int h){lp.x=Math.max(0,Math.min(lp.x,Math.max(0,displayWidth()-w)));lp.y=Math.max(dp(24),Math.min(lp.y,Math.max(dp(24),displayHeight()-h-dp(24))));}
    private void removeFloating(){if(floating!=null&&wm!=null){try{wm.removeView(floating);}catch(RuntimeException ignored){}floating=null;}}
    private void show(boolean panel){
        if(!overlay||!Settings.canDrawOverlays(this)){disableOverlay();return;}
        if(lp!=null){posX=lp.x;posY=lp.y;}
        removeFloating();expanded=panel;
        wm=getSystemService(WindowManager.class);
        lp=new WindowManager.LayoutParams(panel?Math.min(dp(298),displayWidth()-dp(16)):dp(60),-2,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE|WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT);
        lp.gravity=Gravity.TOP|Gravity.LEFT;lp.x=posX;lp.y=posY==0?dp(110):posY;
        if(!panel){
            bubble=new BubbleView();bubble.setContentDescription("Frost controls, drag to move");
            floating=bubble;drag(bubble,()->show(true));
        }else{
            LinearLayout panelView=new LinearLayout(this);panelView.setOrientation(LinearLayout.VERTICAL);panelView.setPadding(dp(10),dp(8),dp(10),dp(8));panelView.setBackground(shape(0xff080a0d,0xff303640,20));
            LinearLayout top=row();TextView header=text("FROST",17,WHITE);header.setTypeface(Typeface.DEFAULT,Typeface.BOLD_ITALIC);header.setGravity(Gravity.START|Gravity.CENTER_VERTICAL);header.setMinHeight(dp(42));top.addView(header,new LinearLayout.LayoutParams(0,-2,1));drag(header,()->show(false));
            TextView collapse=text("−",23,WHITE);collapse.setMinHeight(dp(44));collapse.setBackground(shape(0xff15181f,0,14));collapse.setContentDescription("Minimize overlay");top.addView(collapse,new LinearLayout.LayoutParams(dp(44),-2));collapse.setOnClickListener(v->show(false));
            TextView close=text("×",23,WHITE);close.setMinHeight(dp(44));close.setBackground(shape(0xff15181f,0,14));close.setContentDescription("Stop overlay");top.addView(close,new LinearLayout.LayoutParams(dp(44),-2));close.setOnClickListener(v->disableOverlay());add(panelView,top);
            detail=text("Not connected",16,MUTED);detail.setMinHeight(dp(42));add(panelView,detail);
            LinearLayout toggles=row();power=button("Power");lights=button("Lighting");weight(toggles,power);weight(toggles,lights);add(panelView,toggles);
            power.setOnClickListener(v->{if(fresh())send(Protocol.power(!latest.power),OverlayPending.POWER,latest.power?0:1);});
            lights.setOnClickListener(v->{if(fresh())send(Protocol.lighting(!latest.light),OverlayPending.LIGHT,latest.light?0:1);});
            for(int base=0;base<5;base+=3){LinearLayout r=row();for(int i=base;i<Math.min(5,base+3);i++){final int n=i+1;modes[i]=button(names[i]);weight(r,modes[i]);modes[i].setOnClickListener(v->{if(fresh()&&latest.power)send(Protocol.mode(n),OverlayPending.MODE,n);});}add(panelView,r);}
            message=text("",11,MUTED);message.setMinHeight(dp(30));add(panelView,message);
            floating=panelView;
        }
        clamp(lp.width,panel?dp(290):dp(60));wm.addView(floating,lp);View attached=floating;attached.post(()->{if(floating==attached&&overlay){clamp(attached.getWidth(),attached.getHeight());try{wm.updateViewLayout(attached,lp);}catch(RuntimeException ignored){}}});refresh();
    }
    private void drag(View handle,Runnable click){
        handle.setOnClickListener(v->click.run());handle.setOnTouchListener(new View.OnTouchListener(){
            float sx,sy;int ox,oy;boolean moved;
            @Override public boolean onTouch(View v,android.view.MotionEvent e){
                switch(e.getActionMasked()){
                    case MotionEvent.ACTION_DOWN:sx=e.getRawX();sy=e.getRawY();ox=lp.x;oy=lp.y;moved=false;return true;
                    case MotionEvent.ACTION_MOVE:float dx=e.getRawX()-sx,dy=e.getRawY()-sy;if(Math.abs(dx)>dp(5)||Math.abs(dy)>dp(5))moved=true;if(moved){lp.x=ox+Math.round(dx);lp.y=oy+Math.round(dy);clamp(floating.getWidth(),floating.getHeight());wm.updateViewLayout(floating,lp);}return true;
                    case MotionEvent.ACTION_UP:if(!moved)v.performClick();else{posX=lp.x;posY=lp.y;}return true;
                    case MotionEvent.ACTION_CANCEL:return true;default:return true;
                }
            }
        });
    }
    private void send(byte[] bytes,int kind,int expected){
        long now=SystemClock.elapsedRealtime();pending.expire(now);
        if(pending.busy(kind))return;
        if(!fresh()||!ble.command(bytes)){pending.fail("Not sent · check connection",now);refresh();return;}
        pending.begin(kind,expected,now);refresh();
    }
    private void refresh(){
        if(!overlay||floating==null)return;
        boolean valid=fresh();updateBubbleClock(valid);if(!expanded){if(bubble!=null)bubble.setReading(valid?String.format(Locale.US,((SystemClock.elapsedRealtime()-bubbleEpoch)/5000L)%2==0?"%.1f°C":"%.1f W",((SystemClock.elapsedRealtime()-bubbleEpoch)/5000L)%2==0?latest.cold:latest.watts):"");return;}
        boolean enabled=valid&&latest.power;
        detail.setText(valid?String.format(Locale.US,"%.1f°C   /   %.1f°C   ·   %.1f W",latest.cold,latest.hot,latest.watts):state);
        detail.setTextColor(valid?WHITE:MUTED);
        long now=SystemClock.elapsedRealtime();pending.expire(now);boolean awaiting=pending.any();String error=pending.error(now);
        power.setText(valid?(latest.power?"Power ON":"Power OFF"):"Power —");lights.setText(valid?(latest.light?"Light ON":"Light OFF"):"Light —");
        power.setEnabled(valid&&!pending.busy(OverlayPending.POWER));lights.setEnabled(valid&&!pending.busy(OverlayPending.LIGHT));power.setAlpha(power.isEnabled()?1f:.6f);lights.setAlpha(lights.isEnabled()?1f:.6f);
        for(int i=0;i<5;i++){boolean selected=enabled&&(pending.mode()!=0?pending.mode():latest.mode)==i+1;modes[i].setEnabled(enabled&&!pending.busy(OverlayPending.MODE)&&!pending.busy(OverlayPending.POWER));modes[i].setAlpha(enabled?1f:.45f);modes[i].setBackground(shape(selected?0xff162b51:0xff11151d,selected?BLUE:0xff303640,12));}
        message.setText(!valid?"Open FROST to connect":awaiting?"Waiting for device confirmation":!error.isEmpty()?error:latest.power&&latest.mode==Protocol.OVERCLOCK?"Overclock · keep airflow clear":"Tap − to collapse");
    }
    /** Alternate readings without changing the underlying BLE poll interval. */
    private void updateBubbleClock(boolean valid){
        if(!valid){bubbleEpoch=-1L;handler.removeCallbacks(bubbleFlip);return;}
        long now=SystemClock.elapsedRealtime();if(bubbleEpoch<0)bubbleEpoch=now;
        handler.removeCallbacks(bubbleFlip);handler.postDelayed(bubbleFlip,5000L-(now-bubbleEpoch)%5000L);
    }
    private final Runnable bubbleFlip=()->{if(overlay)refresh();};
    private class BubbleView extends View{
        final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);final Path outline=new Path();String reading="";
        BubbleView(){super(FrostService.this);setClickable(true);}
        void setReading(String value){if(value.equals(reading))return;reading=value;setContentDescription(value.isEmpty()?"Frost controls, disconnected":"Frost controls, "+value);invalidate();}
        @Override protected void onMeasure(int w,int h){setMeasuredDimension(MeasureSpec.getSize(w),dp(60));}
        @Override protected void onSizeChanged(int w,int h,int oldW,int oldH){
            outline.reset();float cx=w/2f,cy=h/2f,rx=cx-dp(1),ry=cy-dp(1);
            for(int i=0;i<=96;i++){double a=2*Math.PI*i/96,co=Math.cos(a),si=Math.sin(a);float x=cx+(float)(rx*Math.copySign(Math.pow(Math.abs(co),.54),co)),y=cy+(float)(ry*Math.copySign(Math.pow(Math.abs(si),.54),si));if(i==0)outline.moveTo(x,y);else outline.lineTo(x,y);}outline.close();
        }
        private void snow(Canvas c,float cx,float cy,float r){
            paint.setColor(WHITE);paint.setStyle(Paint.Style.STROKE);paint.setStrokeWidth(dp(1.7f));paint.setStrokeCap(Paint.Cap.ROUND);
            for(int i=0;i<6;i++){c.save();c.rotate(i*60,cx,cy);c.drawLine(cx,cy,cx,cy-r,paint);c.drawLine(cx,cy-r*.58f,cx-r*.29f,cy-r*.83f,paint);c.drawLine(cx,cy-r*.58f,cx+r*.29f,cy-r*.83f,paint);c.restore();}paint.setStyle(Paint.Style.FILL);
        }
        @Override protected void onDraw(Canvas c){
            float cx=getWidth()/2f,cy=getHeight()/2f;paint.setStyle(Paint.Style.FILL);paint.setColor(0xff000000);c.drawPath(outline,paint);paint.setStyle(Paint.Style.STROKE);paint.setStrokeWidth(dp(1));paint.setColor(0xff363b46);c.drawPath(outline,paint);paint.setStyle(Paint.Style.FILL);
            snow(c,cx,reading.isEmpty()?cy:dp(19),reading.isEmpty()?dp(15):dp(10));
            if(!reading.isEmpty()){paint.setColor(WHITE);paint.setTypeface(Typeface.create("sans-serif-condensed",Typeface.BOLD));paint.setTextAlign(Paint.Align.CENTER);paint.setTextSize(dp(13));float width=paint.measureText(reading);if(width>getWidth()-dp(8))paint.setTextSize(dp(13)*(getWidth()-dp(8))/width);c.drawText(reading,cx,dp(45),paint);}
        }
    }
    private final Runnable tick=new Runnable(){public void run(){if(!overlay)return;if(!Settings.canDrawOverlays(FrostService.this)){disableOverlay();return;}refresh();handler.postDelayed(this,1000);}};
    @Override public void onConfigurationChanged(Configuration config){super.onConfigurationChanged(config);if(overlay){try{show(expanded);}catch(RuntimeException e){disableOverlay();}}}
    @Override public void onDestroy(){overlay=false;handler.removeCallbacksAndMessages(null);removeFloating();screen=null;if(ble!=null)ble.close();super.onDestroy();}
}
