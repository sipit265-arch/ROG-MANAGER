import android.content.Context
import com.kynos88.rog.UiLocalization
fun main() {
    val cases = listOf(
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
        "Sesi discharge terakhir: 320 mAh" to "Last discharge session: 320 mAh",
        "72% ke 31% | 2,100 mAh" to "72% to 31% | 2,100 mAh",
        "Show battery percentage in notification" to "Show battery percentage in notification",
        "Reset statistics when plugged in" to "Reset statistics when plugged in",
        "Input current limit is enabled" to "Input current limit is enabled",
        "Output current is limited by the kernel" to "Output current is limited by the kernel",
        "Fastcharging is ON" to "Fastcharging is ON",
        "Fastcharging is OFF" to "Fastcharging is OFF",
        "Kapasitas diset 6000 mAh" to "Capacity set to 6000 mAh",
        "Charge Limit aktif: berhenti 89%, lanjut 70%" to "Charge Limit active: stops at 89%, resumes at 70%",
        "Target FCC 3000 mA diterapkan dan dibaca ulang; arus aktual tetap mengikuti kemampuan hardware/kernel" to "FCC target of 3000 mA applied and read back. Actual charging current still depends on hardware and kernel capabilities."
    )
    var fail = 0
    for ((input, expected) in cases) {
        val actual = UiLocalization.toEnglish(Context(), input)
        val ok = actual == expected
        println("${if (ok) "PASS" else "FAIL"}: $input => $actual")
        if (!ok) fail++
    }
    if (fail > 0) error("$fail localization cases failed")
}
