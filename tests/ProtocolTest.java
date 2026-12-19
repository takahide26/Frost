import com.takahide26.frost.Protocol;
import java.util.HexFormat;
public class ProtocolTest{
 static byte[] h(String s){return HexFormat.of().parseHex(s.replace(" ",""));}
 static void eq(byte[] actual,String expected){if(!java.util.Arrays.equals(actual,h(expected)))throw new AssertionError(HexFormat.of().formatHex(actual)+" != "+expected);}
 static void close(float a,float b){if(Math.abs(a-b)>.02)throw new AssertionError(a+" != "+b);}
 public static void main(String[] args){
 for(int m=1;m<=4;m++)if(Protocol.presetVoltage(m)!=new int[]{5,9,12,14}[m-1])throw new AssertionError("preset voltage");
 eq(Protocol.poll(),"aa 01 ff ff 00 00 19 e4 bb");
 eq(Protocol.config(),"aa 02 ff ff 00 00 5d e4 bb");
 eq(Protocol.mode(1),"aa 02 01 00 01 00 01 ac 39 bb");
 eq(Protocol.mode(2),"aa 02 01 00 01 00 02 ec 38 bb");
 eq(Protocol.mode(3),"aa 02 01 00 01 00 03 2d f8 bb");
 eq(Protocol.mode(4),"aa 02 07 00 04 00 00 00 60 41 bb c2 bb");
 eq(Protocol.mode(5),"aa 02 05 00 01 00 01 5d f9 bb");
 eq(Protocol.target(-25),"aa 02 06 00 04 00 00 00 c8 c1 04 6e bb");
 eq(Protocol.target(25),"aa 02 06 00 04 00 00 00 c8 41 05 ce bb");
 eq(Protocol.lighting(false),"aa 02 02 00 01 00 00 29 f9 bb");
 eq(Protocol.lighting(true),"aa 02 02 00 01 00 01 e8 39 bb");
 eq(Protocol.power(false),"aa 02 0a 00 01 00 00 c8 38 bb");
 eq(Protocol.power(true),"aa 02 0a 00 01 00 01 09 f8 bb");
 byte[] b=h("aa 01 ff ff 35 00 01 60 b4 12 41 00 00 08 42 59 ad 9e 41 99 44 cb 40 01 2d 51 25 41 2e cb c5 3f 01 00 00 00 00 00 00 00 00 c8 c1 00 00 60 41 ff 01 03 00 00 80 0e 45 00 e0 76 45 89 48 bb");
 Protocol.Status s=Protocol.Status.parse(b);
 close(s.cold,9.17f);close(s.hot,34);close(s.input,19.83f);close(s.output,6.35f);close(s.watts,10.33f);close(s.amps,1.55f);close(s.target,-25);close(s.voltageSet,14);
 if(!s.power||!s.light||s.mode!=1)throw new AssertionError("flags");
 // Real FFE4 status records from official app: entering AI, regulating, changing target, exiting AI.
 byte[] beforeAI=h("aa 01 ff ff 35 00 01 40 a6 d2 c1 00 00 e8 41 5d a2 9b 41 2a ed 5d 41 03 90 dc 46 42 97 ec 59 40 01 00 00 00 00 00 00 00 00 c8 c1 00 00 60 41 ff 01 03 00 00 80 0e 45 00 e0 76 45 a1 5b bb");
 byte[] enterAI=h("aa 01 ff ff 35 00 01 68 cd af c1 00 00 00 42 0c 4f 9f 41 21 8e 74 40 03 25 14 b5 3f 43 13 b4 3e 01 00 00 00 00 00 01 00 00 c8 c1 00 00 60 41 ff 01 03 01 00 80 0e 45 00 e0 76 45 cf 48 bb");
 byte[] regulatingAI=h("aa 01 ff ff 35 00 01 40 2a 71 c1 00 00 f8 41 cc ee 9e 41 66 6e b5 40 03 04 30 cf 40 d1 dc 8a 3f 01 00 00 00 00 00 01 00 00 c8 c1 00 00 60 41 ff 01 03 00 00 80 0e 45 00 e0 76 45 c9 9e bb");
 byte[] targetAI=h("aa 01 ff ff 35 00 01 e0 41 87 c1 00 00 04 42 2e ba 9e 41 ba 3c de 40 03 db 72 1a 41 68 04 a9 3f 01 00 00 00 00 00 01 00 00 40 40 00 00 60 41 ff 01 03 00 00 80 0e 45 00 e0 76 45 9c 70 bb");
 byte[] exitAI=h("aa 01 ff ff 35 00 01 00 88 ce be 00 00 04 42 77 21 9e 41 c4 be 08 41 01 ca 10 97 41 34 62 06 40 01 00 00 00 00 00 00 00 00 c8 c1 00 00 60 41 ff 01 03 00 00 80 0e 45 00 e0 76 45 c4 f5 bb");
 Protocol.Status start=Protocol.Status.parse(beforeAI),entered=Protocol.Status.parse(enterAI),regulating=Protocol.Status.parse(regulatingAI),changed=Protocol.Status.parse(targetAI),exited=Protocol.Status.parse(exitAI);
 if(start.ai||start.mode!=Protocol.OVERCLOCK||exited.ai||exited.mode!=Protocol.ECO)throw new AssertionError("AI exit/entry boundaries");
 for(Protocol.Status sample:new Protocol.Status[]{entered,regulating,changed})if(!sample.ai||sample.rawAi!=1||sample.mode!=Protocol.AI||sample.rawMode!=3||!sample.power)throw new AssertionError("AI mode must override raw preset");
 close(entered.target,-25);close(changed.target,3);close(changed.output,6.94f);close(changed.watts,9.65f);
 eq(Protocol.target(3),"aa 02 06 00 04 00 00 00 40 40 a2 0e bb");
 int[] count={0};Protocol.Decoder d=new Protocol.Decoder(); d.feed(java.util.Arrays.copyOfRange(b,0,20),x->count[0]++);d.feed(java.util.Arrays.copyOfRange(b,20,b.length),x->count[0]++);
 if(count[0]!=1)throw new AssertionError("fragment");
 b[10]^=1;if(Protocol.Status.parse(b)!=null)throw new AssertionError("CRC rejection");
 System.out.println("PASS: captured commands, actual AI entry/regulation/target/exit frames, telemetry, fragmentation and CRC rejection");
 }
}
