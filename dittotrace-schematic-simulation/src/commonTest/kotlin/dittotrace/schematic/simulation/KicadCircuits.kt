package dittotrace.schematic.simulation

/** What KiCad writes for its test schematics, without the first line and the last, and with libraries by their names alone. */
internal val KICAD_CIRCUITS: Map<String, String> = mapOf(
    "spice_netlists/rectifier/rectifier" to """
        |.include "diode.lib"
        |.tran 1u 10m
        |V1 /in GND DC 0 SIN( 0 5 1k )
        |C1 /out GND 10u
        |D1 /in /out DIODE1
        |R1 /out GND 10k
    """,
    "spice_netlists/opamp/opamp" to """
        |.include "uopamp.lib.spice"
        |.tran 10u 10m
        |VIN1 /in GND DC 0 SIN( 0 500m 1k )
        |R2 Net-_U1--_ /out 10k
        |V2 Net-_U1-V+_ GND DC 5
        |XU1 /in Net-_U1--_ Net-_U1-V+_ Net-_U1-V-_ /out uopamp_lvl2
        |V3 GND Net-_U1-V-_ DC 5
        |R1 GND Net-_U1--_ 10k
    """,
    "spice_netlists/npn_ce_amp/npn_ce_amp" to """
        |.include "npn.lib.spice"
        |.tran 1u 1m
        |C1 /in Net-_Q1-B_ 10u
        |Q1 /out Net-_Q1-B_ Net-_Q1-E_ unconnected-_Q1-Substrat-Pad4_ NPN
        |C2 Net-_Q1-E_ Net-_C2-Pad2_ 10u
        |R3 Net-_R1-Pad1_ /out 100
        |V2 /in GND DC 0 SIN( 0 10m 10k )
        |R4 Net-_Q1-E_ Net-_C2-Pad2_ 100
        |R1 Net-_R1-Pad1_ Net-_Q1-B_ 1k
        |R5 Net-_C2-Pad2_ GND 1
        |R2 Net-_Q1-B_ GND 1k
        |V1 Net-_R1-Pad1_ GND DC 9
    """,
    "spice_netlists/rlc/rlc" to """
        |.tran 1u 10m
        |Cs1 Net-_Cs1-Pad1_ GND 100u
        |Rp1 /Vp GND 1k
        |Lp1 /Vp GND 100u
        |Rs1 /Vs Net-_Ls1-Pad1_ 1m
        |Cp1 /Vp GND 100u
        |I1 /Vp GND PULSE( 0 1 0 0 0 1u 0 1 )
        |V1 /Vs GND PULSE( 0 1 0 0 0 1u 0 1 )
        |Ls1 Net-_Ls1-Pad1_ Net-_Cs1-Pad1_ 100u
    """,
    "spice_netlists/potentiometers/potentiometers" to """
        |.model __RV3 potentiometer( r=1k position=0.1 )
        |.model __RV1 potentiometer( r=1k )
        |.model __RV2 potentiometer( r=1k position=0.3 )
        |.op
        |ARV3 /in /out3 GND __RV3
        |ARV1 /in /out1 GND __RV1
        |V1 /in GND DC 1
        |ARV2 /in /out2 GND __RV2
    """,
    "spice_netlists/tlines/tlines" to """
        |.model __TLINE2 LTRA( r=0 l=1.25m g=0 c=500n len=1 )
        |.model __TLINE1 LTRA( r=0 l=0.00125 g=0 c=5e-07 len=1 )
        |.tran 1u 1m
        |OTLINE2 /rlgc_in GND /rlgc_out GND __TLINE2
        |V1 /z0_in GND PULSE( 0 1 0 1u 1u 50u 100u )
        |R1 /z0_out GND 50
        |OTLINE1 /z0_in GND /z0_out GND __TLINE1
        |R2 /rlgc_out GND 50
        |V2 /rlgc_in GND PULSE( 0 1 0 1u 1u 50u 100u )
    """,
    "spice_netlists/cmos_not/cmos_not" to """
        |.include "cmos_not.lib.spice"
        |.tran 1u 5m
        |VIN1 /in GND DC 2.5 SIN( 2.5 2.5 1k )
        |R1 /out GND 10Meg
        |VPWR1 +5V GND DC 5
        |M1 /out /in +5V +5V pmos l=1u w=1.4u
        |M2 /out /in GND GND nmos l=1u w=1u
    """,
    "spice_netlists/switches/switches" to """
        |.model __K1 SW
        |+           vt=500m
        |+           vh=0
        |+           ron=100m
        |+           roff=1T
        |.tran 1u 10m
        |V1 /inswv GND PULSE( 0 1 1m 1u 1u 1m 0 1 )
        |V2 Net-_K1-Pad5_ GND DC 5
        |R1 /outswv GND 1k
        |SK1 /outswv Net-_K1-Pad5_ /inswv GND __K1
        |V5 /inswi GND PULSE( 0 1 3m 1u 1u 1m 0 1 )
        |R2 /outswi GND R
        |V4 Net-_K2-Pad5_ GND DC 5
    """,
    "spice_netlists/directives/directives" to """
        |.tran 1u 10m
        |.param k=0
        |K12 L1 L2 {k}
        |.control
        |alterparam k=0.9
        |reset
        |.endc
        |.subckt RESISTOR 1 2
        |R 1 2 1k
        |.ends
        |VDC1 /r GND DC 1
        |R2 /out GND 1Meg
        |XR1 /r GND RESISTOR
        |L2 GND /out 10u
        |L1 /in GND 10u
        |V1 /in GND DC 0 SIN( 0 1 1k )
    """,
    "spice_netlists/legacy_pot/legacy_pot" to """
        |.include "pot.lib"
        |.model __RV3 potentiometer( r=1k position=0.1 )
        |.model __RV1 potentiometer( r=1k )
        |.op
        |ARV3 /in /out3 GND __RV3
        |ARV1 /in /out1 GND __RV1
        |V1 /in GND DC 1
        |XRV2 /in /out2 GND pot r=1k k=0.3
    """,
    "spice_netlists/legacy_pspice/legacy_pspice" to """
        |.model Q2N2222 npn (bf=200)
        |.ac dec 100 10 1Meg
        |
        |Q2 Net-_Q2-C_ /VIN Net-_Q2-E_ Q2N2222
        |Q3 /VBASE Net-_Q3-B_ Net-_Q2-E_ Q2N2222
        |R4 +12V Net-_Q2-C_ 1k
        |R5 +12V /VBASE 1k
        |R10 Net-_Q2-E_ 0 470
        |R11 Net-_Q3-B_ 0 10k
        |R6 +12V Net-_Q3-B_ 22k
        |R3 +12V /VIN 22k
        |R9 /VIN 0 10k
        |V1 +12V 0 DC 12
        |C1 /VIN Net-_V2-E1_ 1U
        |V2 Net-_V2-E1_ 0 dc 0 ac 1
        |Q1 VOUT /VBASE Net-_Q1-E_ Q2N2222
        |R8 Net-_Q1-E_ 0 2.2k
        |C2 /VBASE 0 220p
        |C3 Net-_C3-Pad1_ 0 10n
        |L1 Net-_C4-Pad2_ VOUT 100m
        |R1 +12V Net-_C4-Pad2_ 10
        |R2 VOUT Net-_C4-Pad2_ 22k
        |R7 Net-_C3-Pad1_ Net-_L2-Pad1_ 22k
        |L2 Net-_L2-Pad1_ Net-_C3-Pad1_ 100m
        |C4 VOUT Net-_C4-Pad2_ 10n
        |R12 Net-_L2-Pad1_ Net-_Q1-E_ 100
    """,
    "spice_netlists/legacy_rectifier/legacy_rectifier" to """
        |.include "diode.mod"
        |.tran 1u 10m
        |
        |V1 GND /signal_in DC SINE(0 1.5 1k 0 0 0 0)
        |R1 /signal_in Net-_D1-A_ 1k
        |D1 Net-_D1-A_ /rect_out 1N4148
        |C1 /rect_out GND 100n
        |R2 /rect_out GND 100k
    """,
    "spice_netlists/legacy_sallen_key/legacy_sallen_key" to """
        |.include "ad8051.lib"
        |.ac dec 10 1 1Meg
        |
        |V1 Net-_R1-Pad2_ GND DC 0 AC 1
        |XU1 Net-_U1-+_ /lowpass VDD VSS /lowpass AD8051
        |V2 VDD GND DC 10
        |V3 GND VSS DC 10
        |R2 Net-_U1-+_ Net-_C1-Pad2_ 1k
        |R1 Net-_C1-Pad2_ Net-_R1-Pad2_ 1k
        |C1 /lowpass Net-_C1-Pad2_ 100n
        |C2 Net-_U1-+_ GND 100n
    """,
    "spice_netlists/legacy_opamp/legacy_opamp" to """
        |.include "uopamp.lib.spice"
        |.tran 10u 10m
        |V3 GND Net-_U1-V-_ DC 5
        |R2 Net-_U1--_ /out 10k
        |VIN1 /in GND DC 0 SIN( 0 500m 1k )
        |V2 Net-_U1-V+_ GND DC 5
        |R1 GND Net-_U1--_ 10k
        |XU1 /in Net-_U1--_ Net-_U1-V+_ Net-_U1-V-_ /out uopamp_lvl2
    """,
    "spice_netlists/legacy_laser_driver/legacy_laser_driver" to """
        |.include "ad8009.lib"
        |.include "fzt1049a.lib"
        |.include "laser.lib"
        |.tran 10p 150n
        |V1 /in GND PULSE( 0 3 100n 1n 1n 20n 100n )
        |XU1 Net-_U1-+_ Net-_U1--_ VDD VSS Net-_Q1-B_ ad8009
        |V2 VDD GND DC 10
        |V3 GND VSS DC 10
        |C2 /out Net-_Q1-E_ 1p
        |R5 /out Net-_Q1-E_ 2.5
        |R1 Net-_U1--_ GND 220
        |R3 Net-_Q1-E_ Net-_U1--_ 220
        |Q1 VDD Net-_Q1-B_ Net-_Q1-E_ fzt1049a
        |C1 Net-_U1--_ Net-_Q1-E_ 1p
        |D1 /out GND laser
        |R4 /out Net-_U1-+_ 220
        |R2 Net-_U1-+_ /in 160
    """,
    "spice_netlists/multiunit_repeat_opamp/multiunit_repeat_opamp" to """
        |.include "uopamp_single.lib.spice"
        |.subckt kicad_mu_uopamp_5Fsingle_2u_f1f37155f0ebec70 n3 n2 n1 n5 n6 n7 n8 n4
        |X1 n3 n2 n8 n4 n1 uopamp_single
        |X2 n5 n6 n8 n4 n7 uopamp_single
        |.ends
        |.ac oct 10000 500 2k
        |XU1 Net-_U1A-+_ Net-_U1A--_ /out Net-_U1B-+_ Net-_U1A--_ Net-_C2-Pad1_ Net-_U1C-V+_ Net-_U1C-V-_ kicad_mu_uopamp_5Fsingle_2u_f1f37155f0ebec70
        |R1 /in Net-_U1A-+_ 1Meg
        |R6 Net-_U1B-+_ /in 100k
        |V5 GND Net-_U1C-V-_ DC 5
        |R4 /out Net-_U1A--_ 15k
        |V1 /in GND DC 0 AC 1
        |C2 Net-_C2-Pad1_ Net-_U1A--_ 10n
        |V4 Net-_U1C-V+_ GND DC 5
        |R3 Net-_C2-Pad1_ Net-_U1A-+_ 15k
        |C1 /in Net-_U1A-+_ 10n
        |R5 /out Net-_U1B-+_ 100k
        |R2 GND Net-_U1A-+_ 1Meg
    """,
    "issue13591" to """
        |.include "diode.lib"
        |.tran 1us 1ms
        |R2 0 Net-_D1-A_ 10k
        |V1 Net-_R1-Pad1_ 0 dc 0 pulse(0 2 1m 50n 50n 1m 2m)
        |R1 Net-_R1-Pad1_ Net-_D1-A_ 1k
        |D1 Net-_D1-A_ 0 1N456
    """,
    "issue13431" to """
        |.subckt OPAMP INon IInv out Vp Vm g=100k
        |  bGain gain 0 v={g*v(INon, IInv)}
        |  bOut out 0 v={v(gain)> v(Vp) ? v(Vp) : v(gain) < v(Vm) ? v(Vm) : v(gain)}
        |.ends OPAMP
        |
        |
        |.subckt SG3525 1 2 3 4 5 6 7 8 9 10 11 12 13 14 15 16
        |	* Voltage reference
        |	.param Vref = 5.1V
        |	bVref 16 12 v={Vref < v(15, 12) ? Vref : v(15) }
        |
        |	* Error amplifier (opamp)
        |	xOpampError 2 1 9 15 12 OPAMP
        |
        |	* Measure Ct
        |	aCtMeter 5 CtVal ctest
        |	.model ctest cmeter(gain=1.0)
        |
        |	* Measure Rt
        |	vRtMeasI 16 6 0
        |	bRt 12 RtVal v={-Vref/i(vRtMeasI)}
        |
        |	* Triangular wave oscillator
        |	* f = 1/(Ct*0.7*Rt)
        |	bFreq freq 12 v={(1/(v(CtVal)*0.7*v(RtVal))) < 1 ? 1 : 1/(v(CtVal)*0.7*v(RtVal))}
        |	aTriOsc freq carrier trigen
        |	.model trigen triangle(cntl_array = [10 500e3]
        |		+freq_array=[10 500e3] out_low = 0
        |		+out_high = {Vref} duty_cycle = 0.999)
        |
        |	* Carrier debug (send it to OSC output)
        |	Rtie carrier 4 0
        |
        |	* PWM
        |	bOutA 11 12 v={min(v(9), v(8)) > v(carrier)+v(12) ? v(doShutdown,12) < {Vref/2} ? v(13) : v(12) : v(12) }
        |	bOutB 14 12 v={min(v(9), v(8)) < v(carrier)+v(12) ? v(doShutdown,12) < {Vref/2} ? v(13) : v(12) : v(12) }
        |
        |	* Soft Start
        |	.param IssVal = 50u
        |	Iss 12 8 {IssVal}
        |	a1 12 8 vclamp
        |	.model vclamp zener(v_breakdown={Vref} i_breakdown={IssVal})
        |	*.model vclamp sidiode(Vrev={Vref})
        |
        |	* Shutdown
        |	bShutdown doShutdown 12 v={v(10,12) > 0.8 ? {Vref} : v(12) }; Threshold on pin 10 is around 0.8V
        |	sShutdownSwitch 8 12 doShutdown 12 sswitch ON
        |	.model sswitch SW(RON=3k VT={Vref/2})
        |
        |.ends SG3525
        |
        |
        |.tran 10us 20ms uic
        |.option INTERP
        |C1 /vref GND 100n
        |C3 +15V GND 100n
        |V1 +15V GND DC 15
        |C2 /soft_start GND 100n
        |V2 GND -15V DC 15
        |V3 Net-_U1-NI_ GND DC 4.5
        |R1 /rt GND 3.22k
        |C4 /ct GND 150n
        |XU1 /opamp_buff_fb Net-_U1-NI_ unconnected-_U1-SYNC-Pad3_ unconnected-_U1-OSC-Pad4_ /ct /rt /ct /soft_start /opamp_buff_fb GND /pwm_to_driver GND +15V unconnected-_U1-OUTB-Pad14_ +15V /vref SG3525
    """,
    "issue13112" to """
        |.include "BC546.lib"
        |.tran 10u 25m 5m
        |C4 Net-_Q1-E_ GND 10u
        |V1 vdd GND 5
        |R5 vdd Net-_Q1-C_ 2.7k
        |R7 out GND 1Meg
        |C5 Net-_Q1-C_ out 1u
        |Q1 Net-_Q1-C_ Net-_Q1-B_ Net-_Q1-E_ BC546B
        |C2 Net-_C1-Pad2_ Net-_C2-Pad2_ 2.4n
        |R2 Net-_C2-Pad2_ GND 6.8k
        |C1 Net-_Q1-C_ Net-_C1-Pad2_ 2.4n
        |R3 vdd Net-_Q1-B_ 8.5k
        |C3 Net-_C2-Pad2_ Net-_Q1-B_ 2.4n
        |R1 Net-_C1-Pad2_ GND 6.8k
        |R4 Net-_Q1-B_ GND 6.8k
        |R6 Net-_Q1-E_ GND 2.2k
    """,
    "issue13162" to """
        |.tran 100u 50m
        |Rload1 out GND 8
        |R1 in out 390k
        |C2 out in 0.33u
        |Vin1 in GND dc 0 ac 1 sin(0 0.5 100 20m)
    """,
    "issue12505" to """
        |.param AMPLITUDE = 311
        |.tran 10u 50m
        |V1 Net-_R1-Pad2_ 0 DC 0 SIN( 0 {AMPLITUDE} 50 0 0 0 ) AC 1
        |R1 0 Net-_R1-Pad2_ R
    """,
)
