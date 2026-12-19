package com.takahide26.frost;

import android.Manifest;
import android.app.Activity;
import android.bluetooth.BluetoothDevice;
import android.content.Intent;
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
    private static final int BG=0xff080b0e,PANEL=0xff141a20,LINE=0xff26313b,WHITE=0xffeff8fc,MUTED=0xff91a4b2,ICE=0xff8fe7ff,HEAT=0xffffbc8a;
    private BleController ble;private Protocol.Status latest;
    private TextView conn,scan,cold,hot,input,output,watts,amps,power,light,modeStatus,targetValue,notice,applyTarget,voltageValue,voltageHint;
    private final TextView[] mode=new TextView[5];private LinearLayout devices,targetPanel;
    private SeekBar target,voltage;private boolean linked,dragging,targetDirty,voltageDragging; private int pendingMode; private long pendingUntil;
    private final Handler h=new Handler(Looper.getMainLooper());
    private final Map<String,TextView> seen=new HashMap<>();
    private long lastUpdate;private int chosenTarget=-25;
    private static final String[] MODES={"Eco","Standard","Balanced","Overclock","AI Control"};
    @Override public void onCreate(Bundle b){
        super.onCreate(b);getWindow().setStatusBarColor(BG);getWindow().setNavigationBarColor(BG);
        build();ble=new BleController(this,this);
        h.post(tick);
        if(ble.permitted()&&ble.enabled()&&!getPreferences(0).getBoolean("paused",false))ble.scan();
    }
    private int dp(float n){return Math.round(n*getResources().getDisplayMetrics().density);}
    private GradientDrawable shape(int fill,int stroke,int radius){GradientDrawable d=new GradientDrawable();d.setColor(fill);d.setCornerRadius(dp(radius));if(stroke!=0)d.setStroke(dp(1),stroke);return d;}
    private TextView text(String s,int size,int color){TextView t=new TextView(this);t.setText(s);t.setTextSize(size);t.setTextColor(color);t.setIncludeFontPadding(false);return t;}
    private TextView button(String s){TextView t=text(s,15,WHITE);t.setGravity(Gravity.CENTER);t.setMinHeight(dp(48));t.setPadding(dp(10),dp(10),dp(10),dp(10));t.setBackground(shape(PANEL,LINE,14));return t;}
    private LinearLayout col(){LinearLayout l=new LinearLayout(this);l.setOrientation(LinearLayout.VERTICAL);return l;}
    private LinearLayout row(){LinearLayout l=new LinearLayout(this);l.setOrientation(LinearLayout.HORIZONTAL);l.setGravity(Gravity.CENTER_VERTICAL);return l;}
    private void gap(LinearLayout l,int n){View v=new View(this);l.addView(v,new LinearLayout.LayoutParams(1,dp(n)));}
    private void add(LinearLayout l,View v){l.addView(v,new LinearLayout.LayoutParams(-1,-2));}
    private void weight(LinearLayout l,View v){LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(0,-2,1);p.setMargins(dp(3),0,dp(3),0);l.addView(v,p);}
    private LinearLayout panel(){LinearLayout l=col();l.setPadding(dp(16),dp(16),dp(16),dp(16));l.setBackground(shape(PANEL,LINE,20));return l;}
    private TextView metric(LinearLayout parent,String label,String start,int color){LinearLayout l=col();l.setPadding(dp(8),dp(9),dp(8),dp(9));add(l,text(label,12,MUTED));gap(l,6);TextView v=text(start,25,color);v.setTypeface(Typeface.create("sans-serif-light",Typeface.NORMAL));add(l,v);weight(parent,l);return v;}
    private void build(){
        ScrollView sc=new ScrollView(this);sc.setFillViewport(true);sc.setBackgroundColor(BG);
        LinearLayout main=col();main.setPadding(dp(18),dp(16),dp(18),dp(24));sc.addView(main);
        sc.setOnApplyWindowInsetsListener((v,insets)->{android.graphics.Insets i=Build.VERSION.SDK_INT>=30?insets.getInsets(WindowInsets.Type.systemBars()):null;if(i!=null)v.setPadding(i.left,i.top,i.right,i.bottom);else v.setPadding(0,insets.getSystemWindowInsetTop(),0,insets.getSystemWindowInsetBottom());return insets;});
        setContentView(sc);
        LinearLayout head=row();TextView logo=text("FROST",31,WHITE);logo.setTypeface(Typeface.DEFAULT,Typeface.BOLD);head.addView(logo,new LinearLayout.LayoutParams(0,-2,1));TextView rel=text("0.1.1 α",12,MUTED);head.addView(rel);add(main,head);gap(main,8);
        LinearLayout connection=panel();conn=text("Disconnected",14,MUTED);add(connection,conn);gap(connection,12);
        scan=button("Scan cooler");add(connection,scan);scan.setOnClickListener(v->{if(ble.hasLink()){getPreferences(0).edit().putBoolean("paused",true).apply();ble.disconnect();}else startScan();});
        devices=col();add(connection,devices);add(main,connection);gap(main,14);
        LinearLayout t=panel();add(t,text("THERMAL",12,ICE));gap(t,8);LinearLayout temp=row();cold=metric(temp,"Cold side","— °C",ICE);hot=metric(temp,"Hot side","— °C",HEAT);add(t,temp);
        LinearLayout r1=row();watts=metric(r1,"Power","— W",WHITE);amps=metric(r1,"Current","— A",WHITE);add(t,r1);
        LinearLayout r2=row();input=metric(r2,"Input","— V",WHITE);output=metric(r2,"Output","— V",WHITE);add(t,r2);add(main,t);gap(main,14);
        LinearLayout p=panel();LinearLayout row=row();TextView section=text("Cooling",19,WHITE);row.addView(section,new LinearLayout.LayoutParams(0,-2,1));modeStatus=text("—",13,MUTED);row.addView(modeStatus);add(p,row);gap(p,14);
        power=button("Power —");add(p,power);power.setOnClickListener(v->{if(latest!=null)send(Protocol.power(!latest.power));});gap(p,10);
        for(int start=0;start<5;start+=2){LinearLayout m=row();for(int j=start;j<Math.min(start+2,5);j++){final int n=j+1;mode[j]=button(MODES[j]);weight(m,mode[j]);mode[j].setOnClickListener(v->choose(n));}if(start==4){View spacer=new View(this);weight(m,spacer);}add(p,m);gap(p,7);}
        LinearLayout voltageHeader=row();TextView voltageLabel=text("Voltage setpoint",13,MUTED);voltageHeader.addView(voltageLabel,new LinearLayout.LayoutParams(0,-2,1));voltageValue=text("— V",19,ICE);voltageHeader.addView(voltageValue);add(p,voltageHeader);
        voltage=new SeekBar(this);voltage.setMax(3);voltage.setProgressTintList(android.content.res.ColorStateList.valueOf(ICE));voltage.setThumbTintList(android.content.res.ColorStateList.valueOf(ICE));voltage.setContentDescription("Voltage preset: 5, 9, 12, 14 volts");add(p,voltage);
        LinearLayout marks=row();for(String s:new String[]{"5V","9V","12V","14V"}){TextView label=text(s,11,MUTED);label.setGravity(Gravity.CENTER);weight(marks,label);}add(p,marks);
        voltageHint=text("Voltage follows selected cooling profile",12,MUTED);add(p,voltageHint);gap(p,14);
        voltage.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
            public void onStartTrackingTouch(SeekBar s){voltageDragging=true;}
            public void onStopTrackingTouch(SeekBar s){voltageDragging=false;if(latest!=null&&latest.power&&ble.usable()&&s.isEnabled())choose(s.getProgress()+1);else render();}
            public void onProgressChanged(SeekBar s,int progress,boolean user){if(user){voltageValue.setText(Protocol.presetVoltage(progress+1)+" V");voltageHint.setText("Release to select "+MODES[progress]);}}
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
        LinearLayout l=panel();light=button("Lighting —");add(l,light);light.setOnClickListener(v->{if(latest!=null)send(Protocol.lighting(!latest.light));});add(main,l);gap(main,14);
        TextView updates=button("Release downloads  ↗");updates.setOnClickListener(v->startActivity(new Intent(Intent.ACTION_VIEW,Uri.parse("https://github.com/takahide26/Frost/releases"))));add(main,updates);gap(main,10);
        TextView footer=text("Local BLE · Ranbing X8 · No account required",12,MUTED);footer.setGravity(Gravity.CENTER);add(main,footer);
        render();
    }
    private void startScan(){
        if(!ble.permitted()){
            String[] p=Build.VERSION.SDK_INT>=31?new String[]{Manifest.permission.BLUETOOTH_SCAN,Manifest.permission.BLUETOOTH_CONNECT}:new String[]{Manifest.permission.ACCESS_FINE_LOCATION};
            requestPermissions(p,22);return;
        }
        if(!ble.enabled()){try{startActivityForResult(new Intent(android.bluetooth.BluetoothAdapter.ACTION_REQUEST_ENABLE),23);}catch(RuntimeException e){conn.setText("Enable Bluetooth in settings");}return;}
        getPreferences(0).edit().putBoolean("paused",false).apply();devices.removeAllViews();seen.clear();ble.scan();
    }
    @Override public void onRequestPermissionsResult(int r,String[] p,int[] g){super.onRequestPermissionsResult(r,p,g);if(r==22&&ble.permitted())startScan();else if(r==22)conn.setText("Nearby devices permission required");}
    @Override protected void onActivityResult(int r,int c,Intent d){super.onActivityResult(r,c,d);if(r==23&&ble.enabled())startScan();}
    @Override public void state(String s,boolean connected){linked=connected;conn.setText(s);conn.setTextColor(connected?ICE:MUTED);scan.setText(s.startsWith("Scanning")?"Stop scan":s.startsWith("Connecting")||s.startsWith("Discovering")||connected?"Disconnect":"Scan cooler");if(!connected){latest=null;lastUpdate=0;pendingMode=0;pendingUntil=0;voltageDragging=false;targetDirty=false;}render();}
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
        if(latest==null||!latest.power||!ble.usable())return;
        if(ble.command(Protocol.mode(n))){pendingMode=n;pendingUntil=SystemClock.elapsedRealtime()+8000;targetDirty=false;render();}
        else {pendingMode=0;pendingUntil=0;render();notice.setText("Command not sent · check connection");}
    }
    private void send(byte[] data){if(ble.command(data)){notice.setText("Command sent · waiting for sensor confirmation");}else notice.setText("No fresh telemetry · command not sent");}
    private String fmt(float n,String unit){return String.format(Locale.US,"%.1f %s",n,unit);}
    private void render(){
        boolean valid=latest!=null&&lastUpdate>0&&SystemClock.elapsedRealtime()-lastUpdate<9000;
        cold.setText(valid?fmt(latest.cold,"°C"):"— °C");hot.setText(valid?fmt(latest.hot,"°C"):"— °C");watts.setText(valid?fmt(latest.watts,"W"):"— W");amps.setText(valid?fmt(latest.amps,"A"):"— A");input.setText(valid?fmt(latest.input,"V"):"— V");output.setText(valid?fmt(latest.output,"V"):"— V");
        power.setText(!valid?"Power —":latest.power?"Power  ON":"Power  OFF");light.setText(!valid?"Lighting —":latest.light?"Lighting  ON":"Lighting  OFF");
        int active=valid?latest.mode:0;
        boolean expired=pendingMode!=0&&SystemClock.elapsedRealtime()>=pendingUntil;
        if(expired||!valid||!latest.power){pendingMode=0;pendingUntil=0;}
        int shown=pendingMode!=0?pendingMode:active;
        modeStatus.setText(!valid?"—":!latest.power?"Off":pendingMode!=0?"Switching…":active>0?MODES[active-1]:"Unknown");
        for(int i=0;i<5;i++){boolean selected=valid&&latest.power&&shown==i+1;mode[i].setBackground(shape(selected?ICE:PANEL,selected?0:LINE,14));mode[i].setTextColor(selected?BG:WHITE);mode[i].setEnabled(valid&&latest.power);mode[i].setAlpha(mode[i].isEnabled()?1f:.48f);}
        power.setEnabled(valid);light.setEnabled(valid);power.setAlpha(valid?1f:.5f);light.setAlpha(valid?1f:.5f);
        boolean preset=valid&&latest.power&&shown>=1&&shown<=4;
        voltage.setEnabled(preset);voltage.setAlpha(preset?1f:.45f);
        if(!voltageDragging){
            if(preset){voltage.setProgress(shown-1);voltageValue.setText(Protocol.presetVoltage(shown)+" V");voltageHint.setText("5 / 9 / 12 / 14 V · profile presets");}
            else{voltage.setProgress(0);voltageValue.setText(valid&&latest.power&&shown==Protocol.AI?fmt(latest.output,"V"):"— V");voltageHint.setText(valid&&latest.power&&shown==Protocol.AI?"Automatically adjusted by AI":"Connect and power on the cooler");}
        }
        targetPanel.setVisibility(valid&&latest.power&&active==Protocol.AI&&shown==Protocol.AI?View.VISIBLE:View.GONE);
        if(!valid)notice.setText("Connect a compatible cooler to enable controls.");
        else if(expired)notice.setText("Profile not confirmed · showing device status.");
        else if(pendingMode!=0)notice.setText("Requesting "+MODES[pendingMode-1]+" · waiting for telemetry");
        else if(active==Protocol.OVERCLOCK&&latest.power)notice.setText("Overclock active · keep airflow clear and check for condensation.");
        else notice.setText("Controls follow the cooler's firmware limits.");
    }
    private final Runnable tick=new Runnable(){public void run(){if(!isFinishing()){render();h.postDelayed(this,1000);}}};
    @Override protected void onDestroy(){h.removeCallbacksAndMessages(null);if(ble!=null)ble.close();super.onDestroy();}
}
