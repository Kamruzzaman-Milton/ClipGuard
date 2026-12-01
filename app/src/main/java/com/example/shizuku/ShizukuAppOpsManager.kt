package com.example.shizuku

import android.app.AppOpsManager
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.DeadObjectException
import android.os.IBinder
import android.os.RemoteException
import com.example.model.AppOpsReadResult
import com.example.model.AppOpsSetResult
import com.example.model.ClipboardPermissionState
import com.example.model.CommandExecutionResult
import com.example.model.ShizukuStatus
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.lsposed.hiddenapibypass.HiddenApiBypass
import rikka.shizuku.Shizuku
import rikka.shizuku.ShizukuBinderWrapper
import rikka.shizuku.SystemServiceHelper

data class AppUsageInfo(
    val totalForegroundTimeMs: Long = 0L,
    val lastTimeUsedMs: Long = 0L
)

class ShizukuAppOpsManager(private val context: Context) {

    companion object {
        const val SHIZUKU_PACKAGE_NAME = "moe.shizuku.privileged.api"
        const val SHIZUKU_PERMISSION_REQUEST_CODE = 1001
        private const val OP_READ_CLIPBOARD_STR = "android:read_clipboard"
        private const val OP_READ_CLIPBOARD_CMD = "READ_CLIPBOARD"
        private const val FALLBACK_OP_READ_CLIPBOARD = 29
        private const val CMD_TIMEOUT_SECONDS = 10L

        private val PACKAGE_NAME_REGEX =
            Regex("^(android|[a-zA-Z][a-zA-Z0-9_]*(\\.[a-zA-Z0-9_]+)+)$")
        private val COMPONENT_CLASS_REGEX =
            Regex("^[a-zA-Z][a-zA-Z0-9_.$]*$")
        private val ALLOWED_MODE_STRINGS = setOf("allow", "foreground", "ignore", "default")

        private val UID_MODE_LINE_REGEX =
            Regex("""^Uid\s+mode:\s*READ_CLIPBOARD:\s*([a-zA-Z_]+)""", RegexOption.IGNORE_CASE)
        private val PKG_MODE_LINE_REGEX =
            Regex("""^READ_CLIPBOARD:\s*([a-zA-Z_]+)""", RegexOption.IGNORE_CASE)

        fun isValidPackageName(packageName: String): Boolean {
            return packageName.isNotBlank() &&
                packageName.length <= 255 &&
                PACKAGE_NAME_REGEX.matches(packageName)
        }

        fun validateAndNormalizeMode(mode: String): ClipboardPermissionState? {
            val normalized = mode.trim().lowercase()
            if (normalized !in ALLOWED_MODE_STRINGS) return null
            return ClipboardPermissionState.fromModeString(normalized)
        }

        fun parseAppOpsGetOutput(stdout: String): Triple<ClipboardPermissionState?, ClipboardPermissionState?, ClipboardPermissionState?> {
            var uidMode: ClipboardPermissionState? = null
            var pkgMode: ClipboardPermissionState? = null
            var sawNoOperations = false

            stdout.lineSequence().forEach { rawLine ->
                val line = rawLine.trim()
                if (line.isEmpty()) return@forEach
                if (line.equals("No operations.", ignoreCase = true) ||
                    line.equals("No operations", ignoreCase = true)
                ) {
                    sawNoOperations = true
                    return@forEach
                }
                UID_MODE_LINE_REGEX.find(line)?.let { match ->
                    uidMode = ClipboardPermissionState.fromModeString(match.groupValues[1])
                    return@forEach
                }
                PKG_MODE_LINE_REGEX.find(line)?.let { match ->
                    pkgMode = ClipboardPermissionState.fromModeString(match.groupValues[1])
                    return@forEach
                }
            }

            val effectiveState = when {
                uidMode != null && pkgMode != null -> {
                    when {
                        uidMode == pkgMode -> uidMode
                        pkgMode == ClipboardPermissionState.DENIED &&
                            uidMode != ClipboardPermissionState.DENIED -> ClipboardPermissionState.DENIED
                        else -> uidMode
                    }
                }
                uidMode != null -> uidMode
                pkgMode != null -> pkgMode
                sawNoOperations || stdout.isBlank() -> ClipboardPermissionState.DEFAULT
                else -> null
            }

            return Triple(effectiveState, uidMode, pkgMode)
        }
    }

