package org.happycode.karoo.forumslader.ui.main

import android.content.Context
import android.net.Uri
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.core.content.edit
import androidx.test.core.app.ApplicationProvider
import io.hammerhead.karooext.models.DataPoint
import io.hammerhead.karooext.models.StreamState
import io.hammerhead.karooext.models.UserProfile
import io.hammerhead.karooext.models.UserProfile.PreferredUnit
import io.kotest.matchers.shouldBe
import io.mockk.mockk
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.happycode.karoo.forumslader.PreferencesConstants.KEY_EMIT_SPEED_SENSOR
import org.happycode.karoo.forumslader.PreferencesConstants.PREFS_NAME
import org.happycode.karoo.forumslader.adapters.ForumsladerDataFieldsAdapter.DataFieldId
import org.happycode.karoo.forumslader.domain.ChargeState
import org.happycode.karoo.forumslader.domain.CommandBus
import org.happycode.karoo.forumslader.domain.ForumsladerCommand
import org.happycode.karoo.forumslader.domain.estimation.BatteryEstimate
import org.happycode.karoo.forumslader.domain.health.BatteryHealthSnapshot
import org.happycode.karoo.forumslader.domain.health.BatteryHealthStatus
import org.happycode.karoo.forumslader.domain.health.BatteryHealthSummary
import org.happycode.karoo.forumslader.model.ForumsladerConfig
import org.happycode.karoo.forumslader.model.ForumsladerVersion
import org.happycode.karoo.forumslader.theme.AppTheme
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Locale

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MainScreenTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private val config by lazy { ForumsladerConfig(ApplicationProvider.getApplicationContext()) }
    private val streamingState = StreamState.Streaming(DataPoint("", emptyMap(), ""))

    private val imperialProfile by lazy { createUserProfile(PreferredUnit.UnitType.IMPERIAL) }
    private val metricProfile by lazy { createUserProfile(PreferredUnit.UnitType.METRIC) }

    @Before
    fun setup() {
        Locale.setDefault(Locale.US)
    }

    private fun createUserProfile(unitType: PreferredUnit.UnitType) = UserProfile(
        weight = 70f,
        preferredUnit = PreferredUnit(
            distance = unitType,
            elevation = unitType,
            temperature = unitType,
            weight = unitType
        ),
        maxHr = 190,
        restingHr = 60,
        heartRateZones = emptyList(),
        ftp = 250,
        powerZones = emptyList()
    )

    private fun showMainScreen(
        connected: Boolean = true,
        configLoaded: Boolean = true,
        sensorState: StreamState = StreamState.Idle,
        metrics: Map<String, Double> = emptyMap(),
        userProfile: UserProfile? = null,
        estimate: BatteryEstimate? = null,
        batteryHealth: BatteryHealthSummary? = null,
        wheelsize: Int = config.wheelsize,
        poles: Int = config.poles,
        versionKey: String = config.version.key,
        lockedMacAddress: String? = config.lockedMacAddress,
        onConfigUpdate: (Int, Int) -> Unit = { _, _ -> },
        onForgetDevice: () -> Unit = {},
        batteryLowThreshold: Int = 20,
        highTempThreshold: Float = 50f,
        onResetDayDistance: () -> Unit = {},
        onResetTourDistance: () -> Unit = {},
        hasMissingStreams: Boolean = false,
        onStartUpdate: (Uri) -> Unit = {},
        onDownloadLatest: () -> Unit = {},
    ) {
        composeTestRule.setContent {
            AppTheme {
                MainScreenContent(
                    connected = connected,
                    configLoaded = configLoaded,
                    sensorState = sensorState,
                    metrics = metrics,
                    userProfile = userProfile,
                    estimate = estimate,
                    batteryHealth = batteryHealth,
                    wheelsize = wheelsize,
                    poles = poles,
                    versionKey = versionKey,
                    lockedMacAddress = lockedMacAddress,
                    onConfigUpdate = onConfigUpdate,
                    onForgetDevice = onForgetDevice,
                    batteryLowThreshold = batteryLowThreshold,
                    highTempThreshold = highTempThreshold,
                    onBatteryLowThresholdChange = {},
                    onHighTempThresholdChange = {},
                    onResetDayDistance = onResetDayDistance,
                    onResetTourDistance = onResetTourDistance,
                    hasMissingStreams = hasMissingStreams,
                    onStartUpdate = onStartUpdate,
                    onDownloadLatest = onDownloadLatest,
                    onSaveToUsb = {},
                    onToggleServer = {},
                    onClearLogs = {}
                )
            }
        }
    }

    private fun swipeToPowerPage() {
        composeTestRule.onRoot().performTouchInput { swipeLeft() }
    }

    private fun swipeToDistancePage() {
        repeat(2) { composeTestRule.onRoot().performTouchInput { swipeLeft() } }
    }

    private fun swipeToBatteryHealthPage() {
        repeat(3) { composeTestRule.onRoot().performTouchInput { swipeLeft() } }
    }

    private fun swipeToConfigPage() {
        repeat(4) { composeTestRule.onRoot().performTouchInput { swipeLeft() } }
    }

    private fun swipeToAlertsPage() {
        repeat(5) { composeTestRule.onRoot().performTouchInput { swipeLeft() } }
    }

    private fun swipeToFirmwarePage() {
        repeat(6) { composeTestRule.onRoot().performTouchInput { swipeLeft() } }
    }

    private fun swipeToDiagnosticsPage() {
        repeat(7) { composeTestRule.onRoot().performTouchInput { swipeLeft() } }
    }

    @Test
    fun `should display disconnected status when not connected`() {
        // when
        showMainScreen(connected = false)

        // then
        composeTestRule.onNodeWithContentDescription("Disconnected").assertIsDisplayed()
    }

    @Test
    fun `should display battery estimate when available`() {
        // given
        val estimate = BatteryEstimate(
            remainingCapacityPct = 85,
            avgDischargeRatePctPerKm = 0.5f,
            estimatedRangeKm = 170.0f,
            routeRemainingKm = 50.0f,
            isSufficientForRoute = true
        )

        // when
        showMainScreen(estimate = estimate)

        // then
        composeTestRule.onNodeWithText("0.5%/km").assertIsDisplayed()
        composeTestRule.onNodeWithText("~170 km remaining").assertIsDisplayed()
        composeTestRule.onNodeWithText("Sufficient for route", substring = true).assertIsDisplayed()
    }

    @Test
    fun `should display insufficient text when battery estimate is not sufficient for route`() {
        // given
        val estimate = BatteryEstimate(
            remainingCapacityPct = 10,
            avgDischargeRatePctPerKm = 1.0f,
            estimatedRangeKm = 10.0f,
            routeRemainingKm = 50.0f,
            isSufficientForRoute = false
        )

        // when
        showMainScreen(estimate = estimate)

        // then
        composeTestRule.onNodeWithText("Battery may run out early", substring = true).assertIsDisplayed()
    }

    @Test
    fun `should display calculating text when estimate is null`() {
        // when
        showMainScreen(estimate = null)

        // then
        composeTestRule.onNodeWithText("Calculating…").assertIsDisplayed()
    }

    @Test
    fun `should display charging text when battery estimate state is CHARGING`() {
        // given
        val estimate = BatteryEstimate(
            remainingCapacityPct = 50,
            avgDischargeRatePctPerKm = 0f,
            estimatedRangeKm = null,
            routeRemainingKm = null,
            isSufficientForRoute = null,
            chargeState = ChargeState.CHARGING
        )

        // when
        showMainScreen(estimate = estimate)

        // then
        composeTestRule.onNodeWithText("Charging — range unlimited").assertIsDisplayed()
    }

    @Test
    fun `should display standby text when battery estimate state is STANDBY`() {
        // given
        val estimate = BatteryEstimate(
            remainingCapacityPct = 50,
            avgDischargeRatePctPerKm = 0f,
            estimatedRangeKm = null,
            routeRemainingKm = null,
            isSufficientForRoute = null,
            chargeState = ChargeState.STANDBY
        )

        // when
        showMainScreen(estimate = estimate)

        // then
        composeTestRule.onNodeWithText("Standby").assertIsDisplayed()
    }

    @Test
    fun `should display standby text with remaining range when battery estimate state is STANDBY and range exists`() {
        // given
        val estimate = BatteryEstimate(
            remainingCapacityPct = 50,
            avgDischargeRatePctPerKm = 0.5f,
            estimatedRangeKm = 100.0f,
            routeRemainingKm = null,
            isSufficientForRoute = null,
            chargeState = ChargeState.STANDBY
        )

        // when
        showMainScreen(estimate = estimate)

        // then
        composeTestRule.onNodeWithText("~100 km remaining").assertIsDisplayed()
    }

    @Test
    fun `should display not enough data when discharging but no range available`() {
        // given
        val estimate = BatteryEstimate(
            remainingCapacityPct = 50,
            avgDischargeRatePctPerKm = 0f,
            estimatedRangeKm = null,
            routeRemainingKm = null,
            isSufficientForRoute = null,
            chargeState = ChargeState.DISCHARGING
        )

        // when
        showMainScreen(estimate = estimate)

        // then
        composeTestRule.onNodeWithText("Not enough data…").assertIsDisplayed()
    }

    @Test
    fun `should display connected status when connected`() {
        // when
        showMainScreen(sensorState = streamingState)

        // then
        composeTestRule.onNodeWithContentDescription("Connected").assertIsDisplayed()
    }

    @Test
    fun `should display metric value when provided`() {
        // given
        val metrics = mapOf(DataFieldId.BATTERY_LEVEL to 85.0)

        // when
        showMainScreen(
            sensorState = streamingState,
            metrics = metrics
        )

        // then
        composeTestRule.onNodeWithText("85%", substring = true).assertIsDisplayed()
    }

    @Test
    fun `should display speed in mph when system unit is Imperial`() {
        // given
        val metrics = mapOf(DataFieldId.SPEED to 10.0) // 10 m/s = 36 km/h = 22.37 mph

        // when
        showMainScreen(
            sensorState = streamingState,
            metrics = metrics,
            userProfile = imperialProfile
        )
        swipeToDistancePage()

        // then
        composeTestRule.onNodeWithText("22.4 mph", substring = true).assertIsDisplayed()
    }

    @Test
    fun `should display speed in kmh when system unit is Metric`() {
        // given
        val metrics = mapOf(DataFieldId.SPEED to 10.0) // 10 m/s = 36 km/h

        // when
        showMainScreen(
            sensorState = streamingState,
            metrics = metrics,
            userProfile = metricProfile
        )
        swipeToDistancePage()

        // then
        composeTestRule.onNodeWithText("36.0 km/h", substring = true).assertIsDisplayed()
    }

    @Test
    fun `should display searching status when searching`() {
        // when
        showMainScreen(sensorState = StreamState.Searching)

        // then
        composeTestRule.onNodeWithContentDescription("Searching").assertIsDisplayed()
    }

    @Test
    fun `should display not available status when not available`() {
        // when
        showMainScreen(sensorState = StreamState.NotAvailable)

        // then
        composeTestRule.onNodeWithContentDescription("No Sensor").assertIsDisplayed()
    }

    @Test
    fun `should display trip distance in miles when system unit is Imperial`() {
        val metrics = mapOf(DataFieldId.TRIP_DISTANCE to 1609.34) // 1 mile = 1609.34 meters

        // when
        showMainScreen(
            sensorState = streamingState,
            metrics = metrics,
            userProfile = imperialProfile
        )
        swipeToDistancePage()

        // then
        composeTestRule.onNodeWithText("1.00 mi", substring = true).assertIsDisplayed()
    }

    @Test
    fun `should display trip distance in km when system unit is Metric`() {
        // given
        val metrics = mapOf(DataFieldId.TRIP_DISTANCE to 2500.0) // 2.5 km

        // when
        showMainScreen(
            sensorState = streamingState,
            metrics = metrics,
            userProfile = metricProfile
        )
        swipeToDistancePage()

        // then
        composeTestRule.onNodeWithText("2.50 km", substring = true).assertIsDisplayed()
    }

    @Test
    fun `should display consumer current when metric provided`() {
        // given
        val metrics = mapOf(DataFieldId.CONSUMER_CURRENT to 1250.0)

        // when
        showMainScreen(
            sensorState = streamingState,
            metrics = metrics
        )
        swipeToPowerPage()

        // then
        composeTestRule.onNodeWithText("1250 mA", substring = true).assertIsDisplayed()
    }

    @Test
    fun `should display battery voltage when metric provided`() {
        // given
        val metrics = mapOf(DataFieldId.BATTERY_VOLTAGE to 48.2)

        // when
        showMainScreen(
            sensorState = streamingState,
            metrics = metrics
        )
        swipeToPowerPage()

        // then
        composeTestRule.onNodeWithText("48.2 V", substring = true).assertIsDisplayed()
    }

    @Test
    fun `should display battery current when metric provided`() {
        // given
        val metrics = mapOf(DataFieldId.BATTERY_CURRENT to -1500.0)

        // when
        showMainScreen(
            sensorState = streamingState,
            metrics = metrics
        )
        swipeToPowerPage()

        // then
        composeTestRule.onNodeWithText("-1500 mA", substring = true).assertIsDisplayed()
    }

    @Test
    fun `should display temperature in C when system unit is Metric`() {
        // given
        val metrics = mapOf(DataFieldId.TEMPERATURE to 22.5)

        // when
        showMainScreen(
            sensorState = streamingState,
            metrics = metrics,
            userProfile = metricProfile
        )
        swipeToPowerPage()

        // then
        composeTestRule.onNodeWithText("22.5 °C", substring = true).assertIsDisplayed()
    }

    @Test
    fun `should display temperature in F when system unit is Imperial`() {
        // given
        val metrics = mapOf(DataFieldId.TEMPERATURE to 22.5)

        // when
        showMainScreen(
            sensorState = streamingState,
            metrics = metrics,
            userProfile = imperialProfile
        )
        swipeToPowerPage()

        // then
        // (22.5 * 9/5) + 32 = 72.5
        composeTestRule.onNodeWithText("72.5 °F", substring = true).assertIsDisplayed()
    }

    @Test
    fun `should display configuration values when configuration page shown`() {
        // when
        showMainScreen(
            sensorState = streamingState,
            wheelsize = 2150,
            poles = 28
        )
        swipeToConfigPage()

        // then
        composeTestRule.onNodeWithText("Configuration").assertIsDisplayed()
        composeTestRule.onNodeWithText("2150").assertIsDisplayed()
        composeTestRule.onNodeWithText("28").assertIsDisplayed()
    }

    @Test
    fun `should display warning banner when there are missing streams`() {
        // when
        showMainScreen(
            sensorState = StreamState.Searching,
            hasMissingStreams = true
        )

        // then
        composeTestRule.onNodeWithText("Some data fields are unsupported", substring = true).assertIsDisplayed()
    }

    @Test
    fun `should invoke onForgetDevice when forget button clicked`() {
        // given
        var forgetClicked = false

        // when
        showMainScreen(
            sensorState = streamingState,
            lockedMacAddress = "00:11:22:33:44:55",
            onForgetDevice = { forgetClicked = true }
        )
        swipeToConfigPage()
        composeTestRule.onNodeWithText("Forget").performScrollTo().performClick()

        // then
        forgetClicked shouldBe true
    }

    @Test
    fun `should send reset day distance command when reset button is clicked and confirmed`() = runTest {
        // given
        val metrics = mapOf(DataFieldId.DAY_DISTANCE to 1000.0)

        // when
        showMainScreen(
            sensorState = streamingState,
            metrics = metrics,
            onResetDayDistance = { CommandBus.sendCommand(ForumsladerCommand.ResetDayDistance) }
        )
        swipeToDistancePage()

        val deferred = async(start = CoroutineStart.UNDISPATCHED) {
            CommandBus.commands.first()
        }

        composeTestRule.onNodeWithContentDescription("Reset Day Distance", substring = true).performClick()
        composeTestRule.onNodeWithText("OK").performClick()

        // then
        deferred.await() shouldBe ForumsladerCommand.ResetDayDistance
    }

    @Test
    fun `should send reset tour distance command when reset button is clicked and confirmed`() = runTest {
        // given
        val metrics = mapOf(DataFieldId.TOUR_DISTANCE to 2000.0)

        // when
        showMainScreen(
            sensorState = streamingState,
            metrics = metrics,
            onResetTourDistance = { CommandBus.sendCommand(ForumsladerCommand.ResetTourDistance) }
        )
        swipeToDistancePage()

        val deferred = async(start = CoroutineStart.UNDISPATCHED) {
            CommandBus.commands.first()
        }

        composeTestRule.onNodeWithContentDescription("Reset Tour Distance", substring = true).performClick()
        composeTestRule.onNodeWithText("OK").performClick()

        // then
        deferred.await() shouldBe ForumsladerCommand.ResetTourDistance
    }

    @Test
    fun `should display battery low threshold slider on configuration page`() {
        // when
        showMainScreen()
        swipeToAlertsPage()

        // then
        composeTestRule.onNodeWithText("Low Battery Threshold", substring = true).assertIsDisplayed()
    }

    @Test
    fun `should display diagnostics card on configuration page`() {
        // when
        showMainScreen()
        swipeToDiagnosticsPage()

        // then
        composeTestRule.onNodeWithText("Diagnostics & Logs").assertIsDisplayed()
        composeTestRule.onNodeWithText("Save to USB Storage").assertIsDisplayed()
    }

    @Test
    fun `should render main screen preview without errors`() {
        // when
        composeTestRule.setContent {
            MainScreenPreview()
        }

        // then
        composeTestRule.onNodeWithText("85%", substring = true).assertIsDisplayed()
    }

    @Test
    fun `should display config fields`() {
        // given / when
        showMainScreen(
            sensorState = streamingState,
            wheelsize = 2100,
            poles = 20
        )
        swipeToConfigPage()

        // then
        composeTestRule.onNodeWithText("Override Wheel Size (mm)").assertIsDisplayed()
        composeTestRule.onNodeWithText("2100").assertIsDisplayed()
        composeTestRule.onNodeWithText("Override Poles").assertIsDisplayed()
        composeTestRule.onNodeWithText("20").assertIsDisplayed()
    }

    @Test
    fun `should invoke onDownloadLatest when download latest button clicked on configuration page`() {
        // given
        var downloaded = false
        showMainScreen(
            versionKey = "v6",
            onDownloadLatest = { downloaded = true }
        )
        swipeToFirmwarePage()

        // when
        composeTestRule.onNodeWithText("Download Latest (Requires Internet)").performClick()

        // then
        downloaded shouldBe true
    }

    @Test
    fun `should show snackbar message when download latest clicked on main screen`() {
        // given
        composeTestRule.setContent {
            val scope = rememberCoroutineScope()
            val snackbarHostState = remember { SnackbarHostState() }
            AppTheme {
                MainScreenContent(
                    connected = true,
                    configLoaded = true,
                    sensorState = StreamState.Idle,
                    metrics = emptyMap(),
                    userProfile = null,
                    estimate = null,
                    wheelsize = 2200,
                    poles = 14,
                    versionKey = "v6",
                    lockedMacAddress = null,
                    batteryLowThreshold = 20,
                    highTempThreshold = 50f,
                    snackbarHostState = snackbarHostState,
                    onDownloadLatest = {
                        scope.launch {
                            snackbarHostState.showSnackbar("Currently not implemented, waiting for further information…")
                        }
                    },
                    onConfigUpdate = { _, _ -> },
                    onForgetDevice = {},
                    onBatteryLowThresholdChange = {},
                    onHighTempThresholdChange = {},
                    onResetDayDistance = {},
                    onResetTourDistance = {}
                )
            }
        }
        swipeToFirmwarePage()

        // when
        composeTestRule.onNodeWithText("Download Latest (Requires Internet)").performClick()

        // then
        composeTestRule.onNodeWithText("Currently not implemented, waiting for further information…").assertIsDisplayed()
    }

    @Test
    fun `should display battery health card on page 3 after distance page`() {
        // given
        val summary = BatteryHealthSummary(
            currentCapacityMah = 1140,
            currentCapacityWh = 12.654f,
            baselineCapacityMah = 1200,
            stateOfHealthPct = 95f,
            cycleCount = 127,
            status = BatteryHealthStatus.GOOD,
            slopeMahPerCycle = -1.5f,
            estimatedCyclesRemaining = 240,
            history = listOf(
                BatteryHealthSnapshot(1_000L, 100, 1200, 90),
                BatteryHealthSnapshot(2_000L, 127, 1140, 85)
            )
        )

        // when
        showMainScreen(batteryHealth = summary)
        swipeToBatteryHealthPage()

        // then
        composeTestRule.onNodeWithText("Battery Health").assertIsDisplayed()
        composeTestRule.onNodeWithText("1140 mAh / 12.7 Wh (95%)").assertIsDisplayed()
    }

    @Test
    fun `should hide firmware page and show diagnostics on page 6 for V5 device`() {
        // when
        showMainScreen(versionKey = ForumsladerVersion.V5.key)
        swipeToFirmwarePage()

        // then
        composeTestRule.onNodeWithText("Diagnostics & Logs").assertIsDisplayed()
    }

    @Test
    fun `should persist emit speed sensor toggle in shared preferences from main screen`() {
        // given
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit(commit = true) { remove(KEY_EMIT_SPEED_SENSOR) }

        composeTestRule.setContent {
            AppTheme {
                MainScreen(karooSystemFactory = { mockk(relaxed = true) })
            }
        }
        swipeToConfigPage()

        // when
        composeTestRule.onNodeWithText("Emit as Karoo speed sensor").performScrollTo().performClick()
        composeTestRule.waitForIdle()

        // then
        prefs.getBoolean(KEY_EMIT_SPEED_SENSOR, false) shouldBe true

        // when
        composeTestRule.onNodeWithText("Emit as Karoo speed sensor").performScrollTo().performClick()
        composeTestRule.waitForIdle()

        // then
        prefs.getBoolean(KEY_EMIT_SPEED_SENSOR, true) shouldBe false

        prefs.edit(commit = true) { remove(KEY_EMIT_SPEED_SENSOR) }
    }
}
