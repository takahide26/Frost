package com.takahide26.frost;

/** Independent telemetry-confirmed overlay commands; no optimistic hardware state. */
final class OverlayPending {
    static final int POWER=1,LIGHT=2,MODE=3;
    private static final long TIMEOUT=8000, MESSAGE_TIME=3000;
    private int power=-1,light=-1,mode=0;
    private long pUntil,lUntil,mUntil,errorUntil;
    private String error="";
    void clear(){power=light=-1;mode=0;pUntil=lUntil=mUntil=errorUntil=0;error="";}
    boolean busy(int kind){return kind==POWER?power>=0:kind==LIGHT?light>=0:mode!=0;}
    boolean any(){return busy(POWER)||busy(LIGHT)||busy(MODE);}
    int mode(){return mode;}
    void begin(int kind,int expected,long now){
        if(kind==POWER){power=expected;pUntil=now+TIMEOUT;}
        else if(kind==LIGHT){light=expected;lUntil=now+TIMEOUT;}
        else if(kind==MODE){mode=expected;mUntil=now+TIMEOUT;}
        error="";errorUntil=0;
    }
    void observe(boolean powerOn,boolean lightOn,int actualMode,long now){
        if(power>=0&&power==(powerOn?1:0)){power=-1;pUntil=0;}
        if(light>=0&&light==(lightOn?1:0)){light=-1;lUntil=0;}
        if(mode!=0&&(!powerOn||actualMode==mode)){mode=0;mUntil=0;}
        expire(now);
    }
    void expire(long now){
        if(power>=0&&now>=pUntil){power=-1;pUntil=0;fail("Power not confirmed",now);}
        if(light>=0&&now>=lUntil){light=-1;lUntil=0;fail("Lighting not confirmed",now);}
        if(mode!=0&&now>=mUntil){mode=0;mUntil=0;fail("Profile not confirmed",now);}
    }
    void fail(String message,long now){error=message;errorUntil=now+MESSAGE_TIME;}
    String error(long now){return now<errorUntil?error:"";}
}
