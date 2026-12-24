package com.takahide26.frost;

import android.app.*;
import android.bluetooth.BluetoothDevice;
import android.content.*;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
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
    private static final int ICE=0xff55e4f4, HEAT=0xffff8490, WHITE=0xfff2f8fa, MUTED=0xff9aaab1, LINE=0xff344047;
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
    private TextView power, lights, message;private MiniBar bar;
    private final TextView[] modes=new TextView[5];
    private final String[] names={"Eco","Std","Bal","OC","AI"};
    private final String[] fullNames={"Eco","Standard","Balanced","Overclock","AI Control"};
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
        if(!link){sessionStats.pause();latest=null;lastUpdate=0;pending.clear();}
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
        TextView v=text(value,13,WHITE);v.setMinHeight(dp(40));v.setPadding(dp(3),dp(6),dp(3),dp(6));v.setBackground(shape(0xff0a1114,LINE,10));return v;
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
        int width=Math.min(dp(panel?298:214),Math.max(dp(100),displayWidth()-dp(8)));
        lp=new WindowManager.LayoutParams(width,-2,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE|WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT);
        lp.gravity=Gravity.TOP|Gravity.LEFT;lp.x=posX;lp.y=posY==0?dp(110):posY;
        if(!panel){
            bar=new MiniBar();floating=bar;drag(bar,()->show(true));
        }else{
            LinearLayout panelView=new LinearLayout(this);panelView.setOrientation(LinearLayout.VERTICAL);panelView.setPadding(dp(7),dp(5),dp(7),dp(5));panelView.setBackground(shape(0xff000000,LINE,16));
            LinearLayout top=row();bar=new MiniBar();top.addView(bar,new LinearLayout.LayoutParams(0,dp(40),1));drag(bar,()->show(false));
            TextView close=text("×",21,MUTED);close.setContentDescription("Stop overlay");top.addView(close,new LinearLayout.LayoutParams(dp(40),dp(42)));close.setOnClickListener(v->disableOverlay());add(panelView,top);
            LinearLayout toggles=row();power=button("Power");lights=button("Lighting");weight(toggles,power);weight(toggles,lights);add(panelView,toggles);
            power.setOnClickListener(v->{if(fresh())send(Protocol.power(!latest.power),OverlayPending.POWER,latest.power?0:1);});
            lights.setOnClickListener(v->{if(fresh())send(Protocol.lighting(!latest.light),OverlayPending.LIGHT,latest.light?0:1);});
            LinearLayout profiles=row();for(int i=0;i<5;i++){final int n=i+1;modes[i]=button(names[i]);modes[i].setTextSize(12);modes[i].setContentDescription(fullNames[i]);weight(profiles,modes[i]);modes[i].setOnClickListener(v->{if(fresh()&&latest.power)send(Protocol.mode(n),OverlayPending.MODE,n);});}add(panelView,profiles);
            message=text("",11,MUTED);message.setMinHeight(dp(26));message.setMaxLines(2);add(panelView,message);
            floating=panelView;
        }
        clamp(lp.width,panel?dp(155):dp(38));wm.addView(floating,lp);View attached=floating;attached.post(()->{if(floating==attached&&overlay){clamp(attached.getWidth(),attached.getHeight());try{wm.updateViewLayout(attached,lp);}catch(RuntimeException ignored){}}});refresh();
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
        boolean valid=fresh();
        if(bar!=null)bar.setReadings(valid,valid?latest.cold:0,valid?latest.hot:0,valid?latest.watts:0);
        if(!expanded)return;
        boolean enabled=valid&&latest.power;
        long now=SystemClock.elapsedRealtime();pending.expire(now);boolean awaiting=pending.any();String error=pending.error(now);
        power.setText(valid?(latest.power?"Power ON":"Power OFF"):"Power —");lights.setText(valid?(latest.light?"Light ON":"Light OFF"):"Light —");
        power.setEnabled(valid&&!pending.busy(OverlayPending.POWER));lights.setEnabled(valid&&!pending.busy(OverlayPending.LIGHT));power.setAlpha(power.isEnabled()?1f:.6f);lights.setAlpha(lights.isEnabled()?1f:.6f);
        power.setTextColor(valid&&latest.power?ICE:WHITE);lights.setTextColor(valid&&latest.light?ICE:WHITE);
        for(int i=0;i<5;i++){boolean selected=enabled&&(pending.mode()!=0?pending.mode():latest.mode)==i+1;modes[i].setEnabled(enabled&&!pending.busy(OverlayPending.MODE)&&!pending.busy(OverlayPending.POWER));modes[i].setAlpha(enabled?1f:.45f);modes[i].setTextColor(selected?ICE:MUTED);modes[i].setBackground(shape(selected?0xff0d292e:0xff0a1114,selected?ICE:LINE,10));modes[i].setContentDescription(fullNames[i]+(selected?", selected":""));}
        String note=!valid?"Open FROST to connect":awaiting?"Waiting for device confirmation":!error.isEmpty()?error:latest.power&&latest.mode==Protocol.OVERCLOCK?"Overclock · keep airflow clear":"";
        message.setText(note);message.setVisibility(note.isEmpty()?View.GONE:View.VISIBLE);
    }
    /** Three simultaneous live readings; fixed-size touch window, no polling or alternation of its own. */
    private class MiniBar extends View{
        final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);final RectF bounds=new RectF();boolean valid;
        String cold="—",hot="—",watts="—";
        MiniBar(){super(FrostService.this);setClickable(true);setContentDescription("Frost controls, disconnected");}
        void setReadings(boolean ready,float c,float h,float w){
            String a=ready?String.format(Locale.US,"%.1f°C",c):"—",b=ready?String.format(Locale.US,"%.1f°C",h):"—",d=ready?String.format(Locale.US,"%.1fW",w):"—";
            if(valid==ready&&a.equals(cold)&&b.equals(hot)&&d.equals(watts))return;
            valid=ready;cold=a;hot=b;watts=d;
            setContentDescription(valid?"Frost controls, cold "+cold+", hot "+hot+", power "+watts:"Frost controls, disconnected");invalidate();
        }
        @Override protected void onMeasure(int w,int h){setMeasuredDimension(MeasureSpec.getSize(w),resolveSize(dp(38),h));}
        private void glyph(Canvas c,int kind,float cx,float cy,int color,float r){
            paint.setColor(color);paint.setStyle(Paint.Style.STROKE);paint.setStrokeWidth(dp(1.25f));paint.setStrokeCap(Paint.Cap.ROUND);paint.setStrokeJoin(Paint.Join.ROUND);
            if(kind==0){for(int i=0;i<6;i++){c.save();c.rotate(i*60,cx,cy);c.drawLine(cx,cy,cx,cy-r,paint);c.drawLine(cx,cy-r*.55f,cx-r*.28f,cy-r*.82f,paint);c.drawLine(cx,cy-r*.55f,cx+r*.28f,cy-r*.82f,paint);c.restore();}}
            else if(kind==1){c.drawRoundRect(cx-r*.32f,cy-r,cx+r*.32f,cy+r*.39f,r*.3f,r*.3f,paint);c.drawCircle(cx,cy+r*.48f,r*.48f,paint);c.drawLine(cx,cy-r*.25f,cx,cy+r*.48f,paint);}
            else {android.graphics.Path bolt=new android.graphics.Path();bolt.moveTo(cx+r*.15f,cy-r);bolt.lineTo(cx-r*.55f,cy+r*.05f);bolt.lineTo(cx-r*.02f,cy+r*.05f);bolt.lineTo(cx-r*.15f,cy+r);bolt.lineTo(cx+r*.55f,cy-r*.1f);bolt.lineTo(cx+r*.02f,cy-r*.1f);bolt.close();c.drawPath(bolt,paint);}
            paint.setStyle(Paint.Style.FILL);
        }
        private void item(Canvas c,int kind,float left,float right,float cy,String value,int color){
            float icon=dp(6),gap=dp(4),available=right-left-dp(5)-icon*2-gap;paint.setTypeface(Typeface.create("sans-serif-condensed",Typeface.BOLD));paint.setTextSize(dp(12.5f));paint.setTextAlign(Paint.Align.LEFT);
            float tw=paint.measureText(value);if(tw>available&&available>0){paint.setTextSize(paint.getTextSize()*available/tw);tw=paint.measureText(value);}
            float x=(left+right-icon*2-gap-tw)/2f;glyph(c,kind,x+icon,cy,color,icon);paint.setColor(color);float baseline=cy-(paint.ascent()+paint.descent())/2f;c.drawText(value,x+icon*2+gap,baseline,paint);
        }
        @Override protected void onDraw(Canvas c){
            float w=getWidth(),h=getHeight(),cy=h/2f;bounds.set(dp(.75f),dp(.75f),w-dp(.75f),h-dp(.75f));
            paint.setStyle(Paint.Style.FILL);paint.setColor(0xff000000);c.drawRoundRect(bounds,dp(19),dp(19),paint);paint.setStyle(Paint.Style.STROKE);paint.setStrokeWidth(dp(1));paint.setColor(LINE);c.drawRoundRect(bounds,dp(19),dp(19),paint);paint.setStyle(Paint.Style.FILL);
            if(!valid){glyph(c,0,dp(19),cy,MUTED,dp(7));paint.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));paint.setTextSize(dp(12));paint.setColor(MUTED);paint.setTextAlign(Paint.Align.CENTER);c.drawText("Not connected",w/2f+dp(5),cy-(paint.ascent()+paint.descent())/2f,paint);return;}
            float left=dp(4),right=w-dp(4),cell=(right-left)/3f;
            item(c,0,left,left+cell,cy,cold,ICE);item(c,1,left+cell,left+2*cell,cy,hot,HEAT);item(c,2,left+2*cell,right,cy,watts,WHITE);
            paint.setColor(LINE);paint.setStrokeWidth(dp(1));for(int i=1;i<=2;i++){float xx=left+i*cell;c.drawLine(xx,cy-dp(8),xx,cy+dp(8),paint);}
        }
    }
    private final Runnable tick=new Runnable(){public void run(){if(!overlay)return;if(!Settings.canDrawOverlays(FrostService.this)){disableOverlay();return;}refresh();handler.postDelayed(this,1000);}};
    @Override public void onConfigurationChanged(Configuration config){super.onConfigurationChanged(config);if(overlay){try{show(expanded);}catch(RuntimeException e){disableOverlay();}}}
    @Override public void onDestroy(){overlay=false;handler.removeCallbacksAndMessages(null);removeFloating();screen=null;if(ble!=null)ble.close();super.onDestroy();}
}
