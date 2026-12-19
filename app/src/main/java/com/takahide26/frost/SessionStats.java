package com.takahide26.frost;

/** Active cooling statistics, based only on valid powered-on telemetry. */
final class SessionStats {
    private static final long MAX_GAP_MS=9000;
    private long lastAt=-1, activeMs;
    private float lastPower, lowestCold, peakHot;
    private double wattMillis;
    private boolean hasData;

    void record(long at, boolean powered, float cold, float hot, float watts) {
        if(!powered || at<0 || !Float.isFinite(cold) || !Float.isFinite(hot)
                || !Float.isFinite(watts) || watts<0) { pause(); return; }
        if(lastAt>=0 && at<=lastAt) return;
        if(!hasData) { lowestCold=cold; peakHot=hot; hasData=true; }
        else { lowestCold=Math.min(lowestCold,cold); peakHot=Math.max(peakHot,hot); }
        if(lastAt>=0) {
            long dt=at-lastAt;
            if(dt<=MAX_GAP_MS) {
                activeMs+=dt;
                wattMillis+=((double)lastPower+watts)*.5*dt;
            }
        }
        lastAt=at;
        lastPower=watts;
    }

    /** Preserve totals, but never integrate across power-off/disconnect/missing samples. */
    void pause(){lastAt=-1;}
    void reset(){pause();activeMs=0;wattMillis=0;lastPower=0;lowestCold=0;peakHot=0;hasData=false;}
    boolean hasData(){return hasData;}
    long activeMillis(){return activeMs;}
    float lowestCold(){return lowestCold;}
    float peakHot(){return peakHot;}
    double averageWatts(){return activeMs>0?wattMillis/activeMs:hasData?lastPower:Double.NaN;}
    double energyWh(){return wattMillis/3600000.0;}
}
