package dittotrace.simulation

import dittotrace.testkit.kicadText
import kotlin.test.Test
import kotlin.test.assertEquals

/** The devices of KiCad's test libraries, with every parameter the libraries set. */
class DeviceLibraryTest {
    @Test
    fun readsEveryParameterOfBipolarTransistors() = checkTransistors(
        "bjts",
        ModelType.NPN_VBIC to
            """
                rcx rci vo gamm hrcf rbx rbi re rs rbp is_ nf nr fc cbeo cje pe me aje cbco cjc qco cjep pc mc ajc cjcp ps ms
                ajs ibei wbe nei iben nen ibci nci ibcn ncn avc1 avc2 isp wsp nfp ibeip ibenp ibcip ncip ibcnp ncnp vef ver
                ikf ikr ikp tf qtf xtf vtf itf tr td kfn afn bfn xre xrb xrbi xrc xrci xrs xvo ea eaie eaic eais eane eanc
                eans xis xii xin tnf tavc rth cth vrt art ccso qbm nkf xikf xrcx xrbx xrbp isrr xisr dear eap vbbe nbbe ibbe
                tvbbe1 tvbbe2 tnbbe ebbe dtemp_ vers vref vbe_max vbc_max vce_max
                """,
        ModelType.PNP_VBIC to
            """
                rcx rci vo gamm hrcf rbx rbi re rs rbp is_ nf nr fc cbeo cje pe me aje cbco cjc qco cjep pc mc ajc cjcp ps ms
                ajs ibei wbe nei iben nen ibci nci ibcn ncn avc1 avc2 isp wsp nfp ibeip ibenp ibcip ncip ibcnp ncnp vef ver
                ikf ikr ikp tf qtf xtf vtf itf tr td kfn afn bfn xre xrb xrbi xrc xrci xrs xvo ea eaie eaic eais eane eanc
                eans xis xii xin tnf tavc rth cth vrt art ccso qbm nkf xikf xrcx xrbx xrbp isrr xisr dear eap vbbe nbbe ibbe
                tvbbe1 tvbbe2 tnbbe ebbe dtemp_ vers vref vbe_max vbc_max vce_max
                """,
        ModelType.NPN_GUMMELPOON to
            """
                is_ nf ise ne bf ikf vaf nr isc nc br ikr var rb irb rbm re rc xtb eg xti cje vje mje tf xtf vtf itf ptf cjc
                vjc mjc xcjc tr cjs vjs mjs fc
                """,
        ModelType.PNP_GUMMELPOON to
            """
                is_ nf ise ne bf ikf vaf nr isc nc br ikr var rb irb rbm re rc xtb eg xti cje vje mje tf xtf vtf itf ptf cjc
                vjc mjc xcjc tr cjs vjs mjs fc
                """,
        ModelType.NPN_HICUM2 to
            """
                c10 qp0 ich hf0 hfe hfc hjei ahjei rhjei hjci ibeis mbei ireis mrei ibeps mbep ireps mrep mcf tbhrec ibcis
                mbci ibcxs mbcx ibets abet tunode favl qavl kavl alfav alqav alkav rbi0 rbx fgeo fdqr0 fcrbi fqi re rcx itss
                msf iscs msc tsf rsu csu cjei0 vdei zei ajei cjep0 vdep zep ajep cjci0 vdci zci vptci cjcx0 vdcx zcx vptcx
                fbcpar fbepar cjs0 vds zs vpts cscp0 vdsp zsp vptsp t0 dt0h tbvl tef0 gtfe thcs ahc fthc rci0 vlim vces vpt
                aick delck tr vcbar icbar acbar cbepar cbcpar alqf alit flnqs kf af cfbe flcono kfre afre latb latl vgb alt0
                kt0 zetaci alvs alces zetarbi zetarbx zetarcx zetare zetacx vge vgc vgs f1vg f2vg zetact zetabet alb dvgbe
                zetahjei zetavgbe flsh rth zetarth alrth cth flcomp vbe_max vbc_max vce_max
                """,
        ModelType.PNP_HICUM2 to
            """
                c10 qp0 ich hf0 hfe hfc hjei ahjei rhjei hjci ibeis mbei ireis mrei ibeps mbep ireps mrep mcf tbhrec ibcis
                mbci ibcxs mbcx ibets abet tunode favl qavl kavl alfav alqav alkav rbi0 rbx fgeo fdqr0 fcrbi fqi re rcx itss
                msf iscs msc tsf rsu csu cjei0 vdei zei ajei cjep0 vdep zep ajep cjci0 vdci zci vptci cjcx0 vdcx zcx vptcx
                fbcpar fbepar cjs0 vds zs vpts cscp0 vdsp zsp vptsp t0 dt0h tbvl tef0 gtfe thcs ahc fthc rci0 vlim vces vpt
                aick delck tr vcbar icbar acbar cbepar cbcpar alqf alit flnqs kf af cfbe flcono kfre afre latb latl vgb alt0
                kt0 zetaci alvs alces zetarbi zetarbx zetarcx zetare zetacx vge vgc vgs f1vg f2vg zetact zetabet alb dvgbe
                zetahjei zetavgbe flsh rth zetarth alrth cth flcomp vbe_max vbc_max vce_max
                """,
        ModelType.NPN_GUMMELPOON to
            """
                is_ nf ise ne bf ikf vaf nr isc nc
                """,
        ModelType.NPN_GUMMELPOON to
            """
                is_ nf ise ne bf ikf vaf nr isc nc
                """,
    )

