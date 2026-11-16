# RFID Area Check Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Build a Chainway C72 app that loads machines per area (Factory + PositionAA) from SQL Server through a read-only Spring Boot API, marks machines whose RFID tag is scanned, and stores per-area missing lists on the device.

**Architecture:** Two repos. (1) `D:\jobs\IT\pcx\mobile\Mobile_BE\scan-machine-api\scan-machine-api` gets read-only JSON endpoints backed by `JdbcTemplate` (one DataSource on `F2Database`, cross-DB join to `KVH.dbo.FixedAssetRFID`). (2) `D:\jobs\IT\pcx\mobile\fixedAsset_v2` is a new Android app. All scan rules live in a pure-Kotlin `ScanSession` engine (unit-tested, no Android/SDK); Activities only wire the RFID reader, API client and Room store to it.

**Tech Stack:** Java 17 + Spring Boot 4.1.2 (webmvc, jdbc, mssql-jdbc) · Kotlin, AGP 9.5.1 (built-in Kotlin), Gradle 9.6.0, XML layouts + ViewBinding, minSdk 23 / targetSdk 37, `DeviceAPI_V2.0.3_20260313.aar`, OkHttp 4, `org.json`, Room 2 + KSP, JUnit 4.

**Spec:** `D:\jobs\IT\pcx\mobile\fixedAsset_v2\docs\superpowers\specs\2026-11-16-rfid-area-check-design.md`

## Global Constraints

- Area identity is the pair (`Factory`, `PositionAA`); never filter by `PositionAA` alone.
- Machines with empty/NULL `PositionAA` are excluded from areas.
- Area's expected list = every machine of that area in `F2_FIXED_ASSET`; machines without a tag count as missing (`NO_TAG`).
- Table names exactly: `dbo.F2_FIXED_ASSET` (DB `F2Database`) and `KVH.dbo.FixedAssetRFID`; join `CodeMachine = MachineCode`.
- No SQL credentials in source or on the device. API reads `DB_URL`, `DB_USER`, `DB_PASSWORD` from the environment.
- API is read-only: only SELECT statements.
- EPC comparison: `trim()` + `uppercase()` on both sides.
- Only one session open at a time; an `IN_PROGRESS` session survives app restart.
- No offline mode: on network failure, show an error with a retry button.
- UI text in Vietnamese. CSV is UTF-8 with BOM, saved to Download.
- Android package/applicationId: `com.example.fixedasset_v2` (matches the `com.example.*` convention of sibling projects).
- Reuse reader logic from `D:\jobs\IT\pcx\mobile\scan_machine\app\src\main\java\com\example\scan_machine\MainActivity.kt` (init off UI thread, inventory callback, 200 ms refresh, trigger key codes `139, 280, 291, 293, 294, 311, 312, 313, 315, 591, 593, 594, 595, 596`, `free()` on destroy).

## Review Focus

1. Reader returns the same EPC hundreds of times per second → each machine is marked once, counters stay exact, and a misplaced-tag banner/beep fires once per tag per session (Task 2 test `repeatedEpc_marksOnce_andMisplacedOnce`).
2. EPC from the reader differs in case/whitespace from `CodeRFID` → still matches (Task 2 test `epcIsNormalized`).
3. Multi mode: a tag of a new area is read before that area's machine list has loaded (or the load fails and is retried) → the tag is not lost once the area is added (Task 3 test `addArea_replaysEpcsSeenBeforeAreaLoaded`).
4. App killed mid-session → on reopen the same session resumes with scanned marks and misplaced tags intact (Task 5 instrumented test `saveAndLoadInProgress_roundTrips`).
5. Single-mode area where no machine has a tag yet (most areas today: only 3 tags exist) → never auto-completes, Finish still saves it as `INCOMPLETE` with every machine listed (Task 2 test `areaWithoutTags_neverCompletes_finishIncomplete`).

---

### Task 1: Read-only API endpoints

**Repo:** `D:\jobs\IT\pcx\mobile\Mobile_BE\scan-machine-api\scan-machine-api` (package `com.example.scan_machine_api`)

**Files:**
- Modify: `src/main/resources/application.properties` (remove the `spring.autoconfigure.exclude` line and its two comment lines; add datasource keys)
- Create: `src/main/java/com/example/scan_machine_api/asset/AssetDtos.java`
- Create: `src/main/java/com/example/scan_machine_api/asset/AssetRepository.java`
- Create: `src/main/java/com/example/scan_machine_api/asset/AssetController.java`
- Modify: `src/test/java/com/example/scan_machine_api/ScanMachineApiApplicationTests.java`
- Create: `src/test/java/com/example/scan_machine_api/asset/AssetControllerTest.java`

