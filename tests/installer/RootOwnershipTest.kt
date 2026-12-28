import com.kynos88.rog.AioOwnership
import com.kynos88.rog.RootOwnership

fun check(name: String, actual: Any?, expected: Any?) {
    if (actual == expected) println("PASS $name") else { println("FAIL $name expected=$expected got=$actual"); kotlin.system.exitProcess(1) }
}

fun main() {
    check("timeout_is_unknown", RootOwnership.decide(null, ""), AioOwnership.UNKNOWN)
    check("nonzero_exit_absent_token_is_unknown", RootOwnership.decide(1, "NO_MODULE"), AioOwnership.UNKNOWN)
    check("nonzero_exit_owned_token_is_unknown", RootOwnership.decide(1, "MODULE_OWNED"), AioOwnership.UNKNOWN)
    check("owned", RootOwnership.decide(0, "MODULE_OWNED\n"), AioOwnership.OWNED)
    check("absent", RootOwnership.decide(0, "NO_MODULE\n"), AioOwnership.ABSENT)
    check("empty_output_unknown", RootOwnership.decide(0, ""), AioOwnership.UNKNOWN)
    check("unknown_text_unknown", RootOwnership.decide(0, "permission denied"), AioOwnership.UNKNOWN)
    check("unknown_modules_dir_unknown", RootOwnership.decide(0, "UNKNOWN_NO_MODULES_DIR"), AioOwnership.UNKNOWN)
    check("su_warning_blocks", RootOwnership.decide(0, "su: warning\nNO_MODULE"), AioOwnership.UNKNOWN)
    check("two_tokens_blocks", RootOwnership.decide(0, "MODULE_OWNED\nNO_MODULE"), AioOwnership.UNKNOWN)
    check("probe_is_read_only", RootOwnership.PROBE_COMMAND.contains(">") || RootOwnership.PROBE_COMMAND.contains("rm "), false)
    println("ALL PASS")
}