    @Test
    fun readsEveryParameterOfFieldEffectTransistors() = checkTransistors(
        "fets",
        ModelType.NJFET_SHICHMANHODGES to
            """
                vt0 beta lambda rd rs cgs cgd pb is_ fc
                """,
        ModelType.PJFET_SHICHMANHODGES to
            """
                vt0 beta lambda rd rs cgs cgd pb is_ fc
                """,
        ModelType.NJFET_PARKERSKELLERN to
            """
                vbi af beta cds cgd cgs delta hfeta mvst mxi
                """,
        ModelType.PJFET_PARKERSKELLERN to
            """
                vbi af beta cds cgd cgs delta hfeta mvst mxi
                """,
        ModelType.NMES_STATZ to
            """
                vt0 alpha beta lambda b rd rs cgs cgd_ pb
                """,
        ModelType.PMES_STATZ to
            """
                vt0 alpha beta lambda b rd rs cgs cgd_ pb
                """,
        ModelType.NMES_YTTERDAL to
            """
                vto lambda lambdahf beta vs rd rs rg ri rf
                """,
        ModelType.PMES_YTTERDAL to
            """
                vto lambda lambdahf beta vs rd rs rg ri rf
                """,
        ModelType.NMES_HFET1 to
            """
                vt0 lambda rd rs rg rdi rsi rgs rgd eta
                """,
        ModelType.PMES_HFET1 to
            """
                vt0 lambda rd rs rg rdi rsi rgs rgd eta
                """,
        ModelType.NMES_HFET2 to
            """
                vs ggr js del delta deltad di epsi eta eta1
                """,
        ModelType.PMES_HFET2 to
            """
                vs ggr js del delta deltad di epsi eta eta1
                """,
        ModelType.NMOS_VDMOS to
            """
                vto kp phi lambda theta rd_ rs_ rg tnom kf af rq vq mtriode tcvth mu texp0 texp1 trd1 trd2 trg1 trg2 trs1 trs2
                trb1 trb2 subshift ksubthres tksubthres1 tksubthres2 bv ibv nbv rds rb n tt eg xti is_ vj cjo m_ fc cgdmin
                cgdmax a cgs_ rthjc rthca cthj vgs_max vgd_max vds_max vgsr_max vgdr_max pd_max id_max idr_max te_max rth_ext
                derating
                """,
        ModelType.PMOS_VDMOS to
            """
                vto kp phi lambda theta rd_ rs_ rg tnom kf af rq vq mtriode tcvth mu texp0 texp1 trd1 trd2 trg1 trg2 trs1 trs2
                trb1 trb2 subshift ksubthres tksubthres1 tksubthres2 bv ibv nbv rds rb n tt eg xti is_ vj cjo m_ fc cgdmin
                cgdmax a cgs_ rthjc rthca cthj vgs_max vgd_max vds_max vgsr_max vgdr_max pd_max id_max idr_max te_max rth_ext
                derating
                """,
        ModelType.NMOS_MOS1 to
            """
                vto kp gamma phi lambda rd_ rs_ cbd_ cbs_ is_
                """,
        ModelType.PMOS_MOS1 to
            """
                vto kp gamma phi lambda rd_ rs_ cbd_ cbs_ is_
                """,
        ModelType.NMOS_MOS2 to
            """
                vto kp gamma phi lambda rd_ rs_ cbd_ cbs_ is_
                """,
        ModelType.PMOS_MOS2 to
            """
                vto kp gamma phi lambda rd_ rs_ cbd_ cbs_ is_
                """,
        ModelType.NMOS_MOS3 to
            """
                vto theta gamma phi eta rd_ rs_ cbd_ cbs_ is_
                """,
        ModelType.PMOS_MOS3 to
            """
                vto theta gamma phi eta rd_ rs_ cbd_ cbs_ is_
                """,
        ModelType.NMOS_BSIM1 to
            """
                vfb lvfb wvfb phi lphi wphi k1 lk1 wk1 k2
                """,
        ModelType.PMOS_BSIM1 to
            """
                vfb lvfb wvfb phi lphi wphi k1 lk1 wk1 k2
                """,
        ModelType.NMOS_BSIM2 to
            """
                bib lbib wbib vghigh lvghigh wvghigh waib bi0 lbi0 wbi0
                """,
        ModelType.PMOS_BSIM2 to
            """
                bib lbib wbib vghigh lvghigh wvghigh waib bi0 lbi0 wbi0
                """,
        ModelType.NMOS_MOS6 to
            """
                vto nvth gamma phi lambda rd_ rs_ cbd_ cbs_ is_
                """,
        ModelType.PMOS_MOS6 to
            """
                vto nvth gamma phi lambda rd_ rs_ cbd_ cbs_ is_
                """,
        ModelType.NMOS_BSIM3 to
            """
                tox toxm cdsc cdscb cdscd cit nfactor xj vsat at
                """,
        ModelType.PMOS_BSIM3 to
            """
                tox toxm cdsc cdscb cdscd cit nfactor xj vsat at
                """,
        ModelType.NMOS_MOS9 to
            """
                vto theta gamma phi eta rd_ rs_ cbd_ cbs_ is_
                """,
        ModelType.PMOS_MOS9 to
            """
                vto theta gamma phi eta rd_ rs_ cbd_ cbs_ is_
                """,
        ModelType.NMOS_B4SOI to
            """
                tox toxp toxm dtoxcv cdsc cdscb cdscd cit nfactor vsat
                """,
        ModelType.PMOS_B4SOI to
            """
                tox toxp toxm dtoxcv cdsc cdscb cdscd cit nfactor vsat
                """,
        ModelType.NMOS_BSIM4 to
            """
                rbps0 rbpsl rbpsw rbpsnf rbpd0 rbpdl rbpdw rbpdnf rbpbx0 rbpbxl
                """,
        ModelType.PMOS_BSIM4 to
            """
                rbps0 rbpsl rbpsw rbpsnf rbpd0 rbpdl rbpdw rbpdnf rbpbx0 rbpbxl
                """,
        ModelType.NMOS_B3SOIFD to
            """
                tox cdsc cdscb cdscd cit nfactor vsat at a0 ags
                """,
        ModelType.PMOS_B3SOIFD to
            """
                tox cdsc cdscb cdscd cit nfactor vsat at a0 ags
                """,
        ModelType.NMOS_B3SOIDD to
            """
                tox cdsc cdscb cdscd cit nfactor vsat at a0 ags
                """,
        ModelType.PMOS_B3SOIDD to
            """
                tox cdsc cdscb cdscd cit nfactor vsat at a0 ags
                """,
        ModelType.NMOS_B3SOIPD to
            """
                tox cdsc cdscb cdscd cit nfactor vsat at a0 ags
                """,
        ModelType.PMOS_B3SOIPD to
            """
                tox cdsc cdscb cdscd cit nfactor vsat at a0 ags
                """,
        ModelType.NMOS_HISIM2 to
            """
                depmue0 depmue0l depmue0lp depmue1 depmue1l depmue1lp depmueback0 depmueback0l depmueback0lp depmueback1
                """,
        ModelType.PMOS_HISIM2 to
            """
                depmue0 depmue0l depmue0lp depmue1 depmue1l depmue1lp depmueback0 depmueback0l depmueback0lp depmueback1
                """,
        ModelType.NMOS_HISIMHV1 to
            """
                prd prd22 prd23 prd24 prdict1 prdov13 prdslp1 prdvb prdvd prdvg11
                """,
        ModelType.PMOS_HISIMHV1 to
            """
                prd prd22 prd23 prd24 prdict1 prdov13 prdslp1 prdvb prdvd prdvg11
                """,
        ModelType.NMOS_HISIMHV2 to
            """
                pjs0d pjs0swd pnjd pcisbkd pvdiffjd pjs0s pjs0sws prs prth0 pvover
                """,
        ModelType.PMOS_HISIMHV2 to
            """
                pjs0d pjs0swd pnjd pcisbkd pvdiffjd pjs0s pjs0sws prs prth0 pvover
                """,
    )

