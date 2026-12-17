package org.happycode.karoo.forumslader.extension

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import io.hammerhead.karooext.KarooSystemService
import io.hammerhead.karooext.internal.Emitter
import io.hammerhead.karooext.models.ConnectionStatus
import io.hammerhead.karooext.models.DataPoint
import io.hammerhead.karooext.models.DataType
import io.hammerhead.karooext.models.DeviceEvent
import io.hammerhead.karooext.models.FitEffect
import io.hammerhead.karooext.models.InRideAlert
import io.hammerhead.karooext.models.OnConnectionStatus
import io.hammerhead.karooext.models.OnDataPoint
import io.hammerhead.karooext.models.OnNavigationState
import io.hammerhead.karooext.models.OnStreamState
import io.hammerhead.karooext.models.ReleaseBluetooth
import io.hammerhead.karooext.models.RequestBluetooth
import io.hammerhead.karooext.models.RideState
import io.hammerhead.karooext.models.StreamState
import io.hammerhead.karooext.models.SystemNotification
import io.hammerhead.karooext.models.WriteToRecordMesg
import io.hammerhead.karooext.models.WriteToSessionMesg
import io.kotest.core.spec.style.ShouldSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldNotBeEmpty
import io.kotest.matchers.doubles.plusOrMinus
import io.kotest.matchers.maps.shouldNotBeEmpty
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.slot
import io.mockk.unmockkAll
import io.mockk.verify
import io.mockk.verifyOrder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import org.happycode.karoo.forumslader.PreferencesConstants.KEY_AUTO_DISABLE_USB_ON_LIGHT
import org.happycode.karoo.forumslader.PreferencesConstants.KEY_EMIT_SPEED_SENSOR
import org.happycode.karoo.forumslader.adapters.ForumsladerDataFieldsAdapter.DataFieldId
import org.happycode.karoo.forumslader.application.CsvLogger
import org.happycode.karoo.forumslader.application.ForumsladerStateStore
import org.happycode.karoo.forumslader.application.estimation.BatteryEstimateStore
import org.happycode.karoo.forumslader.application.health.BatteryHealthStore
import org.happycode.karoo.forumslader.domain.CommandBus
import org.happycode.karoo.forumslader.domain.ForumsladerCommand
import org.happycode.karoo.forumslader.domain.LightLoadDetector
import org.happycode.karoo.forumslader.domain.RideEnergyAccumulator
import org.happycode.karoo.forumslader.domain.estimation.BatteryEstimator
import org.happycode.karoo.forumslader.domain.estimation.ClimbSegment
import org.happycode.karoo.forumslader.domain.estimation.RiderProfileRepository
import org.happycode.karoo.forumslader.domain.health.BatteryHealthRepository
import org.happycode.karoo.forumslader.model.ForumsladerVersion
import java.io.File
import java.nio.file.Files
import kotlin.math.abs
import kotlin.time.Duration

