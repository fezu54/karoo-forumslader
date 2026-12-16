package org.happycode.karoo.forumslader.ui.main

import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import android.os.Process
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.core.content.edit
import androidx.lifecycle.viewmodel.compose.viewModel
import io.hammerhead.karooext.KarooSystemService
import io.hammerhead.karooext.models.DataPoint
import io.hammerhead.karooext.models.DataType
import io.hammerhead.karooext.models.OnStreamState
import io.hammerhead.karooext.models.StreamState
import io.hammerhead.karooext.models.UserProfile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.happycode.karoo.forumslader.PreferencesConstants.DEFAULT_AUTO_DISABLE_USB_ON_LIGHT
import org.happycode.karoo.forumslader.PreferencesConstants.DEFAULT_BATTERY_LOW_THRESHOLD
import org.happycode.karoo.forumslader.PreferencesConstants.DEFAULT_EMIT_SPEED_SENSOR
import org.happycode.karoo.forumslader.PreferencesConstants.DEFAULT_HIGH_TEMP_THRESHOLD
import org.happycode.karoo.forumslader.PreferencesConstants.KEY_AUTO_DISABLE_USB_ON_LIGHT
import org.happycode.karoo.forumslader.PreferencesConstants.KEY_BATTERY_LOW_THRESHOLD
import org.happycode.karoo.forumslader.PreferencesConstants.KEY_EMIT_SPEED_SENSOR
import org.happycode.karoo.forumslader.PreferencesConstants.KEY_HIGH_TEMP_THRESHOLD
import org.happycode.karoo.forumslader.PreferencesConstants.KEY_LOCKED_MAC_ADDRESS
import org.happycode.karoo.forumslader.PreferencesConstants.KEY_POLES
import org.happycode.karoo.forumslader.PreferencesConstants.KEY_VERSION
import org.happycode.karoo.forumslader.PreferencesConstants.KEY_WHEEL_SIZE
import org.happycode.karoo.forumslader.PreferencesConstants.PREFS_NAME
import org.happycode.karoo.forumslader.R
import org.happycode.karoo.forumslader.adapters.ForumsladerDataFieldsAdapter.DataFieldId
import org.happycode.karoo.forumslader.adapters.network.CoroutineLogServer
import org.happycode.karoo.forumslader.adapters.network.FirmwareDownloader
import org.happycode.karoo.forumslader.adapters.storage.PublicStorageAdapter
import org.happycode.karoo.forumslader.application.estimation.BatteryEstimateStore
import org.happycode.karoo.forumslader.application.health.BatteryHealthStore
import org.happycode.karoo.forumslader.application.health.RecordBatteryHealthUseCase
import org.happycode.karoo.forumslader.application.CsvLoggerProvider
import org.happycode.karoo.forumslader.application.ForumsladerStateStore
import org.happycode.karoo.forumslader.application.LogServerGateway
import org.happycode.karoo.forumslader.application.LogcatDumper
import org.happycode.karoo.forumslader.application.PublicStorageGateway
import org.happycode.karoo.forumslader.domain.estimation.BatteryEstimate
import org.happycode.karoo.forumslader.domain.health.BatteryHealthSummary
import org.happycode.karoo.forumslader.domain.CommandBus
import org.happycode.karoo.forumslader.domain.DfuState
import org.happycode.karoo.forumslader.domain.ForumsladerCommand
import org.happycode.karoo.forumslader.extension.health.RoomBatteryHealthRepository
import org.happycode.karoo.forumslader.framework.DfuUpdateServiceProvider
import org.happycode.karoo.forumslader.framework.persistence.ForumsladerDatabase
import org.happycode.karoo.forumslader.model.ForumsladerVersion
import org.happycode.karoo.forumslader.theme.AppTheme
import org.happycode.karoo.forumslader.ui.main.components.AlertsConfigCard
import org.happycode.karoo.forumslader.ui.main.components.BatteryEstimateCard
import org.happycode.karoo.forumslader.ui.main.components.BatteryHealthCard
import org.happycode.karoo.forumslader.ui.main.components.ConfigCard
import org.happycode.karoo.forumslader.ui.main.components.DistanceMetricsCard
import org.happycode.karoo.forumslader.ui.main.components.FirmwareUpdateCard
import org.happycode.karoo.forumslader.ui.main.components.LogExportCard
import org.happycode.karoo.forumslader.ui.main.components.MissingStreamsWarning
import org.happycode.karoo.forumslader.ui.main.components.PowerMetricsCard
import org.happycode.karoo.forumslader.ui.main.components.StatusCard