**Interfaces:**
- Produces (HTTP, JSON, consumed by Task 4):
  - `GET /api/ping` → `ok` (exists)
  - `GET /api/factories` → `["Factory 1", ...]`
  - `GET /api/areas?factory=F` → `[{"factory","positionAA","total","tagged"}]`
  - `GET /api/areas/machines?factory=F&positionAA=P` → `[{"machineCode","faName","floor","codeRFID"}]` (`codeRFID` may be `null`)
  - `GET /api/tags` → `[{"codeRFID","machineCode","factory","positionAA"}]`

- [ ] **Step 1: Put the folder under git**

```bash
cd D:/jobs/IT/pcx/mobile/Mobile_BE/scan-machine-api/scan-machine-api
git init && git add . && git commit -m "chore: import existing scan-machine-api skeleton"
```

- [ ] **Step 2: Write `AssetControllerTest` (`@WebMvcTest(AssetController.class)`, repository mocked with `@MockitoBean`)**

Tests and assertions:
- `factories_returnsList`: repo returns `["Factory 2"]` → `GET /api/factories` status 200, `$[0] == "Factory 2"`.
- `areas_passesFactory`: `GET /api/areas?factory=Factory 2` → repo called with `"Factory 2"`; `$[0].positionAA == "A1-1"`, `$[0].total == 21`, `$[0].tagged == 3`.
- `machines_requiresBothParams`: `GET /api/areas/machines?factory=Factory 2` (no positionAA) → 400.
- `machines_nullTagSerializedAsNull`: repo returns one machine with `codeRFID = null` → `$[0].codeRFID` exists and is null.
- `tags_returnsAll`: repo returns `TagDto("E200001D350B12181240C5C9","A-1039","Factory 2","A1-1")` → fields match.

Spring Boot 4 moved test slices: `@WebMvcTest` is in `org.springframework.boot.webmvc.test.autoconfigure`; `@MockitoBean` is `org.springframework.test.context.bean.override.mockito.MockitoBean`. Confirm against the resolved jars if imports fail.

- [ ] **Step 3: Run tests, expect compile failure**

Run: `mvnw.cmd test`
Expected: FAIL, `AssetController` / DTOs not found.

- [ ] **Step 4: Implement**

- `AssetDtos.java`: records `AreaDto(String factory, String positionAA, int total, int tagged)`, `MachineDto(String machineCode, String faName, String floor, String codeRFID)`, `TagDto(String codeRFID, String machineCode, String factory, String positionAA)`.
- `AssetRepository` (`@Repository`, constructor-injected `JdbcTemplate`): `List<String> findFactories()`, `List<AreaDto> findAreas(String factory)`, `List<MachineDto> findMachines(String factory, String positionAA)`, `List<TagDto> findTags()`. All use `?` parameters. SQL:

```sql
-- findFactories
SELECT DISTINCT Factory FROM dbo.F2_FIXED_ASSET
WHERE PositionAA IS NOT NULL AND LTRIM(RTRIM(PositionAA)) <> '' ORDER BY Factory
-- findAreas
SELECT f.Factory, f.PositionAA, COUNT(*) AS Total, COUNT(r.ID) AS Tagged
FROM dbo.F2_FIXED_ASSET f LEFT JOIN KVH.dbo.FixedAssetRFID r ON r.CodeMachine = f.MachineCode
WHERE f.Factory = ? AND f.PositionAA IS NOT NULL AND LTRIM(RTRIM(f.PositionAA)) <> ''
GROUP BY f.Factory, f.PositionAA ORDER BY f.PositionAA
-- findMachines
SELECT f.MachineCode, f.FAName, f.Floor, r.CodeRFID
FROM dbo.F2_FIXED_ASSET f LEFT JOIN KVH.dbo.FixedAssetRFID r ON r.CodeMachine = f.MachineCode
WHERE f.Factory = ? AND f.PositionAA = ? ORDER BY f.MachineCode
-- findTags
SELECT r.CodeRFID, r.CodeMachine, f.Factory, f.PositionAA
FROM KVH.dbo.FixedAssetRFID r JOIN dbo.F2_FIXED_ASSET f ON f.MachineCode = r.CodeMachine
WHERE f.PositionAA IS NOT NULL AND LTRIM(RTRIM(f.PositionAA)) <> ''
```

