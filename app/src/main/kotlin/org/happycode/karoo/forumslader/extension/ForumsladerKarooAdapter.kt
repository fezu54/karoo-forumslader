package org.happycode.karoo.forumslader.extension

import android.Manifest
import android.content.Context
import android.util.Log
import androidx.annotation.RequiresPermission
import io.hammerhead.karooext.KarooSystemService
import io.hammerhead.karooext.internal.Emitter
import io.hammerhead.karooext.models.ConnectionStatus
import io.hammerhead.karooext.models.DataPoint
import io.hammerhead.karooext.models.DataType
import io.hammerhead.karooext.models.Device
import io.hammerhead.karooext.models.DeviceEvent
import io.hammerhead.karooext.models.FitEffect
import io.hammerhead.karooext.models.InRideAlert
import io.hammerhead.karooext.models.OnConnectionStatus
import io.hammerhead.karooext.models.OnDataPoint
import io.hammerhead.karooext.models.OnNavigationState
import io.hammerhead.karooext.models.OnStreamState
import io.hammerhead.karooext.models.RideState
import io.hammerhead.karooext.models.StreamState
import io.hammerhead.karooext.models.SystemNotification
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import org.happycode.karoo.forumslader.PreferencesConstants.DEFAULT_AUTO_DISABLE_USB_ON_LIGHT
import org.happycode.karoo.forumslader.PreferencesConstants.DEFAULT_EMIT_SPEED_SENSOR
import org.happycode.karoo.forumslader.PreferencesConstants.KEY_AUTO_DISABLE_USB_ON_LIGHT
import org.happycode.karoo.forumslader.PreferencesConstants.KEY_BATTERY_LOW_THRESHOLD
import org.happycode.karoo.forumslader.PreferencesConstants.KEY_EMIT_SPEED_SENSOR
import org.happycode.karoo.forumslader.PreferencesConstants.KEY_HIGH_TEMP_THRESHOLD
import org.happycode.karoo.forumslader.PreferencesConstants.PREFS_NAME
import org.happycode.karoo.forumslader.R
import org.happycode.karoo.forumslader.adapters.ForumsladerDataFieldsAdapter.DataFieldId
import org.happycode.karoo.forumslader.application.CsvLogger
import org.happycode.karoo.forumslader.application.CsvLoggerProvider
import org.happycode.karoo.forumslader.application.ForumsladerStateStore
import org.happycode.karoo.forumslader.application.estimation.BatteryEstimateStore
import org.happycode.karoo.forumslader.application.estimation.RecordRiderProfileUseCase
import org.happycode.karoo.forumslader.application.health.BatteryHealthStore
import org.happycode.karoo.forumslader.application.health.RecordBatteryHealthUseCase
import org.happycode.karoo.forumslader.domain.BatteryLowRule
import org.happycode.karoo.forumslader.domain.CommandBus
import org.happycode.karoo.forumslader.domain.ForumsladerAlert
import org.happycode.karoo.forumslader.domain.ForumsladerAlertManager
import org.happycode.karoo.forumslader.domain.ForumsladerCommand
import org.happycode.karoo.forumslader.domain.ForumsladerMetrics
import org.happycode.karoo.forumslader.domain.HighTemperatureRule
import org.happycode.karoo.forumslader.domain.LightLoadDetector
import org.happycode.karoo.forumslader.domain.LightLoadState
import org.happycode.karoo.forumslader.domain.RideEnergyAccumulator
import org.happycode.karoo.forumslader.domain.RideEnergySummary
import org.happycode.karoo.forumslader.domain.StatusBitmaskRule
import org.happycode.karoo.forumslader.domain.estimation.BatteryEstimate
import org.happycode.karoo.forumslader.domain.estimation.BatteryEstimator
import org.happycode.karoo.forumslader.domain.estimation.ClimbSegment
import org.happycode.karoo.forumslader.domain.estimation.RiderProfileRepository
import org.happycode.karoo.forumslader.domain.health.BatteryHealthRepository
import org.happycode.karoo.forumslader.extension.estimation.RoomRiderProfileRepository
import org.happycode.karoo.forumslader.extension.estimation.SharedPrefsBatteryCapacityStore
import org.happycode.karoo.forumslader.extension.estimation.SharedPrefsDischargeRateStore
import org.happycode.karoo.forumslader.extension.health.RoomBatteryHealthRepository
import org.happycode.karoo.forumslader.framework.persistence.ForumsladerDatabase
import org.happycode.karoo.forumslader.model.ForumsladerConfig
import org.happycode.karoo.forumslader.model.ForumsladerParser

