package com.example.ui

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.text.format.DateUtils
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Sort
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Clear
import androidx.compose.material.icons.outlined.ContentPasteOff
import androidx.compose.material.icons.outlined.DoneAll
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Security
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.VerifiedUser
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.model.AppFilter
import com.example.model.AppItem
import com.example.model.AppSortOption
import com.example.model.BatchConfirmation
import com.example.model.BatchOperationType
import com.example.model.BatchProgressState
import com.example.model.ClipboardPermissionState
import com.example.model.ShizukuStatus
import com.example.model.VerifyAllSummary
import com.example.model.VerifyAppReport
import com.example.ui.theme.AmoledCardSurface
import com.example.ui.theme.AmoledDivider
import com.example.ui.theme.AmoledElevatedSurface
import com.example.ui.theme.ClipGuardTypography
import com.example.ui.theme.HyperBlue
import com.example.ui.theme.LightCardSurface
import com.example.ui.theme.LightDivider
import com.example.ui.theme.LightSecondarySurface
import com.example.ui.theme.StatusDanger
import com.example.ui.theme.StatusSuccess
import com.example.ui.theme.StatusWarning
import com.example.util.AppIconLoader
import com.example.viewmodel.ClipGuardViewModel
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.InfiniteProgressIndicator
import top.yukonga.miuix.kmp.basic.LinearProgressIndicator
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.Switch
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.basic.TopAppBar
import top.yukonga.miuix.kmp.basic.rememberTopAppBarState
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
fun ClipGuardScreen(
    viewModel: ClipGuardViewModel,
    modifier: Modifier = Modifier
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val isDark = isSystemInDarkTheme()

    LaunchedEffect(viewModel) {
        viewModel.toastEvents.collect { message ->
            Toast.makeText(context, message, Toast.LENGTH_LONG).show()
        }
    }

    val scrollBehavior = MiuixScrollBehavior(rememberTopAppBarState())
    var showActionMenuDialog by remember { mutableStateOf(false) }
    var showSortDialog by remember { mutableStateOf(false) }
    var showErrorDetailsDialog by remember { mutableStateOf(false) }

    val filteredApps = remember(
        uiState.allApps,
        uiState.searchQuery,
        uiState.selectedFilter,
        uiState.selectedSort
    ) {
        uiState.filteredApps
    }

    Scaffold(
        modifier = modifier
            .fillMaxSize()
            .nestedScroll(scrollBehavior.nestedScrollConnection),
        topBar = {
            TopAppBar(
                title = stringResource(R.string.app_name),
                largeTitle = stringResource(R.string.app_name),
                scrollBehavior = scrollBehavior,
                color = MiuixTheme.colorScheme.background,
                actions = {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(end = 8.dp)
                    ) {
                        IconButton(
                            onClick = { showSortDialog = true },
                            modifier = Modifier
                                .size(48.dp)
                                .testTag("sort_apps_button")
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Outlined.Sort,
                                contentDescription = "Sort & Settings",
                                tint = if (uiState.selectedSort != AppSortOption.RECENTLY_INSTALLED) {
                                    HyperBlue
                                } else {
                                    MiuixTheme.colorScheme.onBackground
                                }
                            )
                        }
                        IconButton(
                            onClick = { viewModel.loadAllApps() },
                            modifier = Modifier
                                .size(48.dp)
                                .testTag("refresh_apps_button")
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Refresh,
                                contentDescription = stringResource(R.string.action_refresh),
                                tint = MiuixTheme.colorScheme.onBackground
                            )
                        }
                        IconButton(
                            onClick = { showActionMenuDialog = true },
                            modifier = Modifier
                                .size(48.dp)
                                .testTag("top_bar_menu_button")
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.MoreVert,
                                contentDescription = "Actions & Settings Menu",
                                tint = MiuixTheme.colorScheme.onBackground
                            )
                        }
                    }
                }
            )
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(MiuixTheme.colorScheme.background)
                .padding(innerPadding),
            contentAlignment = Alignment.TopCenter
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 680.dp)
            ) {
                AnimatedVisibility(
                    visible = !uiState.shizukuStatus.isReady,
                    enter = expandVertically() + fadeIn(),
                    exit = shrinkVertically() + fadeOut()
                ) {
                    ShizukuStatusBanner(
                        status = uiState.shizukuStatus,
                        isDark = isDark,
                        onActionClick = { viewModel.handleShizukuBannerAction() },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 6.dp)
                    )
                }

                AnimatedVisibility(
                    visible = !uiState.errorBannerMessage.isNullOrBlank(),
                    enter = expandVertically() + fadeIn(),
                    exit = shrinkVertically() + fadeOut()
                ) {
                    ErrorDiagnosticBanner(
                        message = uiState.errorBannerMessage.orEmpty(),
                        hasDetails = !uiState.errorDiagnosticDetails.isNullOrBlank(),
                        isDark = isDark,
                        onViewDetails = { showErrorDetailsDialog = true },
                        onDismiss = { viewModel.dismissErrorBanner() },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 4.dp)
                    )
                }

                SummaryHeaderRow(
                    shizukuStatus = uiState.shizukuStatus,
                    isRefreshingStates = uiState.isRefreshingStates,
                    filteredCount = filteredApps.size,
                    selectedSort = uiState.selectedSort,
                    isDark = isDark,
                    onOpenSort = { showSortDialog = true },
                    onQuickAllowAll = { viewModel.requestBatchOperation(BatchOperationType.ALLOW_ALL) },
                    onQuickBlockAll = { viewModel.requestBatchOperation(BatchOperationType.BLOCK_ALL) },
                    onQuickVerifyAll = { viewModel.requestBatchOperation(BatchOperationType.VERIFY_ALL) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp)
                )

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 6.dp)
                ) {
                    TextField(
                        value = uiState.searchQuery,
                        onValueChange = { viewModel.updateSearchQuery(it) },
                        label = stringResource(R.string.search_placeholder),
                        singleLine = true,
                        useLabelAsPlaceholder = true,
                        backgroundColor = if (isDark) AmoledCardSurface else LightSecondarySurface,
                        cornerRadius = 18.dp,
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Outlined.Search,
                                contentDescription = null,
                                tint = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                                modifier = Modifier
                                    .padding(start = 14.dp, end = 4.dp)
                                    .size(20.dp)
                            )
                        },
                        trailingIcon = {
                            if (uiState.searchQuery.isNotEmpty()) {
                                IconButton(
                                    onClick = { viewModel.updateSearchQuery("") },
                                    modifier = Modifier
                                        .size(40.dp)
                                        .testTag("clear_search_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.Clear,
                                        contentDescription = "Clear search",
                                        tint = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("search_text_field")
                    )
                }

                FilterChipsRow(
                    selectedFilter = uiState.selectedFilter,
                    totalCount = uiState.totalCount,
                    userCount = uiState.userCount,
                    systemCount = uiState.systemCount,
                    blockedCount = uiState.blockedCount,
                    isDark = isDark,
                    onSelectFilter = { viewModel.selectFilter(it) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 4.dp)
                )

                if (uiState.isLoadingApps) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(14.dp)
                        ) {
                            InfiniteProgressIndicator()
                            Text(
                                text = "Loading installed apps…",
                                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                                fontSize = 14.sp
                            )
                        }
                    }
                } else if (filteredApps.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                            .padding(32.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Shield,
                                contentDescription = null,
                                tint = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                                modifier = Modifier.size(44.dp)
                            )
                            Text(
                                text = stringResource(R.string.empty_apps_message),
                                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Medium
                            )
                        }
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                            .testTag("apps_lazy_column"),
                        contentPadding = PaddingValues(
                            start = 16.dp,
                            end = 16.dp,
                            top = 6.dp,
                            bottom = 28.dp
                        ),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        items(
                            items = filteredApps,
                            key = { "${it.packageName}_${it.uid}" }
                        ) { app ->
                            AppPermissionCard(
                                app = app,
                                iconLoader = viewModel.iconLoader,
                                currentSort = uiState.selectedSort,
                                isRefreshingStates = uiState.isRefreshingStates,
                                isVerifyingAny = uiState.verifyingAppName != null,
                                isDark = isDark,
                                onToggle = { allowed ->
                                    viewModel.toggleAppClipboard(app, allowed)
                                },
                                onOpenModePicker = {
                                    viewModel.openModePicker(app)
                                },
                                onVerify = {
                                    viewModel.verifyAppPersistence(app)
                                }
                            )
                        }
                        item {
                            Spacer(
                                modifier = Modifier.windowInsetsPadding(WindowInsets.navigationBars)
                            )
                        }
                    }
                }
            }
        }
    }

    // Settings / Sort Options Dialog
    if (showSortDialog) {
        ClipGuardModalDialog(
            title = "Settings — Sort Apps",
            summary = "Selection is saved automatically across app restarts",
            isDark = isDark,
            onDismissRequest = { showSortDialog = false }
        ) {
            AppSortOption.entries.forEach { option ->
                val isSelected = option == uiState.selectedSort
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(
                            if (isSelected) HyperBlue.copy(alpha = 0.12f)
                            else if (isDark) AmoledElevatedSurface else LightSecondarySurface
                        )
                        .border(
                            width = 1.dp,
                            color = if (isSelected) HyperBlue else if (isDark) AmoledDivider else LightDivider,
                            shape = RoundedCornerShape(14.dp)
                        )
                        .clickable {
                            showSortDialog = false
                            viewModel.selectSort(option)
                        }
                        .padding(horizontal = 14.dp, vertical = 12.dp)
                        .testTag("sort_option_${option.name}"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        val titleSuffix = if (option == AppSortOption.RECENTLY_INSTALLED) " (Default)" else ""
                        Text(
                            text = "${option.displayName}$titleSuffix",
                            color = if (isSelected) HyperBlue else MiuixTheme.colorScheme.onSurface,
                            fontSize = 15.sp,
                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium
                        )
                        Text(
                            text = option.subtitle,
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                            fontSize = 12.sp
                        )
                    }
                    if (isSelected) {
                        Icon(
                            imageVector = Icons.Outlined.Check,
                            contentDescription = "Selected",
                            tint = HyperBlue,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }
            Spacer(modifier = Modifier.height(4.dp))
            TextButton(
                text = stringResource(R.string.dialog_cancel),
                onClick = { showSortDialog = false },
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("sort_cancel_button")
            )
        }
    }

    // Mode Picker & Per-App Verify Dialog
    val pickerApp = uiState.modePickerApp
    if (pickerApp != null) {
        ClipGuardModalDialog(
            title = pickerApp.appName,
            summary = "${pickerApp.packageName} • Current: ${pickerApp.permissionState.label} (${pickerApp.permissionState.modeString})",
            isDark = isDark,
            onDismissRequest = { viewModel.dismissModePicker() }
        ) {
            ClipboardPermissionState.entries.forEach { mode ->
                val isSelected = mode == pickerApp.permissionState
                val accent = permissionAccentColor(mode)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(
                            if (isSelected) accent.copy(alpha = 0.14f)
                            else if (isDark) AmoledElevatedSurface else LightSecondarySurface
                        )
                        .border(
                            width = 1.dp,
                            color = if (isSelected) accent else if (isDark) AmoledDivider else LightDivider,
                            shape = RoundedCornerShape(14.dp)
                        )
                        .clickable { viewModel.setAppClipboardMode(pickerApp, mode) }
                        .padding(horizontal = 14.dp, vertical = 11.dp)
                        .testTag("mode_option_${mode.modeString}"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "${mode.label} (${mode.modeString})",
                            color = if (isSelected) accent else MiuixTheme.colorScheme.onSurface,
                            fontSize = 14.sp,
                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium
                        )
                        Text(
                            text = mode.description,
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                            fontSize = 11.sp
                        )
                    }
                    if (isSelected) {
                        Icon(
                            imageVector = Icons.Outlined.Check,
                            contentDescription = "Current mode",
                            tint = accent,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(2.dp))

            MenuOptionRow(
                title = "Verify Persistence (MIUI Check)",
                subtitle = "Re-check after 2.5s and force-stop check, then return here",
                icon = Icons.Outlined.VerifiedUser,
                accentColor = HyperBlue,
                isDark = isDark,
                testTag = "mode_picker_verify_button",
                onClick = { viewModel.verifyAppPersistence(pickerApp) }
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                TextButton(
                    text = "App Info",
                    onClick = { openAppDetailsSettings(context, pickerApp.packageName) },
                    modifier = Modifier
                        .weight(1f)
                        .testTag("mode_picker_app_info_button")
                )
                TextButton(
                    text = stringResource(R.string.dialog_cancel),
                    onClick = { viewModel.dismissModePicker() },
                    modifier = Modifier
                        .weight(1f)
                        .testTag("mode_picker_cancel_button")
                )
            }
        }
    }

    // Top bar menu dialog
    if (showActionMenuDialog) {
        ClipGuardModalDialog(
            title = "Actions & Settings",
            summary = "${filteredApps.size} apps in current '${uiState.selectedFilter.labelResName}' filter",
            isDark = isDark,
            onDismissRequest = { showActionMenuDialog = false }
        ) {
            MenuOptionRow(
                title = stringResource(R.string.action_allow_all),
                subtitle = "Set to 'While using the app' (foreground) for ${filteredApps.size} apps",
                icon = Icons.Outlined.DoneAll,
                accentColor = HyperBlue,
                isDark = isDark,
                testTag = "menu_allow_all_item",
                onClick = {
                    showActionMenuDialog = false
                    viewModel.requestBatchOperation(BatchOperationType.ALLOW_ALL)
                }
            )
            MenuOptionRow(
                title = stringResource(R.string.action_block_all),
                subtitle = "Set to 'Deny' (ignore) for ${filteredApps.size} apps",
                icon = Icons.Outlined.ContentPasteOff,
                accentColor = StatusDanger,
                isDark = isDark,
                testTag = "menu_block_all_item",
                onClick = {
                    showActionMenuDialog = false
                    viewModel.requestBatchOperation(BatchOperationType.BLOCK_ALL)
                }
            )
            MenuOptionRow(
                title = stringResource(R.string.action_verify_all),
                subtitle = "Read real READ_CLIPBOARD state from device for ${filteredApps.size} apps",
                icon = Icons.Outlined.VerifiedUser,
                accentColor = StatusSuccess,
                isDark = isDark,
                testTag = "menu_verify_all_item",
                onClick = {
                    showActionMenuDialog = false
                    viewModel.requestBatchOperation(BatchOperationType.VERIFY_ALL)
                }
            )
            MenuOptionRow(
                title = "Sort & Settings",
                subtitle = "Current: ${uiState.selectedSort.displayName} (saved)",
                icon = Icons.Outlined.Settings,
                accentColor = MiuixTheme.colorScheme.onSurface,
                isDark = isDark,
                testTag = "menu_settings_sort_item",
                onClick = {
                    showActionMenuDialog = false
                    showSortDialog = true
                }
            )
            Spacer(modifier = Modifier.height(4.dp))
            TextButton(
                text = stringResource(R.string.dialog_cancel),
                onClick = { showActionMenuDialog = false },
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("menu_cancel_button")
            )
        }
    }

    // Batch Confirmation Dialog
    val confirmation: BatchConfirmation? = uiState.batchConfirmation
    if (confirmation != null) {
        ClipGuardModalDialog(
            title = when (confirmation.operation) {
                BatchOperationType.ALLOW_ALL -> stringResource(R.string.dialog_allow_all_title)
                BatchOperationType.BLOCK_ALL -> stringResource(R.string.dialog_block_all_title)
                BatchOperationType.VERIFY_ALL -> stringResource(R.string.dialog_verify_all_title)
            },
            summary = when (confirmation.operation) {
                BatchOperationType.ALLOW_ALL ->
                    "Set 'While using the app' (foreground) via --uid and verify read-back for ${confirmation.targetApps.size} apps?"
                BatchOperationType.BLOCK_ALL ->
                    "Set 'Deny' (ignore) via --uid and verify read-back for ${confirmation.targetApps.size} apps?"
                BatchOperationType.VERIFY_ALL ->
                    "Run 'cmd appops get' on ${confirmation.targetApps.size} apps to check real device state?"
            },
            isDark = isDark,
            onDismissRequest = { viewModel.dismissBatchConfirmation() }
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                TextButton(
                    text = stringResource(R.string.dialog_cancel),
                    onClick = { viewModel.dismissBatchConfirmation() },
                    modifier = Modifier
                        .weight(1f)
                        .testTag("batch_cancel_button")
                )
                TextButton(
                    text = stringResource(R.string.dialog_confirm),
                    onClick = { viewModel.executeConfirmedBatchOperation() },
                    colors = ButtonDefaults.textButtonColorsPrimary(),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("batch_confirm_button")
                )
            }
        }
    }

    // Batch Progress Dialog
    val progress: BatchProgressState? = uiState.batchProgress
    if (progress != null) {
        val fraction by animateFloatAsState(
            targetValue = if (progress.totalCount > 0) {
                (progress.processedCount.toFloat() / progress.totalCount.toFloat()).coerceIn(0f, 1f)
            } else {
                0f
            },
            label = "batch_progress_fraction"
        )
        ClipGuardModalDialog(
            title = if (progress.operation == BatchOperationType.VERIFY_ALL) {
                stringResource(R.string.batch_verify_progress_title)
            } else {
                stringResource(R.string.batch_progress_title)
            },
            summary = "${progress.processedCount} / ${progress.totalCount} • ${progress.currentPackage}",
            isDark = isDark,
            dismissable = false,
            onDismissRequest = {}
        ) {
            LinearProgressIndicator(
                progress = fraction,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 8.dp)
                    .testTag("batch_progress_indicator")
            )
        }
    }

    // Per-App Verify Progress Dialog
    if (uiState.verifyingAppName != null) {
        ClipGuardModalDialog(
            title = "Verifying ${uiState.verifyingAppName.orEmpty()}",
            summary = uiState.verifyProgressStep.orEmpty(),
            isDark = isDark,
            dismissable = false,
            onDismissRequest = {}
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 10.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically
            ) {
                InfiniteProgressIndicator()
            }
        }
    }

    // Per-App Verify Result Dialog
    val verifyReport: VerifyAppReport? = uiState.verifyReport
    if (verifyReport != null) {
        ClipGuardModalDialog(
            title = if (verifyReport.miuiResetDetected) {
                "MIUI Reset Detected"
            } else {
                "Verification Result"
            },
            summary = "${verifyReport.appName} (${verifyReport.packageName})",
            isDark = isDark,
            onDismissRequest = { viewModel.dismissVerifyReport() }
        ) {
            val statusColor = when {
                verifyReport.miuiResetDetected -> StatusDanger
                verifyReport.afterForceStopState == null -> StatusWarning
                else -> StatusSuccess
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(statusColor.copy(alpha = 0.12f))
                    .border(1.dp, statusColor.copy(alpha = 0.4f), RoundedCornerShape(12.dp))
                    .padding(10.dp)
            ) {
                Text(
                    text = verifyReport.summary,
                    color = MiuixTheme.colorScheme.onSurface,
                    fontSize = 13.sp,
                    lineHeight = 18.sp
                )
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(if (isDark) AmoledElevatedSurface else LightSecondarySurface)
                    .padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                TimelineStateRow("Initial", verifyReport.initialState)
                TimelineStateRow("After 2.5s", verifyReport.afterDelayState)
                TimelineStateRow("After Force-Stop & Reopen", verifyReport.afterForceStopState)
            }

            if (!verifyReport.suggestion.isNullOrBlank()) {
                Text(
                    text = verifyReport.suggestion,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    fontSize = 12.sp,
                    lineHeight = 17.sp
                )
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 160.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(if (isDark) AmoledElevatedSurface else LightSecondarySurface)
                    .verticalScroll(rememberScrollState())
                    .padding(8.dp)
            ) {
                Text(
                    text = verifyReport.diagnosticLog,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 10.sp,
                    lineHeight = 14.sp
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (verifyReport.miuiResetDetected) {
                    TextButton(
                        text = "Open App Info",
                        onClick = { openAppDetailsSettings(context, verifyReport.packageName) },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("verify_open_app_info_button")
                    )
                }
                TextButton(
                    text = stringResource(R.string.dialog_close),
                    onClick = { viewModel.dismissVerifyReport() },
                    colors = ButtonDefaults.textButtonColorsPrimary(),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("verify_close_button")
                )
            }
        }
    }

    // Verify All Summary Dialog
    val verifyAllSummary: VerifyAllSummary? = uiState.verifyAllSummary
    if (verifyAllSummary != null) {
        ClipGuardModalDialog(
            title = "Verify All Summary",
            summary = "Checked real READ_CLIPBOARD state for ${verifyAllSummary.totalChecked} apps",
            isDark = isDark,
            onDismissRequest = { viewModel.dismissVerifyAllSummary() }
        ) {
            SummaryStatRow("While using the app (foreground)", verifyAllSummary.foregroundCount, HyperBlue)
            SummaryStatRow("Always allow (allow)", verifyAllSummary.allowCount, StatusSuccess)
            SummaryStatRow("Decide for me (default)", verifyAllSummary.defaultCount, MiuixTheme.colorScheme.onSurfaceVariantSummary)
            SummaryStatRow("Deny (ignore)", verifyAllSummary.deniedCount, StatusDanger)
            if (verifyAllSummary.failedCount > 0) {
                SummaryStatRow("Read errors", verifyAllSummary.failedCount, StatusWarning)
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 120.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(if (isDark) AmoledElevatedSurface else LightSecondarySurface)
                        .verticalScroll(rememberScrollState())
                        .padding(8.dp)
                ) {
                    Text(
                        text = verifyAllSummary.errorDetails.joinToString("\n"),
                        color = StatusDanger,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 10.sp,
                        lineHeight = 14.sp
                    )
                }
            }
            Spacer(modifier = Modifier.height(4.dp))
            TextButton(
                text = stringResource(R.string.dialog_close),
                onClick = { viewModel.dismissVerifyAllSummary() },
                colors = ButtonDefaults.textButtonColorsPrimary(),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("verify_all_close_button")
            )
        }
    }

    // Command Diagnostic Details Dialog
    if (showErrorDetailsDialog && !uiState.errorDiagnosticDetails.isNullOrBlank()) {
        ClipGuardModalDialog(
            title = "Command Diagnostics",
            summary = uiState.errorBannerMessage.orEmpty(),
            isDark = isDark,
            onDismissRequest = { showErrorDetailsDialog = false }
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 240.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(if (isDark) AmoledElevatedSurface else LightSecondarySurface)
                    .verticalScroll(rememberScrollState())
                    .padding(10.dp)
            ) {
                Text(
                    text = uiState.errorDiagnosticDetails.orEmpty(),
                    color = MiuixTheme.colorScheme.onSurface,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp,
                    lineHeight = 15.sp
                )
            }
            TextButton(
                text = stringResource(R.string.dialog_close),
                onClick = { showErrorDetailsDialog = false },
                colors = ButtonDefaults.textButtonColorsPrimary(),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("error_details_close_button")
            )
        }
    }
}

