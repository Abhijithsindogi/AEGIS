# Verification and limitations

Measured on 2026-12-12 on the development machine. These are the actual results of the commands below, not a certification. AEGIS is an engineering pilot and is **not** certified for emergency use.

## What was executed

```powershell
.\gradlew.bat :app:assembleDebug :app:testDebugUnitTest
mvn -f backend/pom.xml verify          # JDK 21, Maven 3.9.11
python -m unittest discover -s geo -v
python geo/verify_region.py app/src/main/assets/pilot
```

| Check | Result |
| --- | --- |
| Android debug build | Success. `app/build/outputs/apk/debug/app-debug.apk`, 76,932,801 bytes. |
| Bundled pilot package | Geofabrik Southern Zone snapshot `2026-12-11T21:21:20Z`; 1,485 grid cells; 980 unique content-addressed cell objects plus `manifest.json` inside the APK's `assets/pilot/`. |
| Android unit tests | 16 tests, 0 failures, 0 errors. `RoutingTest` 12; `CacheIntegrationTest` 4. |
| Cache integration on real package | Install, incremental reinstall, moved centre, coverage change, storage-limit refusal and recovery all pass against the bundled OSM cells. Host cache decode measured **416 ms** for **132,495 nodes / 137,649 road segments** in a 15 km window. |
| Backend tests | 5 tests, 0 failures, 0 errors. `CapParserTest` 4 (CAP parsing, DTD rejection, non-public filtering, host allow-list); `AccountIntegrationTest` 1 (device provisioning and event idempotency on H2). |
| Geoprocessing tests | 6 access/grid tests OK. |
| Package self-check | 225 cells in the first 15 km region, 2,365,441 compressed bytes, 146,037 cell-edge records, 85 point facilities; a 3 km move reuses 195 cells and adds 15. |
| Connected device | Infinix X6876, Android 16. `:app:connectedDebugAndroidTest` ran 2/2 tests: `PilotAssetDeviceTest` verified declared sizes and SHA-256 for 60 packaged cells on the phone, decoded them, and routed between adjacent real nodes; `StorageTest` confirmed a simulation record survives a database reopen without network access. |
| On-device pilot flow | Installed the bundled package from **Offline maps** → `225 / 225 cells available`. Rendered a real 1,110 m route. **Show route alternatives** produced two genuine distinct paths: 2.2 km (+1.1 km) and 1.5 km (+0.3 km). Facilities listed mapped clinics/hospitals 216–377 m from the tested centre with OSM edit dates. |
| Visual theme | Black window/background, white body text, and orange brand rule, section markers, selected tab, route line, device ring and cached-cell grid. Screenshot pixel check found 21,514 orange and 19,875 white pixels on Home; the map screen's dominant colour is pure black with orange route/coverage and white roads. |
| Field-simple UI | On the phone, Home exposed only *Route to nearest hospital*, *Open map* and *More tools*; the map exposed *Set start on map*, *Travel: walking* and *More options* plus the orange *Show route alternatives* button when a route exists; SOS exposed one orange save button with the workflow switch as a text link. |

## Not verified

* **The on-device run was short.** It covered install, bundled-package loading, a short route, alternatives, facilities and visual theme on an Infinix X6876 running Android 16. A long walk/drive, background battery behaviour, screen-on GPS drain and varying network quality were not measured.
* **OS hand-off intents were not fired.** The dialler, SMS composer and browser intents are ordinary Android intents but were not launched, because that would leave the app during inspection.
* **No PostGIS-backed backend run.** The integration test uses H2. Production SQL uses `ST_GeomFromText`, `ST_DWithin`, `ST_Distance` and KNN ordering, so geospatial queries need a PostgreSQL/PostGIS deployment before they can be considered tested.
* **No live ingestion run against NDMA.** Parser and host restrictions are unit-tested; an actual scheduled fetch against `sachet.ndma.gov.in` depends on the authority's availability and was not performed in this build.
* **No live private-service sync.** The mobile outbox/Keystore path is implemented and the backend has tests, but an end-to-end HTTPS registration → upload → receipt → delete run was not performed.
* **Routing quality is not validated against ground truth.** Dijkstra and alternatives are tested on synthetic and real graphs for connectivity and exclusion rules, not for real-world travel times, turn restrictions or closure accuracy.
* **No flood, rainfall, elevation or satellite hazard model is active.** Only official NDMA CAP bulletins and operator-published road observations exist. Community reports never become automatic closures.
* **No push notifications.** The notification centre derives notices from local state; it cannot confirm delivery to a person or rescue service.
* **No BLE/Wi-Fi Direct peer mode, no background tracking, no 112 dispatch API.**
* **Release signing and store distribution are not configured.**

## Operational caveats

* Map data is © OpenStreetMap contributors (ODbL). Mapped facilities are not verified for operational status or capacity.
* Movement-triggered cache requests use foreground location only while the app is visible.
* Downloaded `.bin` cells are gzip-compressed by content; do not HTTP-content-encode them or the SHA-256 check will fail.
* If a provider changes a cell, the app refuses mismatched hashes and keeps the previous working cell.
