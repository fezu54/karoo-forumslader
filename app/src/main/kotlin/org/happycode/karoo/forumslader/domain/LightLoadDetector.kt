package org.happycode.karoo.forumslader.domain

import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

enum class LightLoadState {
    IDLE,
    SUSPECTED,
    VERIFYING,
    DETECTED
}

enum class LightLoadAction {
    NONE,
    START_VERIFICATION,
    CONFIRM_LIGHT_DETECTED,
    CANCEL_VERIFICATION,
    LIGHT_CLEARED
}

/**
 * Detects an active 12V headlight on shared-bus Forumslader hardware by watching combined
 * consumer power and verifying whether load persists after a silent USB cutoff probe.
 */
class LightLoadDetector(
    private val triggerPowerWatts: Float = DEFAULT_TRIGGER_POWER_WATTS,
    private val confirmPowerWatts: Float = DEFAULT_CONFIRM_POWER_WATTS,
    private val clearPowerWatts: Float = DEFAULT_CLEAR_POWER_WATTS,
    private val suppressionMarginWatts: Float = DEFAULT_SUPPRESSION_MARGIN_WATTS,
    private val debounceDuration: Duration = DEFAULT_DEBOUNCE_DURATION,
    private val verificationDuration: Duration = DEFAULT_VERIFICATION_DURATION,
    private val clearDebounceDuration: Duration = DEFAULT_CLEAR_DEBOUNCE_DURATION
) {
    var state: LightLoadState = LightLoadState.IDLE
        private set

    private var suspectedStartTime: Duration? = null
    private var verificationStartTime: Duration? = null
    private var clearStartTime: Duration? = null
    private var suppressionResetStartTime: Duration? = null
    private var peakSuspectedPowerWatts: Float = 0f
    private var suppressedTriggerPowerWatts: Float? = null

    fun calculateConsumerPowerWatts(metrics: ForumsladerMetrics): Float {
        val voltage = metrics.power.batteryVoltage
        val current = metrics.power.consumerCurrent
        return if (voltage > 0f && current > 0f) voltage * current else 0f
    }

    fun onMetrics(
        metrics: ForumsladerMetrics,
        currentTime: Duration = System.currentTimeMillis().milliseconds
    ): LightLoadAction {
        val powerWatts = calculateConsumerPowerWatts(metrics)
        return when (state) {
            LightLoadState.IDLE -> handleIdle(powerWatts, currentTime)
            LightLoadState.SUSPECTED -> handleSuspected(powerWatts, currentTime)
            LightLoadState.VERIFYING -> handleVerifying(powerWatts, currentTime)
            LightLoadState.DETECTED -> handleDetected(powerWatts, currentTime)
        }
    }

    fun onAutoDisableDisabled(): LightLoadAction {
        val wasVerifying = state == LightLoadState.VERIFYING
        reset()
        return if (wasVerifying) LightLoadAction.CANCEL_VERIFICATION else LightLoadAction.NONE
    }

    fun reset() {
        state = LightLoadState.IDLE
        suspectedStartTime = null
        verificationStartTime = null
        clearStartTime = null
        suppressionResetStartTime = null
        peakSuspectedPowerWatts = 0f
        suppressedTriggerPowerWatts = null
    }

    private fun handleIdle(powerWatts: Float, currentTime: Duration): LightLoadAction {
        updateSuppressionReset(powerWatts, currentTime)
        val effectiveTrigger = suppressedTriggerPowerWatts ?: triggerPowerWatts
        if (powerWatts < effectiveTrigger) return LightLoadAction.NONE

        peakSuspectedPowerWatts = powerWatts
        return if (debounceDuration == Duration.ZERO) {
            state = LightLoadState.VERIFYING
            verificationStartTime = currentTime
            LightLoadAction.START_VERIFICATION
        } else {
            state = LightLoadState.SUSPECTED
            suspectedStartTime = currentTime
            LightLoadAction.NONE
        }
    }

    private fun handleSuspected(powerWatts: Float, currentTime: Duration): LightLoadAction {
        val effectiveTrigger = suppressedTriggerPowerWatts ?: triggerPowerWatts
        if (powerWatts < effectiveTrigger) {
            state = LightLoadState.IDLE
            suspectedStartTime = null
            peakSuspectedPowerWatts = 0f
            return LightLoadAction.NONE
        }

        peakSuspectedPowerWatts = maxOf(peakSuspectedPowerWatts, powerWatts)
        val startedAt = suspectedStartTime ?: currentTime
        if (currentTime - startedAt < debounceDuration) return LightLoadAction.NONE

        state = LightLoadState.VERIFYING
        suspectedStartTime = null
        verificationStartTime = currentTime
        return LightLoadAction.START_VERIFICATION
    }

    private fun handleVerifying(powerWatts: Float, currentTime: Duration): LightLoadAction {
        val startedAt = verificationStartTime ?: currentTime
        if (currentTime - startedAt < verificationDuration) return LightLoadAction.NONE

        verificationStartTime = null
        return if (powerWatts >= confirmPowerWatts) {
            state = LightLoadState.DETECTED
            clearStartTime = null
            peakSuspectedPowerWatts = 0f
            LightLoadAction.CONFIRM_LIGHT_DETECTED
        } else {
            state = LightLoadState.IDLE
            suppressedTriggerPowerWatts = maxOf(triggerPowerWatts, peakSuspectedPowerWatts + suppressionMarginWatts)
            suppressionResetStartTime = null
            peakSuspectedPowerWatts = 0f
            LightLoadAction.CANCEL_VERIFICATION
        }
    }

    private fun handleDetected(powerWatts: Float, currentTime: Duration): LightLoadAction {
        if (powerWatts >= clearPowerWatts) {
            clearStartTime = null
            return LightLoadAction.NONE
        }

        val clearedAt = clearStartTime ?: currentTime.also { clearStartTime = it }
        if (clearDebounceDuration != Duration.ZERO && currentTime - clearedAt < clearDebounceDuration) {
            return LightLoadAction.NONE
        }

        state = LightLoadState.IDLE
        clearStartTime = null
        suppressedTriggerPowerWatts = null
        suppressionResetStartTime = null
        return LightLoadAction.LIGHT_CLEARED
    }

    private fun updateSuppressionReset(powerWatts: Float, currentTime: Duration) {
        if (suppressedTriggerPowerWatts == null) return
        if (powerWatts >= clearPowerWatts) {
            suppressionResetStartTime = null
            return
        }

        val startedAt = suppressionResetStartTime ?: currentTime.also { suppressionResetStartTime = it }
        if (clearDebounceDuration == Duration.ZERO || currentTime - startedAt >= clearDebounceDuration) {
            suppressedTriggerPowerWatts = null
            suppressionResetStartTime = null
        }
    }

    companion object {
        const val DEFAULT_TRIGGER_POWER_WATTS = 12.0f
        const val DEFAULT_CONFIRM_POWER_WATTS = 4.0f
        const val DEFAULT_CLEAR_POWER_WATTS = 2.0f
        const val DEFAULT_SUPPRESSION_MARGIN_WATTS = 4.0f
        val DEFAULT_DEBOUNCE_DURATION = 3.seconds
        val DEFAULT_VERIFICATION_DURATION = 3.seconds
        val DEFAULT_CLEAR_DEBOUNCE_DURATION = 3.seconds
    }
}
