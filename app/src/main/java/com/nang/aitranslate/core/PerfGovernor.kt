package com.nang.aitranslate.core

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Runtime governor.
 *
 * It keeps the *static* device tier but degrades it dynamically when the phone is
 * hot, the battery is low, or the user is in battery-saver mode. This is what keeps
 * the app from being the reason a phone lags or drains.
 */
class PerfGovernor(context: Context) {

    private val app = context.applicationContext
    private val base: DeviceProfile = DeviceProfile.detect(app)
    private val power = app.getSystemService(Context.POWER_SERVICE) as PowerManager

    private val _profile = MutableStateFlow(base)
    val profile: StateFlow<DeviceProfile> = _profile.asStateFlow()

    /** user override: null = automatic */
    private var override: PerfTier? = null

    private var batteryPct: Int = 100
    private var charging: Boolean = true
    private var thermalStatus: Int = PowerManager.THERMAL_STATUS_NONE

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context?, i: Intent?) {
            when (i?.action) {
                Intent.ACTION_BATTERY_CHANGED -> {
                    val level = i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
                    val scale = i.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
                    if (level >= 0 && scale > 0) batteryPct = level * 100 / scale
                    val st = i.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
                    charging = st == BatteryManager.BATTERY_STATUS_CHARGING ||
                        st == BatteryManager.BATTERY_STATUS_FULL
                    recompute()
                }
            }
        }
    }

    private val thermalListener = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        PowerManager.OnThermalStatusChangedListener { status ->
            thermalStatus = status
            recompute()
        }
    } else null

    fun start() {
        app.registerReceiver(receiver, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val tl = thermalListener
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && tl != null) {
            power.addThermalStatusListener(app.mainExecutor, tl)
        }
        recompute()
    }

    fun stop() {
        runCatching { app.unregisterReceiver(receiver) }
        val tl = thermalListener
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && tl != null) {
            runCatching { power.removeThermalStatusListener(tl) }
        }
    }

    fun setOverride(tier: PerfTier?) {
        override = tier
        recompute()
    }

    val currentOverride: PerfTier? get() = override

    private fun recompute() {
        val effective: PerfTier = override ?: run {
            val throttled = thermalStatus >= PowerManager.THERMAL_STATUS_MODERATE
            val saver = power.isPowerSaveMode
            val lowBattery = batteryPct <= 15 && !charging
            when {
                throttled || (lowBattery && saver) -> PerfTier.LOW
                lowBattery || saver -> if (base.tier == PerfTier.HIGH) PerfTier.MID else PerfTier.LOW
                else -> base.tier
            }
        }
        _profile.value = if (effective == base.tier) base else
            DeviceProfile.forTier(effective, base.totalRamMb, base.cores, base.sdk, base.lowRamDevice)
    }

    val baseProfile: DeviceProfile get() = base
    val batteryLevel: Int get() = batteryPct
    val isCharging: Boolean get() = charging
    val isThermallyThrottled: Boolean
        get() = thermalStatus >= PowerManager.THERMAL_STATUS_MODERATE
}