@Composable
fun MainScreen(
    sharedUri: Uri? = null,
    karooSystemFactory: (Context) -> KarooSystemService = { KarooSystemService(it) }
) {
    val context = LocalContext.current
    val karooSystem = remember { karooSystemFactory(context) }
    var connected by remember { mutableStateOf(false) }
    val metrics = remember { mutableStateMapOf<String, Double>() }
    var userProfile by remember { mutableStateOf<UserProfile?>(null) }
    val streamStates = remember { mutableStateMapOf<String, StreamState>() }
    val estimate by BatteryEstimateStore.estimateFlow.collectAsState(null)
    val batteryHealth by BatteryHealthStore.summaryFlow.collectAsState(null)
    LaunchedEffect(Unit) {
        if (BatteryHealthStore.summaryFlow.value == null) {
            val summary = withContext(Dispatchers.IO) {
                val repository = RoomBatteryHealthRepository(
                    ForumsladerDatabase.getInstance(context).batteryHealthDao()
                )
                RecordBatteryHealthUseCase(repository = repository).loadHistory()
            }
            if (BatteryHealthStore.summaryFlow.value == null && summary != null) {
                BatteryHealthStore.updateSummary(summary)
            }
        }
    }
    val dfuViewModel = viewModel { DfuViewModel(DfuUpdateServiceProvider.getInstance(context)) }
    val dfuState by dfuViewModel.state.collectAsState()
    val hasMissingStreams by remember {
        derivedStateOf {
            val hasActive = streamStates.values.any { it is StreamState.Streaming || it is StreamState.Searching }
            val hasMissing = streamStates.values.any { it is StreamState.NotAvailable }
            hasActive && hasMissing
        }
    }

    val sensorState by remember {
        derivedStateOf {
            when {
                streamStates.values.any { it is StreamState.Streaming } ->
                    streamStates.values.first { it is StreamState.Streaming }
                streamStates.values.any { it is StreamState.Searching } ->
                    StreamState.Searching
                streamStates.values.isNotEmpty() && streamStates.values.all { it is StreamState.NotAvailable } ->
                    StreamState.NotAvailable
                else -> StreamState.Idle
            }
        }
    }

    val prefs = remember { context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE) }
    var wheelsize by remember { mutableIntStateOf(prefs.getInt(KEY_WHEEL_SIZE, 2200)) }
    var poles by remember { mutableIntStateOf(prefs.getInt(KEY_POLES, 14)) }
    var versionKey by remember {
        mutableStateOf(
            prefs.getString(KEY_VERSION, "unknown") ?: "unknown"
        )
    }
    var lockedMacAddress by remember { mutableStateOf(prefs.getString(KEY_LOCKED_MAC_ADDRESS, null)) }
    var batteryLowThreshold by remember { mutableIntStateOf(prefs.getInt(KEY_BATTERY_LOW_THRESHOLD, DEFAULT_BATTERY_LOW_THRESHOLD)) }
    var highTempThreshold by remember { mutableFloatStateOf(prefs.getFloat(KEY_HIGH_TEMP_THRESHOLD, DEFAULT_HIGH_TEMP_THRESHOLD)) }
    var autoDisableUsbOnLight by remember {
        mutableStateOf(prefs.getBoolean(KEY_AUTO_DISABLE_USB_ON_LIGHT, DEFAULT_AUTO_DISABLE_USB_ON_LIGHT))
    }
    var emitSpeedSensor by remember {
        mutableStateOf(prefs.getBoolean(KEY_EMIT_SPEED_SENSOR, DEFAULT_EMIT_SPEED_SENSOR))
    }

    DisposableEffect(prefs) {
        val listener =
            SharedPreferences.OnSharedPreferenceChangeListener { sharedPreferences, key ->
                when (key) {
                    KEY_WHEEL_SIZE -> wheelsize = sharedPreferences.getInt(KEY_WHEEL_SIZE, 2200)
                    KEY_POLES -> poles = sharedPreferences.getInt(KEY_POLES, 14)
                    KEY_VERSION -> versionKey =
                        sharedPreferences.getString(KEY_VERSION, "unknown") ?: "unknown"
                    KEY_LOCKED_MAC_ADDRESS -> lockedMacAddress =
                        sharedPreferences.getString(KEY_LOCKED_MAC_ADDRESS, null)
                    KEY_BATTERY_LOW_THRESHOLD -> batteryLowThreshold =
                        sharedPreferences.getInt(KEY_BATTERY_LOW_THRESHOLD, 20)
                    KEY_HIGH_TEMP_THRESHOLD -> highTempThreshold =
                        sharedPreferences.getFloat(KEY_HIGH_TEMP_THRESHOLD, DEFAULT_HIGH_TEMP_THRESHOLD)
                    KEY_AUTO_DISABLE_USB_ON_LIGHT -> autoDisableUsbOnLight =
                        sharedPreferences.getBoolean(KEY_AUTO_DISABLE_USB_ON_LIGHT, DEFAULT_AUTO_DISABLE_USB_ON_LIGHT)
                    KEY_EMIT_SPEED_SENSOR -> emitSpeedSensor =
                        sharedPreferences.getBoolean(KEY_EMIT_SPEED_SENSOR, DEFAULT_EMIT_SPEED_SENSOR)
                }
            }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        onDispose {
            prefs.unregisterOnSharedPreferenceChangeListener(listener)
        }
    }

    DisposableEffect(karooSystem) {
        karooSystem.connect { connected = it }

        val extensionId = "karoo-forumslader"
        val types = listOf(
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
            DataFieldId.TOUR_DISTANCE
        )

        val listeners = mutableListOf<String>()

        listeners.add(karooSystem.addConsumer { profile: UserProfile ->
            userProfile = profile
        })

        types.forEach { typeId ->
            val dataTypeId = DataType.dataTypeId(extensionId, typeId)
            listeners.add(karooSystem.addConsumer(OnStreamState.StartStreaming(dataTypeId)) { event: OnStreamState ->
                streamStates[typeId] = event.state
                (event.state as? StreamState.Streaming)?.dataPoint?.values?.get(DataType.Field.SINGLE)
                    ?.let { value ->
                        metrics[typeId] = value
                    }
            })
        }

        onDispose {
            listeners.forEach { karooSystem.removeConsumer(it) }
            karooSystem.disconnect()
        }
    }

    val configLoaded by ForumsladerStateStore.isConfigLoadedFlow.collectAsState(false)

    val coroutineScope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    val telemetryDir = remember { context.filesDir.toPath().resolve("telemetry") }
    val csvLogger = remember { CsvLoggerProvider.getInstance(telemetryDir) }
    val logcatDumper = remember { LogcatDumper(telemetryDir) }
    val publicStorageGateway: PublicStorageGateway = remember { PublicStorageAdapter(context) }
    val firmwareDownloader = remember { FirmwareDownloader(context) }
    var downloadedFirmwareUri by remember { mutableStateOf<Uri?>(null) }
    var isDownloadingLatest by remember { mutableStateOf(false) }

    var csvRowCount by remember { mutableIntStateOf(csvLogger.getRowCount()) }
    var csvFileSize by remember { mutableLongStateOf(csvLogger.getFileSize()) }
    var logExportStatusResId by remember { mutableStateOf<Int?>(null) }
    val logExportStatus = logExportStatusResId?.let { stringResource(it) }

    val serverGateway: LogServerGateway = remember {
        CoroutineLogServer(
            scope = coroutineScope,
            getLogcatPath = {
                logcatDumper.dumpLogcat(Process.myPid())
            },
            getCsvPath = {
                csvLogger.getCsvPath()
            }
        )
    }

    val isServerRunning by serverGateway.isRunning.collectAsState()
    val serverUrl by serverGateway.serverUrl.collectAsState()
    val downloadCompleteMessage = stringResource(R.string.status_download_complete)
    val downloadFailedFormat = stringResource(R.string.status_download_failed)

    DisposableEffect(Unit) {
        onDispose {
            serverGateway.stop()
        }
    }

    MainScreenContent(
        connected = connected,
        configLoaded = configLoaded,
        sensorState = sensorState,
        hasMissingStreams = hasMissingStreams,
        metrics = metrics,
        userProfile = userProfile,
        estimate = estimate,
        batteryHealth = batteryHealth,
        wheelsize = wheelsize,
        poles = poles,
        versionKey = versionKey,
        lockedMacAddress = lockedMacAddress,
        batteryLowThreshold = batteryLowThreshold,
        highTempThreshold = highTempThreshold,
        autoDisableUsbOnLight = autoDisableUsbOnLight,
        emitSpeedSensor = emitSpeedSensor,
        csvRowCount = csvRowCount,
        csvFileSize = csvFileSize,
        isServerRunning = isServerRunning,
        serverUrl = serverUrl,
        logExportStatus = logExportStatus,
        sharedUri = downloadedFirmwareUri ?: sharedUri,
        dfuState = dfuState,
        isDownloadingLatest = isDownloadingLatest,
        snackbarHostState = snackbarHostState,
        onStartUpdate = dfuViewModel::startUpdate,
        onDownloadLatest = {
            coroutineScope.launch {
                isDownloadingLatest = true
                try {
                    firmwareDownloader.downloadLatest()
                        .onSuccess { uri ->
                            downloadedFirmwareUri = uri
                            snackbarHostState.showSnackbar(downloadCompleteMessage)
                        }
                        .onFailure { error ->
                            snackbarHostState.showSnackbar(
                                downloadFailedFormat.format(error.localizedMessage ?: "")
                            )
                        }
                } finally {
                    isDownloadingLatest = false
                }
            }
        },
        onCancelUpdate = dfuViewModel::cancelUpdate,
        onReset = dfuViewModel::reset,
        onConfigUpdate = { ws, p ->
            CommandBus.sendCommand(ForumsladerCommand.UpdateConfig(ws, p))
        },
        onForgetDevice = {
            prefs.edit { putString(KEY_LOCKED_MAC_ADDRESS, null) }
        },
        onBatteryLowThresholdChange = {
            prefs.edit { putInt(KEY_BATTERY_LOW_THRESHOLD, it) }
        },
        onHighTempThresholdChange = {
            prefs.edit { putFloat(KEY_HIGH_TEMP_THRESHOLD, it) }
        },
        onAutoDisableUsbOnLightChange = {
            prefs.edit { putBoolean(KEY_AUTO_DISABLE_USB_ON_LIGHT, it) }
        },
        onEmitSpeedSensorChange = {
            prefs.edit { putBoolean(KEY_EMIT_SPEED_SENSOR, it) }
        },
        onResetDayDistance = {
            CommandBus.sendCommand(ForumsladerCommand.ResetDayDistance)
        },
        onResetTourDistance = {
            CommandBus.sendCommand(ForumsladerCommand.ResetTourDistance)
        },
        onSaveToUsb = {
            coroutineScope.launch(Dispatchers.IO) {
                val logcatPath = logcatDumper.dumpLogcat(Process.myPid())
                val logcatResult = publicStorageGateway.exportToPublicStorage(logcatPath, "forumslader-logcat.txt")
                val csvResult = csvLogger.getCsvPath()?.let { csvPath ->
                    publicStorageGateway.exportToPublicStorage(csvPath, "telemetry.csv")
                }
                val isSuccess = logcatResult.isSuccess && (csvResult == null || csvResult.isSuccess)
                logExportStatusResId = if (isSuccess) {
                    R.string.status_usb_exported
                } else {
                    R.string.status_usb_export_failed
                }
                csvRowCount = csvLogger.getRowCount()
                csvFileSize = csvLogger.getFileSize()
            }
        },
        onToggleServer = {
            if (isServerRunning) {
                serverGateway.stop()
            } else {
                coroutineScope.launch(Dispatchers.IO) {
                    logcatDumper.dumpLogcat(Process.myPid())
                    serverGateway.start(port = 8080)
                    csvRowCount = csvLogger.getRowCount()
                    csvFileSize = csvLogger.getFileSize()
                }
            }
        },
        onClearLogs = {
            csvLogger.clear()
            logcatDumper.clear()
            csvRowCount = 0
            csvFileSize = 0L
            logExportStatusResId = R.string.status_logs_cleared
        }
    )
}