class ForumsladerKarooAdapter(
    private val context: Context,
    val address: String,
    displayName: String? = null,
    private val adapterScope: CoroutineScope = CoroutineScope(Dispatchers.Main + SupervisorJob()),
    private val bleManager: ForumsladerBleManager = ForumsladerBleManager(address, adapterScope),
    private val karooSystem: KarooSystemService = KarooSystemService(context.applicationContext),
    private val csvLogger: CsvLogger = CsvLoggerProvider.getInstance(context.filesDir.toPath().resolve("telemetry")),
    private val lightLoadDetector: LightLoadDetector = LightLoadDetector(),
    batteryEstimator: BatteryEstimator? = null,
    riderProfileRepository: RiderProfileRepository? = null,
    private val rideEnergyAccumulator: RideEnergyAccumulator = RideEnergyAccumulator(),
    batteryHealthRepository: BatteryHealthRepository? = null
) {
    companion object {
        private const val EXTENSION_ID = "karoo-forumslader"
        private const val TAG = "FL_ADAPTER"
        private const val RIDE_SUMMARY_NOTIFICATION_ID = "fl_ride_summary"
        private const val SECONDS_PER_MINUTE = 60L
        private const val MIN_PROFILE_STEP_METERS = 50.0
        private const val PROFILE_FLUSH_INTERVAL_MS = 5 * 60 * 1000L

        private val METRICS_REGISTRY = listOf(
            MetricSpec("fl_battery_voltage") { metrics.power.batteryVoltage },
            MetricSpec("fl_battery_current") { metrics.power.batteryCurrent * 1000.0 },
            MetricSpec("fl_consumer_current") { metrics.power.consumerCurrent * 1000.0 },
            MetricSpec("fl_speed") { metrics.dynamics.speedMetersPerSecond },
            MetricSpec("fl_trip_distance") { metrics.distance.tripMeters },
            MetricSpec("fl_frequency") { metrics.dynamics.frequency },
            MetricSpec("fl_temperature") { metrics.environment.temperatureCelsius },
            MetricSpec("fl_generator_gear") { metrics.dynamics.generatorGear },
            MetricSpec("fl_charge_state") { metrics.power.chargeState.ordinal },
            MetricSpec("fl_trip_energy") { metrics.energy.tripWattHours },
            MetricSpec("fl_tour_energy") { metrics.energy.tourWattHours },
            MetricSpec("fl_dynamo_power") { metrics.power.dynamoPowerWatts },
            MetricSpec("fl_odometer") { metrics.distance.odometerMeters },
            MetricSpec("fl_day_distance") { metrics.distance.dayMeters },
            MetricSpec("fl_tour_distance") { metrics.distance.tourMeters },
            MetricSpec(DataFieldId.BATTERY_LEVEL) { metrics.power.batteryLevelPercentage },
        )

        private val DEVICE_DATA_TYPES: List<String> =
            listOf(DataType.Source.SPEED) + METRICS_REGISTRY.map(MetricSpec::dataTypeId)
    }

    private data class MetricSpec(
        val typeId: String,
        val extract: MetricContext.() -> Number?,
    ) {
        val dataTypeId: String = DataType.dataTypeId(extension = EXTENSION_ID, typeId = typeId)
    }

    private data class MetricContext(
        val metrics: ForumsladerMetrics,
        val estimate: BatteryEstimate?
    )

    private val config = ForumsladerConfig(context)
    private val parser = ForumsladerParser(config)
    private var currentEmitter: Emitter<DeviceEvent>? = null
    
    private val protocol = ForumsladerProtocol(bleManager, adapterScope)

    private val sharedPrefs = context.getSharedPreferences(
        PREFS_NAME,
        Context.MODE_PRIVATE
    )
    private val alertManager = ForumsladerAlertManager(
        listOf(
            BatteryLowRule({ sharedPrefs.getInt(KEY_BATTERY_LOW_THRESHOLD, 20) }),
            HighTemperatureRule({ sharedPrefs.getFloat(KEY_HIGH_TEMP_THRESHOLD, 50f) }),
            StatusBitmaskRule(0x8, ForumsladerAlert.ShortCircuit),
            StatusBitmaskRule(0x800000, ForumsladerAlert.SystemInterrupt)
        )
    )

    private val fitRecorder = ForumsladerFitRecorder()
    private val prefsStore = SharedPrefsDischargeRateStore(sharedPrefs)
    private val capacityStore = SharedPrefsBatteryCapacityStore(sharedPrefs)
    private val batteryEstimator = batteryEstimator ?: BatteryEstimator(
        initialDischargeRate = prefsStore.loadInitialRate(),
        dischargeRateStore = prefsStore,
        initialFullChargeCapacityMah = capacityStore.loadCapacityMah(),
        batteryCapacityStore = capacityStore
    )
    private val profileRepository: RiderProfileRepository = riderProfileRepository
        ?: RoomRiderProfileRepository(ForumsladerDatabase.getInstance(context).riderProfileDao())
    private val recordRiderProfileUseCase = RecordRiderProfileUseCase(
        repository = profileRepository,
        persistImmediately = false,
        minDistanceStepMeters = MIN_PROFILE_STEP_METERS
    )
    private val healthRepository: BatteryHealthRepository = batteryHealthRepository
        ?: RoomBatteryHealthRepository(ForumsladerDatabase.getInstance(context).batteryHealthDao())
    private val recordBatteryHealthUseCase = RecordBatteryHealthUseCase(
        repository = healthRepository,
        onSummaryUpdated = BatteryHealthStore::updateSummary
    )
    private var previousLightState: LightLoadState = LightLoadState.IDLE
    private var autoDisabledUsbByLight = false
    private var previousRideState: RideState = RideState.Idle
    private var lastProfileFlushMs: Long = 0L
    
    private var flowCollectionJob: Job? = null
    private val consumers = mutableListOf<String>()

    private var routeRemainingDistanceMeters: Double? = null
    private var routeRemainingAscentMeters: Double? = null
    private var currentGradientPct: Float? = null
    private var totalRouteDistanceMeters: Double? = null
    private var routeClimbs: List<ClimbSegment> = emptyList()

    val device: Device = Device(
        extension = EXTENSION_ID,
        uid = "fl-$address",
        dataTypes = DEVICE_DATA_TYPES,
        displayName = displayName ?: "Forumslader"
    )

    private val bluetoothResourceId: String = "$EXTENSION_ID:${device.uid}"

    @RequiresPermission(allOf = [Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_SCAN])
    fun connect(emitter: Emitter<DeviceEvent>) {
        Log.i(TAG, "connect() called for $address")
        currentEmitter = emitter
        val bluetoothLease = KarooBluetoothLease(karooSystem, resourceId = bluetoothResourceId)
        bluetoothLease.acquire()

        lastProfileFlushMs = System.currentTimeMillis()
        adapterScope.launch {
            val profiles = profileRepository.findAll()
            batteryEstimator.onRiderProfilesLoaded(profiles)
            recordRiderProfileUseCase.onProfilesLoaded(profiles)
            recordBatteryHealthUseCase.loadHistory()
        }

        consumers += karooSystem.addConsumer(OnStreamState.StartStreaming(DataType.Type.DISTANCE_TO_DESTINATION)) { event: OnStreamState ->
            handleDistanceRemaining(event)
        }

        consumers += karooSystem.addConsumer(OnStreamState.StartStreaming(DataType.Type.ELEVATION_REMAINING)) { event: OnStreamState ->
            handleElevationRemaining(event)
        }

        consumers += karooSystem.addConsumer(OnStreamState.StartStreaming(DataType.Type.ELEVATION_GRADE)) { event: OnStreamState ->
            handleElevationGrade(event)
        }

        consumers += karooSystem.addConsumer { event: OnNavigationState ->
            handleNavigationState(event)
        }

        consumers += karooSystem.addConsumer(OnStreamState.StartStreaming(DataType.dataTypeId("karoo-headwind", "headwindSpeed"))) { event: OnStreamState ->
            handleHeadwindStreamState(event)
        }

        consumers += karooSystem.addConsumer { rideState: RideState ->
            handleRideState(rideState)
        }

        emitter.setCancellable {
            Log.i(TAG, "Cancelling connection / tearing down adapter for $address")
            currentEmitter = null
            flowCollectionJob?.cancel()
            consumers.forEach { karooSystem.removeConsumer(it) }
            consumers.clear()
            routeRemainingDistanceMeters = null
            routeRemainingAscentMeters = null
            currentGradientPct = null
            totalRouteDistanceMeters = null
            routeClimbs = emptyList()
            batteryEstimator.onUpcomingClimbs(emptyList())
            protocol.stopParameterRequestLoop()
            parser.resetConfigLoaded()
            lightLoadDetector.reset()
            rideEnergyAccumulator.reset()
            previousLightState = LightLoadState.IDLE
            autoDisabledUsbByLight = false
            previousRideState = RideState.Idle
            csvLogger.flush()
            adapterScope.launch {
                recordRiderProfileUseCase.flush()
                recordBatteryHealthUseCase.flush()
            }
            bleManager.stop()
            bluetoothLease.release()
            karooSystem.disconnect()
            BatteryEstimateStore.clear()
        }
        
        flowCollectionJob = adapterScope.launch {
            launch {
                parser.isConfigLoadedFlow.collect {
                    ForumsladerStateStore.setConfigLoaded(it)
                }
            }
            launch {
                bleManager.connectionState.collect { status ->
                    Log.i(TAG, "Connection status changed for $address: $status")
                    currentEmitter?.onNext(OnConnectionStatus(status = status))
                    if (status == ConnectionStatus.DISCONNECTED) {
                        csvLogger.flush()
                        recordRiderProfileUseCase.flush()
                        recordBatteryHealthUseCase.flush()
                        protocol.stopParameterRequestLoop()
                        parser.resetConfigLoaded()
                        BatteryEstimateStore.clear()
                        lightLoadDetector.reset()
                        previousLightState = LightLoadState.IDLE
                        autoDisabledUsbByLight = false
                        currentGradientPct = null
                        totalRouteDistanceMeters = null
                        routeClimbs = emptyList()
                        batteryEstimator.onUpcomingClimbs(emptyList())
                    }
                }
            }
            launch {
                bleManager.versionDetected.collect { version ->
                    Log.i(TAG, "Version detected for $address: ${version.key}")
                    parser.version = version
                    config.version = version
                }
            }
            launch {
                bleManager.notificationsEnabled.collect {
                    Log.i(TAG, "Notifications enabled for $address, starting parameter request loop")
                    protocol.startParameterRequestLoop()
                }
            }
            launch {
                bleManager.incomingData.collect { data ->
                    val em = currentEmitter ?: return@collect
                    parser.processIncomingBytes(data)?.let { metrics ->
                        if (config.lockedMacAddress != address) {
                            Log.i(
                                "FL_BLE",
                                "Locking MAC address to $address after first successful data reception"
                            )
                            config.lockedMacAddress = address
                        }
                        batteryEstimator.onMetrics(metrics)
                        recordBatteryHealthUseCase.onMetrics(metrics)
                        recordRiderProfileUseCase.onMetricsAndGradient(metrics, currentGradientPct)?.let { updatedProfile ->
                            batteryEstimator.onRiderProfileUpdated(updatedProfile)
                            val nowMs = System.currentTimeMillis()
                            if (nowMs - lastProfileFlushMs >= PROFILE_FLUSH_INTERVAL_MS) {
                                lastProfileFlushMs = nowMs
                                recordRiderProfileUseCase.flush()
                            }
                        }
                        BatteryEstimateStore.updateEstimate(batteryEstimator.getEstimate())
                        emitMetrics(em, metrics)
                        evaluateAlerts(metrics)
                        evaluateLightLoad(metrics)
                        rideEnergyAccumulator.onMetrics(metrics)
                        fitRecorder.onMetricsReceived(metrics)
                        csvLogger.logTelemetry(metrics)
                    }
                }
            }
        }
        
        bleManager.start()
    }

    internal fun handleDistanceRemaining(event: OnStreamState) {
        routeRemainingDistanceMeters = when (val state = event.state) {
            is StreamState.Streaming -> state.dataPoint.values[DataType.Field.DISTANCE_TO_DESTINATION] ?: state.dataPoint.singleValue
            else -> null
        }
        updateRemainingClimbs()
        updateRouteEstimate()
    }

    internal fun handleElevationRemaining(event: OnStreamState) {
        routeRemainingAscentMeters = when (val state = event.state) {
            is StreamState.Streaming -> state.dataPoint.values[DataType.Field.ASCENT_REMAINING] ?: state.dataPoint.singleValue
            else -> null
        }
        updateRouteEstimate()
    }

    internal fun handleElevationGrade(event: OnStreamState) {
        currentGradientPct = when (val state = event.state) {
            is StreamState.Streaming -> (state.dataPoint.values[DataType.Field.ELEVATION_GRADE]
                ?: state.dataPoint.values[DataType.Field.SINGLE]
                ?: state.dataPoint.singleValue)?.toFloat()
            else -> null
        }
    }

    internal fun handleNavigationState(event: OnNavigationState) {
        when (val state = event.state) {
            is OnNavigationState.NavigationState.NavigatingRoute -> {
                totalRouteDistanceMeters = state.routeDistance
                routeClimbs = state.climbs.map { climb ->
                    ClimbSegment(
                        startDistanceMeters = climb.startDistance,
                        lengthMeters = climb.length,
                        gradientPct = climb.grade.toFloat()
                    )
                }
                updateRemainingClimbs()
                updateRouteEstimate()
            }
            else -> {
                totalRouteDistanceMeters = null
                routeClimbs = emptyList()
                batteryEstimator.onUpcomingClimbs(emptyList())
                if (state is OnNavigationState.NavigationState.Idle) {
                    routeRemainingDistanceMeters = null
                    routeRemainingAscentMeters = null
                }
                updateRouteEstimate()
            }
        }
    }

    private fun updateRemainingClimbs() {
        val remainingClimbs = routeRemainingDistanceMeters?.let { remainingMeters ->
            totalRouteDistanceMeters?.let { totalMeters ->
                val distanceAlongRoute = (totalMeters - remainingMeters).coerceAtLeast(0.0)
                routeClimbs.mapNotNull { it.remainingFrom(distanceAlongRoute) }
            }
        } ?: routeClimbs

        batteryEstimator.onUpcomingClimbs(remainingClimbs)
    }

    internal fun handleHeadwindStreamState(event: OnStreamState) {
        when (val state = event.state) {
            is StreamState.Streaming -> {
                val windSpeed = state.dataPoint.values[DataType.Field.SINGLE] ?: state.dataPoint.singleValue
                batteryEstimator.onHeadwindSpeed(windSpeed?.toFloat())
            }
            else -> batteryEstimator.onHeadwindSpeed(null)
        }
        BatteryEstimateStore.updateEstimate(batteryEstimator.getEstimate())
    }

    private fun updateRouteEstimate() {
        batteryEstimator.onRouteRemaining(routeRemainingDistanceMeters, routeRemainingAscentMeters)
        BatteryEstimateStore.updateEstimate(batteryEstimator.getEstimate())
    }

    internal fun handleRideState(rideState: RideState) {
        when (rideState) {
            is RideState.Recording -> when (previousRideState) {
                is RideState.Idle -> {
                    rideEnergyAccumulator.reset()
                    rideEnergyAccumulator.onRideStart()
                }
                is RideState.Paused -> rideEnergyAccumulator.onRideResume()
                is RideState.Recording -> Unit
            }
            is RideState.Paused -> {
                rideEnergyAccumulator.onRidePause()
                fitRecorder.writeSessionSummary(rideEnergyAccumulator.toSummary())
                csvLogger.flush()
                adapterScope.launch {
                    recordRiderProfileUseCase.flush()
                    recordBatteryHealthUseCase.flush()
                }
            }
            is RideState.Idle -> when (previousRideState) {
                is RideState.Recording, is RideState.Paused -> {
                    rideEnergyAccumulator.toSummary().takeIf { it.hasData }?.let { summary ->
                        fitRecorder.writeSessionSummary(summary)
                        dispatchRideSummaryNotification(summary)
                    }
                    rideEnergyAccumulator.reset()
                    csvLogger.flush()
                    adapterScope.launch {
                        recordRiderProfileUseCase.flush()
                        recordBatteryHealthUseCase.flush()
                    }
                }
                is RideState.Idle -> Unit
            }
        }
        previousRideState = rideState
    }

    private fun dispatchRideSummaryNotification(summary: RideEnergySummary) {
        val chargingMinutes = (summary.chargingTimeSec + (SECONDS_PER_MINUTE / 2L)) / SECONDS_PER_MINUTE
        val subText = summary.netBatteryChangePct?.let { delta ->
            context.getString(R.string.ride_summary_notification_subtext_with_battery, chargingMinutes, delta)
        } ?: context.getString(R.string.ride_summary_notification_subtext_no_battery, chargingMinutes)

        karooSystem.dispatch(
            SystemNotification(
                id = RIDE_SUMMARY_NOTIFICATION_ID,
                header = context.getString(R.string.ride_summary_notification_header),
                message = context.getString(
                    R.string.ride_summary_notification_message,
                    summary.totalEnergyWh,
                    summary.avgPowerW,
                    summary.peakPowerW
                ),
                subText = subText,
                style = SystemNotification.Style.EVENT
            )
        )
    }

    private fun evaluateAlerts(metrics: ForumsladerMetrics) {
        alertManager.evaluate(metrics).forEach { alert ->
            karooSystem.dispatch(
                InRideAlert(
                    id = alert.id,
                    icon = R.drawable.ic_alert,
                    title = alert.title,
                    detail = resolveAlertDetail(alert),
                    autoDismissMs = 5000L,
                    backgroundColor = android.R.color.holo_red_dark,
                    textColor = android.R.color.white
                )
            )
        }
    }

    private fun evaluateLightLoad(metrics: ForumsladerMetrics) {
        val currentState = lightLoadDetector.onMetrics(metrics)
        val isNewDetection = currentState == LightLoadState.DETECTED && previousLightState != LightLoadState.DETECTED
        val isAutoDisableEnabled = sharedPrefs.getBoolean(KEY_AUTO_DISABLE_USB_ON_LIGHT, DEFAULT_AUTO_DISABLE_USB_ON_LIGHT)

        if (isNewDetection && isAutoDisableEnabled) {
            karooSystem.dispatch(
                InRideAlert(
                    id = ForumsladerAlert.UsbDisabledByLight.id,
                    icon = R.drawable.ic_alert,
                    title = context.getString(R.string.alert_usb_disabled_by_light_title),
                    detail = resolveAlertDetail(ForumsladerAlert.UsbDisabledByLight),
                    autoDismissMs = 5000L,
                    backgroundColor = android.R.color.holo_red_dark,
                    textColor = android.R.color.white
                )
            )
            CommandBus.sendCommand(ForumsladerCommand.SetConsumerState(enabled = false))
            autoDisabledUsbByLight = true
        } else if (previousLightState == LightLoadState.DETECTED && currentState != LightLoadState.DETECTED && autoDisabledUsbByLight) {
            karooSystem.dispatch(
                InRideAlert(
                    id = ForumsladerAlert.UsbEnabledByLight.id,
                    icon = R.drawable.ic_alert,
                    title = context.getString(R.string.alert_usb_enabled_by_light_title),
                    detail = resolveAlertDetail(ForumsladerAlert.UsbEnabledByLight),
                    autoDismissMs = 5000L,
                    backgroundColor = android.R.color.holo_green_dark,
                    textColor = android.R.color.white
                )
            )
            CommandBus.sendCommand(ForumsladerCommand.SetConsumerState(enabled = true))
            autoDisabledUsbByLight = false
        }
        previousLightState = currentState
    }

    private fun resolveAlertDetail(alert: ForumsladerAlert): String = when (alert) {
        is ForumsladerAlert.BatteryLow -> context.getString(R.string.alert_battery_low_detail, alert.percentage)
        is ForumsladerAlert.ShortCircuit -> context.getString(R.string.alert_short_circuit_detail)
        is ForumsladerAlert.SystemInterrupt -> context.getString(R.string.alert_system_interrupt_detail)
        is ForumsladerAlert.HighTemperature -> context.getString(R.string.alert_high_temperature_detail, alert.temperature.toInt())
        is ForumsladerAlert.UsbDisabledByLight -> context.getString(R.string.alert_usb_disabled_by_light_detail)
        is ForumsladerAlert.UsbEnabledByLight -> context.getString(R.string.alert_usb_enabled_by_light_detail)
    }

    private fun emitMetrics(emitter: Emitter<DeviceEvent>, metrics: ForumsladerMetrics) {
        val metricContext = MetricContext(metrics, batteryEstimator.getEstimate())
        METRICS_REGISTRY.asSequence()
            .mapNotNull { spec ->
                spec.extract(metricContext)?.let { value ->
                    val values = if (spec.typeId == DataFieldId.BATTERY_LEVEL) {
                        buildBatteryDataPointValues(metricContext, value.toDouble())
                    } else {
                        mapOf(DataType.Field.SINGLE to value.toDouble())
                    }
                    OnDataPoint(
                        dataPoint = DataPoint(
                            dataTypeId = spec.dataTypeId,
                            values = values,
                            sourceId = device.uid
                        )
                    )
                }
            }
            .forEach(emitter::onNext)
        emitNativeSpeedIfEnabled(emitter, metrics)
    }

    private fun emitNativeSpeedIfEnabled(emitter: Emitter<DeviceEvent>, metrics: ForumsladerMetrics) {
        if (!sharedPrefs.getBoolean(KEY_EMIT_SPEED_SENSOR, DEFAULT_EMIT_SPEED_SENSOR)) return
        emitter.onNext(
            OnDataPoint(
                dataPoint = DataPoint(
                    dataTypeId = DataType.Source.SPEED,
                    values = mapOf(DataType.Field.SPEED to metrics.dynamics.speedMetersPerSecond.toDouble()),
                    sourceId = device.uid
                )
            )
        )
    }

    private fun buildBatteryDataPointValues(context: MetricContext, batteryLevel: Double): Map<String, Double> =
        buildMap {
            put(DataType.Field.SINGLE, batteryLevel)
            put(DataFieldId.FIELD_BATTERY_LEVEL, batteryLevel)
            put(DataFieldId.FIELD_CHARGE_STATE, context.metrics.power.chargeState.ordinal.toDouble())
            context.estimate?.estimatedRangeKm?.let { put(DataFieldId.FIELD_RANGE_KM, it.toDouble()) }
            context.estimate?.isSufficientForRoute?.let { put(DataFieldId.FIELD_ROUTE_SUFFICIENT, if (it) 1.0 else 0.0) }
        }

    fun setFitEmitter(emitter: Emitter<FitEffect>?) {
        Log.i(TAG, "setFitEmitter() for $address: hasEmitter=${emitter != null}")
        fitRecorder.fitEmitter = emitter
    }

    @RequiresPermission(Manifest.permission.BLUETOOTH_CONNECT)
    fun executeCommand(command: ForumsladerCommand) {
        val payload = when (command) {
            ForumsladerCommand.ResetDayDistance -> "FLT,7"
            ForumsladerCommand.ResetTourDistance -> "FLT,6"
            is ForumsladerCommand.UpdateConfig -> "FLT,9,${command.wheelsize},${command.poles}"
            is ForumsladerCommand.SetConsumerState -> "FLT,2"
            is ForumsladerCommand.EnterDfuMode -> "FLT,99"
        }
        val checksum = payload.fold(0) { acc, char -> acc xor char.code }.toString(16).uppercase().padStart(2, '0')
        val cmdBytes = $$"$$$payload*$$checksum\r\n".toByteArray(Charsets.US_ASCII)
        bleManager.writeCommand(cmdBytes)
        if (command is ForumsladerCommand.EnterDfuMode) {
            protocol.stopParameterRequestLoop()
            adapterScope.launch {
                bleManager.connectionState
                    .first { it == ConnectionStatus.DISCONNECTED }
                command.onDisconnected.complete(Unit)
            }
        } else {
            parser.resetConfigLoaded()
            protocol.startParameterRequestLoop()
        }
    }
}
