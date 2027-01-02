// Required Notice: Copyright (c) 2026 Omair Kamil
// See LICENSE file in root directory for license terms.

package com.oakamil.olive

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.concurrent.Volatile
import kotlin.time.Clock
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TimeSource

/** Catalog object enriched with observing-list membership or night-session observation metadata. */
data class ResolvedListEntry(
    val catalogObject: CatalogObject,
    val listItemId: Long? = null,
    val observationTimeMs: Long? = null,
    val observationNotePreview: String? = null,
    val observationCount: Int = 0,
    val observationIds: List<Long> = emptyList()
)

/** Active observing-list playback ("tour mode") snapshot. */
data class ObservingListPlayback(
    val listId: Long,
    val items: List<CatalogObject>,
    val currentIndex: Int
) {
    val currentObject: CatalogObject get() = items[currentIndex]
    val itemKeys: Set<String> = items.mapTo(HashSet(items.size)) {
        UserDatabase.objectKey(it.catalogLabel, it.catalogEntry)
    }
    val staticCoLocatedKeys: Set<StaticCoLocatedKey> = buildSet {
        for (obj in items) {
            if (!CatalogDatabase.isDynamicObject(obj)) {
                add(StaticCoLocatedKey(obj.ra, obj.dec, obj.objectType))
            }
        }
    }
}

fun findNextPlayableIndex(
    items: List<CatalogObject>,
    fromExclusive: Int,
    step: Int,
    isEligible: (CatalogObject) -> Boolean
): Int? {
    var idx = fromExclusive + step
    while (idx in items.indices) {
        if (isEligible(items[idx])) return idx
        idx += step
    }
    return null
}

/**
 * Shared KMP state holder bridging Compose UI with the native plate-solving engine ([EngineBridge]),
 * internal/UVC cameras, SQLite catalog and user databases, ephemeris queries, and local HiPS sky
 * and HQ object tile storage.
 *
 * Concurrency & lifecycle invariants:
 * - Compose `mutableStateOf` properties are mutated on `Dispatchers.Main`; IO workers read
 *   `@Volatile` snapshots where cross-thread access is required.
 * - Engine start/stop transitions are serialized by `engineLifecycleMutex` (cancelling and joining
 *   any in-flight `engineStartJob` first).
 * - All `userDb` reads, `NonCancellable` writes, and final disposal `close()` are serialized by
 *   `userDbMutex`.
 * - HiPS base-pack and HQ download/cleanup jobs are chained via `hipsCleanupJob` / `hqCleanupJob`
 *   so downloads and tile planners never race against on-disk deletion.
 */
