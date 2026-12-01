package com.example.model

import androidx.compose.ui.graphics.ImageBitmap

enum class AppFilter(val labelResName: String) {
    ALL("All"),
    USER("User"),
    SYSTEM("System"),
    BLOCKED("Blocked")
}

enum class ClipboardPermissionState(
    val modeCode: Int,
    val modeString: String,
    val label: String,
    val description: String
) {
    FOREGROUND(4, "foreground", "While using the app", "Allow only while app is in foreground"),
    ALLOWED(0, "allow", "Always allow", "Always allow reading clipboard"),
    DEFAULT(3, "default", "Decide for me", "System default / prompt on access"),
    DENIED(1, "ignore", "Deny", "Silently deny clipboard reads");

    val isAllowed: Boolean
        get() = this == FOREGROUND || this == ALLOWED

    companion object {
        fun fromModeString(raw: String): ClipboardPermissionState? {
            return when (raw.trim().lowercase()) {
                "allow" -> ALLOWED
                "foreground" -> FOREGROUND
                "ignore", "deny", "errored" -> DENIED
                "default" -> DEFAULT
                else -> null
            }
        }

        fun fromModeCode(code: Int): ClipboardPermissionState? {
            return when (code) {
                0 -> ALLOWED
                4 -> FOREGROUND
                3 -> DEFAULT
                1, 2 -> DENIED
                else -> null
            }
        }
    }
}

enum class AppSortOption(val displayName: String, val subtitle: String) {
    NAME("Name (A–Z)", "Alphabetical order"),
    RECENTLY_UPDATED("Recently Updated", "Latest app updates first"),
    RECENTLY_INSTALLED("Recently Installed", "Latest installed apps first"),
    MOST_USED("Most Used", "Screen time in last 30 days"),
    RECENTLY_USED("Recently Used", "Most recently opened apps")
}

sealed interface ShizukuStatus {
    data object NotInstalled : ShizukuStatus
    data object NotRunning : ShizukuStatus
    data object BinderDead : ShizukuStatus
    data object PermissionNotGranted : ShizukuStatus
    data object PermissionDenied : ShizukuStatus
    data object Ready : ShizukuStatus

    val isReady: Boolean
        get() = this is Ready
}

data class CommandExecutionResult(
    val command: String,
    val exitCode: Int,
    val stdout: String,
    val stderr: String,
    val binderDead: Boolean = false,
    val exceptionMessage: String? = null
) {
    val isSuccess: Boolean
        get() = exitCode == 0 && !binderDead && exceptionMessage == null

    fun formatDiagnostic(): String = buildString {
        appendLine("$ $command")
        appendLine("exitCode=$exitCode${if (binderDead) " (BINDER DEAD)" else ""}")
        if (stdout.isNotBlank()) appendLine("stdout: $stdout")
        if (stderr.isNotBlank()) appendLine("stderr: $stderr")
        if (!exceptionMessage.isNullOrBlank()) appendLine("error: $exceptionMessage")
    }.trimEnd()
}

data class AppOpsReadResult(
    val state: ClipboardPermissionState?,
    val uidMode: ClipboardPermissionState?,
    val packageMode: ClipboardPermissionState?,
    val rawCommandResult: CommandExecutionResult
)

data class AppOpsSetResult(
    val requestedMode: ClipboardPermissionState,
    val actualState: ClipboardPermissionState?,
    val matched: Boolean,
    val attempts: List<CommandExecutionResult>,
    val readBackResult: AppOpsReadResult?,
    val errorMessage: String?
) {
    fun formatDiagnostics(): String = buildString {
        appendLine("Requested mode: ${requestedMode.modeString} (${requestedMode.label})")
        appendLine("Read-back mode: ${actualState?.modeString ?: "UNKNOWN / ERROR"}")
        appendLine("Matched: $matched")
        appendLine()
        attempts.forEachIndexed { idx, cmd ->
            appendLine("--- Set Attempt ${idx + 1} ---")
            appendLine(cmd.formatDiagnostic())
        }
        readBackResult?.let { rb ->
            appendLine("--- Final Read-Back ---")
            appendLine("Parsed: state=${rb.state?.modeString}, uidMode=${rb.uidMode?.modeString}, pkgMode=${rb.packageMode?.modeString}")
            appendLine(rb.rawCommandResult.formatDiagnostic())
        }
    }.trimEnd()
}