@OptIn(ExperimentalCoroutinesApi::class)
class ForumsladerKarooAdapterTest : ShouldSpec({
    lateinit var context: Context
    lateinit var mockPrefs: SharedPreferences
    lateinit var emitter: Emitter<DeviceEvent>
    lateinit var bleManager: ForumsladerBleManager
    lateinit var karooSystem: KarooSystemService
    lateinit var csvLogger: CsvLogger
    lateinit var testScope: CoroutineScope
    lateinit var tempFilesDir: File

    lateinit var connectionStateFlow: MutableStateFlow<ConnectionStatus>
    lateinit var incomingDataFlow: MutableSharedFlow<ByteArray>
    lateinit var versionDetectedFlow: MutableSharedFlow<ForumsladerVersion>
    lateinit var notificationsEnabledFlow: MutableSharedFlow<Unit>

    fun createAdapter(
        address: String = "00:11:22:33:44:55",
        displayName: String? = null,
        scope: CoroutineScope = testScope,
        lightLoadDetector: LightLoadDetector = LightLoadDetector(),
        batteryEstimator: BatteryEstimator? = null,
        riderProfileRepository: RiderProfileRepository? = mockk(relaxed = true),
        rideEnergyAccumulator: RideEnergyAccumulator = RideEnergyAccumulator(),
        batteryHealthRepository: BatteryHealthRepository? = mockk(relaxed = true)
    ) = ForumsladerKarooAdapter(
        context,
        address,
        displayName,
        adapterScope = scope,
        bleManager,
        karooSystem,
        csvLogger,
        lightLoadDetector,
        batteryEstimator,
        riderProfileRepository,
        rideEnergyAccumulator,
        batteryHealthRepository
    )

    beforeEach {
        mockkStatic(Log::class)
        every { Log.v(any<String>(), any<String>()) } returns 0
        every { Log.d(any<String>(), any<String>()) } returns 0
        every { Log.i(any<String>(), any<String>()) } returns 0
        every { Log.w(any<String>(), any<String>()) } returns 0
        every { Log.e(any<String>(), any<String>()) } returns 0
        every { Log.e(any<String>(), any<String>(), any<Throwable>()) } returns 0

        context = mockk(relaxed = true)
        mockPrefs = mockk(relaxed = true)
        every { mockPrefs.getInt("wheelsize", 2200) } returns 2200
        every { mockPrefs.getInt("poles", 14) } returns 14
        every { mockPrefs.getFloat("speedMultiplier", 1.0f) } returns 1.0f
        every { mockPrefs.getInt("battery_low_threshold", any()) } returns 20
        every { mockPrefs.getFloat("high_temp_threshold", any()) } returns 50f
        every { mockPrefs.getBoolean(KEY_AUTO_DISABLE_USB_ON_LIGHT, any()) } returns false
        every { mockPrefs.getBoolean(KEY_EMIT_SPEED_SENSOR, any()) } returns false
        every { context.getSharedPreferences(any(), any()) } returns mockPrefs
        every { context.applicationContext } returns context

        tempFilesDir = Files.createTempDirectory("test_files").toFile()
        every { context.filesDir } returns tempFilesDir

        emitter = mockk(relaxed = true)
        csvLogger = mockk(relaxed = true)

        connectionStateFlow = MutableStateFlow(ConnectionStatus.DISCONNECTED)
        incomingDataFlow = MutableSharedFlow()
        versionDetectedFlow = MutableSharedFlow()
        notificationsEnabledFlow = MutableSharedFlow()

        bleManager = mockk(relaxed = true) {
            every { connectionState } returns connectionStateFlow
            every { incomingData } returns incomingDataFlow
            every { versionDetected } returns versionDetectedFlow
            every { notificationsEnabled } returns notificationsEnabledFlow
        }

        karooSystem = mockk(relaxed = true) {
            every { addConsumer(any()) } returns "test-consumer-id"
        }
        testScope = TestScope()
    }

    afterEach {
        ForumsladerStateStore.clear()
        BatteryEstimateStore.clear()
        BatteryHealthStore.clear()
        tempFilesDir.deleteRecursively()
        unmockkAll()
    }

    should("set correct metadata when initialized") {
        // given
        val address = "00:11:22:33:44:55"

        // when
        val forumslader = createAdapter(address = address, displayName = "My Forumslader")

        // then
        forumslader.device.extension shouldBe "karoo-forumslader"
        forumslader.device.uid shouldBe "fl-$address"
        forumslader.device.displayName shouldBe "My Forumslader"
    }

    should("use default parameters when displayName and batteryEstimator are omitted") {
        // given
        val deviceAddress = "AA:BB:CC:DD:EE:FF"
        val mockContext = context
        val mockBle = bleManager
        val mockKaroo = karooSystem
        val mockLogger = csvLogger

        // when
        val forumslader = ForumsladerKarooAdapter(
            context = mockContext,
            address = deviceAddress,
            adapterScope = testScope,
            bleManager = mockBle,
            karooSystem = mockKaroo,
            csvLogger = mockLogger,
            lightLoadDetector = LightLoadDetector()
        )

        // then
        forumslader.device.displayName shouldBe "Forumslader"
    }

    should("start ble manager when connect is called") {
        // given
        val forumslader = createAdapter()

        // when
        forumslader.connect(emitter)

        // then
        verify { bleManager.start() }
    }

    should("emit connection status when ble connection state changes") {
        runTest(UnconfinedTestDispatcher()) {
            // given
            val forumslader = createAdapter(scope = backgroundScope)
            forumslader.connect(emitter)

            // when
            connectionStateFlow.value = ConnectionStatus.CONNECTED

            // then
            verify { emitter.onNext(match { it is OnConnectionStatus && it.status == ConnectionStatus.CONNECTED }) }
        }
    }

    should("emit all registry metrics with correct values and conversions when incoming data arrives") {
        runTest(UnconfinedTestDispatcher()) {
            // given
            val forumslader = createAdapter(
                scope = backgroundScope,
                batteryEstimator = BatteryEstimator(initialDischargeRate = null)
            )
            forumslader.connect(emitter)

            val eventSlot = mutableListOf<DeviceEvent>()
            every { emitter.onNext(capture(eventSlot)) } returns Unit

            val flb = $$"$FLB,255,0,1005\n"
            val flc1 = $$"$FLC,5,0,85\n"
            val flc2 = $$"$FLC,3,0,123.4,45.6\n"
            val fl5 = $$"$FL5,0,3,100,500,500,500,2500,3500,0,0,0,0,1000\n"

            // when
            incomingDataFlow.emit((flb + flc1 + flc2 + fl5).toByteArray(Charsets.US_ASCII))

            // then
            val dataPoints = eventSlot.filterIsInstance<OnDataPoint>()
                .associate { it.dataPoint.dataTypeId to it.dataPoint.values[DataType.Field.SINGLE] }

            dataPoints.shouldNotBeEmpty()

            fun expectedType(id: String) = DataType.dataTypeId("karoo-forumslader", id)

            val distFactor = 2200.0 / 14.0 / 1000.0
            val expectedSpeed = 100.0 * distFactor
            val expectedDist = 1000.0 * distFactor * 4096.0

            val expected = mapOf(
                expectedType("fl_battery_voltage") to 1.5,
                expectedType("fl_battery_current") to 2500.0,
                expectedType("fl_consumer_current") to 3500.0,
                expectedType("fl_speed") to expectedSpeed,
                expectedType("fl_trip_distance") to expectedDist,
                expectedType("fl_frequency") to 100.0,
                expectedType("fl_temperature") to 25.5,
                expectedType("fl_generator_gear") to 3.0,
                expectedType("fl_charge_state") to 1.0,
                expectedType("fl_trip_energy") to 45.6,
                expectedType("fl_tour_energy") to 123.4,
                expectedType("fl_dynamo_power") to 9.0,
                expectedType("fl_odometer") to expectedDist,
                expectedType("fl_day_distance") to expectedDist,
                expectedType("fl_tour_distance") to expectedDist,
                expectedType("fl_battery_level") to 85.0
            )

            expected.forEach { [fullId, expectedValue] ->
                val actualValue = dataPoints[fullId].shouldNotBeNull()
                actualValue shouldBe (expectedValue plusOrMinus abs(expectedValue * 0.01).coerceAtLeast(0.001))
            }
        }
    }

    should("emit only finite values for all metrics when incoming data is parsed") {
        runTest(UnconfinedTestDispatcher()) {
            // given
            val capturedEvents = mutableListOf<DeviceEvent>()
            every { emitter.onNext(capture(capturedEvents)) } returns Unit

            val forumslader = createAdapter(scope = backgroundScope)
            forumslader.connect(emitter)

            val flb = $$"$FLB,255,0,1005\n"
            val flc = $$"$FLC,5,0,100\n"
            val fl5 = $$"$FL5,200,3,100,500,500,500,2500,3500,0,0,0,0,1000\n"

            // when
            incomingDataFlow.emit((flb + flc + fl5).toByteArray(Charsets.US_ASCII))

            // then
            val dataPoints = capturedEvents.filterIsInstance<OnDataPoint>()
            dataPoints.shouldNotBeEmpty()
            dataPoints.forEach { point ->
                point.dataPoint.values.forEach { [_, value] ->
                    value.isFinite() shouldBe true
                }
            }
        }
    }

    should("emit calculating sentinel for battery range when discharging without sufficient distance data") {
        runTest(UnconfinedTestDispatcher()) {
            // given
            val capturedEvents = mutableListOf<DeviceEvent>()
            every { emitter.onNext(capture(capturedEvents)) } returns Unit

            val forumslader = createAdapter(
                scope = backgroundScope,
                batteryEstimator = BatteryEstimator(initialDischargeRate = null)
            )
            forumslader.connect(emitter)

            val flc = $$"$FLC,5,0,80\n"
            val fl6 = $$"$FL6,2,0,0,0,0,0,0,0,0,0,0,0\n"

            // when
            incomingDataFlow.emit((flc + fl6).toByteArray(Charsets.US_ASCII))

            // then
            val batteryPoint = capturedEvents.filterIsInstance<OnDataPoint>()
                .firstOrNull { it.dataPoint.dataTypeId == DataType.dataTypeId("karoo-forumslader", DataFieldId.BATTERY_LEVEL) }

            batteryPoint.shouldNotBeNull()
            batteryPoint.dataPoint.values[DataFieldId.FIELD_RANGE_KM] shouldBe null
        }
    }

    should("emit immediate estimated range in meters on cold start when using default initial discharge rate") {
        runTest(UnconfinedTestDispatcher()) {
            // given
            val capturedEvents = mutableListOf<DeviceEvent>()
            every { emitter.onNext(capture(capturedEvents)) } returns Unit

            val forumslader = createAdapter(scope = backgroundScope)
            forumslader.connect(emitter)

            val flc = $$"$FLC,5,0,80\n"
            val fl6 = $$"$FL6,2,0,0,0,0,0,0,0,0,0,0,0\n"

            // when
            incomingDataFlow.emit((flc + fl6).toByteArray(Charsets.US_ASCII))

            // then
            val batteryPoint = capturedEvents.filterIsInstance<OnDataPoint>()
                .firstOrNull { it.dataPoint.dataTypeId == DataType.dataTypeId("karoo-forumslader", DataFieldId.BATTERY_LEVEL) }

            batteryPoint.shouldNotBeNull()
            batteryPoint.dataPoint.values[DataFieldId.FIELD_RANGE_KM] shouldBe 80.0
        }
    }

    should("emit estimated range in meters when transitioning to discharging if previous discharge rate exists") {
        runTest(UnconfinedTestDispatcher()) {
            // given
            val capturedEvents = mutableListOf<DeviceEvent>()
            every { emitter.onNext(capture(capturedEvents)) } returns Unit

            val forumslader = createAdapter(scope = backgroundScope)
            forumslader.connect(emitter)

            // Step 1: establish initial discharge sample at 0.0km, 100% battery
            val flc1 = $$"$FLC,5,0,100\n"
            val fld1 = $$"$FLD,19,,0,50,12.0,-0.5,0.5,-,7,0,0,0,0,0.0\n"
            incomingDataFlow.emit((flc1 + fld1).toByteArray(Charsets.US_ASCII))

            // Step 2: discharge over 1.0km to 95% battery (rate = 5.0% per km)
            val flc2 = $$"$FLC,5,0,95\n"
            val fld2 = $$"$FLD,19,,0,50,12.0,-0.5,0.5,-,7,0,0,0,0,1.0\n"
            incomingDataFlow.emit((flc2 + fld2).toByteArray(Charsets.US_ASCII))

            // Step 3: intermittent charging phase at 2.0km with 98% battery
            val flc3 = $$"$FLC,5,0,98\n"
            val fld3 = $$"$FLD,19,,0,50,12.0,1.5,0.5,+,7,0,0,0,0,2.0\n"
            incomingDataFlow.emit((flc3 + fld3).toByteArray(Charsets.US_ASCII))

            // when transitioning back to discharging before minimum window is satisfied
            capturedEvents.clear()
            val flc4 = $$"$FLC,5,0,98\n"
            val fld4 = $$"$FLD,19,,0,50,12.0,-0.5,0.5,-,7,0,0,0,0,2.1\n"
            incomingDataFlow.emit((flc4 + fld4).toByteArray(Charsets.US_ASCII))

            // then battery range emits range based on lastDischargeRate in km (98 / 5.0 = 19.6km)
            val batteryPoint = capturedEvents.filterIsInstance<OnDataPoint>()
                .firstOrNull { it.dataPoint.dataTypeId == DataType.dataTypeId("karoo-forumslader", DataFieldId.BATTERY_LEVEL) }

            batteryPoint.shouldNotBeNull()
            batteryPoint.dataPoint.values[DataFieldId.FIELD_RANGE_KM].shouldNotBeNull() shouldBe (19.6 plusOrMinus 0.1)
        }
    }

    should("start parameter request loop when bluetooth notifications are enabled") {
        runTest(UnconfinedTestDispatcher()) {
            // given
            val forumslader = createAdapter(scope = backgroundScope)
            forumslader.connect(emitter)

            // when
            notificationsEnabledFlow.emit(Unit)

            // then
            verify { bleManager.writeCommand(match { String(it).startsWith($$"$FLT,5") }) }
        }
    }

    should("lock MAC address in config when telemetry data is received for the first time") {
        runTest(UnconfinedTestDispatcher()) {
            // given
            val address = "00:11:22:33:44:55"
            every { mockPrefs.getString("locked_mac_address", null) } returns null

            val forumslader = createAdapter(address = address, scope = backgroundScope)
            forumslader.connect(emitter)

            val fl5 = $$"$FL5,200,3,100,500,500,500,2500,3500,0,0,0,0,1000\n"

            // when
            incomingDataFlow.emit(fl5.toByteArray(Charsets.US_ASCII))

            // then
            verify { mockPrefs.edit().putString("locked_mac_address", address) }
        }
    }

    should("update version in config when version detected") {
        runTest(UnconfinedTestDispatcher()) {
            // given
            val forumslader = createAdapter(scope = backgroundScope)
            forumslader.connect(emitter)

            // when
            versionDetectedFlow.emit(ForumsladerVersion.V5)

            // then
            verify { mockPrefs.edit().putString("version", ForumsladerVersion.V5.key) }
        }
    }

    should("dispatch in-ride alert when high temperature threshold is reached") {
        runTest(UnconfinedTestDispatcher()) {
            // given
            val forumslader = createAdapter(scope = backgroundScope)
            forumslader.connect(emitter)

            val flb = $$"$FLB,655,0,1005\n"
            val fl5 = $$"$FL5,200,3,100,500,500,500,2500,3500,0,0,0,0,1000\n"

            // when
            incomingDataFlow.emit((flb + fl5).toByteArray(Charsets.US_ASCII))

            // then
            verify {
                karooSystem.dispatch(match {
                    it is InRideAlert && it.id == "fl_hi_temp"
                })
            }
        }
    }

    should("stop ble manager and disconnect karoo system when emitter is cancelled") {
        // given
        val forumslader = createAdapter()

        val cancelSlot = slot<() -> Unit>()
        every { emitter.setCancellable(capture(cancelSlot)) } returns Unit

        // when
        forumslader.connect(emitter)
        cancelSlot.captured.invoke()

        // then
        verify { karooSystem.disconnect() }
        verify { bleManager.stop() }
    }

    should("dispatch low battery alert when battery level drops below threshold") {
        runTest(UnconfinedTestDispatcher()) {
            val forumslader = createAdapter(scope = backgroundScope)
            forumslader.connect(emitter)

            val flc = $$"$FLC,5,0,15\n" // 15%
            val fl5 = $$"$FL5,200,3,100,500,500,500,2500,3500,0,0,0,0,1000\n"
            incomingDataFlow.emit((flc + fl5).toByteArray(Charsets.US_ASCII))

            verify { karooSystem.dispatch(match { it is InRideAlert && it.id == "fl_bat_low" }) }
        }
    }

    should("dispatch short circuit alert when status bit 0x8 is active") {
        runTest(UnconfinedTestDispatcher()) {
            val forumslader = createAdapter(scope = backgroundScope)
            forumslader.connect(emitter)

            val fl6short = $$"$FL6,8,0,0,0,0,0,0,0,0,0,0,0\n"
            incomingDataFlow.emit(fl6short.toByteArray(Charsets.US_ASCII))

            verify { karooSystem.dispatch(match { it is InRideAlert && it.id == "fl_short" }) }
        }
    }

    should("dispatch system interrupt alert when status bit 0x800000 is active") {
        runTest(UnconfinedTestDispatcher()) {
            val forumslader = createAdapter(scope = backgroundScope)
            forumslader.connect(emitter)

            val fl6int = $$"$FL6,800000,0,0,0,0,0,0,0,0,0,0,0\n"
            incomingDataFlow.emit(fl6int.toByteArray(Charsets.US_ASCII))

            verify { karooSystem.dispatch(match { it is InRideAlert && it.id == "fl_sys_int" }) }
        }
    }

    should("request config and reset state when day distance reset command is sent") {
        runTest(UnconfinedTestDispatcher()) {
            // given
            val forumslader = createAdapter(scope = backgroundScope)
            forumslader.connect(emitter)

            // Simulate config loaded initially
            val flb = $$"$FLB,255,0,1005\n"
            val fl5 = $$"$FL5,200,3,100,500,500,500,2500,3500,0,0,0,0,1000\n"
            incomingDataFlow.emit((flb + fl5).toByteArray(Charsets.US_ASCII))

            // when
            forumslader.executeCommand(ForumsladerCommand.ResetTourDistance)

            // then
            verifyOrder {
                bleManager.writeCommand(match { it.decodeToString().startsWith($$"$FLT,6") })
                bleManager.writeCommand(match { it.decodeToString().startsWith($$"$FLT,5") })
            }

            yield()
            ForumsladerStateStore.isConfigLoadedFlow.value shouldBe false
        }
    }

    should("send proper reset command and request config when executeCommand is called with ResetDayDistance") {
        runTest(UnconfinedTestDispatcher()) {
            // given
            val forumslader = createAdapter(scope = backgroundScope)
            forumslader.connect(emitter)

            // when
            forumslader.executeCommand(ForumsladerCommand.ResetDayDistance)

            // then
            verifyOrder {
                bleManager.writeCommand(match { it.decodeToString().startsWith($$"$FLT,7") })
                bleManager.writeCommand(match { it.decodeToString().startsWith($$"$FLT,5") })
            }
        }
    }

    should("send proper config update command and request config when sendConfigUpdate is called") {
        runTest(UnconfinedTestDispatcher()) {
            // given
            val forumslader = createAdapter(scope = backgroundScope)
            forumslader.connect(emitter)

            // when
            forumslader.executeCommand(ForumsladerCommand.UpdateConfig(2100, 20))

            // then
            verifyOrder {
                bleManager.writeCommand(match { it.decodeToString() == $$"$FLT,9,2100,20*4A\r\n" })
                bleManager.writeCommand(match { it.decodeToString().startsWith($$"$FLT,5") })
            }
        }
    }

    should("stop emitting fit messages when fitEmitter is set to null") {
        runTest(UnconfinedTestDispatcher()) {
            // given
            val fitEmitter = mockk<Emitter<FitEffect>>(relaxed = true)
            val forumslader = createAdapter(scope = backgroundScope)
            forumslader.setFitEmitter(fitEmitter)
            forumslader.connect(emitter)

            // when
            forumslader.setFitEmitter(null)
            val flb = $$"$FLB,255,0,1005\n"
            val fl5 = $$"$FL5,200,3,100,500,500,500,2500,3500,0,0,0,0,1000\n"
            val flm = $$"$FLM,12500,1000,500,2500,1,1000,50,200,2,1000,5000,2000,10000,100,500\n"
            incomingDataFlow.emit((flb + fl5 + flm).toByteArray(Charsets.US_ASCII))

            // then
            verify(exactly = 0) { fitEmitter.onNext(any()) }
        }
    }

    should("emit fit message when incoming data arrives and fitEmitter is active") {
        runTest(UnconfinedTestDispatcher()) {
            // given
            val fitEmitter = mockk<Emitter<FitEffect>>(relaxed = true)
            val forumslader = createAdapter(scope = backgroundScope)
            forumslader.setFitEmitter(fitEmitter)
            forumslader.connect(emitter)

            // when - simulate incoming telemetry data
            val flb = $$"$FLB,255,0,1005\n"
            val fl5 = $$"$FL5,200,3,100,500,500,500,2500,3500,0,0,0,0,1000\n"
            val flm = $$"$FLM,12500,1000,500,2500,1,1000,50,200,2,1000,5000,2000,10000,100,500\n"
            incomingDataFlow.emit((flb + fl5 + flm).toByteArray(Charsets.US_ASCII))

            // then
            verify(atLeast = 1) { fitEmitter.onNext(any<WriteToRecordMesg>()) }
        }
    }

    should("update route remaining estimate when distance to destination and elevation streams emit") {
        runTest(UnconfinedTestDispatcher()) {
            // given
            val forumslader = createAdapter(scope = backgroundScope)
            forumslader.connect(emitter)

            // when
            val distPoint = DataPoint(
                DataType.Type.DISTANCE_TO_DESTINATION,
                mapOf(DataType.Field.DISTANCE_TO_DESTINATION to 25000.0)
            )
            forumslader.handleDistanceRemaining(OnStreamState(StreamState.Streaming(distPoint)))

            val elevPoint = DataPoint(
                DataType.Type.ELEVATION_REMAINING,
                mapOf(DataType.Field.ASCENT_REMAINING to 300.0)
            )
            forumslader.handleElevationRemaining(OnStreamState(StreamState.Streaming(elevPoint)))

            val flb = $$"$FLB,255,0,1005\n"
            val flc = $$"$FLC,5,0,85\n"
            val fl5 = $$"$FL5,200,3,100,500,500,500,2500,3500,0,0,0,0,1000\n"
            incomingDataFlow.emit((flb + flc + fl5).toByteArray(Charsets.US_ASCII))

            // then
            BatteryEstimateStore.estimateFlow.value?.routeRemainingKm shouldBe 25.0f
            BatteryEstimateStore.estimateFlow.value?.isSufficientForRoute shouldBe true
        }
    }

    should("clear route remaining estimate when navigation state becomes idle") {
        runTest(UnconfinedTestDispatcher()) {
            // given
            val forumslader = createAdapter(scope = backgroundScope)
            forumslader.connect(emitter)

            val distPoint = DataPoint(
                DataType.Type.DISTANCE_TO_DESTINATION,
                mapOf(DataType.Field.DISTANCE_TO_DESTINATION to 25000.0)
            )
            forumslader.handleDistanceRemaining(OnStreamState(StreamState.Streaming(distPoint)))

            val flb = $$"$FLB,255,0,1005\n"
            val flc = $$"$FLC,5,0,85\n"
            val fl5 = $$"$FL5,200,3,100,500,500,500,2500,3500,0,0,0,0,1000\n"
            incomingDataFlow.emit((flb + flc + fl5).toByteArray(Charsets.US_ASCII))
            BatteryEstimateStore.estimateFlow.value?.routeRemainingKm shouldBe 25.0f

            // when
            forumslader.handleNavigationState(OnNavigationState(OnNavigationState.NavigationState.Idle))

            // then
            BatteryEstimateStore.estimateFlow.value?.routeRemainingKm.shouldBeNull()
        }
    }

    should("update battery estimate penalty when headwind stream emits") {
        runTest(UnconfinedTestDispatcher()) {
            // given
            val forumslader = createAdapter(scope = backgroundScope)
            forumslader.connect(emitter)

            // when
            val headwindPoint = DataPoint(
                DataType.dataTypeId("karoo-headwind", "headwindSpeed"),
                mapOf(DataType.Field.SINGLE to 5.0)
            )
            forumslader.handleHeadwindStreamState(OnStreamState(StreamState.Streaming(headwindPoint)))

            val flb = $$"$FLB,255,0,1005\n"
            val flc = $$"$FLC,5,0,85\n"
            val fl5 = $$"$FL5,200,3,100,500,500,500,2500,3500,0,0,0,0,1000\n"
            incomingDataFlow.emit((flb + flc + fl5).toByteArray(Charsets.US_ASCII))

            // then
            val estimate = BatteryEstimateStore.estimateFlow.value
            estimate.shouldNotBeNull()
        }
    }

    should("clear route remaining estimate when stream states are searching or not available") {
        runTest(UnconfinedTestDispatcher()) {
            // given
            val forumslader = createAdapter(scope = backgroundScope)
            forumslader.connect(emitter)

            val distPoint = DataPoint(
                DataType.Type.DISTANCE_TO_DESTINATION,
                mapOf(DataType.Field.DISTANCE_TO_DESTINATION to 25000.0)
            )
            forumslader.handleDistanceRemaining(OnStreamState(StreamState.Streaming(distPoint)))
            val elevPoint = DataPoint(
                DataType.Type.ELEVATION_REMAINING,
                mapOf(DataType.Field.ASCENT_REMAINING to 300.0)
            )
            forumslader.handleElevationRemaining(OnStreamState(StreamState.Streaming(elevPoint)))

            val flb = $$"$FLB,255,0,1005\n"
            val flc = $$"$FLC,5,0,85\n"
            val fl5 = $$"$FL5,200,3,100,500,500,500,2500,3500,0,0,0,0,1000\n"
            incomingDataFlow.emit((flb + flc + fl5).toByteArray(Charsets.US_ASCII))
            BatteryEstimateStore.estimateFlow.value?.routeRemainingKm shouldBe 25.0f

            // when
            forumslader.handleDistanceRemaining(OnStreamState(StreamState.Searching))
            forumslader.handleElevationRemaining(OnStreamState(StreamState.NotAvailable))
            forumslader.handleHeadwindStreamState(OnStreamState(StreamState.NotAvailable))

            // then
            BatteryEstimateStore.estimateFlow.value?.routeRemainingKm.shouldBeNull()
        }
    }

    should("emit range in meters when charging with known discharge rate") {
        runTest(UnconfinedTestDispatcher()) {
            // given
            val capturedEvents = mutableListOf<DeviceEvent>()
            every { emitter.onNext(capture(capturedEvents)) } returns Unit

            val forumslader = createAdapter(scope = backgroundScope)
            forumslader.connect(emitter)

            // Step 1: establish initial discharge rate = 5% per km (100% -> 95% over 1km)
            val flc1 = $$"$FLC,5,0,100\n"
            val fld1 = $$"$FLD,19,,0,50,12.0,-0.5,0.5,-,7,0,0,0,0,0.0\n"
            incomingDataFlow.emit((flc1 + fld1).toByteArray(Charsets.US_ASCII))

            val flc2 = $$"$FLC,5,0,95\n"
            val fld2 = $$"$FLD,19,,0,50,12.0,-0.5,0.5,-,7,0,0,0,0,1.0\n"
            incomingDataFlow.emit((flc2 + fld2).toByteArray(Charsets.US_ASCII))

            // when: transitions to charging at 2.0km with 96% battery
            capturedEvents.clear()
            val flc3 = $$"$FLC,5,0,96\n"
            val fld3 = $$"$FLD,19,,0,50,12.0,1.5,0.5,+,7,0,0,0,0,2.0\n"
            incomingDataFlow.emit((flc3 + fld3).toByteArray(Charsets.US_ASCII))

            // then: battery range emits estimated range in km (96 / 5.0 = 19.2km)
            val batteryPoint = capturedEvents.filterIsInstance<OnDataPoint>()
                .firstOrNull { it.dataPoint.dataTypeId == DataType.dataTypeId("karoo-forumslader", DataFieldId.BATTERY_LEVEL) }

            batteryPoint.shouldNotBeNull()
            batteryPoint.dataPoint.values[DataFieldId.FIELD_RANGE_KM].shouldNotBeNull() shouldBe (19.2 plusOrMinus 0.1)
        }
    }

    should("emit range based on lastDischargeRate when discharging without sufficient window data but prior rate exists") {
        runTest(UnconfinedTestDispatcher()) {
            // given
            val capturedEvents = mutableListOf<DeviceEvent>()
            every { emitter.onNext(capture(capturedEvents)) } returns Unit

            val forumslader = createAdapter(scope = backgroundScope)
            forumslader.connect(emitter)

            // Discharge: 50% to 45% over 1km -> 5% per km
            val flc1 = $$"$FLC,5,0,50\n"
            val fld1 = $$"$FLD,19,,0,50,12.0,-0.5,0.5,-,7,0,0,0,0,0.0\n"
            incomingDataFlow.emit((flc1 + fld1).toByteArray(Charsets.US_ASCII))

            val flc2 = $$"$FLC,5,0,45\n"
            val fld2 = $$"$FLD,19,,0,50,12.0,-0.5,0.5,-,7,0,0,0,0,1.0\n"
            incomingDataFlow.emit((flc2 + fld2).toByteArray(Charsets.US_ASCII))

            // Charge up to 55% (net charge over window: 50% -> 55%, so initialLevelDiff <= 0)
            val flc3 = $$"$FLC,5,0,55\n"
            val fld3 = $$"$FLD,19,,0,50,12.0,1.5,0.5,+,7,0,0,0,0,2.0\n"
            incomingDataFlow.emit((flc3 + fld3).toByteArray(Charsets.US_ASCII))

            // when: transitions back to discharging at 2.05km (initialLevelDiff = 50 - 55 = -5 <= 0 prunes, only 50m of discharging)
            capturedEvents.clear()
            val flc4 = $$"$FLC,5,0,55\n"
            val fld4 = $$"$FLD,19,,0,50,12.0,-0.5,0.5,-,7,0,0,0,0,2.05\n"
            incomingDataFlow.emit((flc4 + fld4).toByteArray(Charsets.US_ASCII))

            // then: emits estimated range using lastDischargeRate (55 / 5.0 = 11.0km)
            val batteryPoint = capturedEvents.filterIsInstance<OnDataPoint>()
                .firstOrNull { it.dataPoint.dataTypeId == DataType.dataTypeId("karoo-forumslader", DataFieldId.BATTERY_LEVEL) }

            batteryPoint.shouldNotBeNull()
            batteryPoint.dataPoint.values[DataFieldId.FIELD_RANGE_KM].shouldNotBeNull() shouldBe (11.0 plusOrMinus 0.1)
        }
    }

    should("stay silent and send no command when charging USB alone below trigger threshold") {
        runTest(UnconfinedTestDispatcher()) {
            // given
            every { mockPrefs.getBoolean(KEY_AUTO_DISABLE_USB_ON_LIGHT, false) } returns true
            val detector = LightLoadDetector(
                debounceDuration = Duration.ZERO,
                verificationDuration = Duration.ZERO,
                clearDebounceDuration = Duration.ZERO
            )
            val forumslader = createAdapter(scope = backgroundScope, lightLoadDetector = detector)
            forumslader.connect(emitter)

            val dispatchedCommands = mutableListOf<ForumsladerCommand>()
            backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                CommandBus.commands.collect { dispatchedCommands.add(it) }
            }

            // 11.7V * 0.685A ~= 8.0W (Karoo USB only, below 12W trigger)
            val fl6UsbOnly = $$"$FL6,008001,0,0,3900,3900,3900,-710,685,16,4,20,100\n"

            // when
            incomingDataFlow.emit(fl6UsbOnly.toByteArray(Charsets.US_ASCII))
            incomingDataFlow.emit(fl6UsbOnly.toByteArray(Charsets.US_ASCII))

            // then
            verify(exactly = 0) {
                karooSystem.dispatch(match { it is InRideAlert })
            }
            dispatchedCommands shouldBe emptyList()
        }
    }

    should("disable USB silently on combined load, dispatch red alert once headlight is confirmed, and restore USB with green alert when headlight turns off") {
        runTest(UnconfinedTestDispatcher()) {
            // given
            every { mockPrefs.getBoolean(KEY_AUTO_DISABLE_USB_ON_LIGHT, false) } returns true
            val detector = LightLoadDetector(
                debounceDuration = Duration.ZERO,
                verificationDuration = Duration.ZERO,
                clearDebounceDuration = Duration.ZERO
            )
            val forumslader = createAdapter(scope = backgroundScope, lightLoadDetector = detector)
            forumslader.connect(emitter)

            val dispatchedCommands = mutableListOf<ForumsladerCommand>()
            backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                CommandBus.commands.collect { dispatchedCommands.add(it) }
            }

            // ~17.1W combined -> ~8.7W headlight remaining -> 0W off
            val fl6Combined = $$"$FL6,008000,0,0,3750,3725,3725,-1576,1524,16,4,20,100\n"
            val fl6HeadlightOnly = $$"$FL6,008001,0,0,3900,3890,3885,-780,750,16,4,20,100\n"
            val fl6Off = $$"$FL6,008000,0,0,4000,4000,4000,-4,0,16,4,20,100\n"

            // when: 1) combined load starts silent verification
            incomingDataFlow.emit(fl6Combined.toByteArray(Charsets.US_ASCII))

            // then: USB disabled silently, no alert yet
            dispatchedCommands shouldBe listOf(ForumsladerCommand.SetConsumerState(enabled = false))
            verify(exactly = 0) {
                karooSystem.dispatch(match { it is InRideAlert })
            }

            // when: 2) headlight load remains after cutoff, then stays steady
            incomingDataFlow.emit(fl6HeadlightOnly.toByteArray(Charsets.US_ASCII))
            incomingDataFlow.emit(fl6HeadlightOnly.toByteArray(Charsets.US_ASCII))

            // then: single red alert dispatched, no duplicate disable command
            verify(exactly = 1) {
                karooSystem.dispatch(match {
                    it is InRideAlert && it.id == "fl_usb_disabled_by_light"
                })
            }
            dispatchedCommands shouldBe listOf(ForumsladerCommand.SetConsumerState(enabled = false))

            // when: 3) headlight turns off
            incomingDataFlow.emit(fl6Off.toByteArray(Charsets.US_ASCII))

            // then: green alert dispatched and USB re-enabled
            verify(exactly = 1) {
                karooSystem.dispatch(match {
                    it is InRideAlert && it.id == "fl_usb_enabled_by_light"
                })
            }
            dispatchedCommands shouldBe listOf(
                ForumsladerCommand.SetConsumerState(enabled = false),
                ForumsladerCommand.SetConsumerState(enabled = true)
            )
        }
    }

    should("recover silently without alerts when high-draw USB load drops to zero during verification") {
        runTest(UnconfinedTestDispatcher()) {
            // given
            every { mockPrefs.getBoolean(KEY_AUTO_DISABLE_USB_ON_LIGHT, false) } returns true
            val detector = LightLoadDetector(
                debounceDuration = Duration.ZERO,
                verificationDuration = Duration.ZERO,
                clearDebounceDuration = Duration.ZERO
            )
            val forumslader = createAdapter(scope = backgroundScope, lightLoadDetector = detector)
            forumslader.connect(emitter)

            val dispatchedCommands = mutableListOf<ForumsladerCommand>()
            backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                CommandBus.commands.collect { dispatchedCommands.add(it) }
            }

            // 12.0V * 1.25A = 15W USB-only load, followed by 0W after cutoff
            val fl6HighUsb = $$"$FL6,008001,0,0,4000,4000,4000,-1300,1250,16,4,20,100\n"
            val fl6Off = $$"$FL6,008000,0,0,4000,4000,4000,-4,0,16,4,20,100\n"

            // when
            incomingDataFlow.emit(fl6HighUsb.toByteArray(Charsets.US_ASCII))
            incomingDataFlow.emit(fl6Off.toByteArray(Charsets.US_ASCII))

            // then: USB disabled then restored silently with zero alerts
            verify(exactly = 0) {
                karooSystem.dispatch(match {
                    it is InRideAlert && (it.id == "fl_usb_disabled_by_light" || it.id == "fl_usb_enabled_by_light")
                })
            }
            dispatchedCommands shouldBe listOf(
                ForumsladerCommand.SetConsumerState(enabled = false),
                ForumsladerCommand.SetConsumerState(enabled = true)
            )
        }
    }

    should("not send commands or alerts when auto-disable USB setting is disabled") {
        runTest(UnconfinedTestDispatcher()) {
            // given
            every { mockPrefs.getBoolean(KEY_AUTO_DISABLE_USB_ON_LIGHT, false) } returns false
            val detector = LightLoadDetector(
                debounceDuration = Duration.ZERO,
                verificationDuration = Duration.ZERO,
                clearDebounceDuration = Duration.ZERO
            )
            val forumslader = createAdapter(scope = backgroundScope, lightLoadDetector = detector)
            forumslader.connect(emitter)

            val dispatchedCommands = mutableListOf<ForumsladerCommand>()
            backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                CommandBus.commands.collect { dispatchedCommands.add(it) }
            }

            val fl6Combined = $$"$FL6,008000,0,0,3750,3725,3725,-1576,1524,16,4,20,100\n"
            val fl6HeadlightOnly = $$"$FL6,008001,0,0,3900,3890,3885,-780,750,16,4,20,100\n"

            // when
            incomingDataFlow.emit(fl6Combined.toByteArray(Charsets.US_ASCII))
            incomingDataFlow.emit(fl6HeadlightOnly.toByteArray(Charsets.US_ASCII))

            // then
            verify(exactly = 0) {
                karooSystem.dispatch(match {
                    it is InRideAlert && (it.id == "fl_usb_disabled_by_light" || it.id == "fl_usb_enabled_by_light")
                })
            }
            dispatchedCommands shouldBe emptyList()
        }
    }

    should("restore USB silently without alerts if auto-disable setting is turned off during verification") {
        runTest(UnconfinedTestDispatcher()) {
            // given
            every { mockPrefs.getBoolean(KEY_AUTO_DISABLE_USB_ON_LIGHT, false) } returns true
            val detector = LightLoadDetector(
                debounceDuration = Duration.ZERO,
                verificationDuration = Duration.ZERO,
                clearDebounceDuration = Duration.ZERO
            )
            val forumslader = createAdapter(scope = backgroundScope, lightLoadDetector = detector)
            forumslader.connect(emitter)

            val dispatchedCommands = mutableListOf<ForumsladerCommand>()
            backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                CommandBus.commands.collect { dispatchedCommands.add(it) }
            }

            val fl6Combined = $$"$FL6,008000,0,0,3750,3725,3725,-1576,1524,16,4,20,100\n"
            incomingDataFlow.emit(fl6Combined.toByteArray(Charsets.US_ASCII))

            // when: user turns off auto-disable setting while verification is active
            every { mockPrefs.getBoolean(KEY_AUTO_DISABLE_USB_ON_LIGHT, false) } returns false
            incomingDataFlow.emit(fl6Combined.toByteArray(Charsets.US_ASCII))

            // then: USB is silently restored and no alerts are dispatched
            verify(exactly = 0) {
                karooSystem.dispatch(match {
                    it is InRideAlert && (it.id == "fl_usb_disabled_by_light" || it.id == "fl_usb_enabled_by_light")
                })
            }
            dispatchedCommands shouldBe listOf(
                ForumsladerCommand.SetConsumerState(enabled = false),
                ForumsladerCommand.SetConsumerState(enabled = true)
            )
        }
    }

    should("reset detector on disconnect so post-disconnect zero load does not trigger enable command or alert") {
        runTest(UnconfinedTestDispatcher()) {
            // given
            every { mockPrefs.getBoolean(KEY_AUTO_DISABLE_USB_ON_LIGHT, false) } returns true
            val detector = LightLoadDetector(
                debounceDuration = Duration.ZERO,
                verificationDuration = Duration.ZERO,
                clearDebounceDuration = Duration.ZERO
            )
            val forumslader = createAdapter(scope = backgroundScope, lightLoadDetector = detector)
            forumslader.connect(emitter)

            val dispatchedCommands = mutableListOf<ForumsladerCommand>()
            backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                CommandBus.commands.collect { dispatchedCommands.add(it) }
            }

            connectionStateFlow.value = ConnectionStatus.CONNECTED
            val fl6Combined = $$"$FL6,008000,0,0,3750,3725,3725,-1576,1524,16,4,20,100\n"
            val fl6HeadlightOnly = $$"$FL6,008001,0,0,3900,3890,3885,-780,750,16,4,20,100\n"
            incomingDataFlow.emit(fl6Combined.toByteArray(Charsets.US_ASCII))
            incomingDataFlow.emit(fl6HeadlightOnly.toByteArray(Charsets.US_ASCII))

            // when
            connectionStateFlow.value = ConnectionStatus.DISCONNECTED
            val fl6Off = $$"$FL6,008000,0,0,4000,4000,4000,-4,0,16,4,20,100\n"
            incomingDataFlow.emit(fl6Off.toByteArray(Charsets.US_ASCII))

            // then
            verify(exactly = 0) {
                karooSystem.dispatch(match {
                    it is InRideAlert && it.id == "fl_usb_enabled_by_light"
                })
            }
            dispatchedCommands shouldBe listOf(ForumsladerCommand.SetConsumerState(enabled = false))
        }
    }

    should("send consumer toggle command when executeCommand is called with SetConsumerState") {
        runTest(UnconfinedTestDispatcher()) {
            // given
            val forumslader = createAdapter(scope = backgroundScope)
            forumslader.connect(emitter)

            // when
            forumslader.executeCommand(ForumsladerCommand.SetConsumerState(enabled = false))

            // then
            verifyOrder {
                bleManager.writeCommand(match { it.decodeToString() == $$"$FLT,2*40\r\n" })
                bleManager.writeCommand(match { it.decodeToString().startsWith($$"$FLT,5") })
            }
        }
    }

    should("send DFU entry command without parameter request loop when executeCommand is called with EnterDfuMode") {
        runTest(UnconfinedTestDispatcher()) {
            // given
            val forumslader = createAdapter(scope = backgroundScope)
            forumslader.connect(emitter)

            // when
            val command = ForumsladerCommand.EnterDfuMode()
            forumslader.executeCommand(command)

            // then
            verify(exactly = 1) {
                bleManager.writeCommand(match { it.decodeToString() == $$"$FLT,99*72\r\n" })
            }
            verify(exactly = 0) {
                bleManager.writeCommand(match { it.decodeToString().startsWith($$"$FLT,5") })
            }
            command.onDisconnected.isCompleted shouldBe true
        }
    }

    should("slice remaining climbs from OnNavigationState based on remaining route distance") {
        runTest(UnconfinedTestDispatcher()) {
            // given
            val mockEstimator = mockk<BatteryEstimator>(relaxed = true)
            val forumslader = createAdapter(scope = backgroundScope, batteryEstimator = mockEstimator)
            forumslader.connect(emitter)

            val climb1 = mockk<OnNavigationState.NavigationState.Climb> {
                every { startDistance } returns 2000.0
                every { length } returns 1000.0
                every { grade } returns 6.0
            }
            val climb2 = mockk<OnNavigationState.NavigationState.Climb> {
                every { startDistance } returns 6000.0
                every { length } returns 2000.0
                every { grade } returns 8.0
            }
            val navRoute = mockk<OnNavigationState.NavigationState.NavigatingRoute> {
                every { routeDistance } returns 10000.0
                every { climbs } returns listOf(climb1, climb2)
            }

            // when
            val distPoint = DataPoint(
                DataType.Type.DISTANCE_TO_DESTINATION,
                mapOf(DataType.Field.DISTANCE_TO_DESTINATION to 7500.0)
            )
            forumslader.handleDistanceRemaining(OnStreamState(StreamState.Streaming(distPoint)))
            forumslader.handleNavigationState(OnNavigationState(navRoute))

            // then
            val captured = mutableListOf<List<ClimbSegment>>()
            verify { mockEstimator.onUpcomingClimbs(capture(captured)) }
            val capturedClimbs = captured.last()
            capturedClimbs.size shouldBe 2
            capturedClimbs[0].startDistanceMeters shouldBe 2500.0
            capturedClimbs[0].lengthMeters shouldBe 500.0
            capturedClimbs[0].gradientPct shouldBe 6.0f
            capturedClimbs[1].startDistanceMeters shouldBe 6000.0
            capturedClimbs[1].lengthMeters shouldBe 2000.0
            capturedClimbs[1].gradientPct shouldBe 8.0f
        }
    }

    should("update gradient when ELEVATION_GRADE stream emits") {
        runTest(UnconfinedTestDispatcher()) {
            // given
            val forumslader = createAdapter(scope = backgroundScope)
            forumslader.connect(emitter)

            // when
            val gradePoint = DataPoint(
                DataType.Type.ELEVATION_GRADE,
                mapOf(DataType.Field.ELEVATION_GRADE to 5.5)
            )
            forumslader.handleElevationGrade(OnStreamState(StreamState.Streaming(gradePoint)))

            val flb = $$"$FLB,255,0,1005\n"
            val flc = $$"$FLC,5,0,85\n"
            val fl5 = $$"$FL5,200,3,100,500,500,500,2500,3500,0,0,0,0,1000\n"
            incomingDataFlow.emit((flb + flc + fl5).toByteArray(Charsets.US_ASCII))

            // and when not streaming
            forumslader.handleElevationGrade(OnStreamState(StreamState.NotAvailable))
        }
    }

    should("emit session summary to FIT and dispatch system notification when ride completes") {
        runTest(UnconfinedTestDispatcher()) {
            // given
            var currentTimeMs = 1000L
            val accumulator = RideEnergyAccumulator(timeProvider = { currentTimeMs })
            val fitEmitter = mockk<Emitter<FitEffect>>(relaxed = true)
            val forumslader = createAdapter(
                scope = backgroundScope,
                rideEnergyAccumulator = accumulator
            )
            forumslader.setFitEmitter(fitEmitter)
            forumslader.connect(emitter)

            // when - ride starts recording
            forumslader.handleRideState(RideState.Recording)

            val flb = $$"$FLB,255,0,1005\n"
            val flc1 = $$"$FLC,5,0,75\n"
            val fl5 = $$"$FL5,200,3,100,500,500,500,2500,3500,0,0,0,0,1000\n"
            incomingDataFlow.emit((flb + flc1 + fl5).toByteArray(Charsets.US_ASCII))

            currentTimeMs = 61_000L
            val flc2 = $$"$FLC,5,0,85\n"
            incomingDataFlow.emit((flb + flc2 + fl5).toByteArray(Charsets.US_ASCII))

            // when - ride pauses and then finishes (Idle)
            forumslader.handleRideState(RideState.Paused(auto = false))
            forumslader.handleRideState(RideState.Idle)

            // then
            verify(atLeast = 1) { fitEmitter.onNext(any<WriteToSessionMesg>()) }
            verify(exactly = 1) {
                karooSystem.dispatch(match {
                    it is SystemNotification && it.id == "fl_ride_summary"
                })
            }
            accumulator.toSummary().hasData shouldBe false
        }
    }

    should("not dispatch ride summary notification when ride ends without telemetry data") {
        runTest(UnconfinedTestDispatcher()) {
            // given
            val forumslader = createAdapter(scope = backgroundScope)
            forumslader.connect(emitter)

            // when
            forumslader.handleRideState(RideState.Recording)
            forumslader.handleRideState(RideState.Idle)

            // then
            verify(exactly = 0) {
                karooSystem.dispatch(match {
                    it is SystemNotification && it.id == "fl_ride_summary"
                })
            }
        }
    }

    should("fall back to singleValue when headwind dataPoint values map omits SINGLE key") {
        runTest(UnconfinedTestDispatcher()) {
            // given
            val mockEstimator = mockk<BatteryEstimator>(relaxed = true)
            val forumslader = createAdapter(scope = backgroundScope, batteryEstimator = mockEstimator)
            forumslader.connect(emitter)

            val headwindPoint = DataPoint(
                DataType.dataTypeId("karoo-headwind", "headwindSpeed"),
                mapOf("custom" to 4.5)
            )

            // when
            forumslader.handleHeadwindStreamState(OnStreamState(StreamState.Streaming(headwindPoint)))

            // then
            verify { mockEstimator.onHeadwindSpeed(4.5f) }
        }
    }

    should("batch rider profile writes in memory during riding and flush on pause") {
        runTest(UnconfinedTestDispatcher()) {
            // given
            val mockRepository = mockk<RiderProfileRepository>(relaxed = true)
            val forumslader = createAdapter(scope = backgroundScope, riderProfileRepository = mockRepository)
            forumslader.connect(emitter)

            val gradePoint = DataPoint(
                DataType.Type.ELEVATION_GRADE,
                mapOf(DataType.Field.ELEVATION_GRADE to 4.0)
            )
            forumslader.handleElevationGrade(OnStreamState(StreamState.Streaming(gradePoint)))

            val flc = $$"$FLC,5,0,80\n"
            // 200 pulses vs 1000 pulses with default WS=2200, poles=14, V6 scale=1.0 -> delta ~125m >= 50m
            val frame1 = $$"$FL6,0,2,200,4000,4000,4000,100,100,0,0,0,100\n"
            val frame2 = $$"$FL6,0,2,200,4000,4000,4000,100,100,0,0,0,1000\n"

            // when: riding telemetry arrives
            incomingDataFlow.emit((flc + frame1).toByteArray(Charsets.US_ASCII))
            incomingDataFlow.emit(frame2.toByteArray(Charsets.US_ASCII))

            // then: zero SQLite writes happened during 1 Hz telemetry collection
            coVerify(exactly = 0) { mockRepository.save(any()) }

            // when: ride pauses
            forumslader.handleRideState(RideState.Recording)
            forumslader.handleRideState(RideState.Paused(auto = false))

            // then: dirty bucket flushed in batch
            coVerify(exactly = 1) { mockRepository.save(match { it.gradientPct == 4 }) }
        }
    }

    should("request Bluetooth lease on connect and release it when cancelled") {
        runTest(UnconfinedTestDispatcher()) {
            // given
            every { karooSystem.connect(any()) } answers {
                firstArg<(Boolean) -> Unit>().invoke(true)
            }
            val cancelSlot = slot<() -> Unit>()
            every { emitter.setCancellable(capture(cancelSlot)) } returns Unit
            val forumslader = createAdapter(scope = backgroundScope)

            // when
            forumslader.connect(emitter)

            // then
            verify(exactly = 1) {
                karooSystem.dispatch(RequestBluetooth("karoo-forumslader:fl-00:11:22:33:44:55"))
            }

            // when
            cancelSlot.captured()

            // then
            verifyOrder {
                karooSystem.dispatch(ReleaseBluetooth("karoo-forumslader:fl-00:11:22:33:44:55"))
                karooSystem.disconnect()
            }
        }
    }

    should("not request Bluetooth lease when Karoo system fails to connect") {
        runTest(UnconfinedTestDispatcher()) {
            // given
            every { karooSystem.connect(any()) } answers {
                firstArg<(Boolean) -> Unit>().invoke(false)
            }
            val cancelSlot = slot<() -> Unit>()
            every { emitter.setCancellable(capture(cancelSlot)) } returns Unit
            val forumslader = createAdapter(scope = backgroundScope)

            // when
            forumslader.connect(emitter)
            cancelSlot.captured()

            // then
            verify(exactly = 0) { karooSystem.dispatch(ofType<RequestBluetooth>()) }
            verify(exactly = 0) { karooSystem.dispatch(ofType<ReleaseBluetooth>()) }
            verify(exactly = 1) { karooSystem.disconnect() }
        }
    }

    should("not request Bluetooth lease when connect callback fires after cancellation") {
        runTest(UnconfinedTestDispatcher()) {
            // given
            val connectCallbackSlot = slot<(Boolean) -> Unit>()
            every { karooSystem.connect(capture(connectCallbackSlot)) } returns Unit
            val cancelSlot = slot<() -> Unit>()
            every { emitter.setCancellable(capture(cancelSlot)) } returns Unit
            val forumslader = createAdapter(scope = backgroundScope)

            // when
            forumslader.connect(emitter)
            cancelSlot.captured()
            connectCallbackSlot.captured(true)

            // then
            verify(exactly = 0) { karooSystem.dispatch(ofType<RequestBluetooth>()) }
            verify(exactly = 0) { karooSystem.dispatch(ofType<ReleaseBluetooth>()) }
        }
    }

    should("load persisted battery health history once when connect is called") {
        runTest(UnconfinedTestDispatcher()) {
            // given
            val healthRepository = mockk<BatteryHealthRepository>(relaxed = true)
            val forumslader = createAdapter(
                scope = backgroundScope,
                batteryHealthRepository = healthRepository
            )

            // when
            forumslader.connect(emitter)

            // then
            coVerify(exactly = 1) { healthRepository.findAll() }
        }
    }

    should("buffer FLC5 battery health readings in memory without writing during live telemetry") {
        runTest(UnconfinedTestDispatcher()) {
            // given
            val healthRepository = mockk<BatteryHealthRepository>(relaxed = true)
            val forumslader = createAdapter(
                scope = backgroundScope,
                batteryHealthRepository = healthRepository
            )
            forumslader.connect(emitter)

            val flc5 = $$"$FLC,5,12,85,1140,127,1000\n"
            val fl6 = $$"$FL6,0,2,200,4000,4000,4000,-100,100,0,0,0,100\n"

            // when
            incomingDataFlow.emit((flc5 + fl6).toByteArray(Charsets.US_ASCII))

            // then
            coVerify(exactly = 0) { healthRepository.upsertForDay(any(), any()) }
            BatteryHealthStore.summaryFlow.value.shouldNotBeNull().currentCapacityMah shouldBe 1140
        }
    }

    should("flush buffered battery health snapshot when ride pauses") {
        runTest(UnconfinedTestDispatcher()) {
            // given
            val healthRepository = mockk<BatteryHealthRepository>(relaxed = true)
            val forumslader = createAdapter(
                scope = backgroundScope,
                batteryHealthRepository = healthRepository
            )
            forumslader.connect(emitter)

            val flc5 = $$"$FLC,5,12,85,1140,127,1000\n"
            val fl6 = $$"$FL6,0,2,200,4000,4000,4000,-100,100,0,0,0,100\n"
            incomingDataFlow.emit((flc5 + fl6).toByteArray(Charsets.US_ASCII))

            // when
            forumslader.handleRideState(RideState.Recording)
            forumslader.handleRideState(RideState.Paused(auto = false))

            // then
            coVerify(exactly = 1) {
                healthRepository.upsertForDay(
                    any(),
                    match { it.fullChargeCapacityMah == 1140 && it.cycleCount == 127 && it.socPct == 85 }
                )
            }
        }
    }

    should("flush buffered battery health snapshot when ride transitions from recording to idle") {
        runTest(UnconfinedTestDispatcher()) {
            // given
            val healthRepository = mockk<BatteryHealthRepository>(relaxed = true)
            val forumslader = createAdapter(
                scope = backgroundScope,
                batteryHealthRepository = healthRepository
            )
            forumslader.connect(emitter)

            val flc5 = $$"$FLC,5,12,85,1140,127,1000\n"
            val fl6 = $$"$FL6,0,2,200,4000,4000,4000,-100,100,0,0,0,100\n"
            incomingDataFlow.emit((flc5 + fl6).toByteArray(Charsets.US_ASCII))

            // when
            forumslader.handleRideState(RideState.Recording)
            forumslader.handleRideState(RideState.Idle)

            // then
            coVerify(exactly = 1) {
                healthRepository.upsertForDay(
                    any(),
                    match { it.fullChargeCapacityMah == 1140 && it.cycleCount == 127 && it.socPct == 85 }
                )
            }
        }
    }

    should("flush buffered battery health snapshot and retain battery health store when disconnected") {
        runTest(UnconfinedTestDispatcher()) {
            // given
            val healthRepository = mockk<BatteryHealthRepository>(relaxed = true)
            val forumslader = createAdapter(
                scope = backgroundScope,
                batteryHealthRepository = healthRepository
            )
            forumslader.connect(emitter)
            connectionStateFlow.value = ConnectionStatus.CONNECTED

            val flc5 = $$"$FLC,5,13,80,1135,128,900\n"
            val fl6 = $$"$FL6,0,2,200,4000,4000,4000,-100,100,0,0,0,100\n"
            incomingDataFlow.emit((flc5 + fl6).toByteArray(Charsets.US_ASCII))

            // when
            connectionStateFlow.value = ConnectionStatus.DISCONNECTED

            // then
            coVerify(exactly = 1) {
                healthRepository.upsertForDay(
                    any(),
                    match { it.fullChargeCapacityMah == 1135 && it.cycleCount == 128 && it.socPct == 80 }
                )
            }
            BatteryHealthStore.summaryFlow.value.shouldNotBeNull().currentCapacityMah shouldBe 1135
        }
    }

    should("advertise native speed source in device data types") {
        // given / when
        val forumslader = createAdapter()

        // then
        forumslader.device.dataTypes shouldContain DataType.Source.SPEED
        listOf(
            DataFieldId.BATTERY_LEVEL,
            DataFieldId.BATTERY_VOLTAGE,
            DataFieldId.BATTERY_CURRENT,
            DataFieldId.CONSUMER_CURRENT,
            DataFieldId.SPEED,
            DataFieldId.TRIP_DISTANCE,
            DataFieldId.FREQUENCY,
            DataFieldId.TEMPERATURE,
            DataFieldId.GENERATOR_GEAR,
            DataFieldId.CHARGE_STATE,
            DataFieldId.TRIP_ENERGY,
            DataFieldId.TOUR_ENERGY,
            DataFieldId.DYNAMO_POWER,
            DataFieldId.ODOMETER,
            DataFieldId.DAY_DISTANCE,
            DataFieldId.TOUR_DISTANCE,
        ).forEach { typeId ->
            forumslader.device.dataTypes shouldContain DataType.dataTypeId("karoo-forumslader", typeId)
        }
    }

    should("not emit native speed source when speed sensor toggle is disabled") {
        runTest(UnconfinedTestDispatcher()) {
            // given
            every { mockPrefs.getBoolean(KEY_EMIT_SPEED_SENSOR, any()) } returns false
            val forumslader = createAdapter(scope = backgroundScope)
            forumslader.connect(emitter)

            val eventSlot = mutableListOf<DeviceEvent>()
            every { emitter.onNext(capture(eventSlot)) } returns Unit

            val fl5 = $$"$FL5,0,3,100,500,500,500,2500,3500,0,0,0,0,1000\n"
            val expectedSpeed = 100.0 * (2200.0 / 14.0 / 1000.0)

            // when
            incomingDataFlow.emit(fl5.toByteArray(Charsets.US_ASCII))

            // then
            val dataPoints = eventSlot.filterIsInstance<OnDataPoint>().map { it.dataPoint }
            val customSpeedPoint = dataPoints.firstOrNull {
                it.dataTypeId == DataType.dataTypeId("karoo-forumslader", DataFieldId.SPEED)
            }.shouldNotBeNull()
            customSpeedPoint.values[DataType.Field.SINGLE].shouldNotBeNull() shouldBe (expectedSpeed plusOrMinus 0.01)
            dataPoints.filter { it.dataTypeId == DataType.Source.SPEED }.shouldBeEmpty()
        }
    }

    should("emit native speed source in meters per second when speed sensor toggle is enabled") {
        runTest(UnconfinedTestDispatcher()) {
            // given
            every { mockPrefs.getBoolean(KEY_EMIT_SPEED_SENSOR, any()) } returns true
            val forumslader = createAdapter(scope = backgroundScope)
            forumslader.connect(emitter)

            val eventSlot = mutableListOf<DeviceEvent>()
            every { emitter.onNext(capture(eventSlot)) } returns Unit

            val fl5 = $$"$FL5,0,3,100,500,500,500,2500,3500,0,0,0,0,1000\n"
            val expectedSpeed = 100.0 * (2200.0 / 14.0 / 1000.0)

            // when
            incomingDataFlow.emit(fl5.toByteArray(Charsets.US_ASCII))

            // then
            val dataPoints = eventSlot.filterIsInstance<OnDataPoint>().map { it.dataPoint }
            val nativeSpeedPoint = dataPoints.firstOrNull { it.dataTypeId == DataType.Source.SPEED }.shouldNotBeNull()
            nativeSpeedPoint.sourceId shouldBe forumslader.device.uid
            nativeSpeedPoint.values[DataType.Field.SPEED].shouldNotBeNull() shouldBe (expectedSpeed plusOrMinus 0.01)

            val customSpeedPoint = dataPoints.firstOrNull {
                it.dataTypeId == DataType.dataTypeId("karoo-forumslader", DataFieldId.SPEED)
            }.shouldNotBeNull()
            customSpeedPoint.values[DataType.Field.SINGLE].shouldNotBeNull() shouldBe (expectedSpeed plusOrMinus 0.01)
        }
    }

    should("emit zero speed on native speed source when stationary and toggle is enabled") {
        runTest(UnconfinedTestDispatcher()) {
            // given
            every { mockPrefs.getBoolean(KEY_EMIT_SPEED_SENSOR, any()) } returns true
            val forumslader = createAdapter(scope = backgroundScope)
            forumslader.connect(emitter)

            val eventSlot = mutableListOf<DeviceEvent>()
            every { emitter.onNext(capture(eventSlot)) } returns Unit

            val fl5Stationary = $$"$FL5,0,0,0,500,500,500,0,0,0,0,0,0,0\n"

            // when
            incomingDataFlow.emit(fl5Stationary.toByteArray(Charsets.US_ASCII))

            // then
            val nativeSpeedPoint = eventSlot.filterIsInstance<OnDataPoint>()
                .map { it.dataPoint }
                .firstOrNull { it.dataTypeId == DataType.Source.SPEED }
                .shouldNotBeNull()
            nativeSpeedPoint.values[DataType.Field.SPEED] shouldBe 0.0
        }
    }

    should("start and stop emitting native speed source immediately when toggle changes at runtime") {
        runTest(UnconfinedTestDispatcher()) {
            // given
            var emitSpeedEnabled = false
            every { mockPrefs.getBoolean(KEY_EMIT_SPEED_SENSOR, any()) } answers { emitSpeedEnabled }
            val forumslader = createAdapter(scope = backgroundScope)
            forumslader.connect(emitter)

            val eventSlot = mutableListOf<DeviceEvent>()
            every { emitter.onNext(capture(eventSlot)) } returns Unit

            val fl5 = $$"$FL5,0,3,100,500,500,500,2500,3500,0,0,0,0,1000\n"

            // when — initially disabled
            incomingDataFlow.emit(fl5.toByteArray(Charsets.US_ASCII))
            // then
            eventSlot.filterIsInstance<OnDataPoint>()
                .count { it.dataPoint.dataTypeId == DataType.Source.SPEED } shouldBe 0

            // when — enabled at runtime
            eventSlot.clear()
            emitSpeedEnabled = true
            incomingDataFlow.emit(fl5.toByteArray(Charsets.US_ASCII))
            // then
            eventSlot.filterIsInstance<OnDataPoint>()
                .count { it.dataPoint.dataTypeId == DataType.Source.SPEED } shouldBe 1

            // when — disabled again at runtime
            eventSlot.clear()
            emitSpeedEnabled = false
            incomingDataFlow.emit(fl5.toByteArray(Charsets.US_ASCII))
            // then
            val finalPoints = eventSlot.filterIsInstance<OnDataPoint>().map { it.dataPoint }
            finalPoints.filter { it.dataTypeId == DataType.Source.SPEED }.shouldBeEmpty()
            finalPoints.count {
                it.dataTypeId == DataType.dataTypeId("karoo-forumslader", DataFieldId.SPEED)
            } shouldBe 1
        }
    }
})

