package com.kynos88.rog

/**
 * Validasi bersama untuk perubahan charge_counter selama Discharging.
 *
 * Batas 8 A adalah batas penyaring lonjakan, bukan estimasi arus aktual.
 */
internal object BatteryCounterPolicy {
    private const val MAX_DISCHARGE_CURRENT_UA = 8_000_000L
    private const val MS_PER_HOUR = 3_600_000L

    fun isPlausibleDischargeDelta(
        deltaUah: Long,
        elapsedMs: Long
    ): Boolean {
        if (elapsedMs !in 1L..30_000L || deltaUah < 0L) {
            return false
        }

        // Pembulatan ke atas agar kuantisasi integer tidak menolak
        // delta yang tepat berada pada batas arus.
        val maxDeltaUah =
            (MAX_DISCHARGE_CURRENT_UA * elapsedMs + MS_PER_HOUR - 1L) /
                MS_PER_HOUR

        return deltaUah <= maxDeltaUah
    }
}