    @Test
    fun readsDiodes() {
        val library = testLibrary("diodes")
        val expected =
            """
            1N4148 bv=100 cjo=4p ibv=100u is=4n m_=0.33 n=2 rs=0.5 tt=10n vj=0.8
            D1 is=1.23n n=1.23 rs=.7890 ikf=12.34m xti=3 eg=1.23 cjo=0.9p m_=.56 vj=.78 fc=.9 isr=12.34n nr=2.345 bv=100
               ibv=100u tt=12.34n
            D2_Usual bv=1.1u cjo=2.2m ibv=3.3 is=4.4k m_=5.5M n=6.6G
            D3_Usual bv=1.1u cjo=2.2m ibv=3.3 is=4.4k m_=5.5M n=6.6G
            D4 is=0.1p rs=2 cjo=3p tt=45n bv=678 ibv=0.1p
            D5_Empty
            D6_Empty
            D7_Empty
            D8_Empty
            D9_Empty
            D10_Usual bv=1.1u cjo=2.2m ibv=3.3 is=4.4k m_=5.5M n=6.6G
            D11_Usual bv=1.1u cjo=2.2m ibv=3.3 is=4.4k m_=5.5M n=6.6G
            D12_Usual bv=1.1u cjo=2.2m ibv=3.3 is=4.4k m_=5.5M n=6.6G
            D13_Usual bv=1.1u cjo=2.2m ibv=3.3 is=4.4k m_=5.5M n=6.6G
            D14_Usual bv=1.1u cjo=2.2m ibv=3.3 is=4.4k m_=5.5M n=6.6G
            D15_Usual bv=1.1u cjo=2.2m ibv=3.3 is=4.4k m_=5.5M n=6.6G
            D16_Usual bv=1.1u cjo=2.2m ibv=3.3 is=4.4k m_=5.5M n=6.6G
            D17_Usual bv=1.1u cjo=2.2m ibv=3.3 is=4.4k m_=5.5M n=6.6G
            D<>/?:\|[]!@#$%^&-_18 n=-1.1 m_=2.2 is=-3.3m ibv=44k cjo=55u bv=6.6M
            D19_Usual bv=1.1u cjo=2.2m ibv=3.3 is=4.4k m_=5.5M n=6.6G
            D20_Usual bv=1.1u cjo=2.2m ibv=3.3 is=4.4k m_=5.5M n=6.6G
            D21_Usual bv=1.1u cjo=2.2m ibv=3.3 is=4.4k m_=5.5M n=6.6G
            D22 is=11.1n n=2.2 rs=33.3m ikf=99.9 xti=3 eg=1.1
            D23 is=11.1n n=2.2 rs=33.3m ikf=111.1 xti=3 eg=2.2 m_=.3
            D24 is=11.1n n=1.1 rs=33.3m ikf=99.9 xti=3 eg=1.1
            D25 is=0M jsw=1000.01M tnom=2000.02M rs=3000.03M trs=4000.04M trs2=5000.05M n=6000.06M ns=7000.07M tt=8000.08M
               ttt1=9000.09M ttt2=0M cjo=1000.01M vj=2000.02M m_=3000.03M tm1=4000.04M tm2=5000.05M cjp=6000.06M php=7000.07M
               mjsw=8000.08M ikf=9000.09M ikr=0M nbv=1000.01M area_=2000.02M pj_=3000.03M tlev=4 tlevc=5 eg=6000.06M
               xti=7000.07M cta=8000.08M ctp=9000.09M tpb=0M tphp=1000.01M jtun=2000.02M jtunsw=3000.03M ntun=4000.04M
               xtitun=5000.05M keg=6000.06M kf=7000.07M af=8000.08M fc=9000.09M fcs=0M bv=1000.01M ibv=2000.02M tcv=3000.03M
               cond=4000.04M isr=5000.05M nr=6000.06M fv_max=7000.07M bv_max=8000.08M id_max=9000.09M te_max=0M
               pd_max=1000.01M rth0=2000.02M cth0=3000.03M lm_=4000.04M lp_=5000.05M wm_=6000.06M wp_=7000.07M xom=8000.08M
               xoi=9000.09M xm=0M xp=1000.01M
            """.trimIndent().replace("\n   ", " ").lines()
        assertEquals(expected.map { it.substringBefore(' ') }, library.names)
        for (line in expected) {
            val words = line.split(' ')
            val model = library.find(words[0]) ?: error("no ${words[0]}")
            assertEquals(ModelType.D, model.type, words[0])
            val values = words.drop(1).map { it.substringBefore('=') }.map { "$it=${model.value(it)}" }
            assertEquals(words.drop(1), values, words[0])
            if (words.size == 1) assertEquals("", model.parameterText(), words[0])
        }
    }

