package com.takahide26.frost;
public final class OverlayPendingTest {
    static void check(boolean b){if(!b)throw new AssertionError("overlay command confirmation");}
    public static void main(String[] args){
        OverlayPending p=new OverlayPending();
        p.begin(OverlayPending.POWER,0,100);
        p.observe(true,true,1,200);check(p.busy(OverlayPending.POWER));
        p.observe(false,true,1,300);check(!p.any());
        p.begin(OverlayPending.LIGHT,0,400);
        p.observe(false,false,1,500);check(!p.any());
        p.begin(OverlayPending.POWER,1,600);p.begin(OverlayPending.LIGHT,1,610);
        p.observe(true,false,1,700);check(!p.busy(OverlayPending.POWER)&&p.busy(OverlayPending.LIGHT));
        p.observe(true,true,1,800);check(!p.any());
        p.begin(OverlayPending.MODE,4,900);p.observe(true,true,3,1000);check(p.any());p.observe(true,true,4,1100);check(!p.any());
        p.begin(OverlayPending.MODE,2,1200);p.observe(false,true,4,1300);check(!p.any());
        p.begin(OverlayPending.LIGHT,0,1400);p.expire(9401);check(!p.any()&&!p.error(9401).isEmpty());check(p.error(12402).isEmpty());
        p.begin(OverlayPending.POWER,1,13000);p.clear();check(!p.any());
        System.out.println("Overlay pending regression PASS");
    }
}