- `AssetController` (`@RestController`, `@RequestMapping("/api")`): one `@GetMapping` per endpoint; `factory` and `positionAA` are required `@RequestParam`s.
- `application.properties` additions:

```properties
spring.datasource.url=${DB_URL}
spring.datasource.username=${DB_USER}
spring.datasource.password=${DB_PASSWORD}
```

Example `DB_URL` (document in a comment, not a secret): `jdbc:sqlserver://192.168.122.2:1433;databaseName=F2Database;encrypt=true;trustServerCertificate=true`.

- `ScanMachineApiApplicationTests.contextLoads`: keep it, but make it DB-free: `@SpringBootTest(properties = "spring.autoconfigure.exclude=org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration")` plus `@MockitoBean AssetRepository`. Use the same class name that was in the removed exclude line.

- [ ] **Step 5: Run tests, expect pass**

Run: `mvnw.cmd test`
Expected: `Tests run: 6, Failures: 0, Errors: 0`, BUILD SUCCESS.

- [ ] **Step 6: Manual check against the real DB**

The user sets `DB_URL`, `DB_USER`, `DB_PASSWORD` in their own shell (never in a file in the repo), then runs `mvnw.cmd spring-boot:run`. Check:
- `curl http://localhost:8080/api/areas?factory=Factory%202` contains `{"factory":"Factory 2","positionAA":"A1-1","total":21,"tagged":3}`.
- `curl http://localhost:8080/api/tags` returns 3 entries, including `E200001D350B12181240C5C9 → A-1039`.

- [ ] **Step 7: Commit**

```bash
git add -A && git commit -m "feat(api): read-only factories, areas, machines and tags endpoints"
```

---

### Task 2: Android project scaffold + ScanSession engine (single-area mode)

**Repo:** `D:\jobs\IT\pcx\mobile\fixedAsset_v2`

**Files:**
- Create: Gradle project copied from `scan_machine` (`settings.gradle.kts` with `rootProject.name = "fixedAsset_v2"`, root `build.gradle.kts`, `gradle/libs.versions.toml`, `gradle/wrapper/*`, `gradlew*`, `gradle.properties`, `.gitignore`), `app/build.gradle.kts` with namespace/applicationId `com.example.fixedasset_v2`, `viewBinding = true`, and the aar copied to `app/libs/`.
- Create: `app/src/main/java/com/example/fixedasset_v2/session/Model.kt`
- Create: `app/src/main/java/com/example/fixedasset_v2/session/ScanSession.kt`
- Test: `app/src/test/java/com/example/fixedasset_v2/session/ScanSessionSingleTest.kt`

**Interfaces:**
- Produces (package `com.example.fixedasset_v2.session`):

```kotlin
data class AreaKey(val factory: String, val positionAA: String)
data class TagInfo(val codeRfid: String, val machineCode: String, val area: AreaKey)
data class Machine(val machineCode: String, val faName: String, val floor: String?, val codeRfid: String?)
enum class Mode { SINGLE, MULTI }
enum class ItemState { SCANNED, NOT_SCANNED, NO_TAG }
data class ItemStatus(val machine: Machine, val state: ItemState, val scannedAt: Long?)
data class AreaStatus(val area: AreaKey, val items: List<ItemStatus>, val addedAt: Long) {
    val total: Int; val found: Int; val isComplete: Boolean  // found == total && total > 0
}
data class MisplacedTag(val codeRfid: String, val machineCode: String, val area: AreaKey, val seenAt: Long)

sealed interface ScanEvent {
    data object Ignored : ScanEvent                         // unknown EPC, already handled, or waiting for its area
    data class Marked(val area: AreaKey, val machineCode: String) : ScanEvent
    data class Misplaced(val tag: MisplacedTag) : ScanEvent  // SINGLE only, first sighting of that tag
    data class NeedArea(val area: AreaKey) : ScanEvent       // caller must load machines, then call addArea
    data object Completed : ScanEvent                        // SINGLE only
}

fun normalizeEpc(raw: String): String  // trim + uppercase

class ScanSession(
    val mode: Mode,
    tags: List<TagInfo>,
    lockedArea: AreaKey? = null,                // SINGLE: area picked from the list, or null = first tag decides
    private val clock: () -> Long = System::currentTimeMillis,
) {
    val lockedArea: AreaKey?
    val areas: List<AreaStatus>
    val misplaced: List<MisplacedTag>
    fun onEpc(raw: String): ScanEvent
    fun addArea(area: AreaKey, machines: List<Machine>): ScanEvent  // Completed (SINGLE) or Ignored
    fun isComplete(): Boolean                    // SINGLE: the locked area is complete; MULTI: areas non-empty and all complete

    companion object {
        fun restore(mode: Mode, tags: List<TagInfo>, lockedArea: AreaKey?, areas: List<AreaStatus>,
                    misplaced: List<MisplacedTag>, clock: () -> Long = System::currentTimeMillis): ScanSession
    }
}
```

