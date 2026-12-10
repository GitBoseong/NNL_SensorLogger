# Changelog

All notable changes to NNL Sensor Logger are documented in this file.

## [0.3.0] - 2026-12-10

- Added cellular and GPS logging with a dedicated CSV in Downloads.
- Sensor and cellular loggers sync CSV data during capture, approximately once per second. Interrupted radio sessions retain a readable live CSV. Normal stops export the wide radio columns.
- CSV files include a UTF-8 BOM for Korean names in Excel.
- The logging rate defaults to 50 Hz, with a dropdown and custom rates up to 200 Hz.
- Wi-Fi columns contain fresh per-AP observations from successful scan updates. Cached observations leave the corresponding cells empty.
- Live plots scroll over a fixed ten-second window with labeled axes, a grid and fixed vertical scales. BLE and Wi-Fi plots show timestamped RSSI observations for the selected device or AP.

## [0.2.0] - 2026-09-19

### Added

- Configurable 1–400 Hz fixed-rate CSV logging with 10, 25, 50, 100, and 200 Hz presets.
- Foreground logging service with wake-lock support and background-safe session controls.
- GPS and selected-sensor readiness gate before CSV creation begins.
- One-hertz GNSS output using the latest latitude, longitude, altitude, and optional fields.
- Dynamic wide BLE and Wi-Fi RSSI columns discovered during each session.
- Optional case-sensitive `TJ`-prefix BLE beacon filter.
- BLE `ScanResult` queue that preserves callback arrival order on the fixed-rate CSV grid.
- Live sensor waveform and source-status monitoring mode.
- Korean application interface and concise descriptions for selectable sensor types.
- Unit tests for time-grid, CSV, storage, readiness, BLE ordering, and TJ filtering.
- GitHub Actions checks for unit tests, Android Lint, and debug APK assembly.

### Changed

- CSV files are finalized into the public Downloads folder.
- UI was rebuilt with a simplified Material 3 card layout.
- Android toolchain was updated to compile/target SDK 37, Java 17, AGP 9.4.1, and Gradle 9.7.1.
- Legacy activity-specific loggers were replaced by modular sensor, GNSS, BLE, Wi-Fi, storage, and monitoring components.

## [0.1.0]

- Initial Android sensor, GPS, BLE/Arduino, Wi-Fi radio-map, and PDR experiments.

[0.3.0]: https://github.com/GitBoseong/NNL_SensorLogger/releases/tag/v0.3.0
[0.2.0]: https://github.com/GitBoseong/NNL_SensorLogger/releases/tag/v0.2.0
[0.1.0]: https://github.com/GitBoseong/NNL_SensorLogger/tree/v0.1.0
