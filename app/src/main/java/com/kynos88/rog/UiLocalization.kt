package com.kynos88.rog

import android.content.Context

/** Normalizes legacy Indonesian backend responses before they reach the English-only UI. */
object UiLocalization {
    private val exact = mapOf(
        "Ringkasan baterai" to "Battery overview",
        "Menunggu data sistem…" to "Waiting for system telemetry…",
        "Pengurasan aktif: 2.00%/h · Pengurasan saat diam: 0.50%/h" to "Active drain: 2.00%/h · Idle drain: 0.50%/h",
        "Layar menyala: 1j (50%)" to "Screen on: 1h (50%)",
        "Tidur nyenyak: 30m (25%)" to "Deep sleep: 30m (25%)",
        "Tidak mengisi daya · Batas pengisian aktif" to "Not charging · Charge limit active",
        "Terjaga: 10m (10%)" to "Awake: 10m (10%)",
        "INFORMASI PERANGKAT" to "DEVICE INFORMATION",
        "Status: menunggu data backend" to "Status: waiting for backend data",
        "Arus tersimpan: 6000 mA" to "Stored current: 6000 mA",
        "Sesi discharge terakhir: 320 mAh" to "Last discharge session: 320 mAh"
    )

    fun toEnglish(context: Context, value: String): String {
        var out = exact[value] ?: value
        out = out.replace(Regex("(?i)Kapasitas diset (\\d+) mAh"), "Capacity set to \$1 mAh")
            .replace(Regex("(?i)Charge Limit aktif: berhenti (\\d+)%, lanjut (\\d+)%"), "Charge Limit active: stops at \$1%, resumes at \$2%")
            .replace(Regex("(?i)Target FCC (\\d+) mA diterapkan dan dibaca ulang; arus aktual tetap mengikuti kemampuan hardware/kernel"), "FCC target of \$1 mA applied and read back. Actual charging current still depends on hardware and kernel capabilities.")
            .replace(Regex("(?i)Charge limit: lanjut pada (\\d+)%"), "Charge limit: resume at \$1%")
            .replace(Regex("(?i)tidak ada alasan aktif"), "no active hold reasons")
            .replace(Regex("(?i)Mode Seimbang"), "Balanced Mode")
            .replace(Regex("(?i)Mode (?:Gaming|Performance)"), "Performance Mode")
            .replace(Regex("(?i)Mode Battery"), "Battery Mode")
            .replace(Regex("(?i)\\b(\\d+)j\\b"), "\$1h")
            .replace(Regex("(?i)(\\d+)% ke (\\d+)%"), "\$1% to \$2%")
        return out
    }
}
