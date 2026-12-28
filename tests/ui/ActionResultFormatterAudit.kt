import com.kynos88.rog.ActionResultFormatter
var pass = 0; var fail = 0
fun eq(name: String, exp: Any?, got: Any?) { if (exp == got) { pass++; println("PASS $name") } else { fail++; println("FAIL $name expected=[$exp] got=[$got]") } }
fun main() {
    val label = { p: String -> if (p == "com.google.android.youtube") "YouTube" else p }
    eq("block", "YouTube network access blocked.", ActionResultFormatter.netAction("net_block", "OK|blocked|10394|com.google.android.youtube\n__ROG_NET_RC=0", label))
    eq("block glued rc", "YouTube network access blocked.", ActionResultFormatter.netAction("net_block", "OK|blocked|10394|com.google.android.youtube__ROG_NET_RC=0", label))
    eq("unblock", "YouTube network access restored.", ActionResultFormatter.netAction("net_unblock", "OK|unblocked|10394|com.google.android.youtube", label))
    eq("net unknown output", null, ActionResultFormatter.netAction("net_block", "garbage", label))
    eq("fc on", "FastCharging enabled successfully.", ActionResultFormatter.fastChargeOn("OK|FastCharging ON · state=APPLIED · backend=/sys/class/power_supply/battery/constant_charge_current_max · ROM restrictions overridden"))
    eq("fc armed", true, ActionResultFormatter.fastChargeOn("OK|FastCharging ON · state=ARMED · x")!!.startsWith("FastCharging enabled."))
    eq("fc waiting for charger", "FastCharging enabled. It will be applied when a charger is connected.", ActionResultFormatter.fastChargeOn("OK|FastCharging ON · state=ARMED · waiting for a charger; the FCC policy is applied once one is connected"))
    eq("fc off ignored", null, ActionResultFormatter.fastChargeOn("OK|FastCharging OFF"))
    val s = ActionResultFormatter.sanitize("OK|Done · state=APPLIED · backend=/sys/x · real text\n__ROG_NET_RC=0")
    eq("sanitize keeps human text", "Done · real text", s)
    eq("sanitize no leak", false, Regex("state=|backend=|/sys/|ROG_NET_RC").containsMatchIn(ActionResultFormatter.sanitize("ERR|gate failed (/sys/class/power_supply/x) state=FAILED")))
    println("RESULT PASS=$pass FAIL=$fail"); if (fail > 0) kotlin.system.exitProcess(1)
}
