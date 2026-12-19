package com.takahide26.frost;

public final class SessionStatsTest {
    private static void eq(double actual,double expected){
        if(Math.abs(actual-expected)>0.00001 || !Double.isFinite(actual))throw new AssertionError(actual+" != "+expected);
    }
    public static void main(String[] args){
        SessionStats s=new SessionStats();if(s.hasData()||!Double.isNaN(s.averageWatts()))throw new AssertionError("empty");
        s.record(1000,true,2,30,20);s.record(5000,true,-8,33,40);
        eq(s.activeMillis(),4000);eq(s.lowestCold(),-8);eq(s.peakHot(),33);eq(s.averageWatts(),30);eq(s.energyWh(),120000/3600000.0);
        s.record(5000,true,-99,99,100);eq(s.lowestCold(),-8);
        s.record(6000,false,-12,50,0);
        s.record(9000,true,-10,35,10);s.record(11000,true,-11,32,10);
        eq(s.activeMillis(),6000);eq(s.lowestCold(),-11);eq(s.peakHot(),35);eq(s.averageWatts(),140000/6000.0);
        s.pause();s.record(30000,true,-15,34,10);eq(s.activeMillis(),6000);
        s.record(50000,true,-16,36,20);eq(s.activeMillis(),6000);eq(s.lowestCold(),-16);eq(s.peakHot(),36);
        s.record(52000,true,-16,36,20);eq(s.activeMillis(),8000);eq(s.energyWh(),180000/3600000.0);
        s.reset();if(s.hasData())throw new AssertionError("reset");eq(s.activeMillis(),0);eq(s.energyWh(),0);
        s.record(53000,true,0,25,5);eq(s.activeMillis(),0);eq(s.averageWatts(),5);eq(s.lowestCold(),0);
        System.out.println("PASS: session min/max, weighted power, Wh, gap/power-off handling, reset");
    }
}
