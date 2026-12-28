import com.kynos88.rog.KernelSettingsReader

fun check(name: String, ok: Boolean) { if (ok) println("PASS $name") else { println("FAIL $name"); kotlin.system.exitProcess(1) } }

fun main() {
    val sample = """
@@SEC:I/O SCHEDULER@@
sda scheduler: [mq-deadline] none
sda read_ahead_kb: 128
@@SEC:MEMORY / VM@@
swappiness: 60
@@SEC:CPU GOVERNOR@@
policy0 governor: schedutil
@@SEC:SOUND CONTROL@@
Not exposed by this kernel
@@SEC:KERNEL@@
release: 5.4.0
""".trimIndent()
    val s = KernelSettingsReader.parse(sample)
    check("five_sections_fixed_order", s.map { it.title } == listOf("I/O SCHEDULER", "MEMORY / VM", "CPU GOVERNOR", "SOUND CONTROL", "KERNEL"))
    check("io_lines_kept", s[0].lines.size == 2 && s[0].lines[0].startsWith("sda scheduler"))
    check("sound_not_exposed_shown_honestly", s[3].lines == listOf("Not exposed by this kernel"))
    val empty = KernelSettingsReader.parse("")
    check("empty_output_is_not_zero", empty.all { it.lines == listOf("No readable value on this kernel") })
    check("unknown_section_ignored", KernelSettingsReader.parse("@@SEC:FOO@@\nx: 1").all { it.lines.size == 1 && it.lines[0].startsWith("No readable") })
    check("script_names_match_titles", scriptNamesMatch())
    println("ALL PASS")
}

// Script section names must match SECTION_TITLES exactly, or readings are silently dropped on device.
fun scriptNamesMatch(): Boolean {
    val relative = "app/src/main/java/com/kynos88/rog/KernelSettingsReader.kt"
    val roots = listOf(java.io.File("."), java.io.File("../.."))
    val source = roots.map { java.io.File(it, relative) }.firstOrNull { it.isFile } ?: return false
    val src = source.readText()
    val names = Regex("""^sec "([^"]+)"""", RegexOption.MULTILINE).findAll(src).map { it.groupValues[1] }.toList()
    return names.isNotEmpty() && names.all { it in KernelSettingsReader.SECTION_TITLES } && names.toSet() == KernelSettingsReader.SECTION_TITLES.toSet()
}