@Composable
fun MainScreenContent(
    connected: Boolean,
    configLoaded: Boolean,
    sensorState: StreamState,
    hasMissingStreams: Boolean = false,
    metrics: Map<String, Double>,
    userProfile: UserProfile?,
    estimate: BatteryEstimate?,
    batteryHealth: BatteryHealthSummary? = null,
    wheelsize: Int,
    poles: Int,
    versionKey: String,
    lockedMacAddress: String?,
    batteryLowThreshold: Int,
    highTempThreshold: Float,
    autoDisableUsbOnLight: Boolean = DEFAULT_AUTO_DISABLE_USB_ON_LIGHT,
    emitSpeedSensor: Boolean = DEFAULT_EMIT_SPEED_SENSOR,
    csvRowCount: Int = 0,
    csvFileSize: Long = 0L,
    isServerRunning: Boolean = false,
    serverUrl: String? = null,
    logExportStatus: String? = null,
    sharedUri: Uri? = null,
    dfuState: DfuState = DfuState.Idle,
    isDownloadingLatest: Boolean = false,
    snackbarHostState: SnackbarHostState = remember { SnackbarHostState() },
    onStartUpdate: (Uri) -> Unit = {},
    onDownloadLatest: () -> Unit = {},
    onCancelUpdate: () -> Unit = {},
    onReset: () -> Unit = {},
    onConfigUpdate: (Int, Int) -> Unit,
    onForgetDevice: () -> Unit,
    onBatteryLowThresholdChange: (Int) -> Unit,
    onHighTempThresholdChange: (Float) -> Unit,
    onAutoDisableUsbOnLightChange: (Boolean) -> Unit = {},
    onEmitSpeedSensorChange: (Boolean) -> Unit = {},
    onResetDayDistance: () -> Unit,
    onResetTourDistance: () -> Unit,
    onSaveToUsb: () -> Unit = {},
    onToggleServer: () -> Unit = {},
    onClearLogs: () -> Unit = {}
) {
    Scaffold(
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) }
    ) { padding ->
        val showFirmware = versionKey != ForumsladerVersion.V5.key
        val pageCount = if (showFirmware) 8 else 7
        val pagerState = rememberPagerState(pageCount = { pageCount })

        Column(modifier = Modifier.fillMaxSize().padding(padding)) {
            HorizontalPager(
                state = pagerState,
                modifier = Modifier.weight(1f)
            ) { page ->
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    contentAlignment = Alignment.TopCenter
                ) {
                    when (page) {
                        0 -> Column(
                            modifier = Modifier.fillMaxSize(),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            if (hasMissingStreams) {
                                MissingStreamsWarning()
                            }
                            StatusCard(connected = connected, sensorState = sensorState)
                            BatteryEstimateCard(
                                estimate = estimate,
                                batteryLevel = metrics[DataFieldId.BATTERY_LEVEL]
                            )
                        }
                        1 -> PowerMetricsCard(
                            metrics = metrics,
                            userProfile = userProfile
                        )
                        2 -> DistanceMetricsCard(
                            metrics = metrics,
                            userProfile = userProfile,
                            connected = connected && configLoaded,
                            onResetDayDistance = onResetDayDistance,
                            onResetTourDistance = onResetTourDistance
                        )
                        3 -> BatteryHealthCard(summary = batteryHealth)
                        4 -> ConfigCard(
                            wheelsize = wheelsize,
                            poles = poles,
                            versionKey = versionKey,
                            lockedMacAddress = lockedMacAddress,
                            autoDisableUsbOnLight = autoDisableUsbOnLight,
                            onAutoDisableUsbOnLightChange = onAutoDisableUsbOnLightChange,
                            emitSpeedSensor = emitSpeedSensor,
                            onEmitSpeedSensorChange = onEmitSpeedSensorChange,
                            onConfigUpdate = onConfigUpdate,
                            onForgetDevice = onForgetDevice
                        )
                        5 -> AlertsConfigCard(
                            batteryLowThreshold = batteryLowThreshold,
                            highTempThreshold = highTempThreshold,
                            onBatteryLowThresholdChange = onBatteryLowThresholdChange,
                            onHighTempThresholdChange = onHighTempThresholdChange
                        )
                        6 -> if (showFirmware) {
                            FirmwareUpdateCard(
                                dfuState = dfuState,
                                sharedUri = sharedUri,
                                isDownloadingLatest = isDownloadingLatest,
                                onStartUpdate = onStartUpdate,
                                onDownloadLatest = onDownloadLatest,
                                onCancelUpdate = onCancelUpdate,
                                onReset = onReset
                            )
                        } else {
                            LogExportCard(
                                csvRowCount = csvRowCount,
                                csvFileSize = csvFileSize,
                                isServerRunning = isServerRunning,
                                serverUrl = serverUrl,
                                statusMessage = logExportStatus,
                                onSaveToUsb = onSaveToUsb,
                                onToggleServer = onToggleServer,
                                onClearLogs = onClearLogs
                            )
                        }
                        7 -> LogExportCard(
                            csvRowCount = csvRowCount,
                            csvFileSize = csvFileSize,
                            isServerRunning = isServerRunning,
                            serverUrl = serverUrl,
                            statusMessage = logExportStatus,
                            onSaveToUsb = onSaveToUsb,
                            onToggleServer = onToggleServer,
                            onClearLogs = onClearLogs
                        )
                    }
                }
            }

            // Page indicator with elongated active pill
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(bottom = 10.dp, top = 4.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically
            ) {
                repeat(pageCount) { iteration ->
                    val isSelected = pagerState.currentPage == iteration
                    val color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
                    val width = if (isSelected) 16.dp else 6.dp
                    Box(
                        modifier = Modifier
                            .padding(horizontal = 2.dp)
                            .size(width = width, height = 6.dp)
                            .background(color, RoundedCornerShape(3.dp))
                    )
                }
            }
        }
    }
}

