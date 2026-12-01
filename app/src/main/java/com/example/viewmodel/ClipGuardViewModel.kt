package com.example.viewmodel

import android.app.Application
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Build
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
import com.example.util.AppIconLoader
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
        private const val STREAM_BATCH_SIZE = 15
    }

    private val prefs = application.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    val shizukuManager = ShizukuAppOpsManager(application.applicationContext)
    val iconLoader = AppIconLoader(application.applicationContext)

    private val _uiState = MutableStateFlow(
        ClipGuardUiState(
            shizukuStatus = shizukuManager.status.value,
            selectedSort = loadSavedSortOption()
        )
    )
    val uiState: StateFlow<ClipGuardUiState> = _uiState.asStateFlow()

    private val _toastEvents = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val toastEvents: SharedFlow<String> = _toastEvents.asSharedFlow()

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
            val showFullSpinner = _uiState.value.allApps.isEmpty()
            if (showFullSpinner) {
                _uiState.update { it.copy(isLoadingApps = true) }
            }
            val currentStatus = shizukuManager.refreshStatus()

            // Fast single-IPC fetch of all installed packages + install/update timestamps
            val basicEntries = withContext(Dispatchers.IO) {
                val pm = getApplication<Application>().packageManager
                val usageMap = if (currentStatus.isReady) {
                    shizukuManager.getAppUsageStatsMap()
                } else {
                    emptyMap()
                }

                val installedPackages = try {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        pm.getInstalledPackages(PackageManager.PackageInfoFlags.of(0L))
                    } else {
                        @Suppress("DEPRECATION")
                        pm.getInstalledPackages(0)
                    }
                } catch (_: Throwable) {
                    emptyList()
                }

                installedPackages
                    .asSequence()
                    .mapNotNull { pkgInfo ->
                        val appInfo = pkgInfo.applicationInfo ?: return@mapNotNull null
                        val pkg = pkgInfo.packageName
                        if (pkg.isNullOrBlank()) return@mapNotNull null

                        val label = runCatching {
                            pm.getApplicationLabel(appInfo).toString().ifBlank { pkg }
                        }.getOrDefault(pkg)

                        val isSystem = (appInfo.flags and ApplicationInfo.FLAG_SYSTEM) != 0 &&
                            (appInfo.flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) == 0

                        val usage = usageMap[pkg]
                        val initialFallback = if (!currentStatus.isReady) {
                            shizukuManager.checkLocalFallbackState(appInfo.uid, pkg)
                        } else {
                            ClipboardPermissionState.DEFAULT
                        }

                        AppItem(
                            packageName = pkg,
                            appName = label,
                            uid = appInfo.uid,
                            isSystemApp = isSystem,
                            permissionState = initialFallback,
                            isStateVerified = false,
                            icon = null,
                            firstInstallTime = pkgInfo.firstInstallTime,
                            lastUpdateTime = pkgInfo.lastUpdateTime,
                            totalForegroundTimeMs = usage?.totalForegroundTimeMs ?: 0L,
                            lastTimeUsedMs = usage?.lastTimeUsedMs ?: 0L
                        )
                    }
                    .toList()
            }

            // Publish the full sorted app list immediately (icons load lazily via AppIconLoader)
            _uiState.update {
                it.copy(
                    isLoadingApps = false,
                    allApps = basicEntries
                )
            }

            // Stream real READ_CLIPBOARD states via cmd appops get in current display order
            refreshAppOpsAndUsage()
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

            if (!status.isReady) {
                val fallbackApps = withContext(Dispatchers.IO) {
                    currentList.map { app ->
                        app.copy(
                            permissionState = shizukuManager.checkLocalFallbackState(app.uid, app.packageName),
                            isStateVerified = false
                        )
                    }
                }
                _uiState.update {
                    it.copy(
                        isRefreshingStates = false,
                        shizukuStatus = shizukuManager.status.value,
                        allApps = fallbackApps
                    )
                }
                return@launch
            }

            // Prioritize currently visible/filtered apps first, then the remaining apps
            val orderedPackages = buildPrioritizedScanOrder(_uiState.value)

            withContext(Dispatchers.IO) {
                val usageMap = shizukuManager.getAppUsageStatsMap()
                val chunks = orderedPackages.chunked(STREAM_BATCH_SIZE)

                for (chunk in chunks) {
                    val results = coroutineScope {
                        chunk.map { app ->
                            async(cmdDispatcher) {
                                val readResult = shizukuManager.readClipboardStateViaCmd(app.packageName)
                                val state = readResult.state
                                app.packageName to Pair(state, readResult.state != null)
                            }
                        }.awaitAll()
                    }

                    val updateMap = HashMap<String, Pair<ClipboardPermissionState?, Boolean>>(results.size)
                    results.forEach { (pkg, pair) -> updateMap[pkg] = pair }

                    _uiState.update { state ->
                        state.copy(
                            allApps = state.allApps.map { item ->
                                val res = updateMap[item.packageName]
                                val usage = usageMap[item.packageName]
                                if (res != null) {
                                    item.copy(
                                        permissionState = res.first ?: item.permissionState,
                                        isStateVerified = res.second,
                                        totalForegroundTimeMs = usage?.totalForegroundTimeMs ?: item.totalForegroundTimeMs,
                                        lastTimeUsedMs = usage?.lastTimeUsedMs ?: item.lastTimeUsedMs
                                    )
                                } else {
                                    item
                                }
                            }
                        )
                    }
                }
            }

            _uiState.update {
                it.copy(
                    isRefreshingStates = false,
                    shizukuStatus = shizukuManager.status.value
                )
            }
        }
    }

    private fun buildPrioritizedScanOrder(state: ClipGuardUiState): List<AppItem> {
        val prioritized = state.filteredApps
        val seen = HashSet<String>(prioritized.size)
        prioritized.forEach { seen.add(it.packageName) }
        val rest = state.allApps.filter { it.packageName !in seen }
        return prioritized + rest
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
     * Runs the per-app "Verify" check safely without leaving the user stranded in the target app:
     * 1. Reads initial state via `cmd appops get <package> READ_CLIPBOARD`
     * 2. Waits 2.5s and re-reads to detect immediate MIUI reset
     * 3. Force-stops and briefly reopens target app (skipped if self/Shizuku), then brings ClipGuard back to front
     * 4. Re-reads final state and reports whether MIUI reset the value.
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
                    verifyProgressStep = "1/4 Reading initial state for ${app.packageName}…"
                )
            }

            val initialRead = withContext(Dispatchers.IO) {
                shizukuManager.readClipboardStateViaCmd(app.packageName)
            }
            logBuilder.appendLine("=== 1. Initial Read ===")
            logBuilder.appendLine("Parsed: ${initialRead.state?.modeString ?: "ERROR"}")
            logBuilder.appendLine(initialRead.rawCommandResult.formatDiagnostic())

            _uiState.update {
                it.copy(verifyProgressStep = "2/4 Waiting 2.5s to detect immediate MIUI reset…")
            }
            delay(2500L)

            val delayRead = withContext(Dispatchers.IO) {
                shizukuManager.readClipboardStateViaCmd(app.packageName)
            }
            logBuilder.appendLine()
            logBuilder.appendLine("=== 2. Re-check After 2.5s ===")
            logBuilder.appendLine("Parsed: ${delayRead.state?.modeString ?: "ERROR"}")
            logBuilder.appendLine(delayRead.rawCommandResult.formatDiagnostic())

            val isSelfOrShizuku = shizukuManager.isSelfOrShizuku(app.packageName)
            var reopened = false

            if (isSelfOrShizuku) {
                logBuilder.appendLine()
                logBuilder.appendLine("=== 3. Force-Stop & Reopen ===")
                logBuilder.appendLine("Skipped force-stop/reopen because target is ClipGuard or Shizuku.")
            } else {
                _uiState.update {
                    it.copy(verifyProgressStep = "3/4 Force-stopping & briefly checking app launch…")
                }

                val (forceStopRes, reopenPair) = withContext(Dispatchers.IO) {
                    val fs = shizukuManager.forceStopPackage(app.packageName)
                    delay(350L)
                    val reopen = shizukuManager.reopenPackage(app.packageName)
                    fs to reopen
                }
                reopened = reopenPair.first
                val reopenCmd = reopenPair.second

                logBuilder.appendLine()
                logBuilder.appendLine("=== 3. Force-Stop & Reopen ===")
                logBuilder.appendLine(forceStopRes.formatDiagnostic())
                if (reopenCmd != null) {
                    logBuilder.appendLine(reopenCmd.formatDiagnostic())
                } else {
                    logBuilder.appendLine("Reopen via launcher intent: no launchable activity")
                }

                if (reopened) {
                    delay(1200L)
                    val returnCmd = withContext(Dispatchers.IO) {
                        shizukuManager.bringClipGuardToFront()
                    }
                    if (returnCmd != null) {
                        logBuilder.appendLine(returnCmd.formatDiagnostic())
                    }
                }

                _uiState.update {
                    it.copy(verifyProgressStep = "4/4 Re-reading final state from device…")
                }
                delay(1000L)
            }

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
                        "→ '${delayState?.label ?: "?"}' (2.5s) → '${finalState.label}' (after force-stop & reopen)."
                }
                else -> {
                    "Verified: '${finalState.label}' (${finalState.modeString}) persisted across delay and force-stop check."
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
