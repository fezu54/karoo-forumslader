package org.happycode.karoo.forumslader.extension

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.View
import android.widget.RemoteViews
import androidx.core.content.ContextCompat
import io.hammerhead.karooext.KarooSystemService
import io.hammerhead.karooext.extension.DataTypeImpl
import io.hammerhead.karooext.internal.ViewEmitter
import io.hammerhead.karooext.models.DataType
import io.hammerhead.karooext.models.OnStreamState
import io.hammerhead.karooext.models.StreamState
import io.hammerhead.karooext.models.UserProfile
import io.hammerhead.karooext.models.ViewConfig
import org.happycode.karoo.forumslader.PreferencesConstants.DEFAULT_BATTERY_LOW_THRESHOLD
import org.happycode.karoo.forumslader.PreferencesConstants.KEY_BATTERY_LOW_THRESHOLD
import org.happycode.karoo.forumslader.PreferencesConstants.PREFS_NAME
import org.happycode.karoo.forumslader.R
import org.happycode.karoo.forumslader.adapters.ForumsladerDataFieldsAdapter.DataFieldId
import org.happycode.karoo.forumslader.application.estimation.BatteryEstimateStore
import org.happycode.karoo.forumslader.domain.ChargeState
import org.happycode.karoo.forumslader.domain.estimation.BatteryEstimate
import kotlin.math.roundToInt

