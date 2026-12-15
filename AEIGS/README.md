# AEGIS — Intelligent Disaster Survival & Navigation System

**From Disaster Awareness to Intelligent Survival.** Android engineering pilot for the Mangaluru–Moodbidri area, Karnataka. See [verification and limitations](docs/verification.md) before relying on a feature.

## Run the pilot

Install the debug APK on Android 8.0 or later: `adb install -r app/build/outputs/apk/debug/app-debug.apk`. Open **AEGIS → Home → Offline maps → Install around Mangaluru**. Wait for the cell count, then **View coverage map**. Moodbidri is also selectable. These are named map centres, never substitutes for a device position.

The default source is a real, bundled OSM snapshot. Installing bundled cells does **not** test network downloads. To exercise the network path, publish `app/src/main/assets/pilot/` at an HTTPS directory, enter that directory in **Profile → Settings → HTTPS regional package directory**, and apply. Start with an empty map cache. Enable GPS on Home and grant precise location while using the app. AEGIS queues the surrounding region, then queues newly needed cells after the movement threshold. `Unmetered downloads` is on by default. No background-location permission is requested.

Turn off Wi-Fi and mobile data and reopen the app. On the map, tap a road for the destination; use a GPS fix or **Set start on map** and tap another road. The map shows snapped graph travel distance; the facility directory separately reports straight-line distance. Change the travel profile or route criterion to recalculate. The grid marks installed cells. Unknown conditions remain unknown.

**Field-simple layout.** Home shows only the next real actions: *Route to nearest hospital*, *Open map*, and *More tools* (the full feature list stays one tap away). The map keeps *Set start*, the walking/driving toggle, and one orange *Show route alternatives* button; comparison, manoeuvres, cache prefetch and result saving live under *More options*. SOS keeps one orange save button, with the workflow switch as a small text link.

## Test and inspect

Run every automated check (Android unit tests, backend, geoprocessing, package self-check):

```powershell
.\scripts\check-all.ps1
```

Build, install and open the app on a USB-connected phone, then capture its screen or inspect the UI:

```powershell
.\scripts\run-device.ps1 -Screenshot          # build + install + launch + PNG
& "$env:ANDROID_HOME\platform-tools\adb.exe" shell uiautomator dump /sdcard/window.xml
& "$env:ANDROID_HOME\platform-tools\adb.exe" shell cat /sdcard/window.xml
& "$env:ANDROID_HOME\platform-tools\adb.exe" logcat -d -v brief | Select-String "AndroidRuntime|FATAL|aegis"
```

Reports: `app/build/reports/tests/testDebugUnitTest/index.html`, `app/build/reports/androidTests/connected/debug/index.html`, `backend/target/surefire-reports/`, and the screenshots written by `-Screenshot`. Use `adb exec-out screencap -p` through `cmd.exe` redirection; PowerShell redirection corrupts PNG bytes.

To look at the new visual theme, check that the background is black, body text is white, and orange marks the brand rule, section markers, selected tab, route line, cached-cell grid and primary buttons. Low-contrast or clipped text is a bug, not a style. The device run also verifies that bundled cells install (`225 / 225 cells available`) and that a real route renders with alternatives.

**SOS starts in simulation.** Simulation records stay local and cannot invoke a dialler, SMS app or synchronization worker. In the real workflow the user initiates calls/SMS in the OS. A private-service receipt means server storage only; it does not acknowledge rescue, family notification or delivery to 112.

## Build

* Android: JDK 17, SDK platform 35, Build Tools 35.0.0, platform-tools. Set `ANDROID_HOME` or `sdk.dir` in an untracked `local.properties`. Gradle 8.13 is pinned by wrapper and checksum; Android Gradle Plugin 8.13.2, Kotlin/Compose compiler 2.2.21. MapLibre Native uses its OpenGL renderer.
* Backend: JDK **21**, Maven 3.9+, PostgreSQL with PostGIS. `backend/` builds independently of Android.
* Geoprocessing: Python 3.11 and `python -m pip install -r geo/requirements.txt`.

