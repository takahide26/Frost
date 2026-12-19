package com.takahide26.frost;

import android.app.*;
import android.bluetooth.BluetoothDevice;
import android.content.*;
import android.content.res.Configuration;
import android.graphics.Color;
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
    private String state="Disconnected";
    private boolean connected,overlay,expanded,autoStarted;
    private long lastUpdate;
    private WindowManager wm;
    private WindowManager.LayoutParams lp;
    private View floating;
    private TextView detail, power, lights, message, bubble;
    private final TextView[] modes=new TextView[5];
    private final String[] names={"Eco\n5V","Standard\n9V","Balanced\n12V","Overclock\n14V","AI Control"};
    private int pendingMode; private long pendingUntil;
    private int posX=0,posY=0;
    
    public final class LocalBinder extends Binder { FrostService service(){return FrostService.this;} }
    @Override public void onCreate(){super.onCreate();ble=new BleController(this,this);}
    @Override public IBinder onBind(Intent intent){return binder;}
    BleController controller(){return ble;}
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
        if(!link){latest=null;lastUpdate=0;pendingMode=0;pendingUntil=0;}
        if(value.startsWith("Scanning")||value.startsWith("Connecting")||link)found.clear();
        if(screen!=null)screen.state(value,link);
        refresh();
    }
    @Override public void found(BluetoothDevice device,int rssi){
        found.put(device,rssi);if(screen!=null)screen.found(device,rssi);
    }
    @Override public void status(Protocol.Status value){
        latest=value;lastUpdate=SystemClock.elapsedRealtime();
        if(pendingMode==value.mode&&value.power){pendingMode=0;pendingUntil=0;}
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
        overlay=false;handler.removeCallbacks(tick);removeFloating();stopForeground(STOP_FOREGROUND_REMOVE);stopSelf();
    }
    private int dp(float n){return Math.round(n*getResources().getDisplayMetrics().density);}
    private GradientDrawable shape(int color,int border,int radius){
        GradientDrawable g=new GradientDrawable();g.setColor(color);g.setCornerRadius(dp(radius));if(border!=0)g.setStroke(dp(1),border);return g;
    }
    private TextView text(String value,int size,int color){
        TextView v=new TextView(this);v.setText(value);v.setTextSize(size);v.setTextColor(color);v.setGravity(Gravity.CENTER);v.setIncludeFontPadding(false);return v;
    }
    private TextView button(String value){
        TextView v=text(value,13,WHITE);v.setMinHeight(dp(42));v.setPadding(dp(8),dp(7),dp(8),dp(7));v.setBackground(shape(0xff202735,LINE,10));return v;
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
        lp=new WindowManager.LayoutParams(panel?Math.min(dp(298),displayWidth()-dp(16)):dp(52),-2,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE|WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT);
        lp.gravity=Gravity.TOP|Gravity.LEFT;lp.x=posX;lp.y=posY==0?dp(110):posY;
        if(!panel){
            bubble=text("F",22,WHITE);bubble.setTypeface(Typeface.DEFAULT,Typeface.BOLD_ITALIC);
            bubble.setBackground(shape(0xff3159ec,0xff7898ff,26));bubble.setHeight(dp(52));bubble.setContentDescription("Frost controls, drag to move");
            floating=bubble;drag(bubble,()->show(true));
        }else{
            LinearLayout panelView=new LinearLayout(this);panelView.setOrientation(LinearLayout.VERTICAL);panelView.setPadding(dp(10),dp(8),dp(10),dp(8));panelView.setBackground(shape(BG,LINE,16));
            LinearLayout top=row();TextView header=text("FROST",17,WHITE);header.setTypeface(Typeface.DEFAULT,Typeface.BOLD_ITALIC);header.setGravity(Gravity.START|Gravity.CENTER_VERTICAL);header.setMinHeight(dp(42));top.addView(header,new LinearLayout.LayoutParams(0,-2,1));drag(header,()->show(false));
            TextView collapse=button("−");collapse.setContentDescription("Minimize overlay");top.addView(collapse,new LinearLayout.LayoutParams(dp(44),-2));collapse.setOnClickListener(v->show(false));
            TextView close=button("×");close.setContentDescription("Stop overlay");top.addView(close,new LinearLayout.LayoutParams(dp(44),-2));close.setOnClickListener(v->disableOverlay());add(panelView,top);
            detail=text("Not connected",16,MUTED);detail.setMinHeight(dp(42));add(panelView,detail);
            LinearLayout toggles=row();power=button("Power");lights=button("Lighting");weight(toggles,power);weight(toggles,lights);add(panelView,toggles);
            power.setOnClickListener(v->{if(fresh())send(Protocol.power(!latest.power),0);});
            lights.setOnClickListener(v->{if(fresh())send(Protocol.lighting(!latest.light),0);});
            for(int base=0;base<5;base+=3){LinearLayout r=row();for(int i=base;i<Math.min(5,base+3);i++){final int n=i+1;modes[i]=button(names[i]);weight(r,modes[i]);modes[i].setOnClickListener(v->{if(fresh()&&latest.power)send(Protocol.mode(n),n);});}add(panelView,r);}
            message=text("",11,MUTED);message.setMinHeight(dp(30));add(panelView,message);
            floating=panelView;
        }
        clamp(lp.width,panel?dp(290):dp(52));wm.addView(floating,lp);View attached=floating;attached.post(()->{if(floating==attached&&overlay){clamp(attached.getWidth(),attached.getHeight());try{wm.updateViewLayout(attached,lp);}catch(RuntimeException ignored){}}});refresh();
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
    private void send(byte[] bytes,int mode){
        if(!fresh()||!ble.command(bytes)){if(message!=null)message.setText("Not sent · check connection");return;}
        pendingMode=mode;pendingUntil=SystemClock.elapsedRealtime()+8000;
        if(message!=null)message.setText("Waiting for cooler…");refresh();
    }
    private void refresh(){
        if(!overlay||!expanded||floating==null)return;
        boolean valid=fresh(), enabled=valid&&latest.power;
        detail.setText(valid?String.format(Locale.US,"%.1f°C   /   %.1f°C   ·   %.1f W",latest.cold,latest.hot,latest.watts):state);
        detail.setTextColor(valid?WHITE:MUTED);
        boolean pending=pendingUntil>SystemClock.elapsedRealtime();if(!pending)pendingMode=0;
        power.setText(valid?(latest.power?"Power ON":"Power OFF"):"Power —");lights.setText(valid?(latest.light?"Light ON":"Light OFF"):"Light —");
        power.setEnabled(valid);lights.setEnabled(valid);power.setAlpha(valid?1f:.45f);lights.setAlpha(valid?1f:.45f);
        for(int i=0;i<5;i++){boolean selected=enabled&&(pendingMode!=0?pendingMode:latest.mode)==i+1;modes[i].setEnabled(enabled);modes[i].setAlpha(enabled?1f:.45f);modes[i].setBackground(shape(selected?BLUE:0xff202735,LINE,10));}
        message.setText(!valid?"Open FROST to connect":pending?"Waiting for device confirmation":latest.power&&latest.mode==Protocol.OVERCLOCK?"Overclock · keep airflow clear":"Tap − to collapse");
    }
    private final Runnable tick=new Runnable(){public void run(){if(!overlay)return;if(!Settings.canDrawOverlays(FrostService.this)){disableOverlay();return;}refresh();handler.postDelayed(this,1000);}};
    @Override public void onConfigurationChanged(Configuration config){super.onConfigurationChanged(config);if(overlay){try{show(expanded);}catch(RuntimeException e){disableOverlay();}}}
    @Override public void onDestroy(){overlay=false;handler.removeCallbacksAndMessages(null);removeFloating();screen=null;if(ble!=null)ble.close();super.onDestroy();}
}