@Composable
private fun ClipGuardModalDialog(
    title: String,
    summary: String,
    isDark: Boolean,
    dismissable: Boolean = true,
    onDismissRequest: () -> Unit,
    content: @Composable ColumnScope.() -> Unit
) {
    Dialog(
        onDismissRequest = { if (dismissable) onDismissRequest() },
        properties = DialogProperties(
            dismissOnBackPress = dismissable,
            dismissOnClickOutside = dismissable,
            usePlatformDefaultWidth = false
        )
    ) {
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .widthIn(max = 460.dp),
            color = if (isDark) AmoledCardSurface else LightCardSurface,
            cornerRadius = 24.dp
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .border(
                        width = 1.dp,
                        color = if (isDark) AmoledDivider else LightDivider,
                        shape = RoundedCornerShape(24.dp)
                    )
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (title.isNotBlank()) {
                    Text(
                        text = title,
                        color = MiuixTheme.colorScheme.onSurface,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
                if (summary.isNotBlank()) {
                    Text(
                        text = summary,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        fontSize = 13.sp,
                        lineHeight = 18.sp
                    )
                }
                content()
            }
        }
    }
}

private fun openAppDetailsSettings(context: android.content.Context, packageName: String) {
    runCatching {
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = Uri.fromParts("package", packageName, null)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }.onFailure {
        Toast.makeText(context, "Unable to open App Info for $packageName", Toast.LENGTH_SHORT).show()
    }
}

