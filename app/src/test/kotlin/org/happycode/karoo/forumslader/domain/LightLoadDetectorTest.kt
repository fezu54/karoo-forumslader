package org.happycode.karoo.forumslader.domain

import io.kotest.core.spec.style.ShouldSpec
import io.kotest.matchers.shouldBe
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

class LightLoadDetectorTest : ShouldSpec({

    fun createMetrics(
        batteryVoltage: Float = 12.0f,
        batteryCurrent: Float = 0.0f,
        consumerCurrent: Float = 0.0f,
        dynamoPowerWatts: Float = 0.0f
    ) = ForumsladerMetrics(
        power = ForumsladerMetrics.Power(
            batteryVoltage = batteryVoltage,
            batteryCurrent = batteryCurrent,
            consumerCurrent = consumerCurrent,
            batteryLevelPercentage = 80,
            chargeState = ChargeState.STANDBY,
            dynamoPowerWatts = dynamoPowerWatts,
            statusMask = 0
        ),
        dynamics = ForumsladerMetrics.Dynamics(
            frequency = 0f,
            speedMetersPerSecond = 0f,
            generatorGear = 0
        ),
        environment = ForumsladerMetrics.Environment(
            temperatureCelsius = 20f,
            altitudeMeters = 0f
        ),
        energy = ForumsladerMetrics.Energy(tripWattHours = 0.0, tourWattHours = 0.0),
        distance = ForumsladerMetrics.Distance(
            tripMeters = 0.0,
            dayMeters = 0.0,
            tourMeters = 0.0,
            odometerMeters = 0.0
        )
    )

    should("stay idle when charging Karoo over USB alone at standstill") {
        // given
        val detector = LightLoadDetector()
        val karooUsbStandstill = createMetrics(
            batteryVoltage = 11.65f,
            batteryCurrent = -0.71f,
            consumerCurrent = 0.685f,
            dynamoPowerWatts = 0.0f
        )

        // when & then
        detector.onMetrics(karooUsbStandstill, currentTime = Duration.ZERO) shouldBe LightLoadAction.NONE
        detector.onMetrics(karooUsbStandstill, currentTime = 3.seconds) shouldBe LightLoadAction.NONE
        detector.onMetrics(karooUsbStandstill, currentTime = 10.seconds) shouldBe LightLoadAction.NONE
        detector.state shouldBe LightLoadState.IDLE
    }

    should("stay idle when charging Karoo over USB alone while riding with active dynamo power") {
        // given
        val detector = LightLoadDetector()
        val karooUsbRiding = createMetrics(
            batteryVoltage = 12.4f,
            batteryCurrent = 0.20f,
            consumerCurrent = 0.65f,
            dynamoPowerWatts = 10.5f
        )

        // when & then
        detector.onMetrics(karooUsbRiding, currentTime = Duration.ZERO) shouldBe LightLoadAction.NONE
        detector.onMetrics(karooUsbRiding, currentTime = 5.seconds) shouldBe LightLoadAction.NONE
        detector.state shouldBe LightLoadState.IDLE
    }

    should("stay idle when headlight alone is active without USB load") {
        // given
        val detector = LightLoadDetector()
        val headlightOnly = createMetrics(
            batteryVoltage = 11.65f,
            batteryCurrent = -0.788f,
            consumerCurrent = 0.76f
        )

        // when & then
        detector.onMetrics(headlightOnly, currentTime = Duration.ZERO) shouldBe LightLoadAction.NONE
        detector.onMetrics(headlightOnly, currentTime = 5.seconds) shouldBe LightLoadAction.NONE
        detector.state shouldBe LightLoadState.IDLE
    }

    should("start silent verification and confirm light when combined load sustains and headlight remains after USB cutoff") {
        // given
        val detector = LightLoadDetector()
        val combinedLoad = createMetrics(batteryVoltage = 11.2f, batteryCurrent = -1.57f, consumerCurrent = 1.52f)
        val headlightRemaining = createMetrics(batteryVoltage = 11.65f, batteryCurrent = -0.78f, consumerCurrent = 0.75f)

        // when & then: sustained combined load >= 12W for 3s triggers silent verification
        detector.onMetrics(combinedLoad, currentTime = Duration.ZERO) shouldBe LightLoadAction.NONE
        detector.state shouldBe LightLoadState.SUSPECTED
        detector.onMetrics(combinedLoad, currentTime = 2.seconds) shouldBe LightLoadAction.NONE
        detector.state shouldBe LightLoadState.SUSPECTED
        detector.onMetrics(combinedLoad, currentTime = 3.seconds) shouldBe LightLoadAction.START_VERIFICATION
        detector.state shouldBe LightLoadState.VERIFYING

        // during 3s verification window, stays VERIFYING without action
        detector.onMetrics(headlightRemaining, currentTime = 4.seconds) shouldBe LightLoadAction.NONE
        detector.state shouldBe LightLoadState.VERIFYING
        detector.onMetrics(headlightRemaining, currentTime = 5.seconds) shouldBe LightLoadAction.NONE
        detector.state shouldBe LightLoadState.VERIFYING

        // after 3s verification with ~8.7W (>= 4W) remaining -> confirms light detected
        detector.onMetrics(headlightRemaining, currentTime = 6.seconds) shouldBe LightLoadAction.CONFIRM_LIGHT_DETECTED
        detector.state shouldBe LightLoadState.DETECTED
    }

    should("clear detection and restore USB only after headlight stays off for clear debounce duration") {
        // given
        val detector = LightLoadDetector()
        val combinedLoad = createMetrics(batteryVoltage = 11.2f, consumerCurrent = 1.52f)
        val headlightOnly = createMetrics(batteryVoltage = 11.65f, consumerCurrent = 0.75f)
        val noLoad = createMetrics(batteryVoltage = 12.0f, consumerCurrent = 0.0f)

        detector.onMetrics(combinedLoad, currentTime = Duration.ZERO)
        detector.onMetrics(combinedLoad, currentTime = 3.seconds)
        detector.onMetrics(headlightOnly, currentTime = 6.seconds) shouldBe LightLoadAction.CONFIRM_LIGHT_DETECTED

        // when: brief 2s dip to 0W recovers back to headlight load
        detector.onMetrics(noLoad, currentTime = 7.seconds) shouldBe LightLoadAction.NONE
        detector.onMetrics(noLoad, currentTime = 8.seconds) shouldBe LightLoadAction.NONE
        detector.onMetrics(headlightOnly, currentTime = 9.seconds) shouldBe LightLoadAction.NONE
        detector.state shouldBe LightLoadState.DETECTED

        // and when: headlight stays off (< 2W) for 3 seconds (10s -> 13s)
        detector.onMetrics(noLoad, currentTime = 10.seconds) shouldBe LightLoadAction.NONE
        detector.onMetrics(noLoad, currentTime = 12.seconds) shouldBe LightLoadAction.NONE
        val clearedAction = detector.onMetrics(noLoad, currentTime = 13.seconds)

        // then
        clearedAction shouldBe LightLoadAction.LIGHT_CLEARED
        detector.state shouldBe LightLoadState.IDLE
    }

    should("recover silently without alerts and suppress re-probing when high-draw USB device has no headlight") {
        // given: 15W fast-charging phone on USB with no headlight
        val detector = LightLoadDetector()
        val phoneOnly = createMetrics(batteryVoltage = 12.0f, consumerCurrent = 1.25f)
        val noLoad = createMetrics(batteryVoltage = 12.0f, consumerCurrent = 0.0f)
        val phonePlusHeadlight = createMetrics(batteryVoltage = 12.0f, consumerCurrent = 2.0f)
        val headlightRemaining = createMetrics(batteryVoltage = 11.65f, consumerCurrent = 0.75f)

        // when: 15W triggers verification at 3s, then drops to 0W after USB cutoff
        detector.onMetrics(phoneOnly, currentTime = Duration.ZERO) shouldBe LightLoadAction.NONE
        detector.onMetrics(phoneOnly, currentTime = 3.seconds) shouldBe LightLoadAction.START_VERIFICATION
        val cancelAction = detector.onMetrics(noLoad, currentTime = 6.seconds)

        // then: cancels silently and suppresses re-probing at 15W (< 19W)
        cancelAction shouldBe LightLoadAction.CANCEL_VERIFICATION
        detector.state shouldBe LightLoadState.IDLE

        detector.onMetrics(phoneOnly, currentTime = 7.seconds) shouldBe LightLoadAction.NONE
        detector.onMetrics(phoneOnly, currentTime = 12.seconds) shouldBe LightLoadAction.NONE
        detector.state shouldBe LightLoadState.IDLE

        // when: headlight turns on in addition to 15W phone (24W >= 19W)
        detector.onMetrics(phonePlusHeadlight, currentTime = 13.seconds) shouldBe LightLoadAction.NONE
        detector.state shouldBe LightLoadState.SUSPECTED
        detector.onMetrics(phonePlusHeadlight, currentTime = 16.seconds) shouldBe LightLoadAction.START_VERIFICATION
        detector.onMetrics(headlightRemaining, currentTime = 19.seconds) shouldBe LightLoadAction.CONFIRM_LIGHT_DETECTED
        detector.state shouldBe LightLoadState.DETECTED
    }

    should("reset false-alarm suppression threshold once USB device is unplugged") {
        // given: 15W false alarm raises suppression threshold to 19W
        val detector = LightLoadDetector()
        val phoneOnly = createMetrics(batteryVoltage = 12.0f, consumerCurrent = 1.25f)
        val noLoad = createMetrics(batteryVoltage = 12.0f, consumerCurrent = 0.0f)
        val newLoad = createMetrics(batteryVoltage = 12.0f, consumerCurrent = 1.17f) // ~14W

        detector.onMetrics(phoneOnly, currentTime = Duration.ZERO)
        detector.onMetrics(phoneOnly, currentTime = 3.seconds) shouldBe LightLoadAction.START_VERIFICATION
        detector.onMetrics(noLoad, currentTime = 6.seconds) shouldBe LightLoadAction.CANCEL_VERIFICATION
        detector.onMetrics(phoneOnly, currentTime = 7.seconds) shouldBe LightLoadAction.NONE

        // when: USB device is unplugged (< 2W sustained for 3s: 8s -> 11s)
        detector.onMetrics(noLoad, currentTime = 8.seconds) shouldBe LightLoadAction.NONE
        detector.onMetrics(noLoad, currentTime = 11.seconds) shouldBe LightLoadAction.NONE

        // then: default 12W trigger threshold is restored so 14W triggers verification again
        detector.onMetrics(newLoad, currentTime = 12.seconds) shouldBe LightLoadAction.NONE
        detector.state shouldBe LightLoadState.SUSPECTED
        detector.onMetrics(newLoad, currentTime = 15.seconds) shouldBe LightLoadAction.START_VERIFICATION
        detector.state shouldBe LightLoadState.VERIFYING
    }

    should("ignore transient consumer power spikes shorter than debounce duration") {
        // given
        val detector = LightLoadDetector()
        val baseline = createMetrics(batteryVoltage = 12.0f, consumerCurrent = 0.5f) // 6W
        val spike = createMetrics(batteryVoltage = 12.0f, consumerCurrent = 1.4f) // 16.8W

        // when
        detector.onMetrics(baseline, currentTime = Duration.ZERO) shouldBe LightLoadAction.NONE
        detector.onMetrics(spike, currentTime = 1.seconds) shouldBe LightLoadAction.NONE
        detector.onMetrics(spike, currentTime = 3.seconds) shouldBe LightLoadAction.NONE
        val recovered = detector.onMetrics(baseline, currentTime = 3.5.seconds)

        // then
        recovered shouldBe LightLoadAction.NONE
        detector.onMetrics(baseline, currentTime = 6.seconds) shouldBe LightLoadAction.NONE
        detector.state shouldBe LightLoadState.IDLE
    }

    should("handle zero voltage and non-positive consumer current safely") {
        // given
        val detector = LightLoadDetector()
        val zeroVolt = createMetrics(batteryVoltage = 0.0f, consumerCurrent = 1.5f)
        val negativeCurrent = createMetrics(batteryVoltage = 12.0f, consumerCurrent = -0.5f)

        // when & then
        detector.calculateConsumerPowerWatts(zeroVolt) shouldBe 0.0f
        detector.calculateConsumerPowerWatts(negativeCurrent) shouldBe 0.0f
        detector.onMetrics(zeroVolt, currentTime = 1.seconds) shouldBe LightLoadAction.NONE
        detector.onMetrics(negativeCurrent, currentTime = 2.seconds) shouldBe LightLoadAction.NONE
        detector.state shouldBe LightLoadState.IDLE
    }

    should("return cancel verification when auto-disable is turned off during active verification and none otherwise") {
        // given
        val detector = LightLoadDetector()
        val combinedLoad = createMetrics(batteryVoltage = 11.2f, consumerCurrent = 1.52f)
        val headlightOnly = createMetrics(batteryVoltage = 11.65f, consumerCurrent = 0.75f)

        // IDLE -> NONE
        detector.onAutoDisableDisabled() shouldBe LightLoadAction.NONE
        detector.state shouldBe LightLoadState.IDLE

        // VERIFYING -> CANCEL_VERIFICATION
        detector.onMetrics(combinedLoad, currentTime = Duration.ZERO)
        detector.onMetrics(combinedLoad, currentTime = 3.seconds) shouldBe LightLoadAction.START_VERIFICATION
        detector.onAutoDisableDisabled() shouldBe LightLoadAction.CANCEL_VERIFICATION
        detector.state shouldBe LightLoadState.IDLE

        // DETECTED -> NONE
        detector.onMetrics(combinedLoad, currentTime = 10.seconds)
        detector.onMetrics(combinedLoad, currentTime = 13.seconds)
        detector.onMetrics(headlightOnly, currentTime = 16.seconds) shouldBe LightLoadAction.CONFIRM_LIGHT_DETECTED
        detector.onAutoDisableDisabled() shouldBe LightLoadAction.NONE
        detector.state shouldBe LightLoadState.IDLE
    }

    should("reset state and suppression threshold when reset is called") {
        // given: raised suppression threshold + active DETECTED state
        val detector = LightLoadDetector()
        val phoneOnly = createMetrics(batteryVoltage = 12.0f, consumerCurrent = 1.25f)
        val noLoad = createMetrics(batteryVoltage = 12.0f, consumerCurrent = 0.0f)
        val combinedLoad = createMetrics(batteryVoltage = 12.0f, consumerCurrent = 2.0f)
        val moderateCombined = createMetrics(batteryVoltage = 12.0f, consumerCurrent = 1.17f) // 14W

        detector.onMetrics(phoneOnly, currentTime = Duration.ZERO)
        detector.onMetrics(phoneOnly, currentTime = 3.seconds)
        detector.onMetrics(noLoad, currentTime = 6.seconds) shouldBe LightLoadAction.CANCEL_VERIFICATION
        detector.onMetrics(combinedLoad, currentTime = 7.seconds)
        detector.onMetrics(combinedLoad, currentTime = 10.seconds) shouldBe LightLoadAction.START_VERIFICATION

        // when
        detector.reset()

        // then
        detector.state shouldBe LightLoadState.IDLE
        detector.onMetrics(moderateCombined, currentTime = 11.seconds) shouldBe LightLoadAction.NONE
        detector.state shouldBe LightLoadState.SUSPECTED
    }
})