open class MainViewModel(
    val storage: KeyValueStorage,
    val capabilities: PlatformCapabilities,
    var engine: EngineBridge,
    val catalogDb: CatalogDatabase,
    private val hipsLocalBackend: HiPSLocalBackend? = null,
    val userDb: UserDatabase = NoOpUserDatabase,
    val btTransport: BtTransport = NoOpBtTransport
) : ViewModel() {

    // --- HiPS Sky Background & HQ Object Image State ---

    var hipsTileManager by mutableStateOf<HiPSTileManager?>(null)
        private set
    var isSkyPackDownloaded by mutableStateOf(false)
        private set
    var skyStorageBytes by mutableLongStateOf(0L)
        private set
    var hipsDownloadState by mutableStateOf<HiPSDownloadState>(HiPSDownloadState.Idle)
        private set
    var showHiPSDownloadConfirm by mutableStateOf(false)
    var showHiPSDownloadProgress by mutableStateOf(false)
    private var hipsDownloadJob: Job? = null
    private var hipsCleanupJob: Job? = null

    class HqCatalogConfirmRequest(
        val categoryTitle: String,
        val targetId: String,
        val missingKeys: IntArray
    )

    var hqIndex by mutableStateOf(HiPSHqIndex.EMPTY)
        private set
    var hqStorageBytes by mutableLongStateOf(0L)
        private set
    var hqDownloadState by mutableStateOf<HiPSHqDownloadState>(HiPSHqDownloadState.Idle)
        private set
    var pendingHqCatalogConfirm by mutableStateOf<HqCatalogConfirmRequest?>(null)
    var showHqDownloadProgress by mutableStateOf(false)
    var showRemoveHqConfirm by mutableStateOf(false)
    private var hqDownloadJob: Job? = null
    private var hqCleanupJob: Job? = null

    // Set during HQ deletion/dispose so a cancelled download's NonCancellable exit flush cannot recreate files or overwrite cleared state.
    @Volatile
    private var suppressHqFlush = false

    private val activePreviewManagers = mutableSetOf<HiPSTileManager>()

    // --- External UVC Camera Configuration ---

    data class ExternalCamera(val id: String, val name: String)

    @Volatile
    var uvcWrapper: UvcCameraHandler? = null
    var availableUvcFormats by mutableStateOf(UvcFormat.FALLBACK_FORMATS)
    var externalCameras by mutableStateOf<List<ExternalCamera>>(emptyList())
        private set
    var selectedExternalCameraId by mutableStateOf<String?>(null)
        private set

    fun selectExternalCamera(id: String?) {
        if (selectedExternalCameraId == id) return
        selectedExternalCameraId = id
        availableUvcFormats = UvcFormat.FALLBACK_FORMATS
        val best = UvcFormat.findBestFormatForFps(settingsManager.uvcFps, availableUvcFormats)
        settingsManager.uvcFps = best.fps
        settingsManager.uvcWidth = best.width
        settingsManager.uvcHeight = best.height
        settingsManager.uvcFormat = best.format
    }

    fun updateExternalCameras(
        cameras: List<ExternalCamera>,
        preferredId: String? = null,
        lockCurrentSelection: Boolean = false
    ) {
        externalCameras = cameras
        val ids = cameras.mapTo(HashSet()) { it.id }
        val nextId = when {
            lockCurrentSelection && selectedExternalCameraId in ids -> selectedExternalCameraId
            preferredId != null && preferredId in ids -> preferredId
            selectedExternalCameraId in ids -> selectedExternalCameraId
            else -> cameras.firstOrNull()?.id
        }
        selectExternalCamera(nextId)
    }

    @Volatile
    private var lastLoggedMirrored: Boolean? = null

    private val timeMark = TimeSource.Monotonic.markNow()
    fun getElapsedRealtimeMs(): Long = timeMark.elapsedNow().inWholeMilliseconds

    // --- Engine Mode, Sky Time & Telemetry State ---

    enum class EngineMode { STOPPED, UVC, NATIVE, EFINDER }

    var engineMode by mutableStateOf(EngineMode.STOPPED)
        private set

    @Volatile
    var isAutoEngineSession: Boolean = false
        private set

    val isEngineRunning: Boolean
        get() = engineMode != EngineMode.STOPPED

    val isImuEnabledForGuidance: Boolean
        get() = isExploreActive || (engineMode != EngineMode.EFINDER && settingsManager.motionSensorMode != 0)

    var isExploreActive by mutableStateOf(false)
        private set

    var skyMapRollRad by mutableDoubleStateOf(0.0)
        private set

    val isPointingActive: Boolean
        get() = isEngineRunning || isExploreActive

    var simulatedTimeMs by mutableStateOf<Long?>(null)
        private set

    val isSimulatedTimeActive: Boolean
        get() = !isEngineRunning && simulatedTimeMs != null

    fun effectiveSkyTimeMs(nowMs: Long = Clock.System.now().toEpochMilliseconds()): Long =
        if (isEngineRunning) nowMs else (simulatedTimeMs ?: nowMs)

    fun setSimulatedTime(epochMs: Long) {
        if (isEngineRunning) return
        simulatedTimeMs = epochMs.coerceIn(MIN_SIMULATED_TIME_MS, MAX_SIMULATED_TIME_MS)
        refreshExplorePointing()
    }

    fun resetSimulatedTime() {
        simulatedTimeMs = null
        refreshExplorePointing()
    }

    var engineStats by mutableStateOf(EngineStats())
        private set

    // --- Location & Persisted UI Settings ---

    enum class LocationRefreshStatus { IDLE, REFRESHING, SUCCESS, FAILURE }

    var currentLat by mutableStateOf<Double?>(null)
    var currentLon by mutableStateOf<Double?>(null)
    val hasValidLocation: Boolean
        get() = isValidCoordinate(currentLat, currentLon)
    var showLocationDialog by mutableStateOf(false)
    var showCatalog by mutableStateOf(false)
    var locationRefreshStatus by mutableStateOf(LocationRefreshStatus.IDLE)

    val settingsManager = SettingsManager(storage, capabilities.defaultFocus)

    private val _mountControlEnabled = mutableStateOf(settingsManager.mountControlEnabled)
    var mountControlEnabled: Boolean
        get() = _mountControlEnabled.value
        set(value) {
            if (_mountControlEnabled.value == value) return
            _mountControlEnabled.value = value
            settingsManager.mountControlEnabled = value
            if (!value) {
                abortMountSlew()
                disconnectMount()
            }
        }

    private val _mountManualSpeed = mutableIntStateOf(settingsManager.mountManualSpeed)
    var mountManualSpeed: Int
        get() = _mountManualSpeed.intValue
        set(value) {
            val clamped = value.coerceIn(MOUNT_MANUAL_SPEED_RANGE)
            if (_mountManualSpeed.intValue == clamped) return
            _mountManualSpeed.intValue = clamped
            settingsManager.mountManualSpeed = clamped
        }

    var activeMountEndpoint by mutableStateOf<String?>(null)
        private set

    var activeSerialVidPid: String? = null
        private set

    var usbSerialAdapter by mutableStateOf<Pair<String, String>?>(null)

    var selectedBtEfinderDevice by mutableStateOf<BtDevice?>(null)

    var usbSerialPermissionRequester: ((String, (Boolean) -> Unit) -> Unit)? = null
    var onEngineLifecycleChanged: ((Boolean) -> Unit)? = null

    var activeMountType by mutableStateOf(SupportedMount.fromId(settingsManager.mountType))
        private set

    val effectiveMountState: MountUiState
        get() = if (!engineStats.mountState.isEnabled && activeMountEndpoint != null) {
            MountUiState.CONNECTING
        } else {
            engineStats.mountState
        }

    val isMountActiveOrPending: Boolean
        get() = isEngineRunning && mountControlEnabled && effectiveMountState.isEnabled

    val canTriggerGoToNow: Boolean
        get() = (isExploreActive && !isEngineRunning) || canTriggerGoTo(
            isEngineRunning = isEngineRunning,
            stats = engineStats,
            hasPendingConnect = activeMountEndpoint != null,
            mountControlEnabled = mountControlEnabled
        )

    val canGotoZeroNow: Boolean
        get() = canGotoMountZeroPosition(
            isEngineRunning = isEngineRunning,
            stats = engineStats,
            hasActiveEndpoint = activeMountEndpoint != null,
            mountControlEnabled = mountControlEnabled
        )

    val canSearchZeroNow: Boolean
        get() = canSearchMountZeroPosition(
            isEngineRunning = isEngineRunning,
            stats = engineStats,
            hasActiveEndpoint = activeMountEndpoint != null,
            mountControlEnabled = mountControlEnabled
        )

    val canSetZeroNow: Boolean
        get() = canSetMountZeroPosition(
            isEngineRunning = isEngineRunning,
            stats = engineStats,
            hasActiveEndpoint = activeMountEndpoint != null,
            mountControlEnabled = mountControlEnabled
        )

    private val _currentTheme = mutableStateOf(settingsManager.appTheme)
    var currentTheme: String
        get() = _currentTheme.value
        set(value) {
            _currentTheme.value = value
            settingsManager.appTheme = value
        }

    private val _textSize = mutableStateOf(OliveTextSize.fromKey(settingsManager.textSize))
    var textSize: OliveTextSize
        get() = _textSize.value
        set(value) {
            if (_textSize.value == value) return
            _textSize.value = value
            settingsManager.textSize = value.key
        }

    private val _guidanceMode = mutableStateOf(settingsManager.guidanceMode)
    var guidanceMode: String
        get() = _guidanceMode.value
        set(value) {
            _guidanceMode.value = value
            settingsManager.guidanceMode = value
        }

    private val _lowPowerTimeoutSeconds = mutableIntStateOf(settingsManager.lowPowerTimeoutSeconds)
    var lowPowerTimeoutSeconds: Int
        get() = _lowPowerTimeoutSeconds.intValue
        set(value) {
            if (_lowPowerTimeoutSeconds.intValue == value) return
            _lowPowerTimeoutSeconds.intValue = value
            settingsManager.lowPowerTimeoutSeconds = value
        }

    private val _showLiveCamera = mutableStateOf(settingsManager.showLiveCamera)
    var showLiveCamera: Boolean
        get() = _showLiveCamera.value
        set(value) {
            _showLiveCamera.value = value
            settingsManager.showLiveCamera = value
        }

    private val _fovCirclesMode = mutableStateOf(settingsManager.fovCirclesMode)
    var fovCirclesMode: String
        get() = _fovCirclesMode.value
        set(value) {
            val sanitized = SettingsManager.sanitizeFovCirclesMode(value)
            _fovCirclesMode.value = sanitized
            settingsManager.fovCirclesMode = sanitized
        }

    private val _fovCircleSlots = mutableStateOf(settingsManager.fovCirclesDeg)
    val fovCircleSlots: List<Float>
        get() = _fovCircleSlots.value

    fun updateFovCircleSlots(
        values: List<Float>,
        activateModeIfOff: String = SettingsManager.FOV_MODE_ALWAYS
    ) {
        val normalized = SettingsManager.normalizeFovCircles(values)
        settingsManager.fovCirclesDeg = normalized
        _fovCircleSlots.value = normalized
        if (normalized.isEmpty()) {
            fovCirclesMode = SettingsManager.FOV_MODE_OFF
        } else if (fovCirclesMode == SettingsManager.FOV_MODE_OFF) {
            fovCirclesMode = SettingsManager.sanitizeFovCirclesMode(activateModeIfOff)
        }
    }

    private val _showMapPosition = mutableStateOf(settingsManager.showMapPosition)
    var showMapPosition: Boolean
        get() = _showMapPosition.value
        set(value) {
            _showMapPosition.value = value
            settingsManager.showMapPosition = value
        }

    private val _showSkyBackground = mutableStateOf(settingsManager.showSkyBackground)
    var showSkyBackground: Boolean
        get() = _showSkyBackground.value
        set(value) {
            val effective = value && isSkyPackDownloaded
            if (effective == _showSkyBackground.value) return
            _showSkyBackground.value = effective
            settingsManager.showSkyBackground = effective
            if (effective) {
                ensureHiPSTileManagerOpen()
            } else {
                hipsTileManager?.close()
                hipsTileManager = null
            }
        }

    init {
        settingsManager.savedLocation?.let { [lat, lon] ->
            currentLat = lat
            currentLon = lon
        }
        if (hipsLocalBackend != null) {
            hqCleanupJob = viewModelScope.launch {
                syncHqStorageState(hipsLocalBackend)
            }
            hipsCleanupJob = viewModelScope.launch {
                refreshHiPSPackStateAsync()
            }
        } else {
            showSkyBackground = false
        }
    }

    // --- HiPS Storage & Base Sky Pack Lifecycle ---

    private fun updateHqStateOnMain(index: HiPSHqIndex, storageBytes: Long) {
        hqIndex = index
        hqStorageBytes = storageBytes
        hipsTileManager?.updateHqIndexOnMain(index)
        activePreviewManagers.forEach { it.updateHqIndexOnMain(index) }
    }

    private suspend fun syncHiPSStorageState(backend: HiPSLocalBackend): Boolean {
        val [packBytes, stagedBytes] = withContext(Dispatchers.IO) {
            val size = backend.downloadedPackSizeBytes()
            if (size > 0L) size to 0L
            else 0L to backend.getStagedStats().totalBytes
        }
        val downloaded = packBytes > 0L
        isSkyPackDownloaded = downloaded
        skyStorageBytes = if (downloaded) packBytes else stagedBytes
        return downloaded
    }

    private suspend fun syncHqStorageState(backend: HiPSLocalBackend) {
        val [loadedIndex, bytes] = withContext(Dispatchers.IO) {
            backend.loadHqIndex() to backend.hqStorageSizeBytes()
        }
        updateHqStateOnMain(loadedIndex, bytes)
    }

    private suspend fun refreshHiPSPackStateAsync() {
        val backend = hipsLocalBackend ?: return
        if (syncHiPSStorageState(backend) && _showSkyBackground.value) {
            ensureHiPSTileManagerOpen()
        } else {
            showSkyBackground = false
        }
    }

    private fun ensureHiPSTileManagerOpen() {
        val backend = hipsLocalBackend ?: return
        if (hipsTileManager != null || !isSkyPackDownloaded) return
        hipsTileManager = HiPSTileManager(
            assetSource = backend.openDownloadedAssetSource(),
            openHqSource = { backend.openHqAssetSource() },
            initialHqIndex = hqIndex
        )
    }

    fun openPreviewTileManager(): HiPSTileManager? {
        val backend = hipsLocalBackend ?: return null
        if (!isSkyPackDownloaded) return null
        return HiPSTileManager(
            assetSource = backend.openDownloadedAssetSource(),
            openHqSource = { backend.openHqAssetSource() },
            initialHqIndex = hqIndex
        ).also { activePreviewManagers.add(it) }
    }

    fun closePreviewTileManager(manager: HiPSTileManager) {
        activePreviewManagers.remove(manager)
        manager.close()
    }

    fun requestSkyBackgroundChange(enabled: Boolean) {
        if (!enabled) {
            showSkyBackground = false
            return
        }
        if (isSkyPackDownloaded) {
            showSkyBackground = true
            return
        }
        if (hipsDownloadJob?.isActive == true) {
            showHiPSDownloadProgress = true
            return
        }
        val backend = hipsLocalBackend
        if (backend == null) {
            showHiPSDownloadConfirm = true
            return
        }
        viewModelScope.launch {
            hipsCleanupJob?.join()
            if (syncHiPSStorageState(backend)) {
                showSkyBackground = true
            } else {
                showHiPSDownloadConfirm = true
            }
        }
    }

    fun startDss2Download() {
        showHiPSDownloadConfirm = false
        showHiPSDownloadProgress = true
        if (hipsDownloadJob?.isActive == true) return
        val backend = hipsLocalBackend
        if (backend == null) {
            hipsDownloadState = HiPSDownloadState.Failed(
                completedTiles = 0,
                totalTiles = Healpix.TOTAL_TILES,
                reason = HiPSFailureReason.StorageBackendUnavailable
            )
            return
        }

        hipsDownloadJob = viewModelScope.launch {
            hipsCleanupJob?.join()
            val ok = HiPSDownloadManager.downloadDss2(backend) { state ->
                hipsDownloadState = state
                when (state) {
                    is HiPSDownloadState.Downloading -> skyStorageBytes = state.downloadedBytes
                    is HiPSDownloadState.Failed -> showHiPSDownloadProgress = true
                    else -> {}
                }
            }
            if (ok && syncHiPSStorageState(backend)) {
                hipsDownloadState = HiPSDownloadState.Idle
                showHiPSDownloadProgress = false
                showSkyBackground = true
            }
        }
    }

    // Serializes download cancellation and disk cleanup; subsequent downloads/planners join hipsCleanupJob first.
    private fun launchHiPSCleanup(block: suspend (HiPSLocalBackend) -> Unit) {
        val activeJob = hipsDownloadJob
        val priorCleanup = hipsCleanupJob
        hipsDownloadJob = null
        hipsDownloadState = HiPSDownloadState.Idle
        showHiPSDownloadProgress = false
        val backend = hipsLocalBackend ?: return
        hipsCleanupJob = viewModelScope.launch {
            activeJob?.cancelAndJoin()
            priorCleanup?.cancelAndJoin()
            block(backend)
        }
    }

    fun cancelDss2Download() {
        launchHiPSCleanup { backend ->
            syncHiPSStorageState(backend)
        }
    }

    fun removeDownloadedSkyPack() {
        showSkyBackground = false
        activePreviewManagers.toList().forEach { closePreviewTileManager(it) }
        isSkyPackDownloaded = false
        skyStorageBytes = 0L
        launchHiPSCleanup { backend ->
            val removed = withContext(Dispatchers.IO) {
                backend.deleteDownloadedPackAndStaging()
            }
            if (!removed) {
                refreshHiPSPackStateAsync()
            }
        }
    }

    // --- HiPS HQ Object Images ---

    fun objectHqTargetId(obj: CatalogObject): String =
        "obj_${obj.catalogLabel}_${obj.catalogEntry}_${obj.id}"

    /** Computes missing HQ tile keys for [objects], including cross-catalog co-located sizes. */
    suspend fun planObjectsMissingHqKeys(objects: List<CatalogObject>): IntArray {
        if (objects.isEmpty()) return IntArray(0)
        hipsCleanupJob?.join()
        hqCleanupJob?.join()
        val skyPackReady = isSkyPackDownloaded
        val hqSnap = hqIndex
        return withContext(Dispatchers.IO) {
            HiPSObjectPlanner.planMissingForCatalog(
                objects = objects,
                isBasePackAvailable = skyPackReady,
                hqIndex = hqSnap,
                coLocatedLookup = { catalogDb.getCoLocatedObjects(it) }
            )
        }
    }

    /** Computes missing HQ tile keys for [shortCode], including cross-catalog co-located sizes. */
    suspend fun planCatalogMissingHqKeys(shortCode: String): IntArray {
        val objects = withContext(Dispatchers.IO) {
            catalogDb.searchObjects(
                catalogFilter = shortCode,
                limit = Int.MAX_VALUE,
                offset = 0
            )
        }
        return planObjectsMissingHqKeys(objects)
    }

    fun downloadObjectHqImage(obj: CatalogObject, coLocated: List<CatalogObject>) {
        val activeState = hqDownloadState
        val targetId = objectHqTargetId(obj)
        if (hqDownloadJob?.isActive == true) {
            if (activeState is HiPSHqDownloadState.Downloading && activeState.isBulkCatalog) {
                showHqDownloadProgress = true
                return
            }
            if (activeState is HiPSHqDownloadState.Downloading && activeState.targetId == targetId) {
                return
            }
        }
        val major = HiPSObjectPlanner.resolveMajorAxisArcmin(obj, coLocated)
        val plan = HiPSObjectPlanner.planCutout(obj.ra, obj.dec, major)
        val missing = HiPSObjectPlanner.filterMissingKeys(
            plan.requiredKeys,
            isSkyPackDownloaded,
            hqIndex
        )
        if (missing.isEmpty()) return
        startHqDownloadInternal(
            targetId = targetId,
            isBulkCatalog = false,
            catalogTitle = null,
            missingKeys = missing,
        )
    }

    fun requestCatalogHqDownload(
        categoryTitle: String,
        shortCode: String,
        missingKeys: IntArray
    ) = requestBulkHqDownload(
        title = categoryTitle,
        targetId = "cat_$shortCode",
        missingKeys = missingKeys
    )

    fun requestListHqDownload(
        listId: Long,
        listTitle: String,
        missingKeys: IntArray
    ) = requestBulkHqDownload(
        title = listTitle,
        targetId = "list_$listId",
        missingKeys = missingKeys
    )

    private fun requestBulkHqDownload(
        title: String,
        targetId: String,
        missingKeys: IntArray
    ) {
        val activeState = hqDownloadState
        if (hqDownloadJob?.isActive == true &&
            activeState is HiPSHqDownloadState.Downloading &&
            activeState.isBulkCatalog
        ) {
            showHqDownloadProgress = true
            return
        }
        if (missingKeys.isEmpty()) return
        pendingHqCatalogConfirm = HqCatalogConfirmRequest(title, targetId, missingKeys)
    }

    fun confirmCatalogHqDownload() {
        val req = pendingHqCatalogConfirm ?: return
        pendingHqCatalogConfirm = null
        showHqDownloadProgress = true
        startHqDownloadInternal(
            targetId = req.targetId,
            isBulkCatalog = true,
            catalogTitle = req.categoryTitle,
            missingKeys = req.missingKeys,
        )
    }

    fun retryFailedHqDownload() {
        val failed = hqDownloadState as? HiPSHqDownloadState.Failed ?: return
        if (hqDownloadJob?.isActive == true) return
        val isCat = failed.isBulkCatalog && failed.targetId.startsWith("cat_")
        val isList = failed.isBulkCatalog && failed.targetId.startsWith("list_")
        if (isCat || isList) {
            hqDownloadState = HiPSHqDownloadState.Downloading(
                targetId = failed.targetId,
                isBulkCatalog = true,
                catalogTitle = failed.catalogTitle,
                completedTiles = 0,
                totalTiles = failed.totalTiles,
                downloadedBytes = 0L
            )
            showHqDownloadProgress = true
            hqDownloadJob = viewModelScope.launch {
                val missing = if (isCat) {
                    planCatalogMissingHqKeys(failed.targetId.removePrefix("cat_"))
                } else {
                    val listId = failed.targetId.removePrefix("list_").toLongOrNull()
                    if (listId != null) {
                        val entries = resolveManualListEntries(listId, currentLat, currentLon)
                        planObjectsMissingHqKeys(entries.map { it.catalogObject })
                    } else {
                        IntArray(0)
                    }
                }
                if (missing.isEmpty()) {
                    hqDownloadState = HiPSHqDownloadState.Idle
                    showHqDownloadProgress = false
                } else {
                    runHqDownloadJobBody(
                        targetId = failed.targetId,
                        isBulkCatalog = true,
                        catalogTitle = failed.catalogTitle,
                        rawMissingKeys = missing
                    )
                }
            }
        } else {
            hqDownloadState = HiPSHqDownloadState.Idle
        }
    }

    private fun startHqDownloadInternal(
        targetId: String,
        isBulkCatalog: Boolean,
        catalogTitle: String?,
        missingKeys: IntArray
    ) {
        val priorJob = hqDownloadJob
        val backend = hipsLocalBackend
        if (backend == null) {
            hqDownloadState = HiPSHqDownloadState.Failed(
                targetId = targetId,
                isBulkCatalog = isBulkCatalog,
                catalogTitle = catalogTitle,
                completedTiles = 0,
                totalTiles = missingKeys.size,
                reason = HiPSFailureReason.StorageBackendUnavailable
            )
            if (isBulkCatalog) showHqDownloadProgress = true
            return
        }
        hqDownloadState = HiPSHqDownloadState.Downloading(
            targetId = targetId,
            isBulkCatalog = isBulkCatalog,
            catalogTitle = catalogTitle,
            completedTiles = 0,
            totalTiles = missingKeys.size,
            downloadedBytes = 0L
        )
        hqDownloadJob = viewModelScope.launch {
            priorJob?.cancelAndJoin()
            hipsCleanupJob?.join()
            hqCleanupJob?.join()
            runHqDownloadJobBody(targetId, isBulkCatalog, catalogTitle, missingKeys)
        }
    }

    private suspend fun runHqDownloadJobBody(
        targetId: String,
        isBulkCatalog: Boolean,
        catalogTitle: String?,
        rawMissingKeys: IntArray
    ) {
        val backend = hipsLocalBackend ?: return
        suppressHqFlush = false
        syncHqStorageState(backend)
        val missingKeys = HiPSObjectPlanner.filterMissingKeys(
            rawMissingKeys,
            isSkyPackDownloaded,
            hqIndex
        )
        if (missingKeys.isEmpty()) {
            hqDownloadState = HiPSHqDownloadState.Idle
            showHqDownloadProgress = false
            return
        }
        val outcome = HiPSDownloadManager.downloadHqTiles(
            backend = backend,
            missingKeys = missingKeys,
            initialIndex = hqIndex,
            flushOnExit = { !suppressHqFlush },
            onProgress = { done, total, bytes ->
                if (!suppressHqFlush) {
                    hqDownloadState = HiPSHqDownloadState.Downloading(
                        targetId = targetId,
                        isBulkCatalog = isBulkCatalog,
                        catalogTitle = catalogTitle,
                        completedTiles = done,
                        totalTiles = total,
                        downloadedBytes = bytes
                    )
                }
            },
            onBatchCommitted = { updatedIndex, diskBytes ->
                if (!suppressHqFlush) {
                    updateHqStateOnMain(updatedIndex, diskBytes)
                }
            }
        )
        if (outcome.storageFailed || outcome.completedTiles < outcome.totalTiles) {
            val reason = if (outcome.storageFailed) {
                HiPSFailureReason.StorageWriteFailed
            } else {
                HiPSFailureReason.TileDownloadFailed(outcome.totalTiles - outcome.completedTiles)
            }
            hqDownloadState = HiPSHqDownloadState.Failed(
                targetId = targetId,
                isBulkCatalog = isBulkCatalog,
                catalogTitle = catalogTitle,
                completedTiles = outcome.completedTiles,
                totalTiles = outcome.totalTiles,
                reason = reason
            )
            if (isBulkCatalog) showHqDownloadProgress = true
        } else {
            hqDownloadState = HiPSHqDownloadState.Idle
            showHqDownloadProgress = false
        }
    }

    // Serializes HQ download cancellation and disk cleanup; planners, cutout loaders, and new downloads join hqCleanupJob first.
    private fun launchHqCleanup(block: suspend (HiPSLocalBackend) -> Unit) {
        val activeJob = hqDownloadJob
        val priorCleanup = hqCleanupJob
        hqDownloadJob = null
        hqDownloadState = HiPSHqDownloadState.Idle
        showHqDownloadProgress = false
        val backend = hipsLocalBackend ?: return
        hqCleanupJob = viewModelScope.launch {
            activeJob?.cancelAndJoin()
            priorCleanup?.cancelAndJoin()
            block(backend)
        }
    }

    fun cancelHqDownload() {
        launchHqCleanup { backend ->
            syncHqStorageState(backend)
        }
    }

    fun removeHqImages() {
        showRemoveHqConfirm = false
        suppressHqFlush = true
        updateHqStateOnMain(HiPSHqIndex.EMPTY, 0L)
        launchHqCleanup { backend ->
            try {
                updateHqStateOnMain(HiPSHqIndex.EMPTY, 0L)
                hipsTileManager?.releaseHqSource()
                for (mgr in activePreviewManagers.toList()) {
                    mgr.releaseHqSource()
                }
                val removed = withContext(Dispatchers.IO) {
                    backend.deleteHqStorage()
                }
                if (!removed) {
                    syncHqStorageState(backend)
                }
            } finally {
                suppressHqFlush = false
            }
        }
    }

    /** Decodes all leaf tiles in [requiredKeys] from the HQ store off the Main thread. */
    suspend fun loadCutoutTiles(requiredKeys: IntArray): List<Pair<Int, ImageBitmap>> {
        val backend = hipsLocalBackend ?: return emptyList()
        hqCleanupJob?.join()
        val hqSnap = hqIndex
        if (hqSnap.size == 0 || requiredKeys.isEmpty()) return emptyList()
        return withContext(Dispatchers.IO) {
            val hqSrc = backend.openHqAssetSource()
            try {
                val decoded = ArrayList<Pair<Int, ImageBitmap>>(requiredKeys.size)
                for (key in requiredKeys) {
                    if (!isActive || suppressHqFlush) break
                    val entryIdx = hqSnap.findEntryIndex(key)
                    if (entryIdx < 0) continue
                    val raw = hqSrc.readRange(hqSnap.offsets[entryIdx], hqSnap.lengths[entryIdx])
                        ?: continue
                    val bmp = hqSrc.decodeTile(raw)
                    if (bmp != null) {
                        decoded.add(Healpix.tileKeyIpix(key) to bmp)
                    }
                }
                decoded
            } finally {
                hqSrc.close()
            }
        }
    }

    // --- Sky Map View & Display Settings ---

    private val _showStats = mutableStateOf(settingsManager.showStats)
    var showStats: Boolean
        get() = _showStats.value
        set(value) {
            _showStats.value = value
            settingsManager.showStats = value
        }

    private val _reverseLayout = mutableStateOf(settingsManager.reverseLayout)
    var reverseLayout: Boolean
        get() = _reverseLayout.value
        set(value) {
            if (_reverseLayout.value != value) {
                _reverseLayout.value = value
                settingsManager.reverseLayout = value
            }
        }

    var skyMapCenterTarget by mutableStateOf<Pair<Double, Double>?>(null)

    private var fovSaveJob: Job? = null
    private val _skyMapFov = mutableDoubleStateOf(settingsManager.skyMapFov)
    var skyMapFov: Double
        get() = _skyMapFov.doubleValue
        set(value) {
            _skyMapFov.doubleValue = value
            fovSaveJob?.cancel()
            fovSaveJob = viewModelScope.launch(Dispatchers.IO) {
                delay(500L.milliseconds)
                settingsManager.skyMapFov = value
            }
        }

    var skyMapCenterAz by mutableStateOf<Double?>(null)
    var skyMapCenterAlt by mutableStateOf<Double?>(null)
    var skyMapCameraLocked by mutableStateOf(true)
    var cometsRefreshVersion by mutableIntStateOf(0)
        private set

    // --- Catalog Search & Filter State ---

    var catalogSearchQuery by mutableStateOf("")

    private val fuzzyVocabularyMutex = Mutex()

    @Volatile
    private var cachedCatalogFuzzyVocabulary: FuzzySearchVocabulary? = null

    suspend fun expandCatalogSearchTerms(query: String): List<ScoredSearchTerm> {
        if (VoiceSearchNormalizer.compactAlpha(query).length < 3) return emptyList()
        val vocab = cachedCatalogFuzzyVocabulary ?: fuzzyVocabularyMutex.withLock {
            cachedCatalogFuzzyVocabulary ?: withContext(Dispatchers.IO) {
                FuzzySearchVocabulary.fromCommonNames(catalogDb.getDistinctCommonNames())
            }.also { cachedCatalogFuzzyVocabulary = it }
        }
        return VoiceSearchNormalizer.expandSearchTerms(query, vocab)
    }

    private val _catalogSelectedCategory = mutableStateOf(settingsManager.catalogSelectedCategory)
    var catalogSelectedCategory: String
        get() = _catalogSelectedCategory.value
        set(value) {
            _catalogSelectedCategory.value = value
            settingsManager.catalogSelectedCategory = value
        }

    private val _catalogSortBy = mutableStateOf(settingsManager.catalogSortBy)
    var catalogSortBy: String
        get() = _catalogSortBy.value
        set(value) {
            _catalogSortBy.value = value
            settingsManager.catalogSortBy = value
        }

    private val _catalogMagLimit = mutableStateOf(settingsManager.catalogMagLimit)
    var catalogMagLimit: Double?
        get() = _catalogMagLimit.value
        set(value) {
            _catalogMagLimit.value = value
            settingsManager.catalogMagLimit = value
        }

    private val _catalogTypeFilters = mutableStateOf(settingsManager.catalogTypeFilters)
    var catalogTypeFilters: Set<String>
        get() = _catalogTypeFilters.value
        set(value) {
            _catalogTypeFilters.value = value
            settingsManager.catalogTypeFilters = value
        }

    private val _catalogVisibilityFilter = mutableStateOf(settingsManager.catalogVisibilityFilter)
    var catalogVisibilityFilter: String
        get() = _catalogVisibilityFilter.value
        set(value) {
            _catalogVisibilityFilter.value = value
            settingsManager.catalogVisibilityFilter = value
        }

    private val _landscapeKeyboardOnRight = mutableStateOf(settingsManager.landscapeKeyboardOnRight)
    var landscapeKeyboardOnRight: Boolean
        get() = _landscapeKeyboardOnRight.value
        set(value) {
            _landscapeKeyboardOnRight.value = value
            settingsManager.landscapeKeyboardOnRight = value
        }

    // --- Observing Lists, Observation Logs & CSV Import/Export ---

    var showObservingLists by mutableStateOf(false)
    var pendingOpenManualListId by mutableStateOf<Long?>(null)
        private set
    var pendingOpenNightSession by mutableStateOf<String?>(null)
        private set
    var manualLists by mutableStateOf<List<ObservingListSummary>>(emptyList())
        private set
    var nightSessions by mutableStateOf<List<NightSessionSummary>>(emptyList())
        private set
    var observedKeys by mutableStateOf<Set<String>>(emptySet())
        private set
    var observedStaticCoLocatedKeys by mutableStateOf<Set<StaticCoLocatedKey>>(emptySet())
        private set
    var userDataVersion by mutableIntStateOf(0)
        private set

    private val _lastSelectedObservingListId =
        mutableLongStateOf(settingsManager.lastSelectedObservingListId)
    var lastSelectedObservingListId: Long
        get() = _lastSelectedObservingListId.longValue
        set(value) {
            _lastSelectedObservingListId.longValue = value
            settingsManager.lastSelectedObservingListId = value
        }

    private val _listsSortBy = mutableStateOf(settingsManager.listsSortBy)
    var listsSortBy: String
        get() = _listsSortBy.value
        set(value) {
            _listsSortBy.value = value
            settingsManager.listsSortBy = value
        }

    private val _listsVisibilityFilter = mutableStateOf(settingsManager.listsVisibilityFilter)
    var listsVisibilityFilter: String
        get() = _listsVisibilityFilter.value
        set(value) {
            _listsVisibilityFilter.value = value
            settingsManager.listsVisibilityFilter = value
        }

    private val _listsObservedFilter = mutableStateOf(settingsManager.listsObservedFilter)
    var listsObservedFilter: String
        get() = _listsObservedFilter.value
        set(value) {
            _listsObservedFilter.value = value
            settingsManager.listsObservedFilter = value
        }

    fun isObjectObserved(obj: CatalogObject): Boolean =
        UserDatabase.matchesObservedSet(obj, observedKeys, observedStaticCoLocatedKeys)

    fun openManualList(listId: Long) {
        pendingOpenManualListId = listId
        pendingOpenNightSession = null
        lastSelectedObservingListId = listId
        showCatalog = false
        showObservingLists = true
    }

    fun openNightSession(observingNight: String) {
        pendingOpenNightSession = observingNight
        pendingOpenManualListId = null
        showCatalog = false
        showObservingLists = true
    }

    fun consumePendingObservingListNavigation() {
        pendingOpenManualListId = null
        pendingOpenNightSession = null
    }

    // Serializes all userDb reads, writes, and teardown close() to prevent concurrent SQLite access.
    private val userDbMutex = Mutex()

    @Volatile
    private var isUserDbDisposed = false

    init {
        refreshUserDataAsync()
    }

    // Runs mutations under NonCancellable so a composable leaving composition mid-write cannot leave DB and UI snapshots out of sync.
    private suspend fun <T> runUserDbWrite(block: suspend () -> T): T =
        withContext(NonCancellable) {
            userDbMutex.withLock {
                block()
            }
        }

    fun refreshUserDataAsync() {
        viewModelScope.launch {
            refreshUserData()
        }
    }

    suspend fun refreshUserData() {
        userDbMutex.withLock {
            refreshUserDataLocked()
        }
    }

    private suspend fun refreshUserDataLocked() {
        if (isUserDbDisposed) return
        val [lists, sessions, allObs] = withContext(Dispatchers.IO) {
            Triple(
                userDb.getManualLists(),
                userDb.getNightSessions(),
                userDb.getAllObservations()
            )
        }
        manualLists = lists
        nightSessions = sessions
        val keys = HashSet<String>(allObs.size)
        val staticKeys = HashSet<StaticCoLocatedKey>(allObs.size)
        for (obs in allObs) {
            keys.add(obs.objectKey)
            if (obs.catalogLabel !in CatalogDatabase.DYNAMIC_CATALOG_LABELS) {
                staticKeys.add(StaticCoLocatedKey(obs.raDeg, obs.decDeg, obs.objectType))
            }
        }
        observedKeys = keys
        observedStaticCoLocatedKeys = staticKeys
        if (lists.none { it.id == lastSelectedObservingListId }) {
            lastSelectedObservingListId = lists.firstOrNull()?.id ?: -1L
        }
        userDataVersion++
    }

    suspend fun createManualList(name: String): Long = runUserDbWrite {
        val id = withContext(Dispatchers.IO) {
            userDb.createManualList(name)
        }
        if (id > 0L) {
            lastSelectedObservingListId = id
            refreshUserDataLocked()
        }
        id
    }

    suspend fun renameManualList(listId: Long, newName: String) {
        runUserDbWrite {
            withContext(Dispatchers.IO) {
                userDb.renameManualList(listId, newName)
            }
            refreshUserDataLocked()
        }
    }

    suspend fun deleteManualList(listId: Long) {
        runUserDbWrite {
            withContext(Dispatchers.IO) {
                userDb.deleteManualList(listId)
            }
            if (lastSelectedObservingListId == listId) {
                lastSelectedObservingListId = -1L
            }
            if (activeListPlayback?.listId == listId) {
                stopObservingListPlayback()
            }
            refreshUserDataLocked()
        }
    }

    fun reorderManualListsInMemory(reordered: List<ObservingListSummary>) {
        manualLists = reordered.mapIndexed { idx, list -> list.copy(sortOrder = idx) }
    }

    fun persistManualListOrderAsync(orderedListIds: List<Long>) {
        viewModelScope.launch {
            runUserDbWrite {
                withContext(Dispatchers.IO) {
                    userDb.reorderManualLists(orderedListIds)
                }
            }
        }
    }

    suspend fun addObjectToList(listId: Long, target: TargetRef): Boolean = runUserDbWrite {
        val playback = activeListPlayback
        val shouldResolve = playback?.listId == listId && target.objectKey !in playback.itemKeys
        val lat = currentLat
        val lon = currentLon
        val timeMs = effectiveSkyTimeMs()
        val [added, resolvedObj] = withContext(Dispatchers.IO) {
            val inserted = userDb.addObjectToList(listId, target)
            val obj = if (inserted && shouldResolve && !isUserDbDisposed) {
                resolveCatalogObjectsMap(
                    refs = listOf(target.catalogLabel to target.catalogEntry),
                    lat = lat,
                    lon = lon,
                    timeMs = timeMs
                )[target.objectKey] ?: syntheticCatalogObject(
                    id = -(target.objectKey.hashCode() and Int.MAX_VALUE) - 1,
                    catalogLabel = target.catalogLabel,
                    catalogEntry = target.catalogEntry,
                    name = target.name,
                    objectType = target.objectType,
                    raDeg = target.raDeg,
                    decDeg = target.decDeg
                )
            } else {
                null
            }
            inserted to obj
        }
        lastSelectedObservingListId = listId
        val current = activeListPlayback
        if (resolvedObj != null && current != null && current.listId == listId &&
            target.objectKey !in current.itemKeys
        ) {
            activeListPlayback = current.copy(items = current.items + resolvedObj)
        }
        refreshUserDataLocked()
        added
    }

    suspend fun removeObjectFromList(listId: Long, catalogLabel: String, catalogEntry: String) {
        runUserDbWrite {
            withContext(Dispatchers.IO) {
                userDb.removeObjectFromList(listId, catalogLabel, catalogEntry)
            }
            val playback = activeListPlayback
            if (playback != null && playback.listId == listId) {
                val removedKey = UserDatabase.objectKey(catalogLabel, catalogEntry)
                val removedIdx = playback.items.indexOfFirst {
                    UserDatabase.objectKey(it.catalogLabel, it.catalogEntry) == removedKey
                }
                if (removedIdx >= 0) {
                    val updatedItems =
                        playback.items.toMutableList().apply { removeAt(removedIdx) }
                    if (updatedItems.isEmpty()) {
                        stopObservingListPlayback()
                    } else if (removedIdx == playback.currentIndex && isMountActiveOrPending) {
                        activeListPlayback = null
                    } else if (removedIdx != playback.currentIndex) {
                        val updatedIndex =
                            if (removedIdx < playback.currentIndex) playback.currentIndex - 1
                            else playback.currentIndex
                        activeListPlayback =
                            ObservingListPlayback(listId, updatedItems, updatedIndex)
                    } else {
                        val lat = currentLat
                        val lon = currentLon
                        val frame = if (isValidCoordinate(lat, lon) && lat != null && lon != null) {
                            AstrometryUtils.horizontalFrame(lat, lon, effectiveSkyTimeMs())
                        } else {
                            null
                        }
                        val isEligible: (CatalogObject) -> Boolean = { obj ->
                            frame == null || frame.isAboveHorizon(obj.ra, obj.dec)
                        }
                        val nextIndex =
                            findNextPlayableIndex(updatedItems, removedIdx - 1, 1, isEligible)
                                ?: findNextPlayableIndex(updatedItems, removedIdx, -1, isEligible)
                        if (nextIndex == null) {
                            stopObservingListPlayback()
                        } else {
                            activeListPlayback =
                                ObservingListPlayback(listId, updatedItems, nextIndex)
                            activatePlaybackObject(updatedItems[nextIndex])
                        }
                    }
                }
            }
            refreshUserDataLocked()
        }
    }

    fun reorderListItemsAsync(listId: Long, orderedItemIds: List<Long>) {
        viewModelScope.launch {
            runUserDbWrite {
                withContext(Dispatchers.IO) {
                    userDb.reorderListItems(listId, orderedItemIds)
                }
            }
        }
    }

    suspend fun getListIdsContainingObject(target: TargetRef): Set<Long> =
        userDbMutex.withLock {
            withContext(Dispatchers.IO) {
                userDb.getListIdsContainingObject(target.catalogLabel, target.catalogEntry)
            }
        }

    suspend fun getObservationsForNight(observingNight: String): List<ObservationRecord> =
        userDbMutex.withLock {
            withContext(Dispatchers.IO) {
                userDb.getObservationsForNight(observingNight)
            }
        }

    suspend fun getAllObservationsForExport(): List<ObservationRecord> =
        userDbMutex.withLock {
            withContext(Dispatchers.IO) {
                userDb.getAllObservations()
                    .sortedWith(compareBy<ObservationRecord> { it.observedAtMs }.thenBy { it.id })
            }
        }

    suspend fun getObservationsForTarget(
        target: TargetRef,
        coLocated: List<CatalogObject>
    ): List<ObservationRecord> = userDbMutex.withLock {
        withContext(Dispatchers.IO) {
            UserDatabase.filterObservationsForTarget(
                allObservations = userDb.getAllObservations(),
                target = target,
                coLocated = coLocated
            )
        }
    }

    suspend fun logObservation(
        target: TargetRef,
        observedAtMs: Long,
        latDeg: Double?,
        lonDeg: Double?,
        altDeg: Double?,
        azDeg: Double?,
        notes: String
    ): Long = runUserDbWrite {
        val nightKey = UserDatabase.computeObservingNightKey(observedAtMs)
        val id = withContext(Dispatchers.IO) {
            userDb.insertObservation(
                target = target,
                observedAtMs = observedAtMs,
                observingNight = nightKey,
                latDeg = latDeg,
                lonDeg = lonDeg,
                altDeg = altDeg,
                azDeg = azDeg,
                notes = notes.trim()
            )
        }
        refreshUserDataLocked()
        id
    }

    suspend fun updateObservationNotes(observationId: Long, notes: String) {
        runUserDbWrite {
            withContext(Dispatchers.IO) {
                userDb.updateObservationNotes(observationId, notes.trim())
            }
            refreshUserDataLocked()
        }
    }

    suspend fun deleteObservation(observationId: Long) {
        runUserDbWrite {
            withContext(Dispatchers.IO) {
                userDb.deleteObservation(observationId)
            }
            refreshUserDataLocked()
        }
    }

    suspend fun deleteObservations(observationIds: List<Long>) {
        if (observationIds.isEmpty()) return
        runUserDbWrite {
            withContext(Dispatchers.IO) {
                userDb.runInTransaction {
                    for (id in observationIds) {
                        userDb.deleteObservation(id)
                    }
                }
            }
            refreshUserDataLocked()
        }
    }

    data class CsvImportResult(
        val format: CsvImportFormat,
        val primaryListId: Long?,
        val latestImportedNight: String?,
        val listsTouched: Int,
        val objectsAdded: Int,
        val duplicateObjectsSkipped: Int,
        val observationsAdded: Int,
        val duplicateObservationsSkipped: Int,
        val failedObjects: List<String> = emptyList()
    )

    private fun epochSeconds(ms: Long): Long =
        if (ms >= 0L) ms / 1000L else (ms - 999L) / 1000L

    private fun addTargetsToList(listId: Long, refs: List<TargetRef>): Pair<Int, Int> {
        var added = 0
        var duplicates = 0
        for (ref in refs) {
            if (userDb.addObjectToList(listId, ref)) {
                added++
            } else {
                duplicates++
            }
        }
        return added to duplicates
    }

    suspend fun importParsedCsv(
        parsed: ParsedCsvImport,
        singleListName: String,
        lat: Double?,
        lon: Double?
    ): CsvImportResult = runUserDbWrite {
        val result = withContext(Dispatchers.IO) {
            val resolvedRows = resolveImportedRows(parsed.rows, lat, lon)
            var primaryListId: Long? = null
            var latestNight: String? = null
            var listsTouched = 0
            var objectsAdded = 0
            var duplicateObjectsSkipped = 0
            var observationsAdded = 0
            var duplicateObservationsSkipped = 0
            val failedObjects = mutableListOf<String>()

            fun recordFailed(row: ParsedCsvRow) {
                val label = row.displayLabel.ifBlank {
                    row.designation.ifBlank { row.name }
                }.trim()
                if (label.isNotEmpty()) failedObjects.add(label)
            }

            userDb.runInTransaction {
                when (parsed.format) {
                    CsvImportFormat.SINGLE_LIST -> {
                        val validRefs = mutableListOf<TargetRef>()
                        for ([row, ref] in resolvedRows) {
                            if (ref != null) validRefs.add(ref) else recordFailed(row)
                        }
                        if (validRefs.isNotEmpty()) {
                            val existingLower = userDb.getManualLists()
                                .mapTo(HashSet()) { it.name.lowercase() }
                            val finalName = uniqueManualListName(singleListName, existingLower)
                            val listId = userDb.createManualList(finalName)
                            if (listId > 0L) {
                                primaryListId = listId
                                listsTouched = 1
                                val [added, dups] = addTargetsToList(listId, validRefs)
                                objectsAdded += added
                                duplicateObjectsSkipped += dups
                            }
                        }
                    }

                    CsvImportFormat.FULL_LISTS -> {
                        val grouped = LinkedHashMap<String, MutableList<TargetRef>>()
                        for ([row, ref] in resolvedRows) {
                            val listName = row.listName?.trim().orEmpty()
                            if (listName.isEmpty()) continue
                            if (ref != null) {
                                grouped.getOrPut(listName) { mutableListOf() }.add(ref)
                            } else {
                                recordFailed(row)
                            }
                        }
                        val existingByName =
                            userDb.getManualLists().associateBy { it.name }.toMutableMap()
                        for ([listName, refs] in grouped) {
                            val existingId = existingByName[listName]?.id
                            val wasNewList = existingId == null
                            val listId = existingId
                                ?: userDb.createManualList(listName).also { newId ->
                                    if (newId > 0L) {
                                        existingByName[listName] = ObservingListSummary(
                                            id = newId,
                                            name = listName,
                                            itemCount = 0,
                                            sortOrder = existingByName.size
                                        )
                                    }
                                }
                            if (listId <= 0L) continue
                            val [added, dups] = addTargetsToList(listId, refs)
                            objectsAdded += added
                            duplicateObjectsSkipped += dups
                            if (wasNewList || added > 0) {
                                if (primaryListId == null) primaryListId = listId
                                listsTouched++
                            }
                        }
                    }

                    CsvImportFormat.OBSERVATIONS -> {
                        val seenKeys = userDb.getAllObservations()
                            .mapTo(HashSet()) {
                                Triple(it.objectKey, epochSeconds(it.observedAtMs), it.notes.trim())
                            }
                        for ([row, ref] in resolvedRows) {
                            val ts = row.observedAtMs ?: continue
                            if (ref == null) {
                                recordFailed(row)
                                continue
                            }
                            val trimmedNotes = row.notes.trim()
                            val dedupKey = Triple(ref.objectKey, epochSeconds(ts), trimmedNotes)
                            if (!seenKeys.add(dedupKey)) {
                                duplicateObservationsSkipped++
                                continue
                            }
                            val nightKey =
                                row.observingNight ?: UserDatabase.computeObservingNightKey(ts)
                            val insertedId = userDb.insertObservation(
                                target = ref,
                                observedAtMs = ts,
                                observingNight = nightKey,
                                latDeg = row.latDeg,
                                lonDeg = row.lonDeg,
                                altDeg = row.altDeg,
                                azDeg = row.azDeg,
                                notes = trimmedNotes
                            )
                            if (insertedId > 0L) {
                                observationsAdded++
                                val prevNight = latestNight
                                if (prevNight == null || nightKey > prevNight) {
                                    latestNight = nightKey
                                }
                            }
                        }
                    }
                }
            }

            CsvImportResult(
                format = parsed.format,
                primaryListId = primaryListId,
                latestImportedNight = latestNight,
                listsTouched = listsTouched,
                objectsAdded = objectsAdded,
                duplicateObjectsSkipped = duplicateObjectsSkipped,
                observationsAdded = observationsAdded,
                duplicateObservationsSkipped = duplicateObservationsSkipped,
                failedObjects = failedObjects
            )
        }
        if (result.primaryListId != null) {
            lastSelectedObservingListId = result.primaryListId
        }
        if (result.listsTouched > 0 || result.observationsAdded > 0) {
            refreshUserDataLocked()
        }
        result
    }

    private fun resolveImportedRows(
        rows: List<ParsedCsvRow>,
        lat: Double?,
        lon: Double?
    ): List<Pair<ParsedCsvRow, TargetRef?>> = resolveImportedRows(
        rows = rows,
        catalogDb = catalogDb,
        loadDynamicObjects = {
            val timeMs = effectiveSkyTimeMs()
            val lookupLat = lat ?: 0.0
            val lookupLon = lon ?: 0.0
            listOf(AstrometryUtils.getSun(timeMs)) +
                    getPlanets(lookupLat, lookupLon, timeMs) +
                    getAsteroids(lookupLat, lookupLon, timeMs) +
                    getComets(lookupLat, lookupLon, timeMs)
        }
    )

    suspend fun buildManualListSkylist(
        entries: List<ResolvedListEntry>
    ): SkylistExportResult = withContext(Dispatchers.IO) {
        SkySafariSkylist.buildSkylist(entries) { obj ->
            catalogDb.getCoLocatedObjects(obj)
        }
    }

    private fun toResolvedListEntry(
        item: ObservingListItemRecord,
        resolvedMap: Map<String, CatalogObject>
    ): ResolvedListEntry {
        val obj = resolvedMap[item.objectKey] ?: syntheticCatalogObject(
            id = -item.id.toInt().coerceAtLeast(1),
            catalogLabel = item.catalogLabel,
            catalogEntry = item.catalogEntry,
            name = item.fallbackName,
            objectType = item.objectType,
            raDeg = item.raDeg,
            decDeg = item.decDeg
        )
        return ResolvedListEntry(
            catalogObject = obj,
            listItemId = item.id
        )
    }

    suspend fun resolveManualListEntries(
        listId: Long,
        lat: Double?,
        lon: Double?
    ): List<ResolvedListEntry> = userDbMutex.withLock {
        withContext(Dispatchers.IO) {
            val rawItems = userDb.getListItems(listId)
            if (rawItems.isEmpty()) return@withContext emptyList()
            val resolvedMap = resolveCatalogObjectsMap(
                refs = rawItems.map { it.catalogLabel to it.catalogEntry },
                lat = lat,
                lon = lon
            )
            rawItems.map { toResolvedListEntry(it, resolvedMap) }
        }
    }

    suspend fun resolveAllManualListsForExport(
        lat: Double?,
        lon: Double?
    ): List<Pair<String, List<ResolvedListEntry>>> = userDbMutex.withLock {
        withContext(Dispatchers.IO) {
            val lists = userDb.getManualLists()
            if (lists.isEmpty()) return@withContext emptyList()
            val itemsByList = lists.map { list -> list.name to userDb.getListItems(list.id) }
            val allRefs = itemsByList.flatMap { [_, items] ->
                items.map { it.catalogLabel to it.catalogEntry }
            }
            if (allRefs.isEmpty()) return@withContext emptyList()
            val resolvedMap = resolveCatalogObjectsMap(allRefs, lat, lon)
            itemsByList.mapNotNull { [listName, items] ->
                if (items.isEmpty()) {
                    null
                } else {
                    listName to items.map { toResolvedListEntry(it, resolvedMap) }
                }
            }
        }
    }

    suspend fun resolveNightSessionEntries(
        observingNight: String,
        lat: Double?,
        lon: Double?
    ): List<ResolvedListEntry> = userDbMutex.withLock {
        withContext(Dispatchers.IO) {
            val obs = userDb.getObservationsForNight(observingNight)
            if (obs.isEmpty()) return@withContext emptyList()
            val grouped = LinkedHashMap<String, MutableList<ObservationRecord>>()
            for (record in obs) {
                grouped.getOrPut(record.objectKey) { mutableListOf() }.add(record)
            }
            val refs = grouped.values.map { list ->
                val first = list.first()
                first.catalogLabel to first.catalogEntry
            }
            val resolvedMap = resolveCatalogObjectsMap(refs, lat, lon)
            grouped.entries.map { [key, records] ->
                val latest = records.last()
                val preview = records.lastOrNull { it.notes.isNotBlank() }?.notes
                val obj = resolvedMap[key] ?: syntheticCatalogObject(
                    id = -latest.id.toInt().coerceAtLeast(1),
                    catalogLabel = latest.catalogLabel,
                    catalogEntry = latest.catalogEntry,
                    name = latest.targetName,
                    objectType = latest.objectType,
                    raDeg = latest.raDeg,
                    decDeg = latest.decDeg
                )
                ResolvedListEntry(
                    catalogObject = obj,
                    observationTimeMs = latest.observedAtMs,
                    observationNotePreview = preview,
                    observationCount = records.size,
                    observationIds = records.map { it.id }
                )
            }.sortedBy { it.observationTimeMs ?: 0L }
        }
    }

    private fun resolveCatalogObjectsMap(
        refs: List<Pair<String, String>>,
        lat: Double?,
        lon: Double?,
        timeMs: Long = effectiveSkyTimeMs()
    ): Map<String, CatalogObject> {
        val result = HashMap<String, CatalogObject>(refs.size)
        val staticPairs = mutableListOf<Pair<String, String>>()
        var needsPlanets = false
        var needsAsteroids = false
        var needsComets = false
        for ([label, entry] in refs) {
            when (label) {
                "Planet", "Solar System" -> needsPlanets = true
                "Asteroid" -> needsAsteroids = true
                "Comet" -> needsComets = true
                UserDatabase.CUSTOM_CATALOG_LABEL -> {}
                else -> staticPairs.add(label to entry)
            }
        }
        if (staticPairs.isNotEmpty()) {
            for (obj in catalogDb.getObjectsByDesignations(staticPairs)) {
                val key = UserDatabase.objectKey(obj.catalogLabel, obj.catalogEntry)
                if (key !in result) result[key] = obj
            }
        }
        if (needsPlanets) {
            val sun = AstrometryUtils.getSun(timeMs)
            result[UserDatabase.objectKey(sun.catalogLabel, sun.catalogEntry)] = sun
            for (obj in getPlanets(lat, lon, timeMs)) {
                result[UserDatabase.objectKey(obj.catalogLabel, obj.catalogEntry)] = obj
            }
        }
        if (needsAsteroids) {
            for (obj in getAsteroids(lat, lon, timeMs)) {
                result[UserDatabase.objectKey(obj.catalogLabel, obj.catalogEntry)] = obj
            }
        }
        if (needsComets) {
            for (obj in getComets(lat, lon, timeMs)) {
                result[UserDatabase.objectKey(obj.catalogLabel, obj.catalogEntry)] = obj
            }
        }
        return result
    }

    private fun syntheticCatalogObject(
        id: Int,
        catalogLabel: String,
        catalogEntry: String,
        name: String,
        objectType: String,
        raDeg: Double,
        decDeg: Double
    ): CatalogObject = CatalogObject(
        id = id,
        catalogLabel = catalogLabel,
        catalogEntry = catalogEntry,
        ra = raDeg,
        dec = decDeg,
        constellation = null,
        objectType = objectType,
        broadCategory = objectType,
        magnitude = null,
        surfaceBrightness = null,
        angularSize = null,
        commonName = name,
        description = null,
        copyright = null
    )

    // --- Camera Tuning, Live Frame & Low-Power State ---

    var currentExposure by mutableFloatStateOf(33000f)
    var currentGain by mutableFloatStateOf(50f)
    var minAnalogGain by mutableFloatStateOf(100f)
    var maxAnalogGain by mutableFloatStateOf(3200f)
    var currentFocus by mutableFloatStateOf(capabilities.defaultFocus)
    var currentZoom by mutableFloatStateOf(1.0f)
    var noiseReductionMode by mutableIntStateOf(0)
    var hotPixelMode by mutableIntStateOf(0)
    var supportedHotPixelModes by mutableStateOf<List<Int>>(emptyList())

    // UVC controls
    var uvcBrightnessMin by mutableIntStateOf(0)
    var uvcBrightnessMax by mutableIntStateOf(100)
    var currentUvcBrightness by mutableIntStateOf(50)
    var latestFrame by mutableStateOf<ImageBitmap?>(null)
    var latestFrameAspect by mutableDoubleStateOf(DEFAULT_CAMERA_ASPECT)
        private set
    var isCameraStuck by mutableStateOf(false)

    @Volatile
    private var lastFrameReceivedRealtime = 0L

    private val _isLowPowerMode = mutableStateOf(false)

    // Volatile mirror for the IO frameJob; exiting low-power resets the stuck-camera deadline.
    @Volatile
    private var isLowPowerSnapshot = false
    var isLowPowerMode: Boolean
        get() = _isLowPowerMode.value
        set(value) {
            val wasLowPower = _isLowPowerMode.value
            if (wasLowPower && !value) {
                lastFrameReceivedRealtime = getElapsedRealtimeMs()
            }
            isLowPowerSnapshot = value
            _isLowPowerMode.value = value
        }

    var starSensitivity by mutableFloatStateOf(50f)
    var uvcStacking by mutableIntStateOf(1)

    val currentSigma: Float
        get() {
            val s = starSensitivity / 100f
            return 5.0f - (s * 3.0f)
        }

    private data class StatsSnapshot(
        val stats: EngineStats,
        val currentSigma: Float?
    )

    private data class RealtimeSettingsSnapshot(
        val gain: Float? = null,
        val exposure: Float? = null,
        val noiseReduction: Int? = null,
        val hotPixelMode: Int? = null,
        val uvcBrightness: Int? = null
    )

    data class EfinderDisconnectAlert(val label: String, val wasConnected: Boolean)

    private var lastCalibratedFocus: Float? = null
    private var lastSeenSyncFailureSeq = 0
    var activeSyncFailure by mutableStateOf<SyncFailureReason?>(null)
    var activeGoToStoppedAlert by mutableStateOf<GoToStoppedAlert?>(null)
    var activeEfinderDisconnectAlert by mutableStateOf<EfinderDisconnectAlert?>(null)
    internal var activeTargetName: String? = null
    private var lunarTargetCoords: Pair<Double, Double>? = null
    private var pushOnlyTarget by mutableStateOf<Triple<Double, Double, String?>?>(null)
    private var clearedEngineTargetBeforePushOnly: Pair<Double, Double>? = null

    @Volatile
    private var pushOnlyStatsGeneration = 0L
    private var lastRawEngineStats: EngineStats = EngineStats()

    val pushOnlyTargetLabel: String? get() = pushOnlyTarget?.third
    val effectiveGuidanceIsAltAz: Boolean
        get() = guidanceMode == "alt_az" || (hasValidLocation && pushOnlyTargetLabel != null)

    private fun overlayPushOnlyTarget(raw: EngineStats): EngineStats {
        val [tRa, tDec, poleLabel] = pushOnlyTarget ?: return raw
        val curRa = raw.ra
        val curDec = raw.dec
        val lat = currentLat
        val lon = currentLon
        val offsets = if (lat != null && lon != null && isValidCoordinate(lat, lon) &&
            curRa != null && curDec != null
        ) {
            AstrometryUtils.calculateAltAzGuidanceOffsets(
                curRa, curDec, tRa, tDec, lat, lon, effectiveSkyTimeMs()
            )
        } else null
        val dRa = if (poleLabel == null && curRa != null) {
            ((((tRa - curRa) % 360.0) + 360.0) % 360.0).let { if (it > 180.0) it - 360.0 else it }
        } else null
        val dDec = if (poleLabel == null && curDec != null) tDec - curDec else null
        return raw.copy(
            targetRa = tRa, targetDec = tDec,
            offsetRa = dRa, offsetDec = dDec,
            offsetAz = offsets?.first, offsetAlt = offsets?.second, offsetAngle = offsets?.third
        )
    }

    fun enableExplore(resolveObject: (CatalogObject) -> CatalogObject = { it }) {
        if (isEngineRunning || !hasValidLocation) return
        isExploreActive = true
        val lat = currentLat
        val lon = currentLon
        val playback = activeListPlayback?.let { it.copy(items = it.items.map(resolveObject)) }
        if (playback != null) activeListPlayback = playback
        val playbackObj = playback?.currentObject
        if (pushOnlyTarget == null && playbackObj != null && lat != null && lon != null &&
            AstrometryUtils.horizontalFrame(lat, lon, effectiveSkyTimeMs())
                .isAboveHorizon(playbackObj.ra, playbackObj.dec)
        ) {
            pushOnlyTarget = Triple(playbackObj.ra, playbackObj.dec, null)
        }
        refreshExplorePointing()
    }

    fun updateExplorePose(pose: SkyMapPose) {
        if (!isExploreActive || isEngineRunning || skyMapCenterTarget != null) return
        skyMapCenterAz = pose.azDeg
        skyMapCenterAlt = pose.altDeg
        skyMapRollRad = pose.rollRad
        refreshExplorePointing()
    }

    fun refreshExplorePointing() {
        if (!isExploreActive || isEngineRunning) return
        val lat = currentLat
        val lon = currentLon
        if (lat == null || lon == null || !isValidCoordinate(lat, lon)) return
        val [curRa, curDec] = AstrometryUtils.horizontalFrame(lat, lon, effectiveSkyTimeMs())
            .altAzToRaDec(skyMapCenterAz ?: 180.0, skyMapCenterAlt ?: 45.0)
        lastRawEngineStats = EngineStats(ra = curRa, dec = curDec, isImuEstimate = true)
        engineStats = overlayPushOnlyTarget(lastRawEngineStats)
    }

    fun disableExplore() {
        val wasExplore = isExploreActive
        isExploreActive = false
        skyMapRollRad = 0.0
        if (wasExplore && !isEngineRunning) {
            pushOnlyTarget = null
            activeTargetName = null
            lastRawEngineStats = EngineStats()
            engineStats = EngineStats()
        }
    }

    private fun clearPushOnlyOverlay() {
        clearedEngineTargetBeforePushOnly = null
        if (pushOnlyTarget == null) return
        pushOnlyTarget = null
        engineStats = lastRawEngineStats.copy(
            targetRa = null, targetDec = null,
            offsetRa = null, offsetDec = null,
            offsetAz = null, offsetAlt = null, offsetAngle = null
        )
    }

    private var statsJob: Job? = null
    private var frameJob: Job? = null

    // Serializes all native/UVC engine start and stop transitions across coroutines.
    private val engineLifecycleMutex = Mutex()
    private var engineStartJob: Job? = null

    fun getAvailableInternalCameras(): String {
        return engine.getAvailableInternalCameras()
    }

    // --- Engine Polling, Telemetry & Stuck-Camera Watchdog ---

    private fun readStatsSnapshot(): StatsSnapshot? {
        val json = engine.getEngineStats()
        return try {
            val obj = JSONObject(json)
            val stats = EngineStats.fromJson(obj)
            if (stats.isMirrored != lastLoggedMirrored) {
                lastLoggedMirrored = stats.isMirrored
                Log.i(
                    "MainViewModel",
                    "Engine mirroring state updated: is_mirrored=${stats.isMirrored}"
                )
            }
            val currentSigma =
                if (obj.isNull("current_sigma")) null else obj.getDouble("current_sigma").toFloat()
            StatsSnapshot(stats, currentSigma)
        } catch (_: Exception) {
            null
        }
    }

    private fun applyStatsSnapshot(snapshot: StatsSnapshot, readGen: Long) {
        val prevRawStats = lastRawEngineStats
        val rawStats = snapshot.stats
        lastRawEngineStats = rawStats
        if (rawStats.targetRa == null || rawStats.targetDec == null) {
            clearedEngineTargetBeforePushOnly = null
        } else if (readGen == pushOnlyStatsGeneration &&
            (rawStats.targetRa to rawStats.targetDec) != clearedEngineTargetBeforePushOnly
        ) {
            pushOnlyTarget = null
            clearedEngineTargetBeforePushOnly = null
        }
        engineStats = overlayPushOnlyTarget(rawStats)
        if (rawStats.targetRa != null || !rawStats.mountState.isEnabled || pushOnlyTarget != null) {
            activeGoToStoppedAlert = null
        } else {
            val isLunar =
                lunarTargetCoords?.let { prevRawStats.isTargetMatch(it.first, it.second) } == true
            detectGoToStoppedAlert(prevRawStats, rawStats, activeTargetName, isLunar)?.let {
                activeGoToStoppedAlert = it
            }
        }
        if (prevRawStats.targetRa != rawStats.targetRa || prevRawStats.targetDec != rawStats.targetDec) {
            activeTargetName = null
        }
        snapshot.stats.focus?.let { calibratedFocus ->
            if (calibratedFocus != lastCalibratedFocus) {
                lastCalibratedFocus = calibratedFocus
                currentFocus = calibratedFocus
                if (isAutoEngineSession) {
                    settingsManager.manualFocus = calibratedFocus
                }
            }
        }
        snapshot.currentSigma?.let { currentSigmaVal ->
            if (isAutoEngineSession) {
                starSensitivity = 100f * (5.0f - currentSigmaVal) / 3.0f
            }
        }
        if (snapshot.stats.syncFailureSeq > lastSeenSyncFailureSeq) {
            lastSeenSyncFailureSeq = snapshot.stats.syncFailureSeq
            activeSyncFailure = snapshot.stats.syncFailureReason
        }
    }

    @Volatile
    private var lastFrameTimestamp = 0L

    fun dismissCameraStuckDialog() {
        // Offset deadline before clearing flag so frameJob cannot observe !isCameraStuck with stale baseline.
        lastFrameReceivedRealtime = getElapsedRealtimeMs() + 10000L
        isCameraStuck = false
    }

    private fun startPolling(activeMode: EngineMode) {
        lastFrameReceivedRealtime = getElapsedRealtimeMs()

        statsJob?.cancel()
        frameJob?.cancel()

        statsJob = viewModelScope.launch(Dispatchers.IO) {
            val pollingSession = engineSessionGeneration
            var lastStatsErrorTime = 0L
            while (isActive) {
                try {
                    val statsGen = pushOnlyStatsGeneration
                    val statsSnapshot = readStatsSnapshot()
                    val settingsSnapshot = if (activeMode == EngineMode.EFINDER) {
                        null
                    } else {
                        readRealtimeSettings(
                            mode = activeMode,
                            isAuto = isAutoEngineSession,
                            wrapper = uvcWrapper
                        )
                    }
                    var autoStopped = false
                    withContext(Dispatchers.Main) {
                        if (isActive && isEngineRunning && engineMode == activeMode &&
                            engineSessionGeneration == pollingSession
                        ) {
                            val rawStatus = statsSnapshot?.stats?.status
                            if (activeMode == EngineMode.EFINDER &&
                                (rawStatus == EngineStats.STATUS_EFINDER_CONNECT_FAILED ||
                                        rawStatus == EngineStats.STATUS_EFINDER_CONNECTION_LOST)
                            ) {
                                val label = statsSnapshot.stats.externalFinderLabel
                                    ?: "${settingsManager.externalFinderHost}:${settingsManager.externalFinderPort}"
                                activeEfinderDisconnectAlert = EfinderDisconnectAlert(
                                    label = label,
                                    wasConnected = rawStatus == EngineStats.STATUS_EFINDER_CONNECTION_LOST
                                )
                                autoStopped = true
                                viewModelScope.launch {
                                    engineLifecycleMutex.withLock {
                                        if (engineSessionGeneration == pollingSession && isEngineRunning) {
                                            stopEngineInternalLocked()
                                        }
                                    }
                                }
                            } else {
                                statsSnapshot?.let { applyStatsSnapshot(it, statsGen) }
                                if (settingsSnapshot != null) {
                                    applyRealtimeSettings(settingsSnapshot)
                                }
                            }
                        }
                    }
                    if (autoStopped) break
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    val now = getElapsedRealtimeMs()
                    if (now - lastStatsErrorTime > 3000L) {
                        lastStatsErrorTime = now
                        Log.e("MainViewModel", "Error in updateStats: ${e.message}")
                    }
                }
                delay(SCREEN_UPDATE_INTERVAL_MS.milliseconds)
            }
        }

        if (activeMode == EngineMode.EFINDER) return

        frameJob = viewModelScope.launch(Dispatchers.IO) {
            var lastFrameErrorTime = 0L
            var lastReportedStuckBaseline = -1L
            while (isActive) {
                if (!isLowPowerSnapshot) {
                    var markStuckBaseline: Long? = null
                    try {
                        val sinceLast = lastFrameTimestamp
                        val stuckCheckBaseline = lastFrameReceivedRealtime
                        val frame = engine.getLatestFrame(sinceLast)
                        if (frame != null && frame.timestamp > sinceLast) {
                            withContext(Dispatchers.Main) {
                                if (isActive && isEngineRunning) {
                                    latestFrame = frame.imageBitmap
                                    val fw = frame.imageBitmap.width
                                    val fh = frame.imageBitmap.height
                                    if (fw > 0 && fh > 0) {
                                        latestFrameAspect = fw.toDouble() / fh.toDouble()
                                    }
                                    lastFrameTimestamp = frame.timestamp
                                    lastFrameReceivedRealtime = getElapsedRealtimeMs()
                                    isCameraStuck = false
                                }
                            }
                        } else if (stuckCheckBaseline != lastReportedStuckBaseline) {
                            val timeSinceLastFrame =
                                getElapsedRealtimeMs() - stuckCheckBaseline
                            if (timeSinceLastFrame > CAMERA_STUCK_TIMEOUT_MS) {
                                markStuckBaseline = stuckCheckBaseline
                            }
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        val now = getElapsedRealtimeMs()
                        if (now - lastFrameErrorTime > 3000L) {
                            lastFrameErrorTime = now
                            Log.e("MainViewModel", "Error in fetchLatestFrame: ${e.message}")
                        }
                    }
                    if (markStuckBaseline != null) {
                        lastReportedStuckBaseline = markStuckBaseline
                        withContext(Dispatchers.Main) {
                            // Verify baseline is unchanged on Main so a concurrent frame or dialog dismissal is never clobbered.
                            if (isActive && isEngineRunning && !isCameraStuck &&
                                lastFrameReceivedRealtime == markStuckBaseline
                            ) {
                                isCameraStuck = true
                            }
                        }
                    }
                }
                delay(SCREEN_UPDATE_INTERVAL_MS.milliseconds)
            }
        }
    }

    private fun stopPolling() {
        statsJob?.cancel()
        frameJob?.cancel()
        statsJob = null
        frameJob = null
    }

    private suspend fun stopPollingAndJoin() {
        val activeStatsJob = statsJob
        val activeFrameJob = frameJob
        statsJob = null
        frameJob = null
        activeStatsJob?.cancelAndJoin()
        activeFrameJob?.cancelAndJoin()
    }

    private fun resetMountSessionState() {
        engineSessionGeneration++
        activeMountEndpoint = null
        activeSerialVidPid = null
        activeGoToStoppedAlert = null
        activeTargetName = null
        lunarTargetCoords = null
        pushOnlyTarget = null
        clearedEngineTargetBeforePushOnly = null
        pushOnlyStatsGeneration++
        lastRawEngineStats = EngineStats()
    }

    private fun resetEngineUiState() {
        engineMode = EngineMode.STOPPED
        isExploreActive = false
        skyMapRollRad = 0.0
        isAutoEngineSession = false
        isLowPowerMode = false
        currentZoom = 1.0f
        skyMapCameraLocked = true
        engineStats = EngineStats()
        latestFrame = null
        latestFrameAspect = DEFAULT_CAMERA_ASPECT
        isCameraStuck = false
        lastFrameTimestamp = 0L
        lastCalibratedFocus = null
        lastSeenSyncFailureSeq = 0
        activeSyncFailure = null
        activeListPlayback = null
        resetMountSessionState()
    }

    private fun prepareStartUiState(lat: Double, lon: Double, initialZoom: Float) {
        isExploreActive = false
        skyMapRollRad = 0.0
        engineStats = EngineStats()
        resetSimulatedTime()
        resetMountSessionState()
        latestFrame = null
        latestFrameAspect = DEFAULT_CAMERA_ASPECT
        lastFrameTimestamp = 0L
        isCameraStuck = false
        lastFrameReceivedRealtime = getElapsedRealtimeMs()
        lastCalibratedFocus = null
        lastSeenSyncFailureSeq = 0
        activeSyncFailure = null
        activeEfinderDisconnectAlert = null
        activeListPlayback = null
        currentLat = lat
        currentLon = lon
        currentZoom = initialZoom
    }

    // --- Native & External UVC Engine Lifecycle ---

    private fun launchEngineStart(
        lat: Double,
        lon: Double,
        initialZoom: Float,
        errorLabel: String,
        onFailed: (() -> Unit)?,
        startNative: () -> Unit,
        onStarted: () -> Unit
    ) {
        val prevStart = engineStartJob
        prevStart?.cancel()
        engineStartJob = viewModelScope.launch(Dispatchers.Main) {
            prevStart?.join()
            engineLifecycleMutex.withLock {
                if (!isActive) return@withLock
                if (isEngineRunning || uvcWrapper != null) {
                    stopEngineInternalLocked(restarting = true)
                }
                if (!isActive) return@withLock
                prepareStartUiState(lat, lon, initialZoom)

                try {
                    withContext(Dispatchers.IO) { startNative() }
                } catch (e: CancellationException) {
                    withContext(NonCancellable + Dispatchers.IO) {
                        engine.stopEngine()
                    }
                    throw e
                } catch (e: Exception) {
                    Log.e("MainViewModel", "Failed to start $errorLabel", e)
                    stopEngineInternalLocked(restarting = true)
                    onFailed?.invoke()
                    return@withLock
                }

                if (!isActive) {
                    withContext(NonCancellable + Dispatchers.IO) {
                        engine.stopEngine()
                    }
                    resetEngineUiState()
                    return@withLock
                }

                onStarted()
                onEngineLifecycleChanged?.invoke(true)
            }
        }
    }

    fun executeStartEngine(
        cameraId: String,
        lat: Double = INVALID_COORD,
        lon: Double = INVALID_COORD,
        onFailed: (() -> Unit)? = null
    ) {
        val isDemo = cameraId == "demo"
        val isAutoSettings =
            !isDemo && settingsManager.cameraSettingsMode == "Auto"
        val forcedSensorMode = if (isAutoSettings) "Processed" else settingsManager.sensorMode
        val initialZoom = if (isDemo || forcedSensorMode != "Processed") {
            1.0f
        } else if (isAutoSettings) {
            settingsManager.autoZoomRatio.coerceIn(1.0f, 2.0f)
        } else {
            settingsManager.manualZoomRatio.coerceAtLeast(1.0f)
        }
        val downsampling = if (isDemo) 0 else settingsManager.downsampling
        val motionSensorMode = if (isDemo) 0 else settingsManager.motionSensorMode
        val forcedDownsampling = if (isAutoSettings) {
            if (capabilities.isApple) 1 else 2 // 1 = None (iOS camera outputs 2016x1512 directly), 2 = 2x2 (Android 12MP -> 2000x1500)
        } else {
            if (downsampling == 0) 1 else downsampling // 0 ("Off" in UI) maps to 1 (None) in engine
        }
        val forcedCameraId = if (isAutoSettings && cameraId != "demo") {
            if (capabilities.isApple) cameraId else "0"
        } else cameraId

        launchEngineStart(
            lat = lat,
            lon = lon,
            initialZoom = initialZoom,
            errorLabel = "camera engine",
            onFailed = onFailed,
            startNative = {
                engine.startNativeCameraEngine(
                    motionSensorMode,
                    forcedSensorMode,
                    forcedCameraId,
                    forcedDownsampling,
                    lat,
                    lon,
                    settingsManager,
                    isAutoSettings,
                    initialZoom
                )
            },
            onStarted = {
                isLowPowerMode = false
                isAutoEngineSession = isAutoSettings
                engineMode = EngineMode.NATIVE
                skyMapCameraLocked = true

                val gainRange = engine.getNativeCameraGainRange()
                val [minG, maxG, defaultG] = if (gainRange != null && gainRange.size >= 3) {
                    Triple(gainRange[0], gainRange[1], gainRange[2])
                } else {
                    Triple(100f, 3200f, 3200f)
                }
                minAnalogGain = minG
                maxAnalogGain = maxG

                if (isDemo) {
                    starSensitivity = 100f
                    uvcStacking = 1
                    engine.setEngineSigma(currentSigma)
                } else if (isAutoSettings) {
                    if (!capabilities.isApple) {
                        val savedFocus = settingsManager.manualFocus
                        val focusToApply =
                            if (savedFocus in capabilities.focusRange) savedFocus else capabilities.defaultFocus
                        setFocus(focusToApply)
                    }
                    starSensitivity = 50f
                    uvcStacking = 1
                    engine.setEngineSigma(currentSigma)
                } else {
                    var savedGain = settingsManager.manualGain
                    if (savedGain < 0f) savedGain = defaultG
                    savedGain = savedGain.coerceIn(minAnalogGain, maxAnalogGain)
                    setGain(savedGain)

                    setFocus(settingsManager.manualFocus)
                    setNoiseReduction(settingsManager.manualNoiseReduction)
                    updateHotPixelMode(settingsManager.manualHotPixelMode)
                    setExposure(settingsManager.manualExposureUs)

                    updateStarSensitivity(settingsManager.manualStarSensitivity)
                    updateUvcStacking(settingsManager.manualUvcStacking)
                }

                supportedHotPixelModes =
                    engine.getNativeCameraSupportedHotPixelModes().toList()
                engine.setEngineStrictMatch(false)
                startPolling(EngineMode.NATIVE)
            }
        )
    }

    fun startUvcEngine(
        lat: Double = 200.0,
        lon: Double = 200.0,
        wrapper: UvcCameraHandler? = uvcWrapper,
        onFailed: (() -> Unit)? = null
    ) {
        val isAutoSettings = settingsManager.cameraSettingsMode == "Auto"
        val motionSensorMode = settingsManager.motionSensorMode
        val configuredUvcFps = settingsManager.uvcFps
        val configuredUvcWidth = settingsManager.uvcWidth
        val configuredUvcHeight = settingsManager.uvcHeight
        val configuredDownsampling = settingsManager.downsampling

        val prevStart = engineStartJob
        prevStart?.cancel()
        // UNDISPATCHED enters the try/finally synchronously so wrapper ownership is always released even if cancelled before dispatch.
        engineStartJob = viewModelScope.launch(
            context = Dispatchers.Main,
            start = CoroutineStart.UNDISPATCHED
        ) {
            var releaseWrapperOnExit = true
            var externalEngineStarted = false
            try {
                prevStart?.join()
                engineLifecycleMutex.withLock {
                    if (!isActive) return@withLock
                    if (isEngineRunning || (uvcWrapper != null && uvcWrapper !== wrapper)) {
                        stopEngineInternalLocked(restarting = true)
                    }
                    if (!isActive) return@withLock
                    uvcWrapper = wrapper
                    prepareStartUiState(lat, lon, 1.0f)

                    val uvcWidth = wrapper?.previewWidth ?: configuredUvcWidth
                    val uvcHeight = wrapper?.previewHeight ?: configuredUvcHeight
                    val autoDownsampling =
                        if (uvcWidth.toLong() * uvcHeight.toLong() < 1_250_000L) 0 else 2
                    val forcedDownsampling =
                        if (isAutoSettings) autoDownsampling else configuredDownsampling

                    try {
                        withContext(Dispatchers.IO) {
                            engine.startExternalCameraEngine(
                                uvcWidth,
                                uvcHeight,
                                motionSensorMode,
                                forcedDownsampling,
                                lat,
                                lon,
                                settingsManager,
                                isAutoSettings,
                                configuredUvcFps,
                                wrapper
                            )
                            externalEngineStarted = true
                        }
                    } catch (e: CancellationException) {
                        externalEngineStarted = true
                        throw e
                    } catch (e: Exception) {
                        Log.e("MainViewModel", "Failed to start UVC engine", e)
                        stopEngineInternalLocked(restarting = true)
                        releaseWrapperOnExit = false
                        onFailed?.invoke()
                        return@withLock
                    }

                    if (!isActive) {
                        resetEngineUiState()
                        return@withLock
                    }

                    isAutoEngineSession = isAutoSettings
                    engineMode = EngineMode.UVC
                    skyMapCameraLocked = true

                    uvcBrightnessMin = 0
                    uvcBrightnessMax = 100
                    minAnalogGain = 0f
                    maxAnalogGain = 100f

                    val fps = configuredUvcFps.coerceAtLeast(1)
                    val initialGain = if (isAutoSettings) {
                        100f
                    } else {
                        val saved = settingsManager.manualGain
                        if (saved < 0f) 100f else saved.coerceIn(0f, 100f)
                    }

                    // Both Auto and Manual modes run the same AEC Prime-and-Lock startup sequence:
                    // 200ms stabilize -> 750ms Mode 2 prime -> Lock Mode 1 -> 1/fps exposure -> initialGain
                    currentExposure = (1_000_000 / fps).toFloat()
                    currentGain = initialGain
                    wrapper?.startZeroCopyStream(initialGain.toInt())

                    val initialBrightness =
                        if (isAutoSettings) 50 else settingsManager.manualUvcBrightness
                    setUvcBrightness(initialBrightness)

                    if (isAutoSettings) {
                        updateStarSensitivity(50f)
                        updateUvcStacking(1)
                    } else {
                        updateStarSensitivity(settingsManager.manualStarSensitivity)
                        updateUvcStacking(settingsManager.manualUvcStacking)
                    }

                    engine.setEngineSigma(currentSigma)
                    engine.setEngineStrictMatch(true)

                    startPolling(EngineMode.UVC)
                    onEngineLifecycleChanged?.invoke(true)
                    releaseWrapperOnExit = false
                }
            } finally {
                if (releaseWrapperOnExit) {
                    if (uvcWrapper === wrapper) {
                        uvcWrapper = null
                    }
                    withContext(NonCancellable + Dispatchers.IO) {
                        if (externalEngineStarted) {
                            engine.stopEngine()
                        }
                        wrapper?.release()
                    }
                }
            }
        }
    }

    fun startConfiguredExternalFinder(
        lat: Double = INVALID_COORD,
        lon: Double = INVALID_COORD,
        onFailed: (() -> Unit)? = null
    ) {
        val transport =
            capabilities.resolveEfinderTransport(settingsManager.externalFinderTransport)
        val isBt = transport != SettingsManager.EFINDER_TRANSPORT_WIFI
        val btDevice = if (isBt) selectedBtEfinderDevice else null
        val validHost = if (!isBt) validateMountHost(settingsManager.externalFinderHost) else null
        val validPort =
            if (!isBt) settingsManager.externalFinderPort.takeIf { it in MOUNT_PORT_RANGE } else null
        if ((isBt && btDevice == null) || (!isBt && (validHost == null || validPort == null))) {
            onFailed?.invoke()
            return
        }
        launchEngineStart(
            lat = lat,
            lon = lon,
            initialZoom = 1.0f,
            errorLabel = if (isBt) "Bluetooth external e-finder engine" else "external e-finder engine",
            onFailed = onFailed,
            startNative = {
                if (btDevice != null) {
                    engine.startExternalFinderBleEngine(btDevice.name, lat, lon)
                } else {
                    engine.startExternalFinderEngine(validHost!!, validPort!!, lat, lon)
                }
            },
            onStarted = {
                isLowPowerMode = false
                isAutoEngineSession = false
                engineMode = EngineMode.EFINDER
                skyMapCameraLocked = true
                if (btDevice != null) {
                    if (transport == SettingsManager.EFINDER_TRANSPORT_SPP) {
                        btTransport.connectSppClient(btDevice.id)
                    } else {
                        btTransport.connectClient(btDevice.id)
                    }
                }
                startPolling(EngineMode.EFINDER)
            }
        )
    }

    // --- Realtime Camera & Processing Controls ---

    fun setExposure(us: Float) {
        currentExposure = us
        if (settingsManager.cameraSettingsMode == "Manual") {
            settingsManager.manualExposureUs = us
        }
        viewModelScope.launch(Dispatchers.IO) {
            engine.setNativeCameraExposure(us.toInt())
        }
    }

    fun updateStarSensitivity(s: Float) {
        starSensitivity = s
        if (settingsManager.cameraSettingsMode == "Manual") {
            settingsManager.manualStarSensitivity = s
        }
        val sigma = currentSigma
        viewModelScope.launch(Dispatchers.IO) {
            engine.setEngineSigma(sigma)
        }
    }

    private fun readRealtimeSettings(
        mode: EngineMode,
        isAuto: Boolean,
        wrapper: UvcCameraHandler?
    ): RealtimeSettingsSnapshot {
        return when (mode) {
            EngineMode.NATIVE -> {
                var gain: Float? = null
                var exposure: Float? = null
                var noiseReduction: Int? = null
                var hotPixel: Int? = null
                if (isAuto) {
                    val g = engine.getNativeCameraGain()
                    if (!g.isNaN() && g > 0) gain = g
                    val exp = engine.getNativeCameraExposure()
                    if (exp > 0) exposure = exp.toFloat()
                    noiseReduction = engine.getNativeCameraNoiseReduction()
                    hotPixel = engine.getNativeCameraHotPixelMode()
                }
                RealtimeSettingsSnapshot(
                    gain = gain,
                    exposure = exposure,
                    noiseReduction = noiseReduction,
                    hotPixelMode = hotPixel
                )
            }

            EngineMode.UVC if wrapper?.isPipelineReady == true -> {
                var gain: Float? = null
                if (isAuto) {
                    val hwGain = wrapper.getHardwareGain()
                    if (hwGain != null && hwGain in 0..100) gain = hwGain.toFloat()
                }
                val hwBrightness = wrapper.getHardwareBrightness()
                RealtimeSettingsSnapshot(
                    gain = gain,
                    uvcBrightness = if (hwBrightness != null && hwBrightness in 0..100) hwBrightness else null
                )
            }

            else -> RealtimeSettingsSnapshot()
        }
    }

    private fun applyRealtimeSettings(snapshot: RealtimeSettingsSnapshot) {
        snapshot.gain?.let { currentGain = it }
        snapshot.exposure?.let { currentExposure = it }
        snapshot.noiseReduction?.let { noiseReductionMode = it }
        snapshot.hotPixelMode?.let { hotPixelMode = it }
        snapshot.uvcBrightness?.let { currentUvcBrightness = it }
    }

    suspend fun fetchRealtimeSettings() {
        val mode = engineMode
        if (mode == EngineMode.STOPPED || mode == EngineMode.EFINDER) return
        val isAuto = isAutoEngineSession
        val wrapper = uvcWrapper
        val [snapshot, gainAndExp] = withContext(Dispatchers.IO) {
            val realtime = readRealtimeSettings(
                mode = mode,
                isAuto = isAuto,
                wrapper = wrapper
            )
            val nativeRanges = if (mode != EngineMode.UVC) {
                engine.getNativeCameraGainRange() to engine.getNativeCameraExposure()
            } else {
                null
            }
            realtime to nativeRanges
        }
        if (isEngineRunning && engineMode == mode) {
            if (gainAndExp != null) {
                val [range, exposureUs] = gainAndExp
                if (range != null && range.size >= 2) {
                    minAnalogGain = range[0]
                    maxAnalogGain = range[1].coerceAtLeast(minAnalogGain + 1f)
                } else {
                    minAnalogGain = 100f
                    maxAnalogGain = 3200f
                }
                if (exposureUs > 0) {
                    currentExposure = exposureUs.toFloat().coerceIn(capabilities.exposureRange)
                }
            }
            applyRealtimeSettings(snapshot)
        }
    }

    fun setZoom(zoom: Float) {
        val clamped = if (settingsManager.cameraSettingsMode == "Manual") {
            zoom.coerceAtLeast(1.0f)
        } else {
            zoom.coerceIn(1.0f, 2.0f)
        }
        if (currentZoom == clamped) return
        currentZoom = clamped
        if (settingsManager.cameraSettingsMode == "Manual") {
            settingsManager.manualZoomRatio = clamped
        } else {
            settingsManager.autoZoomRatio = clamped
        }
        viewModelScope.launch(Dispatchers.IO) {
            engine.setNativeCameraZoomRatio(clamped)
        }
    }

    fun setGain(gain: Float) {
        currentGain = gain
        if (settingsManager.cameraSettingsMode == "Manual") {
            settingsManager.manualGain = gain
        }
        viewModelScope.launch(Dispatchers.IO) {
            engine.setNativeCameraGain(gain)
        }
    }

    fun setFocus(focus: Float) {
        currentFocus = focus
        settingsManager.manualFocus = focus
        lastCalibratedFocus = focus
        viewModelScope.launch(Dispatchers.IO) {
            engine.setNativeCameraFocus(focus)
        }
    }

    fun setNoiseReduction(mode: Int) {
        noiseReductionMode = mode
        if (settingsManager.cameraSettingsMode == "Manual") {
            settingsManager.manualNoiseReduction = mode
        }
        viewModelScope.launch(Dispatchers.IO) {
            engine.setNativeCameraNoiseReduction(mode)
        }
    }

    fun updateHotPixelMode(mode: Int) {
        hotPixelMode = mode
        if (settingsManager.cameraSettingsMode == "Manual") {
            settingsManager.manualHotPixelMode = mode
        }
        viewModelScope.launch(Dispatchers.IO) {
            engine.setNativeCameraHotPixelMode(mode)
        }
    }

    fun setUvcBrightness(brightness: Int) {
        currentUvcBrightness = brightness
        if (settingsManager.cameraSettingsMode == "Manual") {
            settingsManager.manualUvcBrightness = brightness
        }
        viewModelScope.launch(Dispatchers.IO) {
            engine.setNativeCameraBrightness(brightness)
        }
    }

    fun setHfrEnabled(enabled: Boolean) {
        engine.setHfrEnabled(enabled)
    }

    fun updateUvcStacking(frames: Int) {
        uvcStacking = frames.coerceIn(1, 10)
        if (settingsManager.cameraSettingsMode == "Manual") {
            settingsManager.manualUvcStacking = uvcStacking
        }
        if (engineMode == EngineMode.UVC) {
            val fps = settingsManager.uvcFps.coerceAtLeast(1)
            currentExposure = (1_000_000f / fps) * uvcStacking
        }
        engine.updateUvcStacking(uvcStacking)
    }

    // --- GoTo Target, Observing List Playback, Telescope Sync & Alignment ---

    var activeListPlayback by mutableStateOf<ObservingListPlayback?>(null)
        private set

    private fun applyGoToTarget(
        ra: Double,
        dec: Double,
        epoch: Double = 2000.0,
        isLunar: Boolean = false
    ) {
        if (!isEngineRunning && isExploreActive) {
            val [tRa, tDec] = AstrometryUtils.precessToJ2000(ra, dec, epoch)
            lunarTargetCoords = null
            activeTargetName = null
            pushOnlyTarget = Triple(tRa, tDec, null)
            engineStats = overlayPushOnlyTarget(lastRawEngineStats)
            skyMapCenterTarget = null
            Log.i("MainViewModel", "Explore Push-To Target set: RA=$tRa, Dec=$tDec")
        } else if (canTriggerGoToNow) {
            clearPushOnlyOverlay()
            lunarTargetCoords = if (isLunar) ra to dec else null
            engine.setGoToTarget(ra, dec, epoch, isLunar)
            skyMapCenterTarget = null
            skyMapCameraLocked = true
            Log.i(
                "MainViewModel",
                "GoTo Target set: RA=$ra, Dec=$dec, Epoch=$epoch, lunar=$isLunar"
            )
        } else {
            Log.w(
                "MainViewModel",
                "GoTo Target unavailable (running=$isEngineRunning, mountState=${engineStats.mountState}, gotoReady=${engineStats.mountGotoReady})"
            )
        }
    }

    fun setPushOnlyTarget(ra: Double, dec: Double, label: String) {
        if (!isPointingActive) return
        activeListPlayback = null
        lunarTargetCoords = null
        activeGoToStoppedAlert = null
        activeTargetName = null
        if (isEngineRunning) {
            clearedEngineTargetBeforePushOnly =
                lastRawEngineStats.targetRa?.let { r -> lastRawEngineStats.targetDec?.let { r to it } }
            if (engineStats.mountState.isSlewActive) abortMountSlew()
            engine.clearGoToTarget()
            pushOnlyStatsGeneration++
            skyMapCameraLocked = true
        }
        pushOnlyTarget = Triple(ra, dec, label)
        engineStats = overlayPushOnlyTarget(lastRawEngineStats)
        skyMapCenterTarget = null
        Log.i("MainViewModel", "Push-To Target set: RA=$ra, Dec=$dec, label=$label")
    }

    private fun activatePlaybackObject(obj: CatalogObject) {
        if (canTriggerGoToNow) {
            applyGoToTarget(obj.ra, obj.dec, 2000.0, isLunar = obj.isMoonObject())
        } else {
            lunarTargetCoords = null
            clearPushOnlyOverlay()
            if (isEngineRunning) {
                engine.clearGoToTarget()
            }
            skyMapCameraLocked = false
            skyMapCenterTarget = Pair(obj.ra, obj.dec)
        }
    }

    fun startObservingListPlayback(
        listId: Long,
        items: List<CatalogObject>,
        isEligible: (CatalogObject) -> Boolean
    ): Boolean {
        val firstIndex = findNextPlayableIndex(items, -1, 1, isEligible) ?: return false
        activeListPlayback = ObservingListPlayback(listId, items, firstIndex)
        activatePlaybackObject(items[firstIndex])
        return true
    }

    fun stepObservingListPlayback(
        delta: Int,
        isEligible: (CatalogObject) -> Boolean,
        resolveObject: (CatalogObject) -> CatalogObject
    ) {
        val playback = activeListPlayback ?: return
        val resolvedItems = playback.items.map(resolveObject)
        val nextIndex = findNextPlayableIndex(
            items = resolvedItems,
            fromExclusive = playback.currentIndex,
            step = delta,
            isEligible = isEligible
        ) ?: return
        activeListPlayback = playback.copy(items = resolvedItems, currentIndex = nextIndex)
        activatePlaybackObject(resolvedItems[nextIndex])
    }

    fun stopObservingListPlayback() {
        activeListPlayback = null
        if (isEngineRunning && engineStats.mountState.isSlewActive) {
            abortMountSlew()
        }
        if (isPointingActive) {
            clearGoToTarget()
        }
    }

    fun setGoToTarget(
        ra: Double,
        dec: Double,
        epoch: Double = 2000.0,
        targetKey: String? = null,
        isLunar: Boolean = targetKey == UserDatabase.objectKey("Planet", "Moon") ||
                targetKey == UserDatabase.objectKey("Solar System", "Moon")
    ) {
        val playback = activeListPlayback
        if (playback != null) {
            val keyMatchIndex = if (targetKey != null) {
                playback.items.indexOfFirst {
                    UserDatabase.objectKey(it.catalogLabel, it.catalogEntry) == targetKey
                }
            } else {
                -1
            }
            val matchIndex = if (keyMatchIndex >= 0) {
                keyMatchIndex
            } else {
                playback.items.indexOfFirst {
                    AstrometryUtils.angularDistance(it.ra, it.dec, ra, dec) < 0.05
                }
            }
            activeListPlayback = if (matchIndex >= 0) {
                val matched = playback.items[matchIndex]
                val updatedItems =
                    if (CatalogDatabase.isDynamicObject(matched) &&
                        (matched.ra != ra || matched.dec != dec)
                    ) {
                        playback.items.toMutableList().apply {
                            this[matchIndex] = matched.copy(ra = ra, dec = dec)
                        }
                    } else {
                        playback.items
                    }
                playback.copy(items = updatedItems, currentIndex = matchIndex)
            } else {
                null
            }
        }
        applyGoToTarget(ra, dec, epoch, isLunar)
    }

    fun clearGoToTarget() {
        activeListPlayback = null
        lunarTargetCoords = null
        clearPushOnlyOverlay()
        if (isEngineRunning) {
            engine.clearGoToTarget()
            Log.i("MainViewModel", "GoTo Target cleared")
        } else if (isExploreActive) {
            Log.i("MainViewModel", "Explore Push-To Target cleared")
        } else {
            Log.w("MainViewModel", "Engine not running, cannot clear GoTo Target")
        }
    }

    private val mountCommandDispatcher = Dispatchers.IO.limitedParallelism(1)

    @Volatile
    private var engineSessionGeneration = 0L

    fun connectMount(
        mount: SupportedMount,
        host: String,
        port: Int
    ) {
        if (!mountControlEnabled || !isEngineRunning) return
        val validHost = validateMountHost(host) ?: return
        if (port !in MOUNT_PORT_RANGE) return
        val targetEndpoint = "$validHost:$port"
        if (!engineStats.mountState.isEnabled || activeMountType != mount || activeMountEndpoint != targetEndpoint) {
            clearGoToTarget()
        }
        settingsManager.mountType = mount.id
        settingsManager.mountUsbMode = false
        settingsManager.setMountHost(mount, validHost)
        settingsManager.setMountPort(mount, port)
        activeMountType = mount
        activeMountEndpoint = targetEndpoint
        activeSerialVidPid = null
        val session = engineSessionGeneration
        viewModelScope.launch(mountCommandDispatcher) {
            if (engineSessionGeneration != session) return@launch
            engine.configureMount(mount.id, validHost, port)
        }
    }

    fun connectMountSerial(
        mount: SupportedMount,
        vidPid: String,
        label: String
    ) {
        if (!mountControlEnabled || !isEngineRunning || !mount.supportsUsb) return
        val targetEndpoint = "USB · $label"
        if (!engineStats.mountState.isEnabled ||
            activeMountType != mount ||
            !vidPid.equals(activeSerialVidPid, ignoreCase = true)
        ) {
            clearGoToTarget()
        }
        settingsManager.mountType = mount.id
        settingsManager.mountUsbMode = true
        activeMountType = mount
        activeMountEndpoint = targetEndpoint
        activeSerialVidPid = vidPid
        val session = engineSessionGeneration
        viewModelScope.launch(mountCommandDispatcher) {
            if (engineSessionGeneration != session) return@launch
            engine.configureMountSerial(mount.id, vidPid)
        }
    }

    fun reconnectActiveSerialMount(vidPid: String) {
        if (!mountControlEnabled || !isEngineRunning || !vidPid.equals(
                activeSerialVidPid,
                ignoreCase = true
            )
        ) return
        val mount = activeMountType
        val session = engineSessionGeneration
        viewModelScope.launch(mountCommandDispatcher) {
            if (engineSessionGeneration != session) return@launch
            engine.configureMountSerial(mount.id, vidPid)
        }
    }

    fun disconnectMount() {
        val shouldNotifyEngine = isEngineRunning || engineStats.mountState.isEnabled
        stopManualMountSlew()
        activeMountEndpoint = null
        activeSerialVidPid = null
        if (!shouldNotifyEngine) return
        val session = engineSessionGeneration
        viewModelScope.launch(mountCommandDispatcher) {
            if (engineSessionGeneration != session) return@launch
            engine.disconnectMount()
        }
    }

    fun abortMountSlew() {
        if (!isEngineRunning || !engineStats.mountState.isEnabled) return
        val session = engineSessionGeneration
        viewModelScope.launch(mountCommandDispatcher) {
            if (engineSessionGeneration != session) return@launch
            engine.abortMountSlew()
        }
    }

    private inline fun dispatchZeroPositionCommand(
        allowed: Boolean,
        crossinline command: () -> Unit
    ) {
        if (!allowed) return
        // Always clear any pending/active celestial target unconditionally so a queued GoTo
        // not yet reflected in engineStats cannot override this zero-position command.
        clearGoToTarget()
        val session = engineSessionGeneration
        viewModelScope.launch(mountCommandDispatcher) {
            if (engineSessionGeneration != session) return@launch
            command()
        }
    }

    fun setMountZeroPosition() {
        dispatchZeroPositionCommand(canSetZeroNow) { engine.setMountZeroPosition() }
    }

    fun gotoMountZeroPosition() {
        dispatchZeroPositionCommand(canGotoZeroNow) { engine.gotoMountZeroPosition() }
    }

    fun searchMountZeroPosition() {
        dispatchZeroPositionCommand(canSearchZeroNow) { engine.searchMountZeroPosition() }
    }

    fun manualMountSlew(axis1Dir: Int, axis2Dir: Int, speed: Int = mountManualSpeed) {
        if (!mountControlEnabled || !isEngineRunning || !engineStats.mountState.isAvailableForManualSlew) {
            return
        }
        engine.manualMountSlew(
            axis1Dir.coerceIn(-1, 1),
            axis2Dir.coerceIn(-1, 1),
            speed.coerceIn(MOUNT_MANUAL_SPEED_RANGE)
        )
    }

    fun stopManualMountSlew() {
        if (isEngineRunning) {
            engine.stopManualMountSlew()
        }
    }

    fun syncTelescope(ra: Double? = null, dec: Double? = null) {
        if (isEngineRunning) {
            if (ra != null && dec != null) {
                engine.syncTelescopeToTarget(ra, dec)
                Log.i("MainViewModel", "Sync Telescope to target: RA=$ra, Dec=$dec")
            } else {
                engine.syncTelescope()
                Log.i("MainViewModel", "Sync Telescope requested")
            }
        } else {
            Log.w("MainViewModel", "Engine not running, cannot sync telescope")
        }
    }

    fun setAlignTargetPixel(x: Double, y: Double) {
        if (isEngineRunning) {
            engine.setAlignTargetPixel(x, y)
            Log.i("MainViewModel", "Align Target set: x=$x, y=$y")
        } else {
            Log.w("MainViewModel", "Engine not running, cannot set align target: x=$x, y=$y")
        }
    }

    private fun parseCatalogObjectsFromJson(json: String): List<CatalogObject> {
        return try {
            val arr = JSONArray(json)
            val list = mutableListOf<CatalogObject>()
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                list.add(
                    CatalogObject(
                        id = obj.optInt("id"),
                        catalogLabel = obj.optString("catalogLabel"),
                        catalogEntry = obj.optString("catalogEntry"),
                        ra = obj.optDouble("ra"),
                        dec = obj.optDouble("dec"),
                        constellation = if (obj.has("constellation") && !obj.isNull("constellation")) obj.optString(
                            "constellation"
                        ) else null,
                        objectType = obj.optString("objectType"),
                        broadCategory = obj.optString("broadCategory"),
                        magnitude = if (obj.has("magnitude") && !obj.isNull("magnitude")) obj.optDouble(
                            "magnitude"
                        ) else null,
                        surfaceBrightness = if (obj.has("surfaceBrightness") && !obj.isNull("surfaceBrightness")) obj.optDouble(
                            "surfaceBrightness"
                        ) else null,
                        angularSize = if (obj.has("angularSize") && !obj.isNull("angularSize")) obj.optString(
                            "angularSize"
                        ) else null,
                        commonName = if (obj.has("commonName") && !obj.isNull("commonName")) obj.optString(
                            "commonName"
                        ) else null,
                        description = if (obj.has("description") && !obj.isNull("description")) obj.optString(
                            "description"
                        ) else null,
                        copyright = if (obj.has("copyright") && !obj.isNull("copyright")) obj.optString(
                            "copyright"
                        ) else null,
                        distanceAu = obj.optDouble("distanceAu", Double.NaN)
                            .takeIf { it.isFinite() && it > 0.0 }
                    )
                )
            }
            list
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun clearAlignTargetPixel() {
        if (isEngineRunning) {
            engine.clearAlignTargetPixel()
            Log.i("MainViewModel", "Clear Align Target requested")
        } else {
            Log.w("MainViewModel", "Engine not running, cannot clear align target")
        }
    }

    // --- Solar System Ephemeris (Planets, Asteroids, Comets) ---

    fun getPlanets(
        latValue: Double? = currentLat,
        lonValue: Double? = currentLon,
        timeMs: Long = effectiveSkyTimeMs()
    ): List<CatalogObject> {
        val lat = latValue ?: return emptyList()
        val lon = lonValue ?: return emptyList()
        if (!isValidCoordinate(lat, lon)) return emptyList()

        val bspPath = catalogDb.getBspPath()

        val json = engine.getPlanets(bspPath, timeMs, lat, lon)
        if (json.isBlank() || json == "[]") return emptyList()

        return parseCatalogObjectsFromJson(json).map { obj ->
            when {
                obj.isMoonObject() -> {
                    val appearance = AstrometryUtils.getMoonAppearance(timeMs, obj.ra, obj.dec)
                    obj.copy(
                        objectType = "Moon",
                        magnitude = obj.magnitude ?: appearance.magnitude,
                        moonAppearance = appearance
                    )
                }

                obj.catalogEntry == "Pluto" -> obj.copy(objectType = "Dwarf Planet")
                else -> obj
            }
        }
    }

    fun getAsteroids(
        latValue: Double? = currentLat,
        lonValue: Double? = currentLon,
        timeMs: Long = effectiveSkyTimeMs()
    ): List<CatalogObject> {
        val lat = latValue ?: return emptyList()
        val lon = lonValue ?: return emptyList()
        if (!isValidCoordinate(lat, lon)) return emptyList()

        val bspPath = catalogDb.getBspPath()
        val asteroidsJson = catalogDb.getAsteroidsJson()

        val json = engine.getAsteroids(bspPath, timeMs, lat, lon, asteroidsJson)
        if (json.isBlank() || json == "[]") return emptyList()

        return parseCatalogObjectsFromJson(json)
    }

    fun getComets(
        latValue: Double? = currentLat,
        lonValue: Double? = currentLon,
        timeMs: Long = effectiveSkyTimeMs()
    ): List<CatalogObject> {
        val lat = latValue ?: return emptyList()
        val lon = lonValue ?: return emptyList()
        if (!isValidCoordinate(lat, lon)) return emptyList()

        val bspPath = catalogDb.getBspPath()
        val cometsJson = catalogDb.getCometsJson()

        val json = engine.getComets(bspPath, timeMs, lat, lon, cometsJson)
        if (json.isBlank() || json == "[]") return emptyList()

        return parseCatalogObjectsFromJson(json)
    }

    fun refreshComets(onComplete: () -> Unit, onNetworkError: () -> Unit) {
        viewModelScope.launch(Dispatchers.IO) {
            val success = catalogDb.refreshComets()
            launch(Dispatchers.Main) {
                if (success) {
                    cometsRefreshVersion++
                    onComplete()
                } else {
                    onNetworkError()
                }
            }
        }
    }

    // --- Engine Shutdown & ViewModel Disposal ---

    private suspend fun stopEngineInternalLocked(restarting: Boolean = false) {
        stopPollingAndJoin()
        withContext(Dispatchers.Main) {
            val wasRunning = isEngineRunning
            resetEngineUiState()
            if (!restarting && wasRunning) {
                onEngineLifecycleChanged?.invoke(false)
            }
        }
        withContext(NonCancellable + Dispatchers.IO) {
            stopEngineNativeSync()
        }
    }

    suspend fun stopEngine() {
        val activeStart = withContext(Dispatchers.Main.immediate) {
            val start = engineStartJob
            engineStartJob = null
            start?.cancel()
            start
        }
        activeStart?.join()
        engineLifecycleMutex.withLock {
            stopEngineInternalLocked()
        }
    }

    // Main-thread pre-teardown for non-suspending Android lifecycle hooks such as onDestroy().
    fun cancelAndResetForDestroy() {
        engineStartJob?.cancel()
        engineStartJob = null
        stopPolling()
        resetEngineUiState()
    }

    // Blocking IO teardown paired with cancelAndResetForDestroy() inside MainActivity.onDestroy().
    fun stopEngineNativeSync() {
        engine.stopEngine()
        uvcWrapper?.release()
        uvcWrapper = null
    }

    /**
     * Cancels active jobs, persists any pending debounced FOV write, closes HiPS tile managers,
     * and defers SQLite shutdown on `Dispatchers.IO` (serializing `userDb.close()` behind
     * `userDbMutex` so in-flight `NonCancellable` writes finish cleanly).
     */
    fun dispose() {
        suppressHqFlush = true
        fovSaveJob?.cancel()
        settingsManager.skyMapFov = _skyMapFov.doubleValue
        hipsDownloadJob?.cancel()
        hipsDownloadJob = null
        hipsCleanupJob?.cancel()
        hipsCleanupJob = null
        hqDownloadJob?.cancel()
        hqDownloadJob = null
        hqCleanupJob?.cancel()
        hqCleanupJob = null
        viewModelScope.cancel()
        hipsTileManager?.close()
        hipsTileManager = null
        activePreviewManagers.forEach { it.close() }
        activePreviewManagers.clear()
        isUserDbDisposed = true
        CoroutineScope(Dispatchers.IO).launch {
            catalogDb.closeDatabase()
            userDbMutex.withLock {
                userDb.close()
            }
        }
    }

    override fun onCleared() {
        super.onCleared()
        dispose()
    }

    companion object {
        const val INVALID_COORD = 200.0
        const val DEFAULT_CAMERA_ASPECT = 4.0 / 3.0
        const val CAMERA_STUCK_TIMEOUT_MS = 15000L
        const val SCREEN_UPDATE_RATE_HZ = 10
        const val SCREEN_UPDATE_INTERVAL_MS = 1000L / SCREEN_UPDATE_RATE_HZ

        private val DYNAMIC_CSV_TYPES =
            setOf("Sun", "Planet", "Moon", "Dwarf Planet", "Asteroid", "Comet")
        private val PERIODIC_COMET_PREFIX_REGEX = Regex("^(\\d+[pd])/", RegexOption.IGNORE_CASE)

        fun isValidCoordinate(lat: Double?, lon: Double?): Boolean =
            lat != null && lon != null && lat in -90.0..90.0 && lon in -180.0..180.0

        fun uniqueManualListName(desired: String, existingLower: Set<String>): String {
            val trimmed = desired.trim().ifEmpty { "Imported List" }
            if (trimmed.lowercase() !in existingLower) return trimmed
            var suffix = 2
            while ("$trimmed ($suffix)".lowercase() in existingLower) suffix++
            return "$trimmed ($suffix)"
        }

        fun resolveImportedRows(
            rows: List<ParsedCsvRow>,
            catalogDb: CatalogDatabase,
            loadDynamicObjects: () -> List<CatalogObject>
        ): List<Pair<ParsedCsvRow, TargetRef?>> {
            if (rows.isEmpty()) return emptyList()

            val rowCandidates = ArrayList<List<String>>(rows.size)
            val isDynamicOnlyRow = BooleanArray(rows.size)
            val staticKeysByRow = ArrayList<List<Pair<String, String>>>(rows.size)
            val staticQueryPairs = LinkedHashSet<Pair<String, String>>()
            var needsDynamic = false

            rows.forEachIndexed { idx, row ->
                val isExplicitCustom = row.objectType == UserDatabase.CUSTOM_CATALOG_LABEL &&
                        row.designation.isBlank() &&
                        row.candidateDesignations.isEmpty() &&
                        row.raDeg != null && row.decDeg != null
                val cands = when {
                    isExplicitCustom -> emptyList()
                    row.candidateDesignations.isNotEmpty() -> row.candidateDesignations
                    else -> listOfNotNull(
                        row.designation.takeIf { it.isNotBlank() },
                        row.name.takeIf { it.isNotBlank() }
                    ).distinct()
                }
                rowCandidates.add(cands)

                val dynamicOnly = row.objectIdType == 1 ||
                        row.objectType in DYNAMIC_CSV_TYPES ||
                        (row.designation.isNotBlank() &&
                                CatalogDatabase.parseCatalogDesignation(row.designation)?.first in CatalogDatabase.DYNAMIC_CATALOG_LABELS)
                isDynamicOnlyRow[idx] = dynamicOnly

                if (cands.isEmpty()) {
                    staticKeysByRow.add(emptyList())
                    return@forEachIndexed
                }
                if (dynamicOnly) {
                    staticKeysByRow.add(emptyList())
                    needsDynamic = true
                    return@forEachIndexed
                }
                val rowKeys = LinkedHashSet<Pair<String, String>>()
                for (cand in cands) {
                    val extracted = SkySafariSkylist.extractStaticLookupKeys(cand)
                    if (extracted.isNotEmpty()) {
                        rowKeys.addAll(extracted)
                        staticQueryPairs.addAll(extracted)
                    } else {
                        if (row.objectIdType == null) needsDynamic = true
                        if (row.candidateDesignations.isEmpty()) {
                            rowKeys.add("Str" to cand)
                            staticQueryPairs.add("Str" to cand)
                        }
                    }
                }
                staticKeysByRow.add(rowKeys.toList())
            }

            val staticByKey = HashMap<String, CatalogObject>()
            if (staticQueryPairs.isNotEmpty()) {
                for (obj in catalogDb.getObjectsByDesignations(staticQueryPairs)) {
                    val key = UserDatabase.objectKey(obj.catalogLabel, obj.catalogEntry)
                    if (key !in staticByKey) staticByKey[key] = obj
                }
            }

            val dynamicByKey = HashMap<String, CatalogObject>()
            val dynamicByNameLower = HashMap<String, CatalogObject>()
            val periodicCometByPrefix = HashMap<String, CatalogObject>()
            fun putDynamicKey(key: String, obj: CatalogObject) {
                if (key !in dynamicByKey) dynamicByKey[key] = obj
            }

            fun putDynamicName(key: String, obj: CatalogObject) {
                if (key.isNotEmpty() && key !in dynamicByNameLower) dynamicByNameLower[key] = obj
            }
            if (needsDynamic) {
                for (obj in loadDynamicObjects()) {
                    putDynamicKey(UserDatabase.objectKey(obj.catalogLabel, obj.catalogEntry), obj)
                    putDynamicName(obj.catalogEntry.lowercase(), obj)
                    putDynamicName(obj.displayName.lowercase(), obj)
                    val cnameLower = obj.commonName?.trim()?.lowercase().orEmpty()
                    when (obj.catalogLabel) {
                        "Asteroid" -> {
                            val stripped =
                                obj.catalogEntry.trimStart('0').ifEmpty { obj.catalogEntry }
                            putDynamicKey(UserDatabase.objectKey("Asteroid", stripped), obj)
                            putDynamicName(stripped.lowercase(), obj)
                            if (cnameLower.isNotEmpty()) {
                                putDynamicName(cnameLower, obj)
                                putDynamicName("$stripped $cnameLower", obj)
                                putDynamicName("($stripped) $cnameLower", obj)
                            }
                        }

                        "Comet" -> if (cnameLower.isNotEmpty()) {
                            putDynamicName(cnameLower, obj)
                            if (" (" in cnameLower) {
                                putDynamicName(cnameLower.substringBefore(" (").trim(), obj)
                            }
                            PERIODIC_COMET_PREFIX_REGEX.find(cnameLower)?.groupValues?.get(1)
                                ?.lowercase()?.let { p ->
                                    if (p !in periodicCometByPrefix) periodicCometByPrefix[p] = obj
                                }
                        }
                    }
                }
            }

            fun matchDynamic(cands: List<String>): CatalogObject? {
                for (cand in cands) {
                    val trimmed = cand.trim()
                    val parsed = CatalogDatabase.parseCatalogDesignation(trimmed)
                    if (parsed != null && parsed.first in CatalogDatabase.DYNAMIC_CATALOG_LABELS) {
                        dynamicByKey[UserDatabase.objectKey(
                            parsed.first,
                            parsed.second
                        )]?.let { return it }
                        dynamicByNameLower[parsed.second.lowercase()]?.let { return it }
                        PERIODIC_COMET_PREFIX_REGEX.find(parsed.second)?.groupValues?.get(1)
                            ?.lowercase()?.let { periodicCometByPrefix[it] }?.let { return it }
                    }
                    val lower = trimmed.lowercase()
                    dynamicByNameLower[lower]?.let { return it }
                    PERIODIC_COMET_PREFIX_REGEX.find(lower)?.groupValues?.get(1)
                        ?.let { periodicCometByPrefix[it] }?.let { return it }
                }
                return null
            }

            val matchedObjects = arrayOfNulls<CatalogObject>(rows.size)
            var hasUnmatchedStatic = false
            rows.forEachIndexed { idx, row ->
                val cands = rowCandidates[idx]
                if (cands.isEmpty()) return@forEachIndexed
                val matched = if (isDynamicOnlyRow[idx]) {
                    matchDynamic(cands)
                } else {
                    staticKeysByRow[idx].firstNotNullOfOrNull { [l, e] ->
                        staticByKey[UserDatabase.objectKey(l, e)]
                    } ?: if (row.objectIdType == null) matchDynamic(cands) else null
                }
                matchedObjects[idx] = matched
                if (matched == null && !isDynamicOnlyRow[idx]) hasUnmatchedStatic = true
            }

            if (hasUnmatchedStatic) {
                val namedByAlias = HashMap<String, CatalogObject>()
                for (obj in catalogDb.getNamedObjects()) {
                    val rawCn = obj.commonName?.trim() ?: continue
                    if (rawCn.equals("none", ignoreCase = true) || rawCn.equals(
                            "nl",
                            ignoreCase = true
                        )
                    ) continue
                    val fullKey = SkySafariSkylist.canonicalAliasKey(rawCn)
                    if (fullKey !in namedByAlias) namedByAlias[fullKey] = obj
                    if ('/' in rawCn || '=' in rawCn || ',' in rawCn) {
                        for (part in rawCn.split(SkySafariSkylist.ALIAS_SPLIT_REGEX)) {
                            val key = SkySafariSkylist.canonicalAliasKey(part)
                            if (key.isNotEmpty() && key !in namedByAlias) namedByAlias[key] = obj
                        }
                    }
                }
                for (idx in rows.indices) {
                    if (matchedObjects[idx] != null || isDynamicOnlyRow[idx]) continue
                    matchedObjects[idx] = rowCandidates[idx].firstNotNullOfOrNull { cand ->
                        namedByAlias[SkySafariSkylist.canonicalAliasKey(cand)]
                    }
                }
            }

            return rows.mapIndexed { idx, row ->
                val matchedObj = matchedObjects[idx]
                val ref = when {
                    matchedObj != null -> UserDatabase.targetRefFrom(
                        catalogObject = matchedObj,
                        coords = matchedObj.ra to matchedObj.dec,
                        fallbackTitle = matchedObj.displayName
                    )

                    row.raDeg != null && row.decDeg != null -> {
                        val pair = CatalogDatabase.parseCatalogDesignation(
                            row.designation.ifBlank { row.name }
                        )
                        val fallbackTitle = row.name.ifBlank {
                            row.designation.ifBlank {
                                "${pureFormat("%.4f", row.raDeg)}, ${
                                    pureFormat(
                                        "%.4f",
                                        row.decDeg
                                    )
                                }"
                            }
                        }
                        val preservedDynamicLabel = when (row.objectType) {
                            "Sun" -> "Solar System"
                            "Planet", "Moon", "Dwarf Planet" -> "Planet"
                            "Asteroid", "Comet" -> row.objectType
                            else -> null
                        }
                        when {
                            pair != null -> TargetRef(
                                catalogLabel = pair.first,
                                catalogEntry = pair.second,
                                name = fallbackTitle,
                                objectType = row.objectType.ifBlank { pair.first },
                                raDeg = row.raDeg,
                                decDeg = row.decDeg
                            )

                            preservedDynamicLabel != null &&
                                    (row.designation.isNotBlank() || row.name.isNotBlank()) -> TargetRef(
                                catalogLabel = preservedDynamicLabel,
                                catalogEntry = row.designation.ifBlank { row.name },
                                name = fallbackTitle,
                                objectType = row.objectType,
                                raDeg = row.raDeg,
                                decDeg = row.decDeg
                            )

                            else -> UserDatabase.targetRefFrom(
                                catalogObject = null,
                                coords = row.raDeg to row.decDeg,
                                fallbackTitle = fallbackTitle
                            )
                        }
                    }

                    else -> null
                }
                row to ref
            }
        }
    }
}