Rules (SINGLE), from spec 6.2:
- Known EPC, no locked area yet → lock to the tag's area, remember the EPC as seen, return `NeedArea(area)`.
- Known EPC of the locked area → `Marked` the first time; `Ignored` afterwards. If that mark makes the area complete → `Completed` instead of `Marked`.
- Known EPC of another area → `Misplaced` the first time (appended to `misplaced`), `Ignored` afterwards.
- Unknown EPC → `Ignored`.
- `addArea` applies every EPC already seen for that area (marks them) and returns `Completed` if the area is now complete.
- Machine with `codeRfid == null` → `NO_TAG`; with a tag → `NOT_SCANNED` until marked.
- Calling `addArea` twice for the same area is a no-op that returns `Ignored`.

- [ ] **Step 1: Scaffold the project and put it under git**

Copy the build files listed above from `scan_machine`, rename namespace/applicationId/rootProject, set `viewBinding = true`, add `testImplementation(libs.junit)`. Add an empty `MainActivity` (launcher) so the app builds. Then:

```bash
cd D:/jobs/IT/pcx/mobile/fixedAsset_v2
git init && git add . && git commit -m "chore: scaffold fixedAsset_v2 Android project and design docs"
```

Run: `gradlew.bat assembleDebug`
Expected: BUILD SUCCESSFUL.

- [ ] **Step 2: Write `ScanSessionSingleTest`**

Fixture: `A = AreaKey("Factory 2","A1-1")`, `B = AreaKey("Factory 3","A1-1")` (same PositionAA, other factory). Tags: `T1 = "E200001D350B12181240C5C9"→A-1039@A`, `T2 = "E200001D350B02241240C5CC"→A-1288@A`, `T3 = "123456781234567812345678"→A-2001@B`. Machines of A: A-1039 (T1), A-1288 (T2), A-1508 (`codeRfid = null`). Clock returns a fixed `1000L`.

- `lockedArea_marksOwnTag`: session(SINGLE, lockedArea=A) + `addArea(A, machinesA)`; `onEpc(T1) == Marked(A,"A-1039")`; `areas[0].found == 1`, `total == 3`.
- `epcIsNormalized`: `onEpc("  " + T1.lowercase() + " ")` → `Marked(A,"A-1039")`.
- `repeatedEpc_marksOnce_andMisplacedOnce`: `onEpc(T1)` ×100 → first `Marked`, others `Ignored`, `found == 1`; `onEpc(T3)` ×100 → first `Misplaced` with `area == B`, others `Ignored`, `misplaced.size == 1`.
- `sameNameOtherFactory_isMisplaced`: T3 (B, same PositionAA "A1-1") is `Misplaced`, never `Marked`.
- `firstTagDecidesArea`: session(SINGLE, lockedArea=null); `onEpc(T2) == NeedArea(A)`; `lockedArea == A`; `addArea(A, machinesA)` → `Ignored` and A-1288 is `SCANNED`.
- `unknownEpc_ignored`: `onEpc("FFFF") == Ignored`, no areas, no lock.
- `areaWithoutTags_neverCompletes_finishIncomplete`: machines all with `codeRfid = null`; scan T1/T2 → never `Completed`; `isComplete() == false`; every item state `NO_TAG`.
- `allTagged_completes`: area with only A-1039 and A-1288; `onEpc(T1)` → `Marked`, `onEpc(T2)` → `Completed`; `isComplete() == true`.
- `restore_keepsMarksAndMisplaced`: build a session, mark T1, misplace T3, then `ScanSession.restore(...)` from its `areas`/`misplaced`/`lockedArea`; `onEpc(T1) == Ignored`, `onEpc(T3) == Ignored`, `found == 1`.

- [ ] **Step 3: Run, expect failure**

Run: `gradlew.bat testDebugUnitTest --tests "*ScanSessionSingleTest"`
Expected: FAIL (unresolved `ScanSession`).

