# NNL Sensor Logger

[![Android CI](https://github.com/GitBoseong/NNL_SensorLogger/actions/workflows/android.yml/badge.svg)](https://github.com/GitBoseong/NNL_SensorLogger/actions/workflows/android.yml)
[![Release](https://img.shields.io/github/v/release/GitBoseong/NNL_SensorLogger)](https://github.com/GitBoseong/NNL_SensorLogger/releases/latest)

Current release: **v0.3.0**

## Overview

NNL Sensor Logger is a Korean-language Android research data acquisition application. It combines the latest smartphone sensor, GNSS, BLE, and Wi-Fi observations into a buffered wide-format CSV stream generated on a configurable fixed-rate time grid.

The application does not implement PDR, trajectory reconstruction, radio-map generation, indoor positioning, or RF localization.

## Operating Modes

### Logging

Runs the acquisition service and displays session status without rendering a graph.

### Logging + Monitoring

Uses the same acquisition service and CSV writer while displaying a selected sensor waveform or RSSI observations for a selected BLE device or Wi-Fi AP, alongside session and input status.

Monitoring does not register additional sensors and does not create another logging loop.

## Fixed-Rate Logging

The logging rate defaults to 50 Hz (one CSV row every 20 ms). In either logging mode, use the dropdown to select 10, 25, 50, 100, or 200 Hz, or enter a custom whole-number rate from 1 through 200 Hz. At 200 Hz, CSV timestamps are 5 ms apart.

Sensor callbacks and CSV generation are separate:

```text
Android SensorEvent callbacks
        │
        ▼
Thread-safe latest-value store
        │
        ▼
Monotonic fixed-rate scheduler
        │
        ▼
Buffered asynchronous CSV writer
```

The app requests sensor callbacks at the selected CSV rate. The actual callback rate depends on the sensor and Android. When no newer callback is available, consecutive CSV rows contain the same latest value.

The fixed-rate scheduler uses a monotonic clock. CSV timestamps use a sample-index grid:

```text
timestamp = first_sample_epoch_ms + sample_index × period
```

At 50 Hz, timestamps therefore advance exactly as follows:

```text
1789816059280
1789816059300
1789816059320
1789816059340
```

Scheduling delays do not change the timestamp grid. The writer queue isolates file I/O from sensor callbacks and the fixed-rate scheduling thread.

## Default Sensors

| Sensor | CSV values | Default |
| --- | --- | --- |
| Accelerometer | `acc_x`, `acc_y`, `acc_z` | ON |
| Gyroscope | `gyro_x`, `gyro_y`, `gyro_z` | ON |
| Magnetometer | `mag_x`, `mag_y`, `mag_z` | ON |
| Game Rotation Vector | `grv_w`, `grv_x`, `grv_y`, `grv_z` | ON |
| Pressure | `pressure` | ON |

Unavailable sensors remain disabled. Additional device sensors can be selected from the Other Sensors dialog and receive session-specific value columns.

Android Game Rotation Vector callbacks expose X, Y, Z and scalar W. The CSV normalizes these components to W, X, Y, Z. The values are not treated as yaw, pitch, and roll.

## GNSS

GNSS defaults to ON when GPS capability is present. Its default CSV fields are:

- `latitude`
- `longitude`
- `altitude`

The latest fix is retained across fixed-rate CSV rows. Before the first fix, the fields remain empty; coordinates are never replaced with synthetic zero values.

Advanced GNSS fields default to OFF and are added to the session header only when selected:

- Horizontal accuracy
- Speed
- Bearing
- Vertical accuracy
- Speed accuracy
- Bearing accuracy
- Satellite count

The requested GNSS interval is approximately one second with a zero-meter minimum distance. The latest fix is written to exactly one fixed-grid row per second; GNSS columns stay empty in the intervening rows. Actual fixes still depend on the environment, hardware, and Android implementation.

## BLE

BLE logging defaults to OFF. Each discovered device receives its own session column:

- `BLE_<device name>/<MAC>`

Only RSSI is written inside the device column. Every delivered `ScanResult` is queued in arrival order and consumed one at a time by the fixed-rate CSV grid, so repeated advertisements from the same MAC are retained. The optional TJ-only filter accepts device names beginning with `TJ`. Scanning uses `SCAN_MODE_LOW_LATENCY` and does not control or block the CSV scheduler.

## Wi-Fi

Wi-Fi logging defaults to OFF. Each access point discovered during the session receives its own column in the reference-data format:

- `WIFI_<SSID>/<WiFi generation>/CH<channel>/<frequency>MHz/<BSSID>`

Wi-Fi acquisition starts when fixed-rate recording begins. The logger reads results only when Android reports a successful scan update. For each BSSID, it accepts observations from the recording period whose Android scan timestamp is newer than the last accepted one. An unchanged RSSI is recorded again when its observation timestamp advances. Each batch of fresh AP observations is written once to the next available CSV row. Other Wi-Fi cells stay empty. After a failed request or scan, the logger waits five seconds before retrying.

## CSV Format

A sensor session starts writing to public Downloads once the selected sensors and location are ready. The normal final filename is:

```text
Downloads/YYYYMMDD_HHMMSS_SessionName.csv
```

Android 10 and later use `MediaStore`. Android 7 through Android 9 use the public Downloads directory with legacy write permission.

Both sensor and cellular loggers publish the header at the start of recording, sync the first row, then flush and sync new rows approximately once per second and again on STOP. Every CSV starts with a UTF-8 BOM so Excel can recognize Korean text. A forced stop leaves the last synchronized rows readable in Downloads. Rows still in the queue or in an unfinished write can be lost.

Sensor-only sessions append directly to the final CSV. With BLE or Wi-Fi enabled, the recording is visible as `YYYYMMDD_HHMMSS_SessionName_live.csv`. Its `radio_rssi_json` column maps the full device identifiers to RSSI for each timestamp. On STOP the app streams the live CSV into a separate wide CSV with one column per discovered device. It removes the live CSV only after successfully publishing the wide file. An interruption during this conversion leaves the live CSV available.

Cellular Logging appends each cell observation to `cellular_log_TIMESTAMP.csv` throughout the session. The timestamp in this filename is the start time in epoch milliseconds.

The default header is:

```text
absolute_timestamp_ms,acc_x,acc_y,acc_z,gyro_x,gyro_y,gyro_z,mag_x,mag_y,mag_z,grv_w,grv_x,grv_y,grv_z,pressure,latitude,longitude,altitude
```

Example:

```csv
absolute_timestamp_ms,acc_x,acc_y,acc_z,gyro_x,gyro_y,gyro_z,mag_x,mag_y,mag_z,grv_w,grv_x,grv_y,grv_z,pressure,latitude,longitude,altitude
1789816059280,0.12,9.81,-0.21,0.01,-0.02,0.00,21.4,-3.1,42.8,0.998,0.012,-0.031,0.052,1008.42,37.1234567,127.1234567,45.2
1789816059300,0.11,9.80,-0.22,0.01,-0.02,0.00,21.4,-3.1,42.8,0.998,0.012,-0.031,0.052,1008.42,37.1234567,127.1234567,45.2
```

The default CSV excludes:

- `record_type`
- `source_timestamp_ns`
- `sensor_timestamp_ns`
- `sensor_type`
- `sensor_name`
- device and sensor metadata records

BLE and Wi-Fi columns are generated from devices actually discovered during the session. Advanced GNSS and additional-sensor columns are generated from settings selected before the session starts. Commas, quotes, carriage returns, and newlines in headers or optional text fields use standard CSV escaping.

## Background Logging

`LoggingService` owns the session. Activities only submit configuration, observe state, and send STOP. Screen-off, Home, another app, activity recreation, screen rotation, scrolling, and leaving the monitoring screen do not intentionally stop acquisition.

The service uses an ongoing notification and a `PARTIAL_WAKE_LOCK`. The wake lock supports CPU-side acquisition while the display is off and increases battery consumption. Force stop, reboot, process termination, severe resource pressure, and vendor power-management policies can still stop a session.

STOP performs the following cleanup:

1. Stop the fixed-rate row producer.
2. Unregister sensor and GNSS callbacks.
3. Stop BLE and Wi-Fi scanning.
4. Drain the write queue and sync the final rows. For a radio session, publish the wide CSV to Downloads.
5. Clear monitoring buffers.
6. Release the wake lock and foreground notification.

## Monitoring and Diagnostics

The monitor shows a rolling ten-second window, refreshed approximately ten times per second. The horizontal axis is relative to the present, with the newest observations on the right. Each sensor uses a fixed vertical scale. Pressure is centered on the rounded first reading for the session with a span of ±5 hPa. BLE advertisements and fresh Wi-Fi observations appear as timestamped dots on a fixed −120 to 0 dBm scale. The device selector lists up to 256 recently observed addresses per radio.

Debug builds emit rate diagnostics through the `NNL-Rate` Logcat tag:

```text
CSV logger: 50.00 Hz (50 rows)
Accelerometer callback: 104.30 Hz
Gyroscope callback: 102.70 Hz
```

The active-session screen also shows measured CSV rate and rows generated during the latest measurement window.

## Architecture

```text
LoggingActivity / MonitoringActivity
                │
                ▼
          LoggingService
      ┌─────────┼──────────┐
 SensorLogger GnssLogger  BLE/Wi-Fi
      └─────────┼──────────┘
                ▼
        LatestDataStore
                ▼
        FixedRateLogger
                ▼
      CsvWriter → Downloads
```

## Device Compatibility

The code uses Android API level, hardware feature, available sensor, and permission detection. It does not branch on manufacturer, model, sensor vendor, or chip name.

Target research devices include:

- Samsung Galaxy S20+
- Samsung Galaxy S22 Ultra
- Samsung Galaxy S26 Ultra
- Google Pixel 10 Pro
- Google Pixel 10 Pro XL
- Xiaomi Redmi 12C

No physical device has been verified in this repository revision. All listed models remain **Not tested**.

## Requirements

- minSdk 24
- targetSdk 37 (Android 17)
- compileSdk 37
- Android SDK Build Tools 37.0.0
- Android Studio Quail 4 | 2026.1.4 Patch 1 or later
- Android Gradle Plugin 9.2.1
- Gradle 9.7.1
- AGP built-in Kotlin 2.2.10 with Compose Compiler plugin 2.2.10
- JDK 17 toolchain / Java 17 bytecode target
- AndroidX Core KTX 1.19.0
- AndroidX Lifecycle Runtime KTX 2.11.0
- AndroidX Activity Compose 1.13.0
- Compose BOM 2026.09.00 and Material 3

## Permissions

| Permission | Purpose |
| --- | --- |
| `ACCESS_FINE_LOCATION` / `ACCESS_COARSE_LOCATION` | GNSS, Wi-Fi, and BLE scan access |
| `BLUETOOTH_SCAN` / `BLUETOOTH_CONNECT` | BLE scanning and device-address access on Android 12 and later |
| `NEARBY_WIFI_DEVICES` | Wi-Fi operations on Android 13 and later |
| `ACCESS_WIFI_STATE` / `CHANGE_WIFI_STATE` | Wi-Fi scan requests and results |
| `POST_NOTIFICATIONS` | Foreground-session notification on Android 13 and later |
| Foreground service permissions | Continuous sensor, location, and radio acquisition |
| `WAKE_LOCK` | Partial wake lock during an active session |
| `HIGH_SAMPLING_RATE_SENSORS` | High callback-rate requests where supported |
| `WRITE_EXTERNAL_STORAGE` | Public Downloads output on API 28 and earlier only |

## Build and Test

```text
gradlew.bat :app:testDebugUnitTest :app:assembleDebug :app:lintDebug
```

Unit tests verify:

- 3,000 consecutive 50 Hz timestamps have an exact 20 ms interval
- A generated 10-second CSV window contains 500 data rows
- A generated 60-second CSV contains 3,000 data rows
- Radio columns are absent when no radio is discovered
- BLE and Wi-Fi RSSI samples are consumed once instead of being repeated across fixed-rate rows
- Sparse radio samples expand into stable session-wide columns
- CSV escaping and session filename sanitization

These JVM tests validate the time-grid and CSV generation logic. They do not replace physical-device tests for screen-off behavior, sensor callback rates, GNSS, BLE, Wi-Fi, thermal load, or long-duration acquisition.

## Limitations

- A fixed CSV rate does not guarantee the same physical sensor ODR.
- Slow sensor callbacks can cause repeated values in consecutive rows.
- GNSS values are emitted at 1 Hz from the latest available fix; intervening fixed-rate rows remain empty.
- BLE fields consume one queued `ScanResult` per fixed-rate row in arrival order. Wi-Fi fields contain newly observed RSSI values from at most one successful scan update per row.
- Android and vendor power-management policies can interrupt background execution.
- Wi-Fi scan frequency is controlled by Android throttling.
- High rates and radio scanning increase power consumption and heat.
