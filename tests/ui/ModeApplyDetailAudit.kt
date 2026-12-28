import com.kynos88.rog.*
var pass = 0; var fail = 0
fun eq(n: String, e: Any?, g: Any?) { if (e == g) { pass++; println("PASS $n") } else { fail++; println("FAIL $n expected=[$e] got=[$g]") } }
fun main() {
    val ok = ModeApplyDetail.parse("OK|applied|adaptive|battery", "ENGINE|x OK|applied|adaptive|battery")
    eq("full success only on explicit applied", ModeApplyKind.APPLIED, ok.kind)
    val partial = ModeApplyDetail.parse("OK|applied_partial|adaptive|battery|cpu=2/3|gpu=skipped",
        "LIMITED|CPU|policy7|apply-failed;restoring-policy-snapshot ROLLBACK|gpu-only|battery STATUS|LIMITED|cpu=2/3|failed_policies=1|gpu=skipped OK|applied_partial|adaptive|battery|cpu=2/3|gpu=skipped")
    eq("partial kind", ModeApplyKind.PARTIAL, partial.kind)
    eq("partial lists failed policy", true, partial.text().contains("policy7"))
    eq("partial shows cpu count", true, partial.text().contains("CPU 2/3"))
    eq("partial shows gpu rollback", true, partial.text().contains("GPU changes rolled back"))
    val failed = ModeApplyDetail.parse("ERR|adaptive_preset_failed|gaming|cpu=0/3|gpu=skipped", "LIMITED|CPU|policy0|x ROLLBACK|complete|gaming ERR|adaptive_preset_failed|gaming|cpu=0/3|gpu=skipped")
    eq("failed kind", ModeApplyKind.FAILED, failed.kind)
    eq("failed shows rollback", true, failed.text().contains("Rollback complete"))
    val rbfail = ModeApplyDetail.parse("ERR|adaptive_preset_failed|gaming|cpu=1/3|gpu=skipped", "ROLLBACK|failed|gaming")
    eq("rollback failure surfaced", true, rbfail.text().contains("Rollback FAILED"))
    eq("blank", ModeApplyKind.NONE, ModeApplyDetail.parse("", "").kind)
    eq("applying", ModeApplyKind.APPLYING, ModeApplyDetail.parse("OK|applied|x", "", true).kind)
    eq("unknown", ModeApplyKind.UNCONFIRMED, ModeApplyDetail.parse("weird", "").kind)
    println("RESULT PASS=$pass FAIL=$fail"); if (fail > 0) kotlin.system.exitProcess(1)
}