```powershell
.\gradlew.bat :app:assembleDebug :app:testDebugUnitTest :app:assembleDebugAndroidTest
.\gradlew.bat :app:connectedDebugAndroidTest  # requires a connected test device
mvn -f backend/pom.xml verify
python -m unittest discover -s geo -v
python geo/verify_region.py app/src/main/assets/pilot
```

The `release` build type is unsigned: `.\gradlew.bat :app:assembleRelease`. For distribution, sign the aligned release APK with Android Build Tools `apksigner` and a privately managed release key. Keep the same application ID and release key for updates. Debug and release signatures are different; do not uninstall a field installation containing pending requests to bypass a signature mismatch.

## Generate a regional package

1. Obtain the [Geofabrik Southern Zone extract](https://download.geofabrik.de/asia/india/southern-zone/) and verify its published checksum. Use a complete Southern Zone snapshot, not a smaller clipped file.
2. `python geo/package.py southern-zone-latest.osm.pbf packages`
3. `python geo/verify_region.py packages`
4. Serve the generated directory over HTTPS. Upload immutable `*.bin` objects first and publish `manifest.json` last. Do not HTTP-content-encode the already gzipped binary objects; the manifest hashes their exact bytes. The same package can be bundled under `app/src/main/assets/pilot/` before building. The `.bin` suffix is required: Android build tools silently decompress `.gz` assets, which would invalidate the content-addressed hashes.

The index, road graph, geographic feature coordinates and facility directory are derived together. No raster tile server is used. See [data sources](docs/data.md).

## Deploy the private service

Copy `.env.example` to `.env` and assign a strong random database password. Optionally provision a separate random `OPERATOR_TOKEN` (32+ characters); never distribute this token in the APK. Populate `packages/` as above, then `docker compose up --build -d`. Flyway initializes PostGIS tables and indexes. Compose exposes only `127.0.0.1:8080`; configure your TLS reverse proxy with a valid certificate, a 32 KiB request-body limit for `/v1`, registration throttling and trusted proxy configuration. Do not expose the database. Back up its volume and restrict access to operators handling private emergency data.

* `GET /actuator/health` — service health.
* `GET /v3/api-docs` — generated OpenAPI contract. `docs/openapi.json` is a point-in-time snapshot; the running service is authoritative.
* `GET /manifest.json` and `GET /{sha256}.bin` — public package directory. Use a **dedicated** public directory with no private files.
* `GET /v1/alerts` and `GET /v1/alerts/status` — ingested official CAP alerts and ingestion-run audit; `POST /v1/operations/alerts/refresh` (operator) triggers a run.
* `GET|PUT|DELETE /v1/preferences` — optional non-sensitive cross-device settings only.
* `POST /v1/devices` — provision a pseudonymous device identity; returns a bearer credential once.
* `PUT /v1/events/{uuid}` — authenticated, owner-scoped, idempotent submission. Reusing an ID with different content returns `409`.
* Family invite, membership and check-in endpoints live under `/v1/family`; operator writes under `/v1/operations`. Device account deletion cascades to private records and owned groups.

Enter the HTTPS service origin in mobile settings. Private synchronization is **opt-in**. Offline records are encrypted before insertion into the local outbox. Disabling synchronization stops queued work; it cannot retract data already accepted by a server. Server copies can be deleted through the account deletion control.

On the map, **Show route alternatives with explanations** re-runs the router while penalising ways already used, so genuine distinct paths are listed with measured distance, time, verified-information and exposure differences. **Home → Notification centre** summarises only state the phone can actually observe (fix, connectivity, cached bulletins, road observations, cache worker, pending records); this pilot has no push channel.

See [architecture](docs/architecture.md) for cache consistency, routing and privacy boundaries. The pre-existing `main.py` stub is unrelated to the Android and Spring builds.