@Composable
private fun permissionAccentColor(state: ClipboardPermissionState): Color {
    return when (state) {
        ClipboardPermissionState.FOREGROUND -> HyperBlue
        ClipboardPermissionState.ALLOWED -> StatusSuccess
        ClipboardPermissionState.DEFAULT -> MiuixTheme.colorScheme.onSurfaceVariantSummary
        ClipboardPermissionState.DENIED -> StatusDanger
    }
}

@Composable
private fun TimelineStateRow(step: String, state: ClipboardPermissionState?) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = step,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            fontSize = 12.sp
        )
        Text(
            text = state?.let { "${it.label} (${it.modeString})" } ?: "Read Error",
            color = state?.let { permissionAccentColor(it) } ?: StatusWarning,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold
        )
    }
}

@Composable
private fun SummaryStatRow(label: String, count: Int, color: Color) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            color = MiuixTheme.colorScheme.onSurface,
            fontSize = 13.sp
        )
        Text(
            text = count.toString(),
            color = color,
            fontSize = 14.sp,
            fontWeight = FontWeight.Bold
        )
    }
}

@Composable
private fun ErrorDiagnosticBanner(
    message: String,
    hasDetails: Boolean,
    isDark: Boolean,
    onViewDetails: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .background(if (isDark) AmoledCardSurface else LightCardSurface)
            .border(
                width = 1.dp,
                color = StatusDanger.copy(alpha = 0.6f),
                shape = RoundedCornerShape(16.dp)
            )
            .padding(horizontal = 12.dp, vertical = 10.dp)
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Outlined.ErrorOutline,
                    contentDescription = null,
                    tint = StatusDanger,
                    modifier = Modifier.size(18.dp)
                )
                Text(
                    text = message,
                    color = MiuixTheme.colorScheme.onSurface,
                    fontSize = 12.sp,
                    lineHeight = 16.sp,
                    modifier = Modifier.weight(1f)
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (hasDetails) {
                    Text(
                        text = "Details",
                        color = HyperBlue,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier
                            .clickable(onClick = onViewDetails)
                            .padding(horizontal = 8.dp, vertical = 4.dp)
                            .testTag("error_banner_details_button")
                    )
                }
                Text(
                    text = "Dismiss",
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier
                        .clickable(onClick = onDismiss)
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                        .testTag("error_banner_dismiss_button")
                )
            }
        }
    }
}

