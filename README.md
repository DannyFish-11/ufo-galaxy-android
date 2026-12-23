# UFO Galaxy Android

**Documentation baseline: v3.0.0 · Android app versionName: 2.0.1 · Protocol: AIP v3.0**

UFO Galaxy Android is an L4-autonomy AI agent client for Android. It operates in two distinct modes:

- **Cross-device** (default canonical path) — the device connects to a Galaxy Gateway and participates in a distributed task network.
- **Local-only** (optional fallback mode) — all inference and UI-automation runs entirely on the device.

The two modes share the same on-device execution engine; only the input-routing and lifecycle layers differ.

> **新手机端在 [`phone/`](phone/docs/UPSTREAM.md)**：以开源项目 Mika 为底座，加上手机自己的模型。它和 `app/` 里的旧手机端可以并排安装；跨设备功能目前还只在旧手机端里。

> For architecture details, flow maps, and maintainer guidance see:
> - [`docs/architecture.md`](docs/architecture.md)
> - [`docs/execution-flows.md`](docs/execution-flows.md)
> - [`docs/maintainer-guide.md`](docs/maintainer-guide.md)

---

## Requirements

| Dependency | Version |
|------------|---------|
| Android Studio | Arctic Fox (2020.3.1)+ |
| JDK | 17+ |
| Android SDK | API 26 (Android 8.0)+ |
| Kotlin | 1.9.21 |
| Gradle | 8.4 |

---

## Quick start

### 1. Build a debug APK

```bash
chmod +x build_apk.sh
./build_apk.sh          # interactive; prompts before building release
# or
./gradlew assembleDebug
```

Install:

```bash
adb install app/build/outputs/apk/debug/app-debug.apk
```

### 2. Configure the gateway (cross-device mode only)

The app defaults to cross-device runtime (`cross_device_enabled=true`). You can still force local-only mode in settings or config when needed:

**Recommended — in-app settings (no repackaging needed):**

Open the app → ⚙ icon → **Network & Diagnostics**:

| Field | Example |
|-------|---------|
| Host / IP | `100.64.0.1` (Tailscale) or `192.168.1.100` |
| Port | `9000` |
| Use TLS | off for dev, on for production |
| Allow self-signed | dev/intranet only |
| Device ID | leave blank for system default |
| Metrics endpoint | optional, e.g. `http://100.64.0.1:9090/metrics` |

Tap **Save & Reconnect**.

**Alternative — `assets/config.properties` (packaged default, no code change):**

```properties
galaxy_gateway_url=ws://100.64.0.1:9000
rest_base_url=http://100.64.0.1:9000
cross_device_enabled=true
```

**Alternative — compile-time default (`app/build.gradle`):**

```gradle
buildConfigField "String", "GALAXY_SERVER_URL", '"ws://192.168.1.100:9000"'
```

**Configuration priority (high → low):**

1. In-app settings (SharedPreferences) — runtime, survives reinstall until cleared
2. `assets/config.properties` — packaged at build time, easy to override without code changes
3. `app/build.gradle` `BuildConfig` fields — compile-time constants