@Preview(showBackground = true, widthDp = 256, heightDp = 426)
@Composable
fun MainScreenPreview() {
    AppTheme {
        MainScreenContent(
            connected = true,
            configLoaded = true,
            sensorState = StreamState.Streaming(
                DataPoint(
                    "",
                    emptyMap(),
                    ""
                )
            ),
            hasMissingStreams = false,
            metrics = mapOf(
                DataFieldId.BATTERY_LEVEL to 85.0,
                DataFieldId.SPEED to 7.05 // ~25.4 km/h
            ),
            userProfile = null,
            estimate = null,
            wheelsize = 2200,
            poles = 14,
            versionKey = "v6",
            lockedMacAddress = "00:11:22:33:44:55",
            batteryLowThreshold = DEFAULT_BATTERY_LOW_THRESHOLD,
            highTempThreshold = DEFAULT_HIGH_TEMP_THRESHOLD,
            autoDisableUsbOnLight = false,
            emitSpeedSensor = false,
            csvRowCount = 120,
            csvFileSize = 4096L,
            isServerRunning = false,
            serverUrl = null,
            logExportStatus = null,
            onConfigUpdate = { _, _ -> },
            onForgetDevice = {},
            onBatteryLowThresholdChange = {},
            onHighTempThresholdChange = {},
            onAutoDisableUsbOnLightChange = {},
            onResetDayDistance = {},
            onResetTourDistance = {},
            onSaveToUsb = {},
            onToggleServer = {},
            onClearLogs = {}
        )
    }
}
