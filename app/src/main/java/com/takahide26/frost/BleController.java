package com.takahide26.frost;

import android.Manifest;
import android.annotation.SuppressLint;
import android.bluetooth.*;
import android.bluetooth.le.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.os.*;
import java.util.*;

@SuppressLint("MissingPermission")
final class BleController {
    interface Listener {
        void state(String text, boolean connected);
        void found(BluetoothDevice d,int rssi);
        void status(Protocol.Status s);
    }
    static UUID uuid(int shortId){return UUID.fromString(String.format(Locale.US,"0000%04x-0000-1000-8000-00805f9b34fb",shortId));}
    static final UUID SERVICE=uuid(0xffe0), WRITE=uuid(0xffe3), NOTIFY=uuid(0xffe4), CCC=uuid(0x2902);
    private Context ctx; private Listener listener;
    private final Handler h=new Handler(Looper.getMainLooper());
    private final BluetoothAdapter adapter;
    private BluetoothLeScanner scanner;
    private BluetoothGatt gatt;
    private BluetoothGattCharacteristic tx,rx;
    private boolean scanning,ready,busy,closed,manual=true,inFlightControl; private int quickPolls;
    private int mtu=23,retries; private String stage="Idle"; private boolean opening; private boolean discovering; private boolean retryScheduled;
    private long lastStatus;
    private BluetoothDevice lastDevice;
    private final Protocol.Decoder decoder=new Protocol.Decoder();
    private final ArrayDeque<byte[]> queue=new ArrayDeque<>();
    BleController(Context c,Listener l){ctx=c;listener=l;BluetoothManager manager=c.getSystemService(BluetoothManager.class);adapter=manager==null?null:manager.getAdapter();}
    boolean permitted(){
        if(Build.VERSION.SDK_INT>=31)return ctx.checkSelfPermission(Manifest.permission.BLUETOOTH_SCAN)==PackageManager.PERMISSION_GRANTED&&ctx.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT)==PackageManager.PERMISSION_GRANTED;
        return ctx.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)==PackageManager.PERMISSION_GRANTED;
    }
    boolean enabled(){return adapter!=null&&permitted()&&adapter.isEnabled();}
    boolean hasLink(){return gatt!=null||scanning||opening||retryScheduled;}
    boolean usable(){return ready&&lastStatus>0&&SystemClock.elapsedRealtime()-lastStatus<9000;}
    String address(){return lastDevice==null?"":lastDevice.getAddress();}
    private final ScanCallback scanCb=new ScanCallback(){
        @Override public void onScanResult(int type,ScanResult r){h.post(()->{
            if(!scanning)return;
            BluetoothDevice d=r.getDevice();String n=r.getScanRecord()==null?null:r.getScanRecord().getDeviceName();if(n==null)n=d.getName();
            List<ParcelUuid> uuids=r.getScanRecord()==null?null:r.getScanRecord().getServiceUuids();
            boolean match=n!=null&&n.toUpperCase(Locale.ROOT).contains("X8");
            boolean service=uuids!=null&&uuids.contains(new ParcelUuid(SERVICE));
            String saved=ctx.getSharedPreferences("frost",0).getString("address","");
            if(d.getAddress().equals(saved)){connect(d);return;}
            if(match||service)listener.found(d,r.getRssi());
        });}
        @Override public void onScanFailed(int code){h.post(()->{if(!scanning)return;stopScan();listener.state("Scan failed ("+code+")",false);});}
    };
    void scan(){
        if(!enabled()){listener.state("Enable Bluetooth and Nearby devices",false);return;}
        disconnect();manual=false;scanner=adapter.getBluetoothLeScanner();
        if(scanner==null){listener.state("Bluetooth scanner unavailable",false);return;}
        scanning=true;listener.state("Scanning for X8…",false);
        try{scanner.startScan(null,new ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(),scanCb);h.postDelayed(scanTimeout,15000);}
        catch(RuntimeException e){stopScan();listener.state("Scan could not start",false);}
    }
    private final Runnable scanTimeout=()->{if(scanning){stopScan();listener.state("Scan finished · tap a device",false);}};
    void stopScan(){h.removeCallbacks(scanTimeout);if(scanning&&scanner!=null)try{scanner.stopScan(scanCb);}catch(RuntimeException ignored){}scanning=false;}
    void connect(BluetoothDevice d){
        if(lastDevice!=null&&lastDevice.getAddress().equals(d.getAddress())&&(gatt!=null||opening||retryScheduled))return;
        disconnect();manual=false;retries=0;lastDevice=d;opening=true;listener.state("Connecting…",false);
        // Give the scanner and any previous GATT client time to fully release the radio.
        h.postDelayed(openPending,450);
    }
    private final Runnable openPending=()->{if(lastDevice!=null)open(lastDevice);};
    private void handshake(String name){stage=name;listener.state(name,false);h.removeCallbacks(connectTimeout);h.postDelayed(connectTimeout,15000);android.util.Log.d("FrostBLE",name);}
    private final Runnable discoverPending=()->{
        BluetoothGatt g=gatt;if(g==null||manual||ready||discovering)return;
        discovering=true;handshake("Discovering services…");
        try{if(!g.discoverServices())drop("Service discovery could not start",true);}
        catch(RuntimeException e){drop("Service discovery error",true);}
    };
    private void open(BluetoothDevice d){
        opening=false;retryScheduled=false;
        if(closed||manual||!enabled()){listener.state("Bluetooth unavailable",false);return;}
        if(gatt!=null)return;
        handshake("Connecting…");
        try{gatt=d.connectGatt(ctx,false,callback,BluetoothDevice.TRANSPORT_LE);if(gatt==null)drop("Connection could not start",true);}
        catch(RuntimeException e){drop("Connection failed",true);}
    }
    private final Runnable connectTimeout=()->{if(gatt!=null&&!ready)drop(stage.replace("…","")+" timed out",true);};
    private final Runnable mtuFallback=()->{if(gatt!=null&&tx!=null&&!ready&&!subscribing){if(mtu>=65)subscribe(gatt);else drop("MTU negotiation timed out",true);}};
    private boolean subscribing;
    private final BluetoothGattCallback callback=new BluetoothGattCallback(){
        @Override public void onConnectionStateChange(BluetoothGatt g,int status,int state){h.post(()->{
            if(g!=gatt)return;
            if(status==BluetoothGatt.GATT_SUCCESS&&state==BluetoothProfile.STATE_CONNECTED){if(!discovering){handshake("Connected · preparing GATT…");h.removeCallbacks(discoverPending);h.postDelayed(discoverPending,550);}}
            else if(state==BluetoothProfile.STATE_DISCONNECTED||status!=BluetoothGatt.GATT_SUCCESS)drop("Disconnected ("+status+")",true);
        });}
        @Override public void onServicesDiscovered(BluetoothGatt g,int status){h.post(()->{
            if(g!=gatt)return;
            if(!discovering||tx!=null)return;
            if(status!=0){drop("Discovery failed ("+status+")",true);return;}
            BluetoothGattService service=g.getService(SERVICE);
            if(service==null){drop("X8 service not found",true);return;}
            tx=service.getCharacteristic(WRITE);rx=service.getCharacteristic(NOTIFY);
            if(tx==null||rx==null||(tx.getProperties()&BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE)==0||(rx.getProperties()&BluetoothGattCharacteristic.PROPERTY_NOTIFY)==0){drop("Unsupported GATT profile",false);return;}
            handshake("Negotiating BLE MTU…");
            try{if(!g.requestMtu(247)){drop("MTU request rejected",true);return;}h.postDelayed(mtuFallback,6500);}
            catch(RuntimeException e){drop("MTU request failed",true);}
        });}
        @Override public void onMtuChanged(BluetoothGatt g,int m,int status){h.post(()->{if(g!=gatt||tx==null||ready||subscribing)return;if(status==0)mtu=m;h.removeCallbacks(mtuFallback);if(status!=0||mtu<65){drop("MTU negotiation failed ("+status+", "+mtu+")",true);return;}subscribe(g);});}
        @Override public void onDescriptorWrite(BluetoothGatt g,BluetoothGattDescriptor d,int status){h.post(()->{
            if(g!=gatt||ready||!subscribing||!CCC.equals(d.getUuid()))return;
            if(status!=0){drop("Notification setup failed",true);return;}
            ready=true;stage="Waiting for telemetry";lastStatus=0;h.removeCallbacks(connectTimeout);listener.state("Waiting for live data…",false);
            enqueue(Protocol.config());h.postDelayed(poll,2800);
        });}
        @Override public void onCharacteristicChanged(BluetoothGatt g,BluetoothGattCharacteristic c,byte[] value){byte[] copy=value.clone();h.post(()->receive(g,c,copy));}
        @Override public void onCharacteristicChanged(BluetoothGatt g,BluetoothGattCharacteristic c){byte[] v=c.getValue();if(v!=null){byte[] copy=v.clone();h.post(()->receive(g,c,copy));}}
        @Override public void onCharacteristicWrite(BluetoothGatt g,BluetoothGattCharacteristic c,int status){h.post(()->{if(g!=gatt||!busy||!WRITE.equals(c.getUuid()))return;h.removeCallbacks(writeTimeout);busy=false;if(status!=0){drop("Bluetooth write failed",true);return;}if(inFlightControl){quickPolls=2;h.removeCallbacks(poll);h.postDelayed(poll,180);}inFlightControl=false;sendNext();});}
    };
    private void subscribe(BluetoothGatt g){
        if(subscribing||ready||g!=gatt)return;
        if(mtu<65){drop("BLE MTU too small for telemetry",false);return;}
        subscribing=true;handshake("Enabling notifications…");BluetoothGattDescriptor d=rx.getDescriptor(CCC);
        if(d==null||!g.setCharacteristicNotification(rx,true)){drop("Notifications unsupported",false);return;}
        boolean ok;
        if(Build.VERSION.SDK_INT>=33)ok=g.writeDescriptor(d,BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE)==BluetoothStatusCodes.SUCCESS;
        else{d.setValue(BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE);ok=g.writeDescriptor(d);}
        if(!ok)drop("Cannot enable notifications",true);
    }
    private void receive(BluetoothGatt g,BluetoothGattCharacteristic c,byte[] data){
        if(g!=gatt||!ready||!NOTIFY.equals(c.getUuid()))return;
        decoder.feed(data,s->{
            if(lastStatus==0){retries=0;ctx.getSharedPreferences("frost",0).edit().putString("address",lastDevice.getAddress()).apply();listener.state("Connected · X8",true);}
            lastStatus=SystemClock.elapsedRealtime();listener.status(s);
        });
    }
    private final Runnable poll=new Runnable(){public void run(){
        if(!ready)return;
        if(lastStatus==0){if(++initialPolls>4){drop("No valid X8 telemetry",false);return;}}
        else if(SystemClock.elapsedRealtime()-lastStatus>9000){drop("Telemetry lost",true);return;}
        if(!busy&&queue.isEmpty())enqueue(Protocol.poll());
        long delay=2800;if(quickPolls>0){quickPolls--;delay=1600;}h.postDelayed(this,delay);
    }};
    private int initialPolls;
    boolean command(byte[] data){if(!usable()||queue.size()>3)return false;enqueue(data);return true;}
    private void enqueue(byte[] b){if(!ready)return;queue.add(b);sendNext();}
    private final Runnable writeTimeout=()->{if(busy)drop("Write timed out",true);};
    private void sendNext(){
        if(busy||!ready||gatt==null||queue.isEmpty())return;
        byte[] b=queue.removeFirst();busy=true;inFlightControl=b.length>=9&&b[1]==2&&!((b[2]&255)==255&&(b[3]&255)==255);boolean ok;
        try{
            if(Build.VERSION.SDK_INT>=33)ok=gatt.writeCharacteristic(tx,b,BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE)==BluetoothStatusCodes.SUCCESS;
            else{tx.setWriteType(BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE);tx.setValue(b);ok=gatt.writeCharacteristic(tx);}
        }catch(RuntimeException e){ok=false;}
        if(!ok){drop("Unable to send command",true);return;}
        h.postDelayed(writeTimeout,4000);
    }
    private final Runnable reconnect=()->{retryScheduled=false;if(!manual&&!closed&&lastDevice!=null&&enabled())open(lastDevice);else if(!closed)listener.state("Disconnected",false);};
    private void reset(){
        h.removeCallbacks(poll);h.removeCallbacks(writeTimeout);h.removeCallbacks(connectTimeout);h.removeCallbacks(mtuFallback);h.removeCallbacks(openPending);h.removeCallbacks(discoverPending);opening=false;discovering=false;
        ready=false;subscribing=false;busy=false;inFlightControl=false;quickPolls=0;lastStatus=0;initialPolls=0;mtu=23;queue.clear();decoder.clear();tx=null;rx=null;
        BluetoothGatt old=gatt;gatt=null;if(old!=null)try{old.disconnect();old.close();}catch(RuntimeException ignored){}
    }
    private void drop(String msg,boolean retry){android.util.Log.w("FrostBLE",stage+": "+msg);reset();h.removeCallbacks(reconnect);retryScheduled=retry&&!manual&&!closed&&retries<3;if(retryScheduled){retries++;listener.state(msg+" · retry "+retries+"/3",false);h.postDelayed(reconnect,3000);}else listener.state(msg,false);}
    void disconnect(){manual=true;retryScheduled=false;h.removeCallbacks(reconnect);stopScan();reset();listener.state("Disconnected",false);}
    void close(){closed=true;disconnect();h.removeCallbacksAndMessages(null);}
}