See [`docs/maintainer-guide.md`](docs/maintainer-guide.md#configuration) for the full model.

---

## Release builds

Release builds require a signing keystore. Pass credentials via environment variables — **never hardcode them**:

```bash
export KEYSTORE_PATH=/path/to/release.jks
export KEYSTORE_PASSWORD=<password>
export KEY_ALIAS=<alias>
export KEY_PASSWORD=<password>

./build_apk.sh --release
```

CI environments should set `CI=true` (debug-only, non-interactive):

```bash
CI=true ./build_apk.sh
```

---

## Project structure

```
ufo-galaxy-android/
├── app/src/main/java/com/ufo/galaxy/
│   ├── UFOGalaxyApplication.kt       # Application entry; singleton wiring
│   ├── agent/                        # On-device execution: EdgeExecutor, LocalGoalExecutor,
│   │                                 #   AgentRuntimeBridge, TaskCancelRegistry
│   ├── config/                       # LocalLoopConfig — local pipeline configuration
│   ├── data/                         # AppSettings, data models
│   ├── debug/                        # LocalLoopDebugState/ViewModel — developer tooling
│   ├── dialogue/                     # PhoneDialogue — the conversation the phone holds; TalkingLocalExecutor — answers or acts
│   ├── history/                      # SessionHistoryStore — completed-session history
│   ├── inference/                    # LocalPlannerService, LocalGroundingService
│   ├── input/                        # InputRouter — canonical user-input dispatch gate
│   ├── local/                        # LocalLoopExecutor, LocalLoopResult, supporting types
│   ├── loop/                         # LoopController — local closed-loop orchestration
│   ├── memory/                       # OpenClawdMemoryBackflow
│   ├── network/                      # GalaxyWebSocketClient, GatewayClient, OfflineTaskQueue,
│   │                                 #   NetworkDiagnostics, TailscaleAdapter
│   ├── observability/                # GalaxyLogger, MetricsRecorder, TraceContext,
│   │                                 #   SamplingConfig, TelemetryExporter
│   ├── protocol/                     # AipModels — AIP v3.0 message types
│   ├── runtime/                      # RuntimeController — cross-device lifecycle authority
│   ├── service/                      # GalaxyConnectionService (inbound WS dispatch),
│   │                                 #   EnhancedFloatingService, ReadinessChecker,
│   │                                 #   BootReceiver
│   ├── speech/                       # SpeechInputManager, SpeechOutputManager
│   ├── trace/                        # LocalLoopTrace, LocalLoopTraceStore
│   ├── ui/                           # MainActivity, composables, RegistrationFailureNotifier
│   └── call/                         # PhoneCallController (WebRTC voice / screen share)
├── config.properties                 # Build-time defaults (runtime values can be overridden in-app)
├── build_apk.sh                      # APK build script
└── docs/                             # Architecture, flow, and maintainer docs
```

---

## Permissions

| Permission | Purpose |
|------------|---------|
| `INTERNET` | Network communication |
| `RECORD_AUDIO` | Voice input |
| `CAMERA` | Camera capability |
| `SYSTEM_ALERT_WINDOW` | Floating overlay window |
| `FOREGROUND_SERVICE` | Background service |
| `RECEIVE_BOOT_COMPLETED` | Auto-start on device boot |
| `VIBRATE` | Haptic feedback |
| `POST_NOTIFICATIONS` | Status notifications |
| `ACCESS_COARSE_LOCATION` / `ACCESS_FINE_LOCATION` | Optional: lets the agent read the phone's location (`location` action) |
| `READ_CONTACTS` | Optional: lets the agent look up a contact's number (`contacts` action) |
| `READ_CALENDAR` | Optional: lets the agent read upcoming events (`calendar` action) |

The phone reports to the agent only the direct actions it can actually do right now — implemented **and** permitted
(`com.ufo.galaxy.phone.PhoneActionCatalog`). SMS, calls and new calendar events are only *prepared*: the phone opens
the system composer from a notification and the person taps to send / dial / save, so `SEND_SMS`, `CALL_PHONE` and
`WRITE_CALENDAR` are not requested.

---

## Key documentation

| Document | What it covers |
|----------|----------------|
| [`docs/architecture.md`](docs/architecture.md) | System overview, canonical component index, legacy components, authority model |
| [`docs/execution-flows.md`](docs/execution-flows.md) | Local and cross-device execution flow maps, gateway task dispatch, runtime lifecycle |
| [`docs/maintainer-guide.md`](docs/maintainer-guide.md) | Onboarding guide, canonical vs deprecated API, configuration model, build guidance |
| [`docs/DUAL_REPO_SETUP.md`](docs/DUAL_REPO_SETUP.md) | **Joint setup guide** — clone both repos, start V2 backend, configure Android, grant permissions, run first task |
| [`docs/ANDROID_TRUTH_PUBLICATION_SEMANTICS.md`](docs/ANDROID_TRUTH_PUBLICATION_SEMANTICS.md) | Android-owned contract for capability truth, lifecycle/runtime truth, evidence semantics, and the regression tests V2 depends on |
| [`docs/ugcp/ANDROID_UGCP_CONSTITUTION.md`](docs/ugcp/ANDROID_UGCP_CONSTITUTION.md) | Android-side UGCP Runtime WS Profile declaration, constitution, canonical vocabulary, and control-plane phase/field alignment |
| [`docs/PR_FIX_WORKFLOW.md`](docs/PR_FIX_WORKFLOW.md) | Standard workflow for bug-fix / regression-fix PRs |
| [`docs/OBSERVABILITY.md`](docs/OBSERVABILITY.md) | Logging, metrics, tracing |
| [`docs/LOCAL_LOOP_TESTING.md`](docs/LOCAL_LOOP_TESTING.md) | Local loop test harness |
| [`docs/DEPLOYMENT_GUIDE.md`](docs/DEPLOYMENT_GUIDE.md) | Deployment reference |
| [`docs/SYSTEM_ANALYSIS_ZH.md`](docs/SYSTEM_ANALYSIS_ZH.md) | Full Chinese-language system analysis — architecture, problems, and completion assessment |

---

## Related repositories

| Repository | Role |
|------------|------|
| [ufo-galaxy-realization](https://github.com/DannyFish-11/ufo-galaxy-realization) | Galaxy Gateway server (counterpart to this client) |
