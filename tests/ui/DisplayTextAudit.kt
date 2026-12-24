import com.kynos88.rog.DisplayText
var pass = 0; var fail = 0
fun eq(n: String, e: Any?, g: Any?) { if (e == g) { pass++; println("PASS $n") } else { fail++; println("FAIL $n expected=[$e] got=[$g]") } }
fun main() {
    val pv = "Linux version 4.14.356-gabc123 (nobody@build) (Android (8508608, based on r450784e) clang version 14.0.7 (https://android.googlesource.com/toolchain/llvm-project 4c603efb0cca074e9238af8b4106c30add4418f6), GNU ld (binutils) 2.27) #12 SMP PREEMPT Sat Dec 12 10:00:00 UTC 2026"
    eq("kernel from /proc/version", "4.14.356-gabc123 · #12", DisplayText.kernelSummary(pv))
    eq("kernel prefers uname release", "4.14.356-gabc123 · #12", DisplayText.kernelSummary(pv, "4.14.356-gabc123"))
    eq("kernel summary hides url", false, DisplayText.kernelSummary(pv)!!.contains("github") || DisplayText.kernelSummary(pv)!!.contains("http"))
    eq("kernel null", null, DisplayText.kernelSummary(null))
    val gl = "Qualcomm, Adreno (TM) 618, OpenGL ES 3.2 V@0502.0 (GIT@a1b2c3d, I4f5e6a7, 1610000000) (Date:01/01/21)"
    eq("gpu summary", "Adreno (TM) 618 · OpenGL ES 3.2 · V@0502.0", DisplayText.gpuDriverSummary(gl))
    eq("gpu summary short", true, DisplayText.gpuDriverSummary(gl)!!.length < 50)
    eq("gpu null", null, DisplayText.gpuDriverSummary(""))
    println("RESULT PASS=$pass FAIL=$fail"); if (fail > 0) kotlin.system.exitProcess(1)
}
