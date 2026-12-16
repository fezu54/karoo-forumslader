# Extension Streams & Native Speed Integration

`karoo-forumslader` exposes telemetry to Karoo OS and other third-party Karoo extensions (such as
`karoo-lupine-piko`) in two ways:

1. **Native Karoo Speed Sensor (`DataType.Source.SPEED`)** — recommended for speed consumers.
2. **Custom Extension Streams (`TYPE_EXT::karoo-forumslader::<typeId>`)** — for Forumslader-specific
   telemetry or direct subscription.

---

## 1. Native Karoo Speed Sensor (Recommended)

When **Emit as Karoo speed sensor** is enabled in the companion app's Configuration card (default:
`OFF`), `karoo-forumslader` emits `OnDataPoint` events on `DataType.Source.SPEED`
(`TYPE_SPD_SPEED_ID`) using `DataType.Field.SPEED` in **m/s** (including `0.0` at standstill).

Karoo OS fuses this wheel-derived speed into the standard `DataType.Type.SPEED` stream (and derived
distance/average speed/auto-pause metrics). Downstream extensions do not need any
Forumslader-specific code:

- Subscribe to `DataType.Type.SPEED`.
- Automatically receive accurate hub-dynamo speed when the Forumslader is connected and the toggle
  is enabled.
- Automatically fall back to GPS (or another paired speed sensor) when disconnected or toggled off.

> [!NOTE]
> Users who paired their Forumslader on an earlier version must remove and re-pair the Forumslader
once in Karoo **Settings > Sensors** so Karoo OS discovers `DataType.Source.SPEED`.

### Example: Consuming Speed in Another Extension (`karoo-ext`)

```kotlin
import io.hammerhead.karooext.KarooSystemService
import io.hammerhead.karooext.models.DataType
import io.hammerhead.karooext.models.OnStreamState
import io.hammerhead.karooext.models.StreamState

val consumerId = karooSystem.addConsumer(
    OnStreamState.StartStreaming(DataType.Type.SPEED)
) { event: OnStreamState ->
    val state = event.state
    if (state is StreamState.Streaming) {
        val speedMs = state.dataPoint.singleValue ?: return@addConsumer
        val speedKmh = speedMs * 3.6
        // Use speedMs / speedKmh
    }
}
```

---

## 2. Custom Extension Streams

All 16 Forumslader streams are always emitted while connected (independent of the native speed
toggle) using `DataType.dataTypeId("karoo-forumslader", typeId)`
(`TYPE_EXT::karoo-forumslader::<typeId>`). Every value in `DataPoint.values` is a `Double`.

| `typeId`              | Full `dataTypeId`                                  | Wire Unit     | Primary Field Key       | Notes                                                |
|:----------------------|:---------------------------------------------------|:--------------|:------------------------|:-----------------------------------------------------|
| `fl_battery_level`    | `TYPE_EXT::karoo-forumslader::fl_battery_level`    | `%` (`0–100`) | `DataType.Field.SINGLE` | Omitted when unknown; includes extra subfields below |
| `fl_battery_voltage`  | `TYPE_EXT::karoo-forumslader::fl_battery_voltage`  | `V`           | `DataType.Field.SINGLE` | Internal pack voltage                                |
| `fl_battery_current`  | `TYPE_EXT::karoo-forumslader::fl_battery_current`  | `mA`          | `DataType.Field.SINGLE` | Signed (`+` charging, `-` discharging)               |
| `fl_consumer_current` | `TYPE_EXT::karoo-forumslader::fl_consumer_current` | `mA`          | `DataType.Field.SINGLE` | USB / consumer draw                                  |
| `fl_speed`            | `TYPE_EXT::karoo-forumslader::fl_speed`            | `m/s`         | `DataType.Field.SINGLE` | Multiply by `3.6` for `km/h`                         |
| `fl_trip_distance`    | `TYPE_EXT::karoo-forumslader::fl_trip_distance`    | `m`           | `DataType.Field.SINGLE` | Current trip distance                                |
| `fl_frequency`        | `TYPE_EXT::karoo-forumslader::fl_frequency`        | `Hz`          | `DataType.Field.SINGLE` | Raw AC dynamo frequency                              |
| `fl_temperature`      | `TYPE_EXT::karoo-forumslader::fl_temperature`      | `°C`          | `DataType.Field.SINGLE` | Internal electronics temperature                     |
| `fl_generator_gear`   | `TYPE_EXT::karoo-forumslader::fl_generator_gear`   | `0–10`        | `DataType.Field.SINGLE` | Electronic switching stage                           |
| `fl_charge_state`     | `TYPE_EXT::karoo-forumslader::fl_charge_state`     | Ordinal `0–3` | `DataType.Field.SINGLE` | `0=STANDBY`, `1=CHARGING`, `2=DISCHARGING`, `3=FULL` |
| `fl_trip_energy`      | `TYPE_EXT::karoo-forumslader::fl_trip_energy`      | `Wh`          | `DataType.Field.SINGLE` | Energy generated/delivered this trip                 |
| `fl_tour_energy`      | `TYPE_EXT::karoo-forumslader::fl_tour_energy`      | `Wh`          | `DataType.Field.SINGLE` | Energy generated/delivered this tour                 |
| `fl_dynamo_power`     | `TYPE_EXT::karoo-forumslader::fl_dynamo_power`     | `W`           | `DataType.Field.SINGLE` | Electrical dynamo output power                       |
| `fl_odometer`         | `TYPE_EXT::karoo-forumslader::fl_odometer`         | `m`           | `DataType.Field.SINGLE` | Lifetime total distance                              |
| `fl_day_distance`     | `TYPE_EXT::karoo-forumslader::fl_day_distance`     | `m`           | `DataType.Field.SINGLE` | Daily distance counter                               |
| `fl_tour_distance`    | `TYPE_EXT::karoo-forumslader::fl_tour_distance`    | `m`           | `DataType.Field.SINGLE` | Multi-day tour distance counter                      |

### Multi-Field Subkeys for `fl_battery_level`

When `fl_battery_level` is emitted, `DataPoint.values` contains:

| Subkey                  | Type (`Double`) | Presence | Meaning                                               |
|:------------------------|:----------------|:---------|:------------------------------------------------------|
| `DataType.Field.SINGLE` | `0.0–100.0`     | Always   | Remaining battery percentage                          |
| `battery_level`         | `0.0–100.0`     | Always   | Remaining battery percentage                          |
| `charge_state`          | `0.0–3.0`       | Always   | `0=STANDBY`, `1=CHARGING`, `2=DISCHARGING`, `3=FULL`  |
| `range_km`              | `>= 0.0`        | Optional | Estimated remaining range in kilometers               |
| `route_sufficient`      | `1.0` or `0.0`  | Optional | `1.0` if battery covers active route, `0.0` otherwise |

### Example: Subscribing Directly to a Custom Stream

```kotlin
val forumsladerSpeedId = DataType.dataTypeId("karoo-forumslader", "fl_speed")

val consumerId = karooSystem.addConsumer(
    OnStreamState.StartStreaming(forumsladerSpeedId)
) { event: OnStreamState ->
    val state = event.state
    if (state is StreamState.Streaming) {
        val speedMs = state.dataPoint.values[DataType.Field.SINGLE]
            ?: state.dataPoint.singleValue
            ?: return@addConsumer
        val speedKmh = speedMs * 3.6
        // Use Forumslader hub speed directly
    }
}
```