@Composable
private fun ShizukuStatusBanner(
    status: ShizukuStatus,
    isDark: Boolean,
    onActionClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val spec = when (status) {
        ShizukuStatus.NotInstalled -> BannerSpec(
            title = stringResource(R.string.shizuku_not_installed_title),
            description = stringResource(R.string.shizuku_not_installed_desc),
            actionText = stringResource(R.string.shizuku_action_install),
            accent = StatusWarning,
            icon = Icons.Outlined.ErrorOutline
        )
        ShizukuStatus.NotRunning -> BannerSpec(
            title = stringResource(R.string.shizuku_not_running_title),
            description = stringResource(R.string.shizuku_not_running_desc),
            actionText = stringResource(R.string.shizuku_action_open),
            accent = StatusWarning,
            icon = Icons.Outlined.WarningAmber
        )
        ShizukuStatus.BinderDead -> BannerSpec(
            title = stringResource(R.string.shizuku_binder_dead_title),
            description = stringResource(R.string.shizuku_binder_dead_desc),
            actionText = stringResource(R.string.shizuku_action_open),
            accent = StatusDanger,
            icon = Icons.Outlined.ErrorOutline
        )
        ShizukuStatus.PermissionNotGranted -> BannerSpec(
            title = stringResource(R.string.shizuku_perm_needed_title),
            description = stringResource(R.string.shizuku_perm_needed_desc),
            actionText = stringResource(R.string.shizuku_action_grant),
            accent = HyperBlue,
            icon = Icons.Outlined.Security
        )
        ShizukuStatus.PermissionDenied -> BannerSpec(
            title = stringResource(R.string.shizuku_perm_denied_title),
            description = stringResource(R.string.shizuku_perm_denied_desc),
            actionText = stringResource(R.string.shizuku_action_retry),
            accent = StatusDanger,
            icon = Icons.Outlined.ErrorOutline
        )
        ShizukuStatus.Ready -> BannerSpec(
            title = stringResource(R.string.shizuku_ready_badge),
            description = "",
            actionText = "",
            accent = StatusSuccess,
            icon = Icons.Outlined.CheckCircle
        )
    }

    Box(
        modifier = modifier
            .clip(RoundedCornerShape(18.dp))
            .background(if (isDark) AmoledCardSurface else LightCardSurface)
            .border(
                width = 1.dp,
                color = spec.accent.copy(alpha = 0.5f),
                shape = RoundedCornerShape(18.dp)
            )
            .padding(14.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(spec.accent.copy(alpha = 0.15f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = spec.icon,
                    contentDescription = null,
                    tint = spec.accent,
                    modifier = Modifier.size(22.dp)
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = spec.title,
                    color = MiuixTheme.colorScheme.onSurface,
                    style = ClipGuardTypography.appTitle
                )
                if (spec.description.isNotBlank()) {
                    Text(
                        text = spec.description,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        style = ClipGuardTypography.packageMono,
                        lineHeight = 16.sp
                    )
                }
            }
            if (spec.actionText.isNotBlank()) {
                TextButton(
                    text = spec.actionText,
                    onClick = onActionClick,
                    colors = ButtonDefaults.textButtonColorsPrimary(),
                    modifier = Modifier.testTag("shizuku_banner_action_button")
                )
            }
        }
    }
}

