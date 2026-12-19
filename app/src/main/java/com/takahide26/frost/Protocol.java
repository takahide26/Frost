package com.takahide26.frost;

import java.nio.*;
import java.util.Arrays;

/** Derived from observed Ranbing X8 v1.3 GATT trace; no firmware writes. */
public final class Protocol {
    private Protocol(){}
    public static final int ECO=1, STANDARD=2, BALANCED=3, OVERCLOCK=4, AI=5;
    public static int crc(byte[] b,int start,int end) {
        int c=0xffff;
        for(int i=start;i<end;i++){c^=b[i]&255;for(int j=0;j<8;j++)c=(c&1)!=0?(c>>>1)^0xa001:c>>>1;}
        return c;
    }
    private static byte[] frame(int op,int command,byte[] data){
        ByteBuffer b=ByteBuffer.allocate(9+data.length).order(ByteOrder.LITTLE_ENDIAN);
        b.put((byte)0xaa).put((byte)op).putShort((short)command).putShort((short)data.length).put(data);
        b.putShort((short)crc(b.array(),1,b.position())).put((byte)0xbb);
        return b.array();
    }
    public static boolean valid(byte[] b){
        if(b==null||b.length<9||(b[0]&255)!=0xaa||(b[b.length-1]&255)!=0xbb)return false;
        int n=(b[4]&255)|((b[5]&255)<<8);
        return n+9==b.length && crc(b,1,b.length-3)==((b[b.length-3]&255)|((b[b.length-2]&255)<<8));
    }
    private static byte[] flag(int command,int v){return frame(2,command,new byte[]{(byte)v});}
    private static byte[] floating(int command,float v){return frame(2,command,ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putFloat(v).array());}
    public static byte[] poll(){return frame(1,0xffff,new byte[0]);}
    public static byte[] config(){return frame(2,0xffff,new byte[0]);}
    public static byte[] lighting(boolean on){return flag(2,on?1:0);}
    public static byte[] power(boolean on){return flag(10,on?1:0);}
    public static int presetVoltage(int m){
        switch(m){case ECO:return 5;case STANDARD:return 9;case BALANCED:return 12;case OVERCLOCK:return 14;default:throw new IllegalArgumentException("No fixed preset");}
    }
    public static byte[] mode(int m){
        switch(m){
            case ECO:case STANDARD:case BALANCED:return flag(1,m);
            case OVERCLOCK:return floating(7,14f);
            case AI:return flag(5,1);
            default:throw new IllegalArgumentException("Unsupported mode");
        }
    }
    public static byte[] target(float c){
        if(!Float.isFinite(c)||c< -25||c>25)throw new IllegalArgumentException("Target outside observed UI range");
        return floating(6,c);
    }
    public static final class Status {
        public final float cold,hot,input,output,watts,amps,target,voltageSet;
        public final boolean power,light,ai;
        public final int mode,rawMode,rawAi;
        private Status(byte[] b){
            ByteBuffer v=ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN);
            cold=v.getFloat(7);hot=v.getFloat(11);input=v.getFloat(15);output=v.getFloat(19);
            watts=v.getFloat(24);amps=v.getFloat(28);light=b[32]!=0;ai=b[38]==1;target=v.getFloat(39);
            voltageSet=v.getFloat(43);power=b[48]!=0;
            // Official capture: byte 38 toggles on AI entry and stays set through target changes.
            rawMode=b[23]&255;rawAi=b[38]&255;int raw=rawMode;
            mode=ai?AI:raw==3&&voltageSet>=13.5f&&output>=13f?OVERCLOCK:raw>=1&&raw<=3?raw:0;
        }
        public static Status parse(byte[] b){
            if(b==null||b.length!=62||!valid(b)||b[1]!=1||(b[2]&255)!=255||(b[3]&255)!=255)return null;
            Status s=new Status(b);
            for(float f:new float[]{s.cold,s.hot,s.input,s.output,s.watts,s.amps,s.target,s.voltageSet})if(!Float.isFinite(f))return null;
            if(s.cold< -100||s.cold>150||s.hot< -100||s.hot>200||s.input<0||s.input>60||s.watts<0||s.watts>200)return null;
            return s;
        }
    }
    /** Reassemble notifications, including a fragmented config record. */
    public static final class Decoder{
        private byte[] pending=new byte[0];
        public void clear(){pending=new byte[0];}
        public void feed(byte[] data,java.util.function.Consumer<Status> sink){
            if(data==null||data.length==0)return;
            if(pending.length+data.length>4096)clear();
            byte[] merged=Arrays.copyOf(pending,pending.length+data.length);System.arraycopy(data,0,merged,pending.length,data.length);
            int i=0;
            while(i<merged.length){
                if((merged[i]&255)!=0xaa){i++;continue;}
                if(merged.length-i<6)break;
                int n=(merged[i+4]&255)|((merged[i+5]&255)<<8); if(n>2048){i++;continue;}
                if(merged.length-i<n+9)break;
                byte[] frame=Arrays.copyOfRange(merged,i,i+n+9);
                if(!valid(frame)){i++;continue;}
                Status s=Status.parse(frame);if(s!=null)sink.accept(s);i+=n+9;
            }
            pending=Arrays.copyOfRange(merged,i,merged.length);
        }
    }
}
