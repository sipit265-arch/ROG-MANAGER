package com.kynos88.rog

fun main() {
    data class Case(val hardware: Long?, val scaling: Long?, val max: Long?, val expected: Long?)
    val cases = listOf(
        Case(1_785_000L, 1_036_800L, 1_036_800L, 1_036_800L), // scaling snapshot is primary even at cap
        Case(1_200_000L, 900_000L, 1_036_800L, 900_000L), // scaling snapshot beats hardware fallback
        Case(null, 1_036_800L, 1_036_800L, 1_036_800L), // scaling clock may equal active cap
        Case(null, 825_600L, null, 825_600L),                  // policy current without a max node
        Case(null, null, 1_036_800L, null),                    // unreadable nodes stay unavailable
        Case(0L, 0L, 0L, null),                                // zero is invalid
        Case(825_600L, null, 1_036_800L, 825_600L)             // hardware fallback when scaling unavailable
    )
    var pass = 0
    var fail = 0
    cases.forEachIndexed { index, c ->
        val actual = CpuFrequencySelection.actualKhz(c.hardware, c.scaling, c.max)
        if (actual == c.expected) { println("PASS cpu_frequency_case_${index + 1}"); pass++ }
        else { println("FAIL cpu_frequency_case_${index + 1}: expected=${c.expected} actual=$actual"); fail++ }
    }
    println("CPU FREQUENCY SELECTION: PASS=$pass FAIL=$fail")
    check(fail == 0)
}