    private val _status = MutableStateFlow<ShizukuStatus>(ShizukuStatus.NotRunning)
    val status: StateFlow<ShizukuStatus> = _status.asStateFlow()

    @Volatile
    private var explicitPermissionDenied = false

    @Volatile
    private var binderDiedRecently = false

    @Volatile
    private var cachedAppOpsService: Any? = null

    @Volatile
    private var cachedSetModeMethod: Method? = null

    private val binderReceivedListener = Shizuku.OnBinderReceivedListener {
        binderDiedRecently = false
        invalidateServiceCache()
        refreshStatus()
    }

    private val binderDeadListener = Shizuku.OnBinderDeadListener {
        binderDiedRecently = true
        invalidateServiceCache()
        _status.value = if (isShizukuInstalled()) {
            ShizukuStatus.BinderDead
        } else {
            ShizukuStatus.NotInstalled
        }
    }

    private val requestPermissionResultListener =
        Shizuku.OnRequestPermissionResultListener { requestCode, grantResult ->
            if (requestCode == SHIZUKU_PERMISSION_REQUEST_CODE) {
                explicitPermissionDenied = (grantResult != PackageManager.PERMISSION_GRANTED)
                invalidateServiceCache()
                refreshStatus()
            }
        }

    init {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            runCatching {
                HiddenApiBypass.addHiddenApiExemptions("")
            }
        }
        runCatching {
            Shizuku.addBinderReceivedListenerSticky(binderReceivedListener)
            Shizuku.addBinderDeadListener(binderDeadListener)
            Shizuku.addRequestPermissionResultListener(requestPermissionResultListener)
        }
        refreshStatus()
    }

    fun destroy() {
        runCatching {
            Shizuku.removeBinderReceivedListener(binderReceivedListener)
            Shizuku.removeBinderDeadListener(binderDeadListener)
            Shizuku.removeRequestPermissionResultListener(requestPermissionResultListener)
        }
    }

    fun refreshStatus(): ShizukuStatus {
        val current = evaluateStatus()
        _status.value = current
        if (current is ShizukuStatus.Ready) {
            binderDiedRecently = false
            ensureUsageStatsPermissionGranted()
        }
        return current
    }

    private fun evaluateStatus(): ShizukuStatus {
        if (!isShizukuInstalled()) {
            return ShizukuStatus.NotInstalled
        }
        val binderAlive = runCatching { Shizuku.pingBinder() }.getOrDefault(false)
        if (!binderAlive) {
            return if (binderDiedRecently) ShizukuStatus.BinderDead else ShizukuStatus.NotRunning
        }
        binderDiedRecently = false
        return try {
            if (Shizuku.isPreV11()) {
                ShizukuStatus.PermissionNotGranted
            } else if (Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED) {
                explicitPermissionDenied = false
                ShizukuStatus.Ready
            } else if (explicitPermissionDenied || Shizuku.shouldShowRequestPermissionRationale()) {
                ShizukuStatus.PermissionDenied
            } else {
                ShizukuStatus.PermissionNotGranted
            }
        } catch (_: DeadObjectException) {
            binderDiedRecently = true
            ShizukuStatus.BinderDead
        } catch (_: Throwable) {
            ShizukuStatus.NotRunning
        }
    }

    fun isShizukuInstalled(): Boolean {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.packageManager.getPackageInfo(
                    SHIZUKU_PACKAGE_NAME,
                    PackageManager.PackageInfoFlags.of(0)
                )
            } else {
                @Suppress("DEPRECATION")
                context.packageManager.getPackageInfo(SHIZUKU_PACKAGE_NAME, 0)
            }
            true
        } catch (_: PackageManager.NameNotFoundException) {
            false
        } catch (_: Throwable) {
            false
        }
    }

    fun requestShizukuPermission() {
        val current = refreshStatus()
        if (current is ShizukuStatus.NotInstalled ||
            current is ShizukuStatus.NotRunning ||
            current is ShizukuStatus.BinderDead
        ) {
            return
        }
        runCatching {
            Shizuku.requestPermission(SHIZUKU_PERMISSION_REQUEST_CODE)
        }
    }

    fun openShizukuApp(): Boolean {
        return try {
            val launchIntent = context.packageManager.getLaunchIntentForPackage(SHIZUKU_PACKAGE_NAME)
            if (launchIntent != null) {
                launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(launchIntent)
                true
            } else {
                false
            }
        } catch (_: Throwable) {
            false
        }
    }

    fun openShizukuDownloadPage() {
        runCatching {
            val intent = Intent(
                Intent.ACTION_VIEW,
                Uri.parse("https://shizuku.rikka.app/download/")
            ).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        }
    }

    @Synchronized
    private fun invalidateServiceCache() {
        cachedAppOpsService = null
        cachedSetModeMethod = null
    }

    @Synchronized
    private fun getOrCreateAppOpsService(): Any {
        cachedAppOpsService?.let { return it }

        val rawBinder: IBinder = SystemServiceHelper.getSystemService(Context.APP_OPS_SERVICE)
            ?: SystemServiceHelper.getSystemService("appops")
            ?: throw IllegalStateException("System service 'appops' binder not found")

        val wrappedBinder = ShizukuBinderWrapper(rawBinder)
        val stubClass = Class.forName("com.android.internal.app.IAppOpsService\$Stub")
        val asInterfaceMethod = stubClass.getMethod("asInterface", IBinder::class.java)
        val service = asInterfaceMethod.invoke(null, wrappedBinder)
            ?: throw IllegalStateException("Failed to wrap IAppOpsService interface")

        val serviceClass = service.javaClass
        cachedSetModeMethod = serviceClass.getMethod(
            "setMode",
            Int::class.javaPrimitiveType,
            Int::class.javaPrimitiveType,
            String::class.java,
            Int::class.javaPrimitiveType
        )
        cachedAppOpsService = service
        return service
    }

    fun describeStatusError(status: ShizukuStatus): String {
        return when (status) {
            ShizukuStatus.NotInstalled -> "Shizuku is not installed. Please install Shizuku first."
            ShizukuStatus.NotRunning -> "Shizuku service is not running. Start Shizuku via Wireless Debugging or ADB."
            ShizukuStatus.BinderDead -> "Shizuku binder died (connection lost). Restart the Shizuku service and retry."
            ShizukuStatus.PermissionNotGranted -> "Shizuku permission is not granted. Tap 'Grant Permission' to authorize ClipGuard."
            ShizukuStatus.PermissionDenied -> "Shizuku permission was denied. Authorize ClipGuard inside the Shizuku app."
            ShizukuStatus.Ready -> "Shizuku is ready."
        }
    }

    private fun runShizukuCommand(args: Array<String>): CommandExecutionResult {
        val cmdDisplay = args.joinToString(" ")
        val currentStatus = refreshStatus()
        if (!currentStatus.isReady) {
            val isDead = currentStatus is ShizukuStatus.BinderDead
            return CommandExecutionResult(
                command = cmdDisplay,
                exitCode = -1,
                stdout = "",
                stderr = "",
                binderDead = isDead,
                exceptionMessage = describeStatusError(currentStatus)
            )
        }

        var process: Process? = null
        return try {
            val method = Shizuku::class.java.getDeclaredMethod(
                "newProcess",
                Array<String>::class.java,
                Array<String>::class.java,
                String::class.java
            )
            method.isAccessible = true
            process = method.invoke(null, args, null, null) as? Process
                ?: return CommandExecutionResult(
                    command = cmdDisplay,
                    exitCode = -1,
                    stdout = "",
                    stderr = "",
                    binderDead = !runCatching { Shizuku.pingBinder() }.getOrDefault(false),
                    exceptionMessage = "Shizuku.newProcess returned null"
                )

            val stdoutBuilder = StringBuilder()
            val stderrBuilder = StringBuilder()

            val outThread = Thread {
                runCatching {
                    process.inputStream.bufferedReader().use { reader ->
                        stdoutBuilder.append(reader.readText())
                    }
                }
            }.apply { start() }

            val errThread = Thread {
                runCatching {
                    process.errorStream.bufferedReader().use { reader ->
                        stderrBuilder.append(reader.readText())
                    }
                }
            }.apply { start() }

            val finished = process.waitFor(CMD_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            if (!finished) {
                runCatching { process.destroyForcibly() }
                outThread.join(500)
                errThread.join(500)
                return CommandExecutionResult(
                    command = cmdDisplay,
                    exitCode = -1,
                    stdout = stdoutBuilder.toString().trim(),
                    stderr = stderrBuilder.toString().trim(),
                    binderDead = !runCatching { Shizuku.pingBinder() }.getOrDefault(false),
                    exceptionMessage = "Command timed out after ${CMD_TIMEOUT_SECONDS}s"
                )
            }

            outThread.join(1000)
            errThread.join(1000)
            val exitCode = runCatching { process.exitValue() }.getOrDefault(-1)
            val binderStillAlive = runCatching { Shizuku.pingBinder() }.getOrDefault(false)
            if (!binderStillAlive) {
                binderDiedRecently = true
                invalidateServiceCache()
                _status.value = ShizukuStatus.BinderDead
            }

            CommandExecutionResult(
                command = cmdDisplay,
                exitCode = exitCode,
                stdout = stdoutBuilder.toString().trim(),
                stderr = stderrBuilder.toString().trim(),
                binderDead = !binderStillAlive
            )
        } catch (ite: InvocationTargetException) {
            val cause = ite.targetException ?: ite
            handleCommandThrowable(cmdDisplay, cause)
        } catch (t: Throwable) {
            handleCommandThrowable(cmdDisplay, t)
        } finally {
            runCatching { process?.destroy() }
        }
    }

    private fun handleCommandThrowable(cmdDisplay: String, t: Throwable): CommandExecutionResult {
        val binderDead = t is DeadObjectException ||
            t is RemoteException ||
            !runCatching { Shizuku.pingBinder() }.getOrDefault(false)
        if (binderDead) {
            binderDiedRecently = true
            invalidateServiceCache()
            _status.value = if (isShizukuInstalled()) ShizukuStatus.BinderDead else ShizukuStatus.NotInstalled
        }
        val msg = if (binderDead) {
            "Shizuku binder died during command execution (${t.javaClass.simpleName}: ${t.message ?: "DeadObject"})"
        } else {
            "${t.javaClass.simpleName}: ${t.message ?: "Command execution error"}"
        }
        return CommandExecutionResult(
            command = cmdDisplay,
            exitCode = -1,
            stdout = "",
            stderr = "",
            binderDead = binderDead,
            exceptionMessage = msg
        )
    }

    /**
     * Reads READ_CLIPBOARD state directly from the device using:
     * `cmd appops get [--user <userId>] <package> READ_CLIPBOARD`
     */
    fun readClipboardStateViaCmd(packageName: String, userId: Int? = null): AppOpsReadResult {
        if (!isValidPackageName(packageName)) {
            return AppOpsReadResult(
                state = null,
                uidMode = null,
                packageMode = null,
                rawCommandResult = CommandExecutionResult(
                    command = "cmd appops get <invalid> READ_CLIPBOARD",
                    exitCode = -1,
                    stdout = "",
                    stderr = "",
                    exceptionMessage = "Invalid package name rejected: '$packageName'"
                )
            )
        }
        if (userId != null && userId < 0) {
            return AppOpsReadResult(
                state = null,
                uidMode = null,
                packageMode = null,
                rawCommandResult = CommandExecutionResult(
                    command = "cmd appops get --user <invalid> $packageName READ_CLIPBOARD",
                    exitCode = -1,
                    stdout = "",
                    stderr = "",
                    exceptionMessage = "Invalid userId rejected: $userId"
                )
            )
        }

        val args = if (userId != null) {
            arrayOf("cmd", "appops", "get", "--user", userId.toString(), packageName, OP_READ_CLIPBOARD_CMD)
        } else {
            arrayOf("cmd", "appops", "get", packageName, OP_READ_CLIPBOARD_CMD)
        }

        val cmdResult = runShizukuCommand(args)
        if (!cmdResult.isSuccess) {
            return AppOpsReadResult(
                state = null,
                uidMode = null,
                packageMode = null,
                rawCommandResult = cmdResult
            )
        }

        val (effectiveState, uidMode, pkgMode) = parseAppOpsGetOutput(cmdResult.stdout)
        return AppOpsReadResult(
            state = effectiveState,
            uidMode = uidMode,
            packageMode = pkgMode,
            rawCommandResult = cmdResult
        )
    }

    /**
     * Local read fallback ONLY when Shizuku is not ready.
     */
    fun checkLocalFallbackState(uid: Int, packageName: String): ClipboardPermissionState {
        return try {
            val appOps = context.getSystemService(Context.APP_OPS_SERVICE) as? AppOpsManager
                ?: return ClipboardPermissionState.DEFAULT
            val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                appOps.unsafeCheckOpNoThrow(OP_READ_CLIPBOARD_STR, uid, packageName)
            } else {
                @Suppress("DEPRECATION")
                appOps.checkOpNoThrow(OP_READ_CLIPBOARD_STR, uid, packageName)
            }
            ClipboardPermissionState.fromModeCode(mode) ?: ClipboardPermissionState.DEFAULT
        } catch (_: Throwable) {
            ClipboardPermissionState.DEFAULT
        }
    }

    /**
     * Sets READ_CLIPBOARD at UID level using:
     * 1. `cmd appops set --uid <package> READ_CLIPBOARD <mode>`
     * 2. Reads back via `cmd appops get <package> READ_CLIPBOARD`
     * 3. If step 1 failed or read-back differed, tries `--user 0`:
     *    `cmd appops set --user 0 --uid <package> READ_CLIPBOARD <mode>`
     *    and reads back again.
     * 4. If a stale package-level mode conflicts with UID mode, clears package mode to `default`
     *    and re-reads via `cmd appops get <package> READ_CLIPBOARD`.
     * Never returns success unless set succeeded AND parsed read-back matches requested mode.
     */
    fun setClipboardMode(
        packageName: String,
        requestedMode: ClipboardPermissionState,
        userId: Int = 0
    ): AppOpsSetResult {
        if (!isValidPackageName(packageName)) {
            return AppOpsSetResult(
                requestedMode = requestedMode,
                actualState = null,
                matched = false,
                attempts = emptyList(),
                readBackResult = null,
                errorMessage = "Validation failed: malformed package name '$packageName'"
            )
        }

        val validatedMode = validateAndNormalizeMode(requestedMode.modeString)
        if (validatedMode == null) {
            return AppOpsSetResult(
                requestedMode = requestedMode,
                actualState = null,
                matched = false,
                attempts = emptyList(),
                readBackResult = null,
                errorMessage = "Validation failed: unsupported mode '${requestedMode.modeString}'"
            )
        }

        if (userId < 0) {
            return AppOpsSetResult(
                requestedMode = validatedMode,
                actualState = null,
                matched = false,
                attempts = emptyList(),
                readBackResult = null,
                errorMessage = "Validation failed: invalid userId $userId"
            )
        }

        val currentStatus = refreshStatus()
        if (!currentStatus.isReady) {
            return AppOpsSetResult(
                requestedMode = validatedMode,
                actualState = null,
                matched = false,
                attempts = emptyList(),
                readBackResult = null,
                errorMessage = describeStatusError(currentStatus)
            )
        }

        val attempts = mutableListOf<CommandExecutionResult>()

        // Attempt 1: cmd appops set --uid <package> READ_CLIPBOARD <mode>
        val attempt1 = runShizukuCommand(
            arrayOf("cmd", "appops", "set", "--uid", packageName, OP_READ_CLIPBOARD_CMD, validatedMode.modeString)
        )
        attempts.add(attempt1)

        if (attempt1.binderDead) {
            return AppOpsSetResult(
                requestedMode = validatedMode,
                actualState = null,
                matched = false,
                attempts = attempts,
                readBackResult = null,
                errorMessage = attempt1.exceptionMessage ?: "Shizuku binder died while setting permission"
            )
        }

        var readBack = readClipboardStateViaCmd(packageName)
        if (attempt1.isSuccess &&
            readBack.rawCommandResult.isSuccess &&
            readBack.uidMode == validatedMode &&
            readBack.packageMode != null &&
            readBack.packageMode != validatedMode
        ) {
            // Clear stale package-level override left by earlier versions/tools so UID mode isn't shadowed
            val clearPkg = runShizukuCommand(
                arrayOf("cmd", "appops", "set", packageName, OP_READ_CLIPBOARD_CMD, "default")
            )
            attempts.add(clearPkg)
            readBack = readClipboardStateViaCmd(packageName)
        }

        var lastSetSucceeded = attempt1.isSuccess

        // Attempt 2: Try adding --user 0 if attempt 1 failed OR read-back differed from requested mode
        if (!lastSetSucceeded || !readBack.rawCommandResult.isSuccess || readBack.state != validatedMode) {
            val attempt2 = runShizukuCommand(
                arrayOf(
                    "cmd",
                    "appops",
                    "set",
                    "--user",
                    userId.toString(),
                    "--uid",
                    packageName,
                    OP_READ_CLIPBOARD_CMD,
                    validatedMode.modeString
                )
            )
            attempts.add(attempt2)
            if (attempt2.binderDead) {
                return AppOpsSetResult(
                    requestedMode = validatedMode,
                    actualState = readBack.state,
                    matched = false,
                    attempts = attempts,
                    readBackResult = readBack,
                    errorMessage = attempt2.exceptionMessage ?: "Shizuku binder died while setting permission"
                )
            }

            lastSetSucceeded = attempt2.isSuccess
            readBack = readClipboardStateViaCmd(packageName)
            if (readBack.rawCommandResult.isSuccess &&
                readBack.uidMode == validatedMode &&
                readBack.packageMode != null &&
                readBack.packageMode != validatedMode
            ) {
                val clearUserPkg = runShizukuCommand(
                    arrayOf(
                        "cmd",
                        "appops",
                        "set",
                        "--user",
                        userId.toString(),
                        packageName,
                        OP_READ_CLIPBOARD_CMD,
                        "default"
                    )
                )
                attempts.add(clearUserPkg)
                readBack = readClipboardStateViaCmd(packageName)
            }
        }

        val actualState = readBack.state
        val matched = lastSetSucceeded && readBack.rawCommandResult.isSuccess && actualState == validatedMode

        val errorMessage = if (!matched) {
            buildSetMismatchError(
                packageName = packageName,
                requestedMode = validatedMode,
                attempts = attempts,
                readBack = readBack
            )
        } else {
            null
        }

        return AppOpsSetResult(
            requestedMode = validatedMode,
            actualState = actualState,
            matched = matched,
            attempts = attempts,
            readBackResult = readBack,
            errorMessage = errorMessage
        )
    }

    private fun buildSetMismatchError(
        packageName: String,
        requestedMode: ClipboardPermissionState,
        attempts: List<CommandExecutionResult>,
        readBack: AppOpsReadResult
    ): String {
        val lastAttempt = attempts.lastOrNull()
        return buildString {
            when {
                lastAttempt != null && lastAttempt.binderDead -> {
                    append("Shizuku binder died for $packageName.")
                }
                lastAttempt != null && !lastAttempt.isSuccess -> {
                    append("Command failed (exit=${lastAttempt.exitCode}) for $packageName")
                    val detail = lastAttempt.stderr.ifBlank {
                        lastAttempt.exceptionMessage ?: lastAttempt.stdout
                    }
                    if (!detail.isNullOrBlank()) {
                        append(": $detail")
                    }
                }
                !readBack.rawCommandResult.isSuccess -> {
                    append("Read-back failed (exit=${readBack.rawCommandResult.exitCode}) for $packageName")
                    val detail = readBack.rawCommandResult.stderr.ifBlank {
                        readBack.rawCommandResult.exceptionMessage ?: readBack.rawCommandResult.stdout
                    }
                    if (!detail.isNullOrBlank()) {
                        append(": $detail")
                    }
                }
                else -> {
                    val actualStr = readBack.state?.modeString ?: "unparsed"
                    append(
                        "Read-back mismatch for $packageName: requested '${requestedMode.modeString}', " +
                            "device returned '$actualStr'"
                    )
                    if (readBack.rawCommandResult.stdout.isNotBlank()) {
                        append(" (${readBack.rawCommandResult.stdout.replace('\n', ' ')})")
                    }
                }
            }
        }
    }

    fun isSelfOrShizuku(packageName: String): Boolean {
        return packageName == context.packageName || packageName == SHIZUKU_PACKAGE_NAME
    }

    fun forceStopPackage(packageName: String): CommandExecutionResult {
        if (!isValidPackageName(packageName)) {
            return CommandExecutionResult(
                command = "am force-stop <invalid>",
                exitCode = -1,
                stdout = "",
                stderr = "",
                exceptionMessage = "Invalid package name rejected: '$packageName'"
            )
        }
        if (isSelfOrShizuku(packageName)) {
            return CommandExecutionResult(
                command = "am force-stop $packageName (skipped)",
                exitCode = 0,
                stdout = "Skipped force-stop for self/Shizuku",
                stderr = ""
            )
        }
        return runShizukuCommand(arrayOf("am", "force-stop", packageName))
    }

    fun reopenPackage(packageName: String): Pair<Boolean, CommandExecutionResult?> {
        if (!isValidPackageName(packageName)) {
            return false to CommandExecutionResult(
                command = "am start <invalid>",
                exitCode = -1,
                stdout = "",
                stderr = "",
                exceptionMessage = "Invalid package name rejected: '$packageName'"
            )
        }

        val launchIntent = runCatching {
            context.packageManager.getLaunchIntentForPackage(packageName)
        }.getOrNull() ?: return false to null

        val component = launchIntent.component
        if (component != null &&
            isValidPackageName(component.packageName) &&
            COMPONENT_CLASS_REGEX.matches(component.className)
        ) {
            val componentFlat = "${component.packageName}/${component.className}"
            val cmdRes = runShizukuCommand(arrayOf("am", "start", "-n", componentFlat))
            return cmdRes.isSuccess to cmdRes
        }

        return false to null
    }

    fun bringClipGuardToFront(): CommandExecutionResult? {
        val pkg = context.packageName
        if (!isValidPackageName(pkg)) return null
        val componentFlat = "$pkg/com.example.MainActivity"
        return runShizukuCommand(arrayOf("am", "start", "-n", componentFlat))
    }

    /**
     * Checks if PACKAGE_USAGE_STATS is granted to this app.
     */
    fun hasUsageStatsPermission(): Boolean {
        return try {
            val appOps = context.getSystemService(Context.APP_OPS_SERVICE) as? AppOpsManager
                ?: return false
            val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                appOps.unsafeCheckOpNoThrow(
                    AppOpsManager.OPSTR_GET_USAGE_STATS,
                    android.os.Process.myUid(),
                    context.packageName
                )
            } else {
                @Suppress("DEPRECATION")
                appOps.checkOpNoThrow(
                    AppOpsManager.OPSTR_GET_USAGE_STATS,
                    android.os.Process.myUid(),
                    context.packageName
                )
            }
            mode == AppOpsManager.MODE_ALLOWED
        } catch (_: Throwable) {
            false
        }
    }

    /**
     * Automatically grants PACKAGE_USAGE_STATS to ClipGuard via Shizuku ADB commands and Binder IPC.
     */
    fun ensureUsageStatsPermissionGranted(): Boolean {
        if (hasUsageStatsPermission()) return true
        if (!_status.value.isReady) return false

        val pkg = context.packageName
        if (!isValidPackageName(pkg)) return false

        runCatching {
            val service = getOrCreateAppOpsService()
            cachedSetModeMethod?.invoke(
                service,
                43, // OP_GET_USAGE_STATS
                android.os.Process.myUid(),
                pkg,
                AppOpsManager.MODE_ALLOWED
            )
        }

        runCatching {
            val raw = SystemServiceHelper.getSystemService("package") ?: return@runCatching
            val wrapped = ShizukuBinderWrapper(raw)
            val stub = Class.forName("android.content.pm.IPackageManager\$Stub")
            val asInterface = stub.getMethod("asInterface", IBinder::class.java)
            val pmService = asInterface.invoke(null, wrapped) ?: return@runCatching
            val grantMethod = pmService.javaClass.getMethod(
                "grantRuntimePermission",
                String::class.java,
                String::class.java,
                Int::class.javaPrimitiveType
            )
            grantMethod.invoke(pmService, pkg, "android.permission.PACKAGE_USAGE_STATS", 0)
        }

        runShizukuCommand(arrayOf("cmd", "appops", "set", pkg, "GET_USAGE_STATS", "allow"))
        runShizukuCommand(arrayOf("pm", "grant", pkg, "android.permission.PACKAGE_USAGE_STATS"))

        return hasUsageStatsPermission()
    }

    /**
     * Retrieves usage statistics map for all packages over the past 30 days.
     */
    fun getAppUsageStatsMap(): Map<String, AppUsageInfo> {
        if (!hasUsageStatsPermission()) {
            ensureUsageStatsPermissionGranted()
        }
        if (!hasUsageStatsPermission()) {
            return emptyMap()
        }
        return try {
            val usageStatsManager = context.getSystemService(Context.USAGE_STATS_SERVICE) as? UsageStatsManager
                ?: return emptyMap()
            val endTime = System.currentTimeMillis()
            val startTime = endTime - 30L * 24 * 60 * 60 * 1000L
            val statsList = usageStatsManager.queryUsageStats(
                UsageStatsManager.INTERVAL_BEST,
                startTime,
                endTime
            ) ?: emptyList()

            val map = HashMap<String, AppUsageInfo>(statsList.size)
            for (stat in statsList) {
                val existing = map[stat.packageName]
                val totalTime = (existing?.totalForegroundTimeMs ?: 0L) + stat.totalTimeInForeground
                val lastUsed = maxOf(existing?.lastTimeUsedMs ?: 0L, stat.lastTimeUsed)
                map[stat.packageName] = AppUsageInfo(
                    totalForegroundTimeMs = totalTime,
                    lastTimeUsedMs = lastUsed
                )
            }
            map
        } catch (_: Throwable) {
            emptyMap()
        }
    }
}