- [ ] **Step 4: Implement `Model.kt` and `ScanSession.kt` with the interfaces and rules above.** Index tags by normalized EPC in a `HashMap`; keep a `seenEpcs` set; keep `misplaced` keyed by EPC.

- [ ] **Step 5: Run, expect pass**

Run: `gradlew.bat testDebugUnitTest --tests "*ScanSessionSingleTest"`
Expected: all 9 tests PASS.

- [ ] **Step 6: Commit**

```bash
git add -A && git commit -m "feat(session): ScanSession engine for single-area mode"
```

---

### Task 3: ScanSession multi-area mode

**Files:**
- Modify: `app/src/main/java/com/example/fixedasset_v2/session/ScanSession.kt`
- Test: `app/src/test/java/com/example/fixedasset_v2/session/ScanSessionMultiTest.kt`

**Interfaces:** Consumes and keeps the Task 2 API unchanged.

Rules (MULTI), from spec 6.2:
- Known EPC of an area not yet in `areas` → remember EPC as seen; return `NeedArea(area)` the first time for that area, `Ignored` for later EPCs of that area while it is still pending.
- Known EPC of a loaded area → `Marked` once, then `Ignored`.
- Never returns `Misplaced` or `Completed`; `misplaced` stays empty.
- `areas` keeps insertion order (order of `addArea` calls).
- If the area load fails, the caller may call `retryNeedArea(): List<AreaKey>`, which returns the areas that were requested but never added. Add this method.

- [ ] **Step 1: Write `ScanSessionMultiTest`** (same fixture as Task 2)

- `newArea_needsLoad_thenMarks`: `onEpc(T1) == NeedArea(A)`; `addArea(A, machinesA)`; A-1039 `SCANNED`; `onEpc(T2) == Marked(A,"A-1288")`.
- `addArea_replaysEpcsSeenBeforeAreaLoaded`: `onEpc(T1)` (NeedArea), `onEpc(T2)` (`Ignored`, still pending), then `addArea(A, ...)` → both A-1039 and A-1288 `SCANNED`.
- `twoAreas_keptInOrder_noMisplaced`: T1 then T3 → two `NeedArea`; add A then B; `areas.map { it.area } == [A, B]`; `misplaced.isEmpty()`.
- `pendingAreaListedForRetry`: `onEpc(T3)` with no `addArea` → `retryNeedArea() == [B]`; after `addArea(B, …)` → `[]`.
- `isComplete_onlyWhenAllAreasComplete`: A complete, B with an untagged machine → `isComplete() == false`.

- [ ] **Step 2: Run, expect failure** — `gradlew.bat testDebugUnitTest --tests "*ScanSessionMultiTest"` → FAIL.
- [ ] **Step 3: Implement the MULTI branch and `retryNeedArea()`.**
- [ ] **Step 4: Run all unit tests** — `gradlew.bat testDebugUnitTest` → all PASS (14 tests).
- [ ] **Step 5: Commit** — `git commit -am "feat(session): multi-area mode"`

---

### Task 4: API client and settings

**Files:**
- Create: `app/src/main/java/com/example/fixedasset_v2/data/ApiClient.kt`
- Create: `app/src/main/java/com/example/fixedasset_v2/data/ApiJson.kt`
- Create: `app/src/main/java/com/example/fixedasset_v2/data/Settings.kt`
- Create: `app/src/main/res/xml/network_security_config.xml`
- Modify: `app/src/main/AndroidManifest.xml` (INTERNET permission, `android:networkSecurityConfig`)
- Modify: `gradle/libs.versions.toml`, `app/build.gradle.kts` (OkHttp 4.x; `testImplementation("org.json:json:20240303")` so `org.json` works in JVM tests)
- Test: `app/src/test/java/com/example/fixedasset_v2/data/ApiJsonTest.kt`

**Interfaces:**
- Consumes: Task 1 HTTP contract; Task 2 model types.
- Produces:

```kotlin
data class AreaSummary(val area: AreaKey, val total: Int, val tagged: Int)
object ApiJson {
    fun factories(body: String): List<String>
    fun areas(body: String): List<AreaSummary>
    fun machines(body: String): List<Machine>   // JSON null codeRFID -> null, blank -> null
    fun tags(body: String): List<TagInfo>
}
class ApiException(message: String, cause: Throwable? = null) : Exception(message, cause)
class ApiClient(baseUrl: String) {          // blocking; call off the main thread
    fun ping(): Boolean
    fun factories(): List<String>
    fun areas(factory: String): List<AreaSummary>
    fun machines(area: AreaKey): List<Machine>
    fun tags(): List<TagInfo>
}   // non-2xx or IO error -> ApiException; connect/read timeout 10 s
class Settings(context: Context) {         // SharedPreferences "settings"
    var apiBaseUrl: String                   // default ""
    var readerPower: Int                     // default 20, range 5..30
}
```