class ForumsladerGraphicalDataType(
    extension: String,
    typeId: String = DataFieldId.BATTERY_LEVEL,
    private val timeProvider: () -> Long = System::currentTimeMillis,
    private val karooSystemFactory: (Context) -> KarooSystemService = { KarooSystemService(it) },
    private val estimateStore: BatteryEstimateStore = BatteryEstimateStore
) : DataTypeImpl(extension, typeId) {

    companion object {
        private const val KM_TO_MILES = 0.621371
        private const val THROTTLE_WINDOW_MS = 950L
    }

    internal data class BatteryViewState(
        val level: FieldContent.Numeric,
        val levelColorResId: Int,
        val range: FieldContent,
        val rangeColorResId: Int = R.color.karoo_text_primary,
        val unitColorResId: Int = R.color.karoo_text_secondary
    )

    private var lastEmitTimeMs = 0L
    private var pendingViews: RemoteViews? = null
    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }
    private var emitRunnable: Runnable? = null

    internal var isImperial: Boolean = false
        private set
    internal var lastStreamState: StreamState = StreamState.Searching
        private set
    internal var lowThreshold: Int = DEFAULT_BATTERY_LOW_THRESHOLD
        private set

    override fun startView(context: Context, config: ViewConfig, emitter: ViewEmitter) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        lowThreshold = prefs.getInt(KEY_BATTERY_LOW_THRESHOLD, DEFAULT_BATTERY_LOW_THRESHOLD)

        if (config.preview) {
            val previewState = BatteryViewState(
                level = FieldContent.Numeric(value = "85", unit = "%"),
                levelColorResId = R.color.karoo_battery_good,
                range = FieldContent.Numeric(value = "120", unit = context.getString(R.string.unit_km))
            )
            val views = createRemoteViews(context, config, previewState)
            emitter.updateView(views)
            return
        }

        isImperial = false
        lastStreamState = StreamState.Searching

        val karooSystem = karooSystemFactory(context)
        karooSystem.connect { connected ->
            if (connected) {
                val streamListenerId = karooSystem.addConsumer(OnStreamState.StartStreaming(dataTypeId)) { event: OnStreamState ->
                    handleStreamState(event, context, config, emitter)
                }

                val userProfileListenerId = karooSystem.addConsumer { profile: UserProfile ->
                    handleUserProfile(profile, context, config, emitter)
                }

                emitter.setCancellable {
                    emitRunnable?.let { mainHandler.removeCallbacks(it) }
                    pendingViews = null
                    karooSystem.removeConsumer(streamListenerId)
                    karooSystem.removeConsumer(userProfileListenerId)
                    karooSystem.disconnect()
                }
            }
        }
    }

    internal fun handleStreamState(
        event: OnStreamState,
        context: Context,
        config: ViewConfig,
        emitter: ViewEmitter
    ) {
        lastStreamState = event.state
        val state = createViewState(context, lastStreamState, isImperial, lowThreshold, estimateStore.estimateFlow.value)
        val views = createRemoteViews(context, config, state)
        postUpdateView(emitter, views)
    }

    internal fun handleUserProfile(
        profile: UserProfile,
        context: Context,
        config: ViewConfig,
        emitter: ViewEmitter
    ) {
        val imperial = profile.preferredUnit.distance == UserProfile.PreferredUnit.UnitType.IMPERIAL
        if (isImperial != imperial) {
            isImperial = imperial
            val state = createViewState(context, lastStreamState, isImperial, lowThreshold, estimateStore.estimateFlow.value)
            val views = createRemoteViews(context, config, state)
            postUpdateView(emitter, views)
        }
    }

    internal fun createViewState(
        context: Context,
        streamState: StreamState,
        isImperial: Boolean,
        lowThreshold: Int,
        estimate: BatteryEstimate? = estimateStore.estimateFlow.value
    ): BatteryViewState = when (streamState) {
        is StreamState.Streaming -> {
            val dataPoint = streamState.dataPoint
            val batteryLevel = dataPoint.values[DataFieldId.FIELD_BATTERY_LEVEL]
                ?: dataPoint.values[DataType.Field.SINGLE]
                ?: estimate?.remainingCapacityPct?.toDouble()

            val chargeStateOrdinal = dataPoint.values[DataFieldId.FIELD_CHARGE_STATE]?.toInt()
            val chargeState = chargeStateOrdinal?.let { ChargeState.entries.getOrNull(it) }
                ?: estimate?.chargeState
                ?: ChargeState.DISCHARGING

            val level = FieldContent.Numeric(
                value = batteryLevel?.toInt()?.toString() ?: "---",
                unit = if (chargeState == ChargeState.CHARGING) "⚡%" else "%"
            )
            val levelColorResId = batteryLevel?.toInt()?.let { resolveBatteryColor(it, lowThreshold) }
                ?: R.color.karoo_text_primary

            val rangeKm = dataPoint.values[DataFieldId.FIELD_RANGE_KM]
                ?: estimate?.estimatedRangeKm?.toDouble()
            val routeSufficient = dataPoint.values[DataFieldId.FIELD_ROUTE_SUFFICIENT]
                ?: estimate?.isSufficientForRoute?.let { if (it) 1.0 else 0.0 }
            val distanceUnit = if (isImperial) context.getString(R.string.unit_mi) else context.getString(R.string.unit_km)
            val suffix = when (routeSufficient) {
                1.0 -> " ✓"
                0.0 -> " !"
                else -> ""
            }

            val range = when {
                chargeState == ChargeState.CHARGING -> FieldContent.Label(context.getString(R.string.charge_state_charging))
                chargeState == ChargeState.FULL -> FieldContent.Label(context.getString(R.string.charge_state_full))
                rangeKm != null -> {
                    val displayRange = if (isImperial) rangeKm * KM_TO_MILES else rangeKm
                    FieldContent.Numeric(value = displayRange.roundToInt().toString(), unit = "$distanceUnit$suffix")
                }
                else -> FieldContent.Label(context.getString(R.string.battery_range_calc_short))
            }

            val rangeColorResId = when (chargeState) {
                ChargeState.CHARGING, ChargeState.FULL -> R.color.karoo_battery_good
                else -> R.color.karoo_text_primary
            }
            val unitColorResId = when (routeSufficient) {
                1.0 -> R.color.karoo_status_ok
                0.0 -> R.color.karoo_status_warn
                else -> R.color.karoo_text_secondary
            }

            BatteryViewState(
                level,
                levelColorResId,
                range,
                rangeColorResId,
                unitColorResId
            )
        }
        is StreamState.Searching -> BatteryViewState(
            level = FieldContent.Numeric(value = "---", unit = "%"),
            levelColorResId = R.color.karoo_text_primary,
            range = FieldContent.Label(context.getString(R.string.status_searching))
        )
        is StreamState.NotAvailable -> BatteryViewState(
            level = FieldContent.Numeric(value = "---", unit = "%"),
            levelColorResId = R.color.karoo_text_primary,
            range = FieldContent.Label(context.getString(R.string.status_not_available))
        )
        is StreamState.Idle -> BatteryViewState(
            level = FieldContent.Numeric(value = "---", unit = "%"),
            levelColorResId = R.color.karoo_text_primary,
            range = FieldContent.Label("---")
        )
    }

    internal fun resolveBatteryColor(level: Int, lowThreshold: Int): Int = when {
        level <= lowThreshold -> R.color.karoo_battery_low
        level <= 50 -> R.color.karoo_battery_medium
        else -> R.color.karoo_battery_good
    }

    internal fun createRemoteViews(
        context: Context,
        config: ViewConfig,
        state: BatteryViewState
    ): RemoteViews = RemoteViews(context.packageName, R.layout.custom_data_field_battery).apply {
        val density = context.resources.displayMetrics.density.coerceAtLeast(1.0f)
        val sizer = BatteryFieldTextSizer(config.toFieldBounds(density))
        val sizes = sizer.calculate(state.level, state.range)

        setTextViewText(R.id.battery_level_value, state.level.value)
        setTextViewTextSize(R.id.battery_level_value, TypedValue.COMPLEX_UNIT_SP, sizes.digitSizeSp)
        setTextColor(R.id.battery_level_value, ContextCompat.getColor(context, state.levelColorResId))

        setTextViewText(R.id.battery_level_unit, state.level.unit)
        setTextViewTextSize(R.id.battery_level_unit, TypedValue.COMPLEX_UNIT_SP, sizes.unitSizeSp)

        when (val range = state.range) {
            is FieldContent.Numeric -> {
                setTextViewText(R.id.battery_range_value, range.value)
                setTextViewText(R.id.battery_range_unit, range.unit)
                setViewVisibility(
                    R.id.battery_range_unit,
                    if (range.unit.isNotEmpty()) View.VISIBLE else View.GONE
                )
            }
            is FieldContent.Label -> {
                setTextViewText(R.id.battery_range_value, range.text)
                setTextViewText(R.id.battery_range_unit, "")
                setViewVisibility(R.id.battery_range_unit, View.GONE)
            }
        }
        setTextViewTextSize(R.id.battery_range_value, TypedValue.COMPLEX_UNIT_SP, sizes.rangeValueSizeSp)
        setTextColor(R.id.battery_range_value, ContextCompat.getColor(context, state.rangeColorResId))
        setTextViewTextSize(R.id.battery_range_unit, TypedValue.COMPLEX_UNIT_SP, sizes.unitSizeSp)
        setTextColor(R.id.battery_range_unit, ContextCompat.getColor(context, state.unitColorResId))
    }

    private fun ViewConfig.toFieldBounds(density: Float) = FieldBounds(
        widthDp = viewSize.first / density,
        heightDp = viewSize.second / density,
        configTextSize = textSize,
        isCompact = gridSize.first < 50
    )

    private fun postUpdateView(emitter: ViewEmitter, views: RemoteViews) {
        val now = timeProvider()
        val elapsed = now - lastEmitTimeMs
        if (elapsed >= THROTTLE_WINDOW_MS) {
            emitRunnable?.let { mainHandler.removeCallbacks(it) }
            emitter.updateView(views)
            lastEmitTimeMs = now
            pendingViews = null
        } else {
            pendingViews = views
            emitRunnable?.let { mainHandler.removeCallbacks(it) }
            val runnable = Runnable {
                pendingViews?.let { v ->
                    emitter.updateView(v)
                    lastEmitTimeMs = timeProvider()
                    pendingViews = null
                }
            }
            emitRunnable = runnable
            mainHandler.postDelayed(runnable, THROTTLE_WINDOW_MS - elapsed)
        }
    }
}