data class VerifyAppReport(
    val appName: String,
    val packageName: String,
    val initialState: ClipboardPermissionState?,
    val afterDelayState: ClipboardPermissionState?,
    val afterForceStopState: ClipboardPermissionState?,
    val miuiResetDetected: Boolean,
    val targetAppReopened: Boolean,
    val summary: String,
    val suggestion: String?,
    val diagnosticLog: String
)

data class VerifyAllSummary(
    val totalChecked: Int,
    val foregroundCount: Int,
    val allowCount: Int,
    val defaultCount: Int,
    val deniedCount: Int,
    val failedCount: Int,
    val errorDetails: List<String>
)

data class AppItem(
    val packageName: String,
    val appName: String,
    val uid: Int,
    val isSystemApp: Boolean,
    val permissionState: ClipboardPermissionState = ClipboardPermissionState.DEFAULT,
    val isStateVerified: Boolean = false,
    val icon: ImageBitmap? = null,
    val isToggling: Boolean = false,
    val firstInstallTime: Long = 0L,
    val lastUpdateTime: Long = 0L,
    val totalForegroundTimeMs: Long = 0L,
    val lastTimeUsedMs: Long = 0L
) {
    val isClipboardAllowed: Boolean
        get() = permissionState.isAllowed
}

enum class BatchOperationType {
    ALLOW_ALL,
    BLOCK_ALL,
    VERIFY_ALL
}

data class BatchConfirmation(
    val operation: BatchOperationType,
    val targetApps: List<AppItem>
)

data class BatchProgressState(
    val operation: BatchOperationType,
    val processedCount: Int,
    val totalCount: Int,
    val currentPackage: String
)

data class ClipGuardUiState(
    val shizukuStatus: ShizukuStatus = ShizukuStatus.NotRunning,
    val isLoadingApps: Boolean = true,
    val isRefreshingStates: Boolean = false,
    val allApps: List<AppItem> = emptyList(),
    val searchQuery: String = "",
    val selectedFilter: AppFilter = AppFilter.ALL,
    val selectedSort: AppSortOption = AppSortOption.RECENTLY_INSTALLED,
    val batchConfirmation: BatchConfirmation? = null,
    val batchProgress: BatchProgressState? = null,
    val errorBannerMessage: String? = null,
    val errorDiagnosticDetails: String? = null,
    val modePickerApp: AppItem? = null,
    val verifyingAppName: String? = null,
    val verifyProgressStep: String? = null,
    val verifyReport: VerifyAppReport? = null,
    val verifyAllSummary: VerifyAllSummary? = null
) {
    val filteredApps: List<AppItem>
        get() {
            val query = searchQuery.trim().lowercase()
            val filtered = allApps.asSequence()
                .filter { app ->
                    when (selectedFilter) {
                        AppFilter.ALL -> true
                        AppFilter.USER -> !app.isSystemApp
                        AppFilter.SYSTEM -> app.isSystemApp
                        AppFilter.BLOCKED -> !app.isClipboardAllowed
                    }
                }
                .filter { app ->
                    if (query.isEmpty()) {
                        true
                    } else {
                        app.appName.lowercase().contains(query) ||
                            app.packageName.lowercase().contains(query)
                    }
                }

            val comparator = when (selectedSort) {
                AppSortOption.NAME -> compareBy<AppItem, String>(String.CASE_INSENSITIVE_ORDER) { it.appName }
                    .thenBy { it.packageName }
                AppSortOption.RECENTLY_UPDATED -> compareByDescending<AppItem> { it.lastUpdateTime }
                    .thenBy(String.CASE_INSENSITIVE_ORDER) { it.appName }
                AppSortOption.RECENTLY_INSTALLED -> compareByDescending<AppItem> { it.firstInstallTime }
                    .thenBy(String.CASE_INSENSITIVE_ORDER) { it.appName }
                AppSortOption.MOST_USED -> compareByDescending<AppItem> { it.totalForegroundTimeMs }
                    .thenBy(String.CASE_INSENSITIVE_ORDER) { it.appName }
                AppSortOption.RECENTLY_USED -> compareByDescending<AppItem> { it.lastTimeUsedMs }
                    .thenBy(String.CASE_INSENSITIVE_ORDER) { it.appName }
            }

            return filtered.sortedWith(comparator).toList()
        }

    val totalCount: Int get() = allApps.size
    val userCount: Int get() = allApps.count { !it.isSystemApp }
    val systemCount: Int get() = allApps.count { it.isSystemApp }
    val blockedCount: Int get() = allApps.count { !it.isClipboardAllowed }
}