    private fun testLibrary(name: String): SpiceLibrary {
        val file = LibraryFile(name, kicadText("qa/data/eeschema/spice_netlists/libraries/$name.lib.spice"))
        return SpiceLibrary.read(file) { _, _ -> null }
    }

    /** The libraries set the parameters of each model, in the order given here, to 0M, 1000.01M and so on to 9000.09M. */
    private fun checkTransistors(library: String, vararg expected: Pair<ModelType, String>) {
        val models = testLibrary(library)
        assertEquals(expected.size, models.names.size)
        for ((i, model) in expected.withIndex()) {
            val (type, text) = model
            val name = models.names[i]
            val spiceName = if (type.family == DeviceFamily.VDMOS) type.device.word + "_VD" else type.model + "_" + type.word
            assertEquals("_${i}_$spiceName", name)
            val found = models.find(name) ?: error("no $name")
            assertEquals(type, found.type, name)
            text.trim().split(Regex("\\s+")).forEachIndexed { place, parameter ->
                val digit = place % 10
                val value = found.value(parameter)
                val info = found.parameters[found.parameters.indexOf(parameter)]
                val wanted =
                    when {
                        digit == 0 -> if (value == "0M") "0M" else "0"
                        info.kind == ParameterKind.WHOLE -> "$digit"
                        info.group == ParameterGroup.FLAGS -> ""
                        else -> "${digit}000.0${digit}M"
                    }
                assertEquals(wanted, value, "$name $parameter")
            }
        }
    }
}