Network security config: allow cleartext traffic (internal LAN HTTP; the API URL is user-entered so a domain whitelist is not possible).

- [ ] **Step 1: Write `ApiJsonTest`**: `machines` with `"codeRFID":null` → `null`; `"codeRFID":""` → `null`; `tags` maps `factory`+`positionAA` into `AreaKey`; `areas` reads `total`/`tagged` as Int.
- [ ] **Step 2: Run, expect failure** — `gradlew.bat testDebugUnitTest --tests "*ApiJsonTest"`.
- [ ] **Step 3: Implement `ApiJson`, `ApiClient` (OkHttp, query params URL-encoded via `HttpUrl.Builder`), `Settings`, manifest + network config.**
- [ ] **Step 4: Run all unit tests** — all PASS.
- [ ] **Step 5: Commit** — `git commit -am "feat(data): API client, JSON parsing, settings"`

---

### Task 5: Room persistence and CSV export

**Files:**
- Create: `app/src/main/java/com/example/fixedasset_v2/store/Entities.kt`, `SessionDao.kt`, `AppDatabase.kt`, `SessionStore.kt`
- Create: `app/src/main/java/com/example/fixedasset_v2/store/CsvExporter.kt`
- Modify: `gradle/libs.versions.toml`, root + app `build.gradle.kts` (Room runtime/ktx/compiler via KSP; pick the KSP release that matches the Kotlin version bundled with AGP 9.5.1)
- Test: `app/src/test/java/com/example/fixedasset_v2/store/CsvExporterTest.kt`
- Test (on device): `app/src/androidTest/java/com/example/fixedasset_v2/store/SessionStoreTest.kt`

**Interfaces:**
- Consumes: Task 2 model types and `ScanSession.restore`.
- Produces:

```kotlin
enum class SessionStatus { IN_PROGRESS, COMPLETED, INCOMPLETE }
// Entities (spec 6.3): ScanSessionEntity(id: Long autoGen, mode, lockedFactory?, lockedPositionAA?, startedAt, finishedAt?, status)
// SessionAreaEntity(sessionId, factory, positionAA, total, found, addedAt)
// SessionItemEntity(sessionId, factory, positionAA, machineCode, faName, floor?, codeRfid?, state, scannedAt?)
// MisplacedTagEntity(sessionId, codeRfid, machineCode, factory, positionAA, seenAt)

data class SessionRecord(val id: Long, val mode: Mode, val lockedArea: AreaKey?, val startedAt: Long,
                         val finishedAt: Long?, val status: SessionStatus,
                         val areas: List<AreaStatus>, val misplaced: List<MisplacedTag>)

class SessionStore(db: AppDatabase) {       // all suspend, Dispatchers.IO inside
    suspend fun start(mode: Mode, lockedArea: AreaKey?): Long        // fails if an IN_PROGRESS session exists
    suspend fun save(id: Long, session: ScanSession)                  // replaces areas/items/misplaced of that session
    suspend fun inProgress(): SessionRecord?
    suspend fun finish(id: Long, session: ScanSession)                // status COMPLETED if session.isComplete() else INCOMPLETE
    suspend fun cancel(id: Long)                                      // deletes the session and its rows
    suspend fun history(): List<SessionRecord>                        // finished only, newest first
    suspend fun get(id: Long): SessionRecord?
}
object CsvExporter {
    fun toCsv(records: List<SessionRecord>): String   // starts with "\uFEFF", CRLF line ends, RFC4180 quoting
}
```

CSV header exactly: `SessionId,Mode,Factory,PositionAA,MachineCode,FAName,CodeRFID,TrangThai,ThoiGianQuet,SessionStart,SessionEnd`. `TrangThai`: `SCANNED→DA_QUET`, `NOT_SCANNED→CHUA_QUET`, `NO_TAG→CHUA_GAN_THE`; each misplaced tag adds a row with `SAI_KHU_VUC` and the machine's real Factory/PositionAA. Times formatted `yyyy-MM-dd HH:mm:ss` in device local time.