private data class BannerSpec(
    val title: String,
    val description: String,
    val actionText: String,
    val accent: Color,
    val icon: androidx.compose.ui.graphics.vector.ImageVector
)

@Composable
private fun SummaryHeaderRow(
    shizukuStatus: ShizukuStatus,
    isRefreshingStates: Boolean,
    filteredCount: Int,
    selectedSort: AppSortOption,
    isDark: Boolean,
    onOpenSort: () -> Unit,
    onQuickAllowAll: () -> Unit,
    onQuickBlockAll: () -> Unit,
    onQuickVerifyAll: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .clickable(onClick = onOpenSort)
                    .padding(vertical = 2.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(
                            when (shizukuStatus) {
                                ShizukuStatus.Ready -> StatusSuccess
                                ShizukuStatus.BinderDead,
                                ShizukuStatus.PermissionDenied -> StatusDanger
                                else -> StatusWarning
                            }
                        )
                )
                Text(
                    text = "$filteredCount apps • ${selectedSort.displayName} ▾",
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium
                )
            }

            if (isRefreshingStates) {
                Text(
                    text = "Syncing states…",
                    color = HyperBlue,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium
                )
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            SmallActionPill(
                label = stringResource(R.string.action_allow_all),
                accentColor = HyperBlue,
                isDark = isDark,
                testTag = "quick_allow_all_pill",
                onClick = onQuickAllowAll
            )
            SmallActionPill(
                label = stringResource(R.string.action_block_all),
                accentColor = StatusDanger,
                isDark = isDark,
                testTag = "quick_block_all_pill",
                onClick = onQuickBlockAll
            )
            SmallActionPill(
                label = stringResource(R.string.action_verify_all),
                accentColor = StatusSuccess,
                isDark = isDark,
                testTag = "quick_verify_all_pill",
                onClick = onQuickVerifyAll
            )
        }
    }
}

