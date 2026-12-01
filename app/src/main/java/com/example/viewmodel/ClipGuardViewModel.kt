package com.example.viewmodel

import android.app.Application
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Build
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.graphics.drawable.toBitmap
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.model.AppFilter
import com.example.model.AppItem
import com.example.model.AppSortOption
import com.example.model.BatchConfirmation
import com.example.model.BatchOperationType
import com.example.model.BatchProgressState
import com.example.model.ClipGuardUiState
import com.example.model.ClipboardPermissionState
import com.example.model.ShizukuStatus
import com.example.model.VerifyAllSummary
import com.example.model.VerifyAppReport
import com.example.shizuku.ShizukuAppOpsManager
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class ClipGuardViewModel(application: Application) : AndroidViewModel(application) {

    companion object {
        private const val PREFS_NAME = "clipguard_prefs"
        private const val KEY_SORT_ORDER = "sort_order"
    }

    private val prefs = application.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    val shizukuManager = ShizukuAppOpsManager(application.applicationContext)

    private val _uiState = MutableStateFlow(
        ClipGuardUiState(
            shizukuStatus = shizukuManager.status.value,
            selectedSort = loadSavedSortOption()
        )
    )
    val uiState: StateFlow<ClipGuardUiState> = _uiState.asStateFlow()

    private val _toastEvents = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val toastEvents: SharedFlow<String> = _toastEvents.asSharedFlow()

    private val iconCache = ConcurrentHashMap<String, ImageBitmap>()
    private var loadPackagesJob: Job? = null
    private var refreshStatesJob: Job? = null
    private var verifyJob: Job? = null
    private var batchJob: Job? = null

    @OptIn(ExperimentalCoroutinesApi::class)
    private val cmdDispatcher = Dispatchers.IO.limitedParallelism(8)

    init {
        viewModelScope.launch {
            shizukuManager.status.collect { newStatus ->
                val oldStatus = _uiState.value.shizukuStatus
                _uiState.update { state ->
                    val binderError = if (newStatus is ShizukuStatus.BinderDead) {
                        shizukuManager.describeStatusError(newStatus)
                    } else {
                        state.errorBannerMessage
                    }
                    state.copy(
                        shizukuStatus = newStatus,
                        errorBannerMessage = binderError
                    )
                }
                if (oldStatus != newStatus && newStatus is ShizukuStatus.Ready) {
                    refreshAppOpsAndUsage()
                }
            }
        }
        loadAllApps()
    }

    private fun loadSavedSortOption(): AppSortOption {
        val savedName = prefs.getString(KEY_SORT_ORDER, null) ?: return AppSortOption.RECENTLY_INSTALLED
        return runCatching { AppSortOption.valueOf(savedName) }
            .getOrDefault(AppSortOption.RECENTLY_INSTALLED)
    }

    fun onResumeCheck() {
        val currentStatus = shizukuManager.refreshStatus()
        _uiState.update { it.copy(shizukuStatus = currentStatus) }

        if (loadPackagesJob?.isActive == true ||
            verifyJob?.isActive == true ||
            batchJob?.isActive == true
        ) {
            return
        }

        if (_uiState.value.allApps.isEmpty()) {
            loadAllApps()
        } else {
            refreshAppOpsAndUsage()
        }
    }

    fun loadAllApps() {
        loadPackagesJob?.cancel()
        refreshStatesJob?.cancel()
        loadPackagesJob = viewModelScope.launch {
            _uiState.update { it.copy(isLoadingApps = true) }
            val currentStatus = shizukuManager.refreshStatus()

            val loadedApps = withContext(Dispatchers.IO) {
                val pm = getApplication<Application>().packageManager
                val usageMap = if (currentStatus.isReady) {
                    shizukuManager.getAppUsageStatsMap()
                } else {
                    emptyMap()
                }

                val rawApps = try {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        pm.getInstalledApplications(
                            PackageManager.ApplicationInfoFlags.of(0L)
                        )
                    } else {
                        @Suppress("DEPRECATION")
                        pm.getInstalledApplications(0)
                    }
                } catch (_: Throwable) {
                    emptyList()
                }

                val basicEntries = rawApps
                    .asSequence()
                    .filter { it.packageName.isNotBlank() }
                    .map { appInfo ->
                        val pkg = appInfo.packageName
                        val label = runCatching {
                            pm.getApplicationLabel(appInfo).toString().ifBlank { pkg }
                        }.getOrDefault(pkg)

                        val isSystem = (appInfo.flags and ApplicationInfo.FLAG_SYSTEM) != 0 &&
                            (appInfo.flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) == 0

                        val pkgInfo = runCatching {
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                pm.getPackageInfo(pkg, PackageManager.PackageInfoFlags.of(0L))
                            } else {
                                @Suppress("DEPRECATION")
                                pm.getPackageInfo(pkg, 0)
                            }
                        }.getOrNull()

                        val firstInstall = pkgInfo?.firstInstallTime ?: 0L
                        val lastUpdate = pkgInfo?.lastUpdateTime ?: 0L
                        val usage = usageMap[pkg]

                        val iconBitmap = iconCache[pkg] ?: runCatching {
                            val drawable = pm.getApplicationIcon(appInfo)
                            drawable.toBitmap(width = 96, height = 96).asImageBitmap().also {
                                iconCache[pkg] = it
                            }
                        }.getOrNull()

                        AppItem(
                            packageName = pkg,
                            appName = label,
                            uid = appInfo.uid,
                            isSystemApp = isSystem,
                            permissionState = ClipboardPermissionState.DEFAULT,
                            isStateVerified = false,
                            icon = iconBitmap,
                            firstInstallTime = firstInstall,
                            lastUpdateTime = lastUpdate,
                            totalForegroundTimeMs = usage?.totalForegroundTimeMs ?: 0L,
                            lastTimeUsedMs = usage?.lastTimeUsedMs ?: 0L
                        )
                    }
                    .toList()

                resolveRealStatesForList(basicEntries, currentStatus.isReady)
            }

            _uiState.update {
                it.copy(
                    isLoadingApps = false,
                    allApps = loadedApps
                )
            }
        }
    }

    private suspend fun resolveRealStatesForList(
        apps: List<AppItem>,
        shizukuReady: Boolean
    ): List<AppItem> {
        if (!shizukuReady) {
            return apps.map { app ->
                app.copy(
                    permissionState = shizukuManager.checkLocalFallbackState(app.uid, app.packageName),
                    isStateVerified = false
                )
            }
        }

        return coroutineScope {
            apps.map { app ->
                async(cmdDispatcher) {
                    val readResult = shizukuManager.readClipboardStateViaCmd(app.packageName)
                    if (readResult.state != null) {
                        app.copy(
                            permissionState = readResult.state,
                            isStateVerified = true
                        )
                    } else {
                        app.copy(
                            permissionState = shizukuManager.checkLocalFallbackState(app.uid, app.packageName),
                            isStateVerified = false
                        )
                    }
                }
            }.awaitAll()
        }
    }

    fun refreshAppOpsAndUsage() {
        val currentList = _uiState.value.allApps
        if (currentList.isEmpty()) {
            loadAllApps()
            return
        }
        refreshStatesJob?.cancel()
        refreshStatesJob = viewModelScope.launch {
            _uiState.update { it.copy(isRefreshingStates = true) }
            val status = shizukuManager.refreshStatus()

            val updated = withContext(Dispatchers.IO) {
                val usageMap = if (status.isReady) {
                    shizukuManager.getAppUsageStatsMap()
                } else {
                    emptyMap()
                }
                val withStates = resolveRealStatesForList(currentList, status.isReady)
                withStates.map { app ->
                    val usage = usageMap[app.packageName]
                    app.copy(
                        totalForegroundTimeMs = usage?.totalForegroundTimeMs ?: app.totalForegroundTimeMs,
                        lastTimeUsedMs = usage?.lastTimeUsedMs ?: app.lastTimeUsedMs
                    )
                }
            }

            _uiState.update {
                it.copy(
                    isRefreshingStates = false,
                    shizukuStatus = shizukuManager.status.value,
                    allApps = updated
                )
            }
        }
    }

    fun updateSearchQuery(query: String) {
        _uiState.update { it.copy(searchQuery = query) }
    }

    fun selectFilter(filter: AppFilter) {
        _uiState.update { it.copy(selectedFilter = filter) }
    }

    fun selectSort(sort: AppSortOption) {
        prefs.edit().putString(KEY_SORT_ORDER, sort.name).commit()
        _uiState.update { it.copy(selectedSort = sort) }
        if (sort == AppSortOption.MOST_USED || sort == AppSortOption.RECENTLY_USED) {
            viewModelScope.launch {
                val granted = withContext(Dispatchers.IO) {
                    shizukuManager.ensureUsageStatsPermissionGranted()
                }
                if (granted) {
                    refreshAppOpsAndUsage()
                }
            }
        }
    }

    fun dismissErrorBanner() {
        _uiState.update { it.copy(errorBannerMessage = null, errorDiagnosticDetails = null) }
    }

    fun openModePicker(app: AppItem) {
        _uiState.update { it.copy(modePickerApp = app) }
    }

    fun dismissModePicker() {
        _uiState.update { it.copy(modePickerApp = null) }
    }

    fun handleShizukuBannerAction() {
        when (val status = shizukuManager.refreshStatus()) {
            ShizukuStatus.NotInstalled -> shizukuManager.openShizukuDownloadPage()
            ShizukuStatus.NotRunning,
            ShizukuStatus.BinderDead -> {
                if (!shizukuManager.openShizukuApp()) {
                    _toastEvents.tryEmit(shizukuManager.describeStatusError(status))
                }
            }
            ShizukuStatus.PermissionNotGranted,
            ShizukuStatus.PermissionDenied -> {
                shizukuManager.requestShizukuPermission()
            }
            ShizukuStatus.Ready -> refreshAppOpsAndUsage()
        }
    }

    fun toggleAppClipboard(app: AppItem, newAllowed: Boolean) {
        val targetMode = if (newAllowed) {
            ClipboardPermissionState.FOREGROUND
        } else {
            ClipboardPermissionState.DENIED
        }
        setAppClipboardMode(app, targetMode)
    }

    /**
     * Sets READ_CLIPBOARD to any of the 4 supported modes (allow, foreground, ignore, default),
     * reads back the real state via `cmd appops get <package> READ_CLIPBOARD`,
     * and updates the UI strictly with the real parsed state (never an assumed toggle state).
     */
    fun setAppClipboardMode(app: AppItem, requestedMode: ClipboardPermissionState) {
        _uiState.update { state ->
            state.copy(
                modePickerApp = null,
                allApps = state.allApps.map { item ->
                    if (item.packageName == app.packageName && item.uid == app.uid) {
                        item.copy(isToggling = true)
                    } else {
                        item
                    }
                }
            )
        }

        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                shizukuManager.setClipboardMode(
                    packageName = app.packageName,
                    requestedMode = requestedMode
                )
            }

            _uiState.update { state ->
                val updatedApps = state.allApps.map { item ->
                    if (item.packageName == app.packageName && item.uid == app.uid) {
                        item.copy(
                            permissionState = result.actualState ?: item.permissionState,
                            isStateVerified = result.actualState != null,
                            isToggling = false
                        )
                    } else {
                        item
                    }
                }
                state.copy(
                    shizukuStatus = shizukuManager.status.value,
                    allApps = updatedApps,
                    errorBannerMessage = if (!result.matched) result.errorMessage else null,
                    errorDiagnosticDetails = if (!result.matched) result.formatDiagnostics() else null
                )
            }

            if (result.matched) {
                _toastEvents.tryEmit("${app.appName}: ${requestedMode.label} (verified)")
            } else {
                val msg = result.errorMessage ?: "Failed to update ${app.appName}"
                _toastEvents.tryEmit(msg)
            }
        }
    }

    /**
     * Runs the per-app "Verify" check:
     * 1. Reads current state via `cmd appops get <package> READ_CLIPBOARD`
     * 2. Waits 3 seconds and re-reads to detect immediate MIUI resets
     * 3. Force-stops and reopens the target app, waits 2.5 seconds, and re-reads
     * 4. Reports whether MIUI Security Center reset the value and suggests fallbacks.
     */
    fun verifyAppPersistence(app: AppItem) {
        val status = shizukuManager.refreshStatus()
        if (!status.isReady) {
            val err = shizukuManager.describeStatusError(status)
            _uiState.update { it.copy(modePickerApp = null, errorBannerMessage = err, errorDiagnosticDetails = err) }
            _toastEvents.tryEmit(err)
            return
        }
        if (!ShizukuAppOpsManager.isValidPackageName(app.packageName)) {
            val err = "Invalid package name: ${app.packageName}"
            _uiState.update { it.copy(modePickerApp = null, errorBannerMessage = err) }
            return
        }

        verifyJob?.cancel()
        verifyJob = viewModelScope.launch {
            val logBuilder = StringBuilder()
            _uiState.update {
                it.copy(
                    modePickerApp = null,
                    verifyingAppName = app.appName,
                    verifyProgressStep = "Reading current state for ${app.packageName}…"
                )
            }

            val initialRead = withContext(Dispatchers.IO) {
                shizukuManager.readClipboardStateViaCmd(app.packageName)
            }
            logBuilder.appendLine("=== 1. Initial Read ===")
            logBuilder.appendLine("Parsed: ${initialRead.state?.modeString ?: "ERROR"}")
            logBuilder.appendLine(initialRead.rawCommandResult.formatDiagnostic())

            _uiState.update {
                it.copy(verifyProgressStep = "Waiting 3s to check for immediate MIUI reset…")
            }
            delay(3000L)

            val delayRead = withContext(Dispatchers.IO) {
                shizukuManager.readClipboardStateViaCmd(app.packageName)
            }
            logBuilder.appendLine()
            logBuilder.appendLine("=== 2. Re-check After 3s ===")
            logBuilder.appendLine("Parsed: ${delayRead.state?.modeString ?: "ERROR"}")
            logBuilder.appendLine(delayRead.rawCommandResult.formatDiagnostic())

            _uiState.update {
                it.copy(verifyProgressStep = "Force-stopping and reopening ${app.appName}…")
            }

            val (forceStopRes, reopenPair) = withContext(Dispatchers.IO) {
                val fs = shizukuManager.forceStopPackage(app.packageName)
                delay(500L)
                val reopen = shizukuManager.reopenPackage(app.packageName)
                fs to reopen
            }
            val (reopened, reopenCmd) = reopenPair

            logBuilder.appendLine()
            logBuilder.appendLine("=== 3. Force-Stop & Reopen ===")
            logBuilder.appendLine(forceStopRes.formatDiagnostic())
            if (reopenCmd != null) {
                logBuilder.appendLine(reopenCmd.formatDiagnostic())
            } else {
                logBuilder.appendLine("Reopen via launcher intent: ${if (reopened) "started" else "no launcher activity"}")
            }

            _uiState.update {
                it.copy(verifyProgressStep = "Waiting 2.5s after reopen, then re-reading state…")
            }
            delay(2500L)

            val afterForceStopRead = withContext(Dispatchers.IO) {
                shizukuManager.readClipboardStateViaCmd(app.packageName)
            }
            logBuilder.appendLine()
            logBuilder.appendLine("=== 4. Re-check After Force-Stop & Reopen ===")
            logBuilder.appendLine("Parsed: ${afterForceStopRead.state?.modeString ?: "ERROR"}")
            logBuilder.appendLine(afterForceStopRead.rawCommandResult.formatDiagnostic())

            val initialState = initialRead.state
            val delayState = delayRead.state
            val finalState = afterForceStopRead.state

            val changedAfterDelay = initialState != null && delayState != null && initialState != delayState
            val changedAfterForceStop = initialState != null && finalState != null && initialState != finalState
            val miuiResetDetected = changedAfterDelay || changedAfterForceStop

            val summary = when {
                initialState == null || finalState == null -> {
                    "Verification failed to read device state. Check Shizuku status and command logs below."
                }
                miuiResetDetected -> {
                    "MIUI Security Center reset detected! State changed from '${initialState.label}' " +
                        "→ '${delayState?.label ?: "?"}' (3s) → '${finalState.label}' (after force-stop & reopen)."
                }
                else -> {
                    "Verified: '${finalState.label}' (${finalState.modeString}) persisted across 3s delay and force-stop/reopen."
                }
            }

            val suggestion = if (miuiResetDetected) {
                "MIUI's Security Center / Permission Controller appears to override AppOps.\n\n" +
                    "Suggested fallbacks:\n" +
                    "1. Set clipboard permission directly in MIUI: tap 'Open App Info' → Permissions / Other permissions → Get clipboard.\n" +
                    "2. Try setting mode to 'Always allow' (allow) instead of 'While using the app' (foreground).\n" +
                    "3. In MIUI Developer Options, check 'Disable permission monitoring' or MIUI Optimization settings."
            } else {
                null
            }

            val report = VerifyAppReport(
                appName = app.appName,
                packageName = app.packageName,
                initialState = initialState,
                afterDelayState = delayState,
                afterForceStopState = finalState,
                miuiResetDetected = miuiResetDetected,
                targetAppReopened = reopened,
                summary = summary,
                suggestion = suggestion,
                diagnosticLog = logBuilder.toString()
            )

            _uiState.update { state ->
                state.copy(
                    shizukuStatus = shizukuManager.status.value,
                    verifyingAppName = null,
                    verifyProgressStep = null,
                    verifyReport = report,
                    allApps = state.allApps.map { item ->
                        if (item.packageName == app.packageName && item.uid == app.uid) {
                            item.copy(
                                permissionState = finalState ?: item.permissionState,
                                isStateVerified = finalState != null
                            )
                        } else {
                            item
                        }
                    }
                )
            }
        }
    }

    fun dismissVerifyReport() {
        _uiState.update { it.copy(verifyReport = null) }
    }

    fun dismissVerifyAllSummary() {
        _uiState.update { it.copy(verifyAllSummary = null) }
    }

    fun requestBatchOperation(operation: BatchOperationType) {
        val currentStatus = shizukuManager.refreshStatus()
        if (!currentStatus.isReady) {
            val err = shizukuManager.describeStatusError(currentStatus)
            _uiState.update { it.copy(errorBannerMessage = err, errorDiagnosticDetails = err) }
            _toastEvents.tryEmit(err)
            return
        }
        val targets = _uiState.value.filteredApps
        if (targets.isEmpty()) {
            _toastEvents.tryEmit("No apps in the current filtered list")
            return
        }
        _uiState.update {
            it.copy(
                batchConfirmation = BatchConfirmation(
                    operation = operation,
                    targetApps = targets
                )
            )
        }
    }

    fun dismissBatchConfirmation() {
        _uiState.update { it.copy(batchConfirmation = null) }
    }

    fun executeConfirmedBatchOperation() {
        val confirmation = _uiState.value.batchConfirmation ?: return
        val operation = confirmation.operation
        val targets = confirmation.targetApps

        _uiState.update {
            it.copy(
                batchConfirmation = null,
                batchProgress = BatchProgressState(
                    operation = operation,
                    processedCount = 0,
                    totalCount = targets.size,
                    currentPackage = targets.firstOrNull()?.appName.orEmpty()
                )
            )
        }

        batchJob?.cancel()
        batchJob = viewModelScope.launch {
            if (operation == BatchOperationType.VERIFY_ALL) {
                executeVerifyAll(targets)
            } else {
                val targetMode = if (operation == BatchOperationType.ALLOW_ALL) {
                    ClipboardPermissionState.FOREGROUND
                } else {
                    ClipboardPermissionState.DENIED
                }
                executeBatchSet(targets, targetMode, operation)
            }
        }
    }

    private suspend fun executeBatchSet(
        targets: List<AppItem>,
        targetMode: ClipboardPermissionState,
        operation: BatchOperationType
    ) {
        var matchedCount = 0
        var failureCount = 0
        val realStates = HashMap<String, ClipboardPermissionState>(targets.size)
        val errorLogs = mutableListOf<String>()
        var firstError: String? = null

        withContext(Dispatchers.IO) {
            targets.forEachIndexed { index, target ->
                _uiState.update { state ->
                    state.copy(
                        batchProgress = BatchProgressState(
                            operation = operation,
                            processedCount = index,
                            totalCount = targets.size,
                            currentPackage = target.appName
                        )
                    )
                }

                val res = shizukuManager.setClipboardMode(
                    packageName = target.packageName,
                    requestedMode = targetMode
                )
                res.actualState?.let { realStates[target.packageName] = it }

                if (res.matched) {
                    matchedCount++
                } else {
                    failureCount++
                    if (firstError == null) firstError = res.errorMessage
                    if (errorLogs.size < 10) {
                        errorLogs.add("${target.appName} (${target.packageName}): ${res.errorMessage}")
                    }
                }
            }
        }

        _uiState.update { state ->
            state.copy(
                shizukuStatus = shizukuManager.status.value,
                batchProgress = null,
                allApps = state.allApps.map { app ->
                    val actual = realStates[app.packageName]
                    if (actual != null) {
                        app.copy(permissionState = actual, isStateVerified = true, isToggling = false)
                    } else {
                        app
                    }
                },
                errorBannerMessage = if (failureCount > 0) {
                    "$failureCount app(s) failed or differed on read-back: ${firstError.orEmpty()}"
                } else {
                    null
                },
                errorDiagnosticDetails = if (errorLogs.isNotEmpty()) errorLogs.joinToString("\n\n") else null
            )
        }

        val actionWord = if (targetMode == ClipboardPermissionState.FOREGROUND) {
            "Verified 'While using app' for"
        } else {
            "Verified 'Deny' for"
        }
        val summary = if (failureCount == 0) {
            "$actionWord $matchedCount apps"
        } else {
            "$actionWord $matchedCount apps ($failureCount failed/mismatched)"
        }
        _toastEvents.tryEmit(summary)
    }

    private suspend fun executeVerifyAll(targets: List<AppItem>) {
        var foregroundCount = 0
        var allowCount = 0
        var defaultCount = 0
        var deniedCount = 0
        var failedCount = 0
        val errorDetails = mutableListOf<String>()
        val realStates = HashMap<String, ClipboardPermissionState>(targets.size)

        withContext(Dispatchers.IO) {
            targets.forEachIndexed { index, target ->
                _uiState.update { state ->
                    state.copy(
                        batchProgress = BatchProgressState(
                            operation = BatchOperationType.VERIFY_ALL,
                            processedCount = index,
                            totalCount = targets.size,
                            currentPackage = target.appName
                        )
                    )
                }

                val readResult = shizukuManager.readClipboardStateViaCmd(target.packageName)
                val parsed = readResult.state
                if (parsed != null) {
                    realStates[target.packageName] = parsed
                    when (parsed) {
                        ClipboardPermissionState.FOREGROUND -> foregroundCount++
                        ClipboardPermissionState.ALLOWED -> allowCount++
                        ClipboardPermissionState.DEFAULT -> defaultCount++
                        ClipboardPermissionState.DENIED -> deniedCount++
                    }
                } else {
                    failedCount++
                    if (errorDetails.size < 15) {
                        errorDetails.add(
                            "${target.appName} (${target.packageName}): exit=${readResult.rawCommandResult.exitCode}, " +
                                (readResult.rawCommandResult.stderr.ifBlank {
                                    readResult.rawCommandResult.exceptionMessage
                                        ?: readResult.rawCommandResult.stdout
                                })
                        )
                    }
                }
            }
        }

        val summary = VerifyAllSummary(
            totalChecked = targets.size,
            foregroundCount = foregroundCount,
            allowCount = allowCount,
            defaultCount = defaultCount,
            deniedCount = deniedCount,
            failedCount = failedCount,
            errorDetails = errorDetails
        )

        _uiState.update { state ->
            state.copy(
                shizukuStatus = shizukuManager.status.value,
                batchProgress = null,
                verifyAllSummary = summary,
                allApps = state.allApps.map { app ->
                    val actual = realStates[app.packageName]
                    if (actual != null) {
                        app.copy(permissionState = actual, isStateVerified = true)
                    } else {
                        app
                    }
                }
            )
        }
    }

    override fun onCleared() {
        super.onCleared()
        shizukuManager.destroy()
    }
}