- [ ] **Step 1: Write `CsvExporterTest`**: output starts with BOM + exact header; a `NO_TAG` item yields `CHUA_GAN_THE` with empty CodeRFID; a misplaced tag yields `SAI_KHU_VUC`; an FAName containing `,` and `"` (e.g. `Lathe, "Tsugami"`) is quoted as `"Lathe, ""Tsugami"""`.
- [ ] **Step 2: Write `SessionStoreTest`** (in-memory Room DB): `saveAndLoadInProgress_roundTrips` (start, mark 1 machine + 1 misplaced, save, `inProgress()` returns equal areas/misplaced, and `ScanSession.restore` from it gives `onEpc(sameEpc) == Ignored`); `start_rejectsSecondOpenSession`; `cancel_removesEverything` (history empty, `inProgress()` null); `finish_setsStatus` (incomplete session → `INCOMPLETE`).
- [ ] **Step 3: Run CSV test, expect failure** — `gradlew.bat testDebugUnitTest --tests "*CsvExporterTest"`.
- [ ] **Step 4: Implement entities, DAO, database (`fixedasset_v2.db`, version 1), `SessionStore`, `CsvExporter`.**
- [ ] **Step 5: Verify** — `gradlew.bat testDebugUnitTest` all PASS; with the C72 connected over USB: `gradlew.bat connectedDebugAndroidTest --tests "*SessionStoreTest"` → 4 PASS.
- [ ] **Step 6: Commit** — `git commit -am "feat(store): Room session storage and CSV export"`

---

### Task 6: RFID reader wrapper, Home, Settings and Scan screens

**Files:**
- Create: `app/src/main/java/com/example/fixedasset_v2/rfid/RfidReader.kt`
- Create: `app/src/main/java/com/example/fixedasset_v2/ui/HomeActivity.kt` (launcher; replaces the placeholder `MainActivity`)
- Create: `app/src/main/java/com/example/fixedasset_v2/ui/SettingsActivity.kt`
- Create: `app/src/main/java/com/example/fixedasset_v2/ui/ScanActivity.kt`, `ui/ScanViewModel.kt`, `ui/AreaListAdapter.kt` (RecyclerView, collapsible area headers + machine rows)
- Create: layouts `activity_home.xml`, `activity_settings.xml`, `activity_scan.xml`, `item_area_header.xml`, `item_machine.xml`, `item_area_pick.xml`; drawables `bg_pill_ok.xml`, `bg_pill_missing.xml` copied from `scan_machine`; `values/strings.xml` (Vietnamese)

**Interfaces:**
- Consumes: Task 2/3 `ScanSession`, Task 4 `ApiClient`/`Settings`, Task 5 `SessionStore`.
- Produces:

```kotlin
class RfidReader(context: Context) {
    fun init(onResult: (Result<Unit>) -> Unit)  // off UI thread, result posted to main
    fun setPower(dbm: Int): Boolean
    fun start(onEpc: (String) -> Unit): Boolean  // callback on SDK thread
    fun stop()
    val isScanning: Boolean
    fun release()                               // stop + setInventoryCallback(null) + free()
    companion object { val TRIGGER_KEY_CODES: Set<Int> }  // the 14 codes in Global Constraints
}
```

Behavior (spec 6.1, 6.2):
- **Home:** radio *1 khu vực / Nhiều khu vực*. In single mode: Factory spinner → area list (`A1-1 · 21 máy · 3 đã gắn thẻ`) with a search box, tap to start. "Bắt đầu quét" without picking (or pulling the trigger) starts a single session with `lockedArea = null`. If `SessionStore.inProgress()` is non-null, show only *Tiếp tục phiên* (mode + area) and hide the pickers. Menu: Lịch sử, Cài đặt. Network error → message + *Thử lại*.
- **Settings:** API URL field + *Kiểm tra kết nối* (`ping`), reader power slider 5–30 (applied on next reader init / immediately if open). Confirm the C72 power range in `doc\API_Ver20260313\手持机UHF SDK API 说明 V1.1.pdf` before hard-coding 5..30.
- **Scan:** on start/resume, load `tags()` (and machines of the locked area, if any) then build or restore `ScanSession`. SDK callback → hand raw EPC to a single-thread queue in `ScanViewModel` → `onEpc` → handle event:
  - `NeedArea` → `machines(area)` on IO, then `addArea`; on failure keep scanning and retry pending areas via `retryNeedArea()` every 5 s.
  - `Misplaced` → show banner `Máy {machineCode} thuộc {factory} · {positionAA}, sai khu vực. Cần Finish khu vực hiện tại trước` + one `ToneGenerator` beep.
  - `Completed` → stop reader, `store.finish`, show "Hoàn thành", go to history detail.
  - After any state change, `store.save` (debounced to at most once per second) and refresh UI on the 200 ms tick.