@Composable
private fun SmallActionPill(
    label: String,
    accentColor: Color,
    isDark: Boolean,
    testTag: String,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .background(if (isDark) AmoledCardSurface else LightSecondarySurface)
            .border(
                width = 1.dp,
                color = if (isDark) AmoledDivider else LightDivider,
                shape = RoundedCornerShape(10.dp)
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp)
            .testTag(testTag)
    ) {
        Text(
            text = label,
            color = accentColor,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold
        )
    }
}

@Composable
private fun FilterChipsRow(
    selectedFilter: AppFilter,
    totalCount: Int,
    userCount: Int,
    systemCount: Int,
    blockedCount: Int,
    isDark: Boolean,
    onSelectFilter: (AppFilter) -> Unit,
    modifier: Modifier = Modifier
) {
    val scrollState = rememberScrollState()
    Row(
        modifier = modifier
            .horizontalScroll(scrollState)
            .padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        AppFilter.entries.forEach { filter ->
            val count = when (filter) {
                AppFilter.ALL -> totalCount
                AppFilter.USER -> userCount
                AppFilter.SYSTEM -> systemCount
                AppFilter.BLOCKED -> blockedCount
            }
            val selected = filter == selectedFilter
            val bgColor by animateColorAsState(
                targetValue = when {
                    selected -> HyperBlue
                    isDark -> AmoledCardSurface
                    else -> LightSecondarySurface
                },
                animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
                label = "chip_bg"
            )
            val textColor by animateColorAsState(
                targetValue = if (selected) {
                    Color.White
                } else {
                    MiuixTheme.colorScheme.onSurface
                },
                label = "chip_text"
            )

            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(14.dp))
                    .background(bgColor)
                    .border(
                        width = 1.dp,
                        color = when {
                            selected -> HyperBlue
                            isDark -> AmoledDivider
                            else -> LightDivider
                        },
                        shape = RoundedCornerShape(14.dp)
                    )
                    .clickable { onSelectFilter(filter) }
                    .padding(horizontal = 14.dp, vertical = 7.dp)
                    .testTag("filter_chip_${filter.name}")
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = filter.labelResName,
                        color = textColor,
                        fontSize = 13.sp,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                    )
                    Box(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(
                                if (selected) Color.White.copy(alpha = 0.25f)
                                else if (isDark) AmoledElevatedSurface else LightCardSurface
                            )
                            .padding(horizontal = 6.dp, vertical = 1.dp)
                    ) {
                        Text(
                            text = count.toString(),
                            color = if (selected) Color.White else MiuixTheme.colorScheme.onSurfaceVariantSummary,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun AppPermissionCard(
    app: AppItem,
    iconLoader: AppIconLoader,
    currentSort: AppSortOption,
    isRefreshingStates: Boolean,
    isVerifyingAny: Boolean,
    isDark: Boolean,
    onToggle: (Boolean) -> Unit,
    onOpenModePicker: () -> Unit,
    onVerify: () -> Unit,
    modifier: Modifier = Modifier
) {
    val iconBitmap by produceState<ImageBitmap?>(
        initialValue = iconLoader.getFromMemory(app.packageName, app.lastUpdateTime),
        key1 = app.packageName,
        key2 = app.lastUpdateTime
    ) {
        if (value == null) {
            value = iconLoader.loadIcon(app.packageName, app.lastUpdateTime)
        }
    }

    Card(
        modifier = modifier
            .fillMaxWidth()
            .clickable(onClick = onOpenModePicker)
            .testTag("app_card_${app.packageName}"),
        color = if (isDark) AmoledCardSurface else LightCardSurface,
        cornerRadius = 18.dp
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            val loadedIcon = iconBitmap ?: app.icon
            if (loadedIcon != null) {
                Image(
                    bitmap = loadedIcon,
                    contentDescription = app.appName,
                    modifier = Modifier
                        .size(46.dp)
                        .clip(RoundedCornerShape(13.dp))
                )
            } else {
                Box(
                    modifier = Modifier
                        .size(46.dp)
                        .clip(RoundedCornerShape(13.dp))
                        .background(
                            Brush.linearGradient(
                                colors = listOf(HyperBlue, Color(0xFF3B5BFF))
                            )
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = app.appName.take(1).uppercase(),
                        color = Color.White,
                        fontWeight = FontWeight.Bold,
                        fontSize = 18.sp
                    )
                }
            }

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = app.appName,
                        color = MiuixTheme.colorScheme.onSurface,
                        style = ClipGuardTypography.appTitle,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    if (app.isSystemApp) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(
                                    if (isDark) AmoledElevatedSurface else LightSecondarySurface
                                )
                                .padding(horizontal = 6.dp, vertical = 2.dp)
                        ) {
                            Text(
                                text = stringResource(R.string.system_badge),
                                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                                style = ClipGuardTypography.badgeText
                            )
                        }
                    }
                }

                Text(
                    text = app.packageName,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    style = ClipGuardTypography.packageMono,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.padding(top = 2.dp)
                ) {
                    val (stageColor, stageBg) = when (app.permissionState) {
                        ClipboardPermissionState.FOREGROUND -> Pair(HyperBlue, HyperBlue.copy(alpha = 0.12f))
                        ClipboardPermissionState.ALLOWED -> Pair(StatusSuccess, StatusSuccess.copy(alpha = 0.12f))
                        ClipboardPermissionState.DEFAULT -> Pair(
                            MiuixTheme.colorScheme.onSurfaceVariantSummary,
                            if (isDark) AmoledElevatedSurface else LightSecondarySurface
                        )
                        ClipboardPermissionState.DENIED -> Pair(StatusDanger, StatusDanger.copy(alpha = 0.12f))
                    }

                    val stageLabel = if (!app.isStateVerified && isRefreshingStates) {
                        "Checking…"
                    } else {
                        "${app.permissionState.label} ▾"
                    }

                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(stageBg)
                            .clickable(onClick = onOpenModePicker)
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                    ) {
                        Text(
                            text = stageLabel,
                            color = stageColor,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }

                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(
                                if (isDark) AmoledElevatedSurface else LightSecondarySurface
                            )
                            .border(
                                width = 1.dp,
                                color = if (isDark) AmoledDivider else LightDivider,
                                shape = RoundedCornerShape(6.dp)
                            )
                            .clickable(enabled = !isVerifyingAny, onClick = onVerify)
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                            .testTag("verify_app_${app.packageName}")
                    ) {
                        Text(
                            text = stringResource(R.string.action_verify),
                            color = HyperBlue,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }

                    val metricText = when (currentSort) {
                        AppSortOption.NAME -> null
                        AppSortOption.RECENTLY_UPDATED -> "Upd ${formatDate(app.lastUpdateTime)}"
                        AppSortOption.RECENTLY_INSTALLED -> "Inst ${formatDate(app.firstInstallTime)}"
                        AppSortOption.MOST_USED -> formatDuration(app.totalForegroundTimeMs)
                        AppSortOption.RECENTLY_USED -> formatRelativeTime(app.lastTimeUsedMs)
                    }

                    if (metricText != null) {
                        Text(
                            text = "• $metricText",
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                            fontSize = 10.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            Switch(
                checked = app.isClipboardAllowed,
                onCheckedChange = { newAllowed -> onToggle(newAllowed) },
                enabled = !app.isToggling,
                modifier = Modifier.testTag("app_switch_${app.packageName}")
            )
        }
    }
}

@Composable
private fun MenuOptionRow(
    title: String,
    subtitle: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    accentColor: Color,
    isDark: Boolean,
    testTag: String,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(if (isDark) AmoledElevatedSurface else LightSecondarySurface)
            .border(
                width = 1.dp,
                color = if (isDark) AmoledDivider else LightDivider,
                shape = RoundedCornerShape(16.dp)
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp)
            .testTag(testTag),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = accentColor,
            modifier = Modifier.size(22.dp)
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                color = MiuixTheme.colorScheme.onSurface,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                text = subtitle,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                fontSize = 12.sp
            )
        }
    }
}

private fun formatDate(timestamp: Long): String {
    if (timestamp <= 0L) return "Unknown"
    val sdf = SimpleDateFormat("MMM d, yyyy", Locale.getDefault())
    return sdf.format(Date(timestamp))
}

private fun formatDuration(millis: Long): String {
    if (millis <= 0L) return "0m"
    val minutes = millis / (1000 * 60)
    val hours = minutes / 60
    val remMin = minutes % 60
    return when {
        hours > 0 && remMin > 0 -> "${hours}h ${remMin}m"
        hours > 0 -> "${hours}h"
        minutes > 0 -> "${minutes}m"
        else -> "< 1m"
    }
}

private fun formatRelativeTime(millis: Long): String {
    if (millis <= 0L) return "Never"
    val now = System.currentTimeMillis()
    val diff = now - millis
    if (diff < 0L) return "Just now"
    return DateUtils.getRelativeTimeSpanString(
        millis,
        now,
        DateUtils.MINUTE_IN_MILLIS,
        DateUtils.FORMAT_ABBREV_RELATIVE
    ).toString()
}