- Header: single mode `Factory · PositionAA   found / total`; multi mode `N khu vực`. Area header row: `Factory · PositionAA   found / total (thiếu x)` + "Đủ" label when complete; tap toggles collapse. Machine rows: missing first, state pill *đã quét / chưa quét / chưa gắn thẻ*.
- Trigger keys toggle scanning; scanning stops in `onPause`; reader released in `onDestroy`.
- *Finish* with missing → dialog `Còn thiếu N máy, kết thúc?` → `store.finish`. *Hủy* → confirm → `store.cancel` → back to Home. Back button behaves like leaving with the session still `IN_PROGRESS`.

- [ ] **Step 1: Implement `RfidReader` by moving the reader code from `scan_machine/MainActivity.kt`** (init, callback, start/stop, release) and add `setPower` (`RFIDWithUHFUART.setPower(int)`).
- [ ] **Step 2: Implement Settings and Home.** Verify: `gradlew.bat assembleDebug` succeeds; install on C72 (`gradlew.bat installDebug`), enter the API URL, *Kiểm tra kết nối* shows OK while Task 1's API is running; Factory 2 lists `A1-1 · 21 máy · 3 đã gắn thẻ`.
- [ ] **Step 3: Implement ScanViewModel + ScanActivity + adapter.**
- [ ] **Step 4: Device check with the 3 real tags (all in Factory 2 · A1-1):**
  - Single, pick A1-1 (Factory 2): reading the 3 tags shows `3 / 21`, 18 machines *chưa gắn thẻ*, no auto-complete.
  - Single, no pick, read tag `E200001D350B12181240C5C9` first → area locks to Factory 2 · A1-1.
  - Single, pick Factory 3 · A1-1, read a real tag → banner + one beep per tag, counter stays `0 / 5`.
  - Multi: read the tags → one table *Factory 2 · A1-1* appears with `3 / 21 (thiếu 18)`.
  - Kill the app mid-session (swipe away) → reopen → *Tiếp tục phiên* → marks still there.
  - Hủy → session gone, Home shows the pickers again.
  - Stop the API → starting a session shows the error with *Thử lại*.
- [ ] **Step 5: Commit** — `git add -A && git commit -m "feat(ui): reader wrapper, home, settings and scan screens"`

---

### Task 7: History, detail and CSV export screens

**Files:**
- Create: `app/src/main/java/com/example/fixedasset_v2/ui/HistoryActivity.kt`, `ui/SessionDetailActivity.kt`, layouts `activity_history.xml`, `item_history.xml`, `activity_session_detail.xml`
- Create: `app/src/main/java/com/example/fixedasset_v2/store/CsvFileWriter.kt`

**Interfaces:**
- Consumes: Task 5 `SessionStore.history()/get()`, `CsvExporter.toCsv`; reuses Task 6 `AreaListAdapter` for the detail view (read-only).
- Produces: `object CsvFileWriter { fun writeToDownloads(context: Context, fileName: String, content: String): Uri }` — API 29+: `MediaStore.Downloads`; API 23–28: `Environment.DIRECTORY_DOWNLOADS` with `WRITE_EXTERNAL_STORAGE` (declare with `maxSdkVersion="28"` and request at runtime).

Behavior: History rows `{mode} · {areas} · {found}/{total} · Hoàn thành|Thiếu · {finishedAt}`, newest first. Detail shows per-area tables (missing first) plus a *Máy sai khu vực* section. Buttons: *Xuất CSV* (detail, one session) and *Xuất tất cả* (history). File name `kiemke_{yyyyMMdd_HHmmss}.csv`; after writing, Toast the file path.

- [ ] **Step 1: Implement the screens and `CsvFileWriter`.**
- [ ] **Step 2: Verify on C72:** finish one single and one multi session; History lists both, newest first; *Xuất tất cả* writes a file to Download; open it in Excel on the PC (copy via USB): Vietnamese text displays correctly, `CHUA_GAN_THE` rows present, FAName with commas stays in one column.
- [ ] **Step 3: Run all tests** — `gradlew.bat testDebugUnitTest` all PASS.
- [ ] **Step 4: Commit** — `git add -A && git commit -m "feat(ui): history, session detail and CSV export"`
