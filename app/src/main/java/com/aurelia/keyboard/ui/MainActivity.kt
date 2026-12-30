package com.aurelia.keyboard.ui

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.inputmethod.InputMethodManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material.icons.rounded.OpenWith
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Spellcheck
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.ViewAgenda
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.aurelia.keyboard.BuildConfig
import com.aurelia.keyboard.R
import com.aurelia.keyboard.data.AureliaPreferences
import com.aurelia.keyboard.data.ClipboardRetention
import com.aurelia.keyboard.data.HapticLevel
import com.aurelia.keyboard.ime.TactileFeedbackEngine
import com.aurelia.keyboard.theme.AureliaThemeSpec
import com.aurelia.keyboard.theme.AureliaThemes
import com.aurelia.keyboard.theme.ThemeCategory
import com.aurelia.keyboard.update.AppUpdateManager
import com.aurelia.keyboard.update.UpdateInfo
import com.aurelia.keyboard.update.UpdateNotificationHelper
import com.aurelia.keyboard.update.UpdateState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import java.io.File
import kotlin.math.roundToInt

private enum class SettingsScreen(val title: String) {
    APPEARANCE("Appearance & Themes"),
    TYPING("Typing & Accuracy"),
    CURSOR("Cursor & Key Popups"),
    SUGGESTIONS("Suggestions & Strip"),
    BOTTOM_ROW("Bottom Row Keys"),
    SOUND("Sound & Haptics"),
    CLIPBOARD("Clipboard & History"),
    UPDATES("Updates"),
    ABOUT("About")
}

class MainActivity : ComponentActivity() {
    private val pendingInstallApk = MutableStateFlow<Pair<UpdateInfo, File>?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        UpdateNotificationHelper.schedulePeriodicUpdateCheck(this)
        handleIncomingIntent(intent)
        val prefs = AureliaPreferences.getInstance(this)
        setContent {
            MaterialTheme {
                PatricksKeyboardStudio(prefs = prefs, pendingInstallApk = pendingInstallApk)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
    }

    private fun handleIncomingIntent(intent: Intent?) {
        val path = intent?.getStringExtra(UpdateNotificationHelper.EXTRA_INSTALL_APK_PATH) ?: return
        val file = File(path)
        if (!file.exists()) return
        val code = intent.getIntExtra(UpdateNotificationHelper.EXTRA_VERSION_CODE, 0)
        val name = intent.getStringExtra(UpdateNotificationHelper.EXTRA_VERSION_NAME) ?: ""
        val url = intent.getStringExtra(UpdateNotificationHelper.EXTRA_APK_URL) ?: ""
        pendingInstallApk.value = UpdateInfo(code, name, url, "") to file
    }
}

private fun Int.toComposeColor(): Color = Color(this)

private fun isKeyboardEnabled(context: Context): Boolean {
    val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager ?: return false
    return imm.enabledInputMethodList.any { it.packageName == context.packageName }
}

private fun isKeyboardSelected(context: Context): Boolean {
    val current = Settings.Secure.getString(context.contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD) ?: ""
    return current.startsWith(context.packageName)
}

@Composable
private fun PatricksKeyboardStudio(
    prefs: AureliaPreferences,
    pendingInstallApk: MutableStateFlow<Pair<UpdateInfo, File>?>
) {
    val context = LocalContext.current
    val uiMode = LocalConfiguration.current.uiMode
    val hostView = LocalView.current
    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    val coroutineScope = rememberCoroutineScope()
    val settings by prefs.settings.collectAsState()
    val activeTheme = remember(settings.themeId, uiMode) {
        AureliaThemes.resolve(settings.themeId, context)
    }
    val tactile = remember(context) { TactileFeedbackEngine(context) }

    var enabled by remember { mutableStateOf(isKeyboardEnabled(context)) }
    var selected by remember { mutableStateOf(isKeyboardSelected(context)) }
    var selectedCategory by remember { mutableStateOf(activeTheme.category) }
    var updateState by remember { mutableStateOf<UpdateState>(UpdateState.Idle) }
    var showUpdateDialog by remember { mutableStateOf(false) }
    var showWhatsNewDialog by remember { mutableStateOf(false) }
    var activeScreen by remember { mutableStateOf<SettingsScreen?>(null) }
    var clipboardItems by remember { mutableStateOf(prefs.getClipboardItems()) }
    val incomingInstall by pendingInstallApk.collectAsState()

    BackHandler(enabled = activeScreen != null) {
        activeScreen = null
    }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        val st = updateState
        if (granted && st is UpdateState.Available) {
            UpdateNotificationHelper.showPersistentUpdateNotification(context, st.info)
        }
    }

    fun startUpdateDownload(info: UpdateInfo) {
        coroutineScope.launch {
            updateState = UpdateState.Downloading(info, 0, 0L, -1L)
            val res = AppUpdateManager.downloadUpdate(context, info) { dl, tot, pct ->
                updateState = UpdateState.Downloading(info, pct, dl, tot)
            }
            res.fold(
                onSuccess = { file ->
                    if (AppUpdateManager.canInstallPackages(context)) {
                        updateState = UpdateState.ReadyToInstall(info, file)
                        AppUpdateManager.launchInstaller(context, file)
                    } else {
                        updateState = UpdateState.NeedsInstallPermission(info, file)
                        AppUpdateManager.openInstallPermissionSettings(context)
                    }
                },
                onFailure = { err ->
                    updateState = UpdateState.Error(err.localizedMessage ?: "Download failed")
                }
            )
        }
    }

    fun triggerUpdateCheck(showPopupIfAvailable: Boolean = true) {
        if (updateState is UpdateState.Checking || updateState is UpdateState.Downloading) return
        coroutineScope.launch {
            updateState = UpdateState.Checking
            val result = AppUpdateManager.checkForUpdate()
            updateState = result
            when (result) {
                is UpdateState.Available -> {
                    UpdateNotificationHelper.showPersistentUpdateNotification(context, result.info)
                    if (showPopupIfAvailable) showUpdateDialog = true
                }
                is UpdateState.UpToDate -> {
                    UpdateNotificationHelper.clearUpdateNotification(context)
                }
                else -> Unit
            }
        }
    }

    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            !UpdateNotificationHelper.hasNotificationPermission(context)
        ) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        updateState = UpdateState.Checking
        val result = AppUpdateManager.checkForUpdate()
        updateState = result
        when (result) {
            is UpdateState.Available -> {
                UpdateNotificationHelper.showPersistentUpdateNotification(context, result.info)
                showUpdateDialog = true
            }
            is UpdateState.UpToDate -> {
                UpdateNotificationHelper.clearUpdateNotification(context)
                if (prefs.getLastSeenVersionCode() < BuildConfig.VERSION_CODE) {
                    showWhatsNewDialog = true
                }
            }
            else -> {
                if (prefs.getLastSeenVersionCode() < BuildConfig.VERSION_CODE) {
                    showWhatsNewDialog = true
                }
            }
        }
    }

    // Handle tapping notification "Install" when unknown-apps permission is still needed
    LaunchedEffect(incomingInstall) {
        val pair = incomingInstall ?: return@LaunchedEffect
        val (info, file) = pair
        pendingInstallApk.value = null
        activeScreen = SettingsScreen.UPDATES
        if (AppUpdateManager.canInstallPackages(context)) {
            updateState = UpdateState.ReadyToInstall(info, file)
            AppUpdateManager.launchInstaller(context, file)
        } else {
            updateState = UpdateState.NeedsInstallPermission(info, file)
            AppUpdateManager.openInstallPermissionSettings(context)
        }
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                enabled = isKeyboardEnabled(context)
                selected = isKeyboardSelected(context)
                clipboardItems = prefs.getClipboardItems()
                val st = updateState
                if (st is UpdateState.NeedsInstallPermission && AppUpdateManager.canInstallPackages(context)) {
                    updateState = UpdateState.ReadyToInstall(st.info, st.apkFile)
                    AppUpdateManager.launchInstaller(context, st.apkFile)
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            tactile.release()
        }
    }

    val bgColor by animateColorAsState(activeTheme.studioBg.toComposeColor(), tween(260), label = "bg")
    val cardColor by animateColorAsState(activeTheme.studioCard.toComposeColor(), tween(260), label = "card")
    val cardBorder by animateColorAsState(activeTheme.studioCardBorder.toComposeColor(), tween(260), label = "border")
    val primaryText by animateColorAsState(activeTheme.stripTextPrimary.toComposeColor(), tween(260), label = "fg")
    val mutedText by animateColorAsState(activeTheme.studioMuted.toComposeColor(), tween(260), label = "muted")
    val accent by animateColorAsState(activeTheme.accentStart.toComposeColor(), tween(260), label = "accent")

    val homeScrollState = rememberScrollState()

    AnimatedContent(
        targetState = activeScreen,
        transitionSpec = {
            if (targetState != null) {
                (slideInHorizontally(tween(260)) { it } + fadeIn(tween(200))) togetherWith
                    (slideOutHorizontally(tween(260)) { -it / 4 } + fadeOut(tween(160)))
            } else {
                (slideInHorizontally(tween(260)) { -it / 4 } + fadeIn(tween(200))) togetherWith
                    (slideOutHorizontally(tween(260)) { it } + fadeOut(tween(160)))
            }
        },
        label = "settingsNav"
    ) { screen ->
        if (screen == null) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .background(bgColor)
                    .statusBarsPadding()
                    .navigationBarsPadding()
                    .imePadding()
                    .verticalScroll(homeScrollState)
                    .padding(bottom = 36.dp)
            ) {
        // Minimal Header (Title only — no subtitle, no green-dot pill)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 20.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Patrick's Keyboard",
                color = primaryText,
                fontSize = 22.sp,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = 0.2.sp
            )
        }

        // Onboarding Action Bar — visible ONLY when Patrick's Keyboard is NOT currently active/selected
        if (!selected) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 22.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(14.dp))
                        .background(if (!enabled) accent else cardColor)
                        .border(1.dp, if (enabled) cardBorder else Color.Transparent, RoundedCornerShape(14.dp))
                        .clickable {
                            context.startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS))
                        }
                        .padding(vertical = 12.dp, horizontal = 12.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = if (enabled) Icons.Rounded.Check else Icons.Rounded.Tune,
                            contentDescription = null,
                            tint = if (!enabled) activeTheme.accentText.toComposeColor() else accent,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = if (enabled) "1. Enabled" else "1. Enable",
                            color = if (!enabled) activeTheme.accentText.toComposeColor() else primaryText,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(14.dp))
                        .background(if (enabled) accent else cardColor)
                        .border(1.dp, if (enabled) Color.Transparent else cardBorder, RoundedCornerShape(14.dp))
                        .clickable {
                            val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
                            imm?.showInputMethodPicker()
                        }
                        .padding(vertical = 12.dp, horizontal = 12.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Rounded.Keyboard,
                            contentDescription = null,
                            tint = if (enabled) activeTheme.accentText.toComposeColor() else accent,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = "2. Select",
                            color = if (enabled) activeTheme.accentText.toComposeColor() else primaryText,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }
            }
        }

        SectionLabel("SETTINGS", mutedText)
        Spacer(Modifier.height(10.dp))

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            SettingsNavRow(
                icon = Icons.Rounded.Palette,
                title = "Appearance & Themes",
                subtitle = "${activeTheme.displayName} · ${AureliaThemes.ALL.size} finishes · Key geometry",
                cardColor = cardColor, cardBorder = cardBorder,
                primaryText = primaryText, mutedText = mutedText, accent = accent
            ) { activeScreen = SettingsScreen.APPEARANCE }

            val typingSummary = buildList {
                if (settings.autoCorrectOnSpace) add("Auto-Correct")
                if (settings.enableGlideTyping) add("Glide")
                if (settings.showNumberRow) add("Number Row")
            }.ifEmpty { listOf("Standard typing") }.joinToString(" · ")
            SettingsNavRow(
                icon = Icons.Rounded.Keyboard,
                title = "Typing & Accuracy",
                subtitle = typingSummary,
                cardColor = cardColor, cardBorder = cardBorder,
                primaryText = primaryText, mutedText = mutedText, accent = accent
            ) { activeScreen = SettingsScreen.TYPING }

            val cursorSummary = buildList {
                if (settings.showKeyPopup) add("Key popup")
                if (settings.popupMorphAnimation) add("Morph animation")
            }.ifEmpty { listOf("Off") }.joinToString(" · ")
            SettingsNavRow(
                icon = Icons.Rounded.OpenWith,
                title = "Cursor & Key Popups",
                subtitle = cursorSummary,
                cardColor = cardColor, cardBorder = cardBorder,
                primaryText = primaryText, mutedText = mutedText, accent = accent
            ) { activeScreen = SettingsScreen.CURSOR }

            SettingsNavRow(
                icon = Icons.Rounded.Spellcheck,
                title = "Suggestions & Strip",
                subtitle = if (settings.showSuggestionStrip) {
                    "Visible · ${settings.suggestionStripHeightDp.roundToInt()} dp height"
                } else "Strip hidden",
                cardColor = cardColor, cardBorder = cardBorder,
                primaryText = primaryText, mutedText = mutedText, accent = accent
            ) { activeScreen = SettingsScreen.SUGGESTIONS }

            val bottomSummary = buildList {
                if (settings.showCommaKey) add("Comma")
                if (settings.showEmojiKey) add("Emoji")
                if (settings.showPeriodKey) add("Full Stop")
            }.ifEmpty { listOf("Minimal space & enter") }.joinToString(" · ")
            SettingsNavRow(
                icon = Icons.Rounded.ViewAgenda,
                title = "Bottom Row Keys",
                subtitle = bottomSummary,
                cardColor = cardColor, cardBorder = cardBorder,
                primaryText = primaryText, mutedText = mutedText, accent = accent
            ) { activeScreen = SettingsScreen.BOTTOM_ROW }

            SettingsNavRow(
                icon = Icons.Rounded.GraphicEq,
                title = "Sound & Haptics",
                subtitle = "${if (settings.keySoundEnabled) "Key Sound ${(settings.keySoundVolume * 100).roundToInt()}%" else "Sound off"} · Haptic: ${settings.hapticLevel.label}",
                cardColor = cardColor, cardBorder = cardBorder,
                primaryText = primaryText, mutedText = mutedText, accent = accent
            ) { activeScreen = SettingsScreen.SOUND }

            val retOpt = ClipboardRetention.fromMinutes(settings.clipboardRetentionMinutes)
            SettingsNavRow(
                icon = Icons.Rounded.ContentPaste,
                title = "Clipboard & History",
                subtitle = if (settings.clipboardEnabled) "${clipboardItems.size} saved · Keep: ${retOpt.shortLabel}" else "Turned off",
                cardColor = cardColor, cardBorder = cardBorder,
                primaryText = primaryText, mutedText = mutedText, accent = accent
            ) {
                clipboardItems = prefs.getClipboardItems()
                activeScreen = SettingsScreen.CLIPBOARD
            }

            val hasUpdate = updateState is UpdateState.Available ||
                updateState is UpdateState.ReadyToInstall ||
                updateState is UpdateState.NeedsInstallPermission
            SettingsNavRow(
                icon = Icons.Rounded.SystemUpdate,
                title = "Updates",
                subtitle = when (val st = updateState) {
                    is UpdateState.Available -> "v${st.info.versionName} available — tap to update"
                    is UpdateState.ReadyToInstall -> "v${st.info.versionName} ready to install"
                    is UpdateState.Downloading -> "Downloading v${st.info.versionName}…"
                    is UpdateState.UpToDate -> "v${BuildConfig.VERSION_NAME} · Up to date"
                    else -> "v${BuildConfig.VERSION_NAME} · Tap to check for updates"
                },
                showBadge = hasUpdate,
                cardColor = cardColor, cardBorder = cardBorder,
                primaryText = primaryText, mutedText = mutedText, accent = accent
            ) {
                activeScreen = SettingsScreen.UPDATES
                triggerUpdateCheck(showPopupIfAvailable = false)
            }

            SettingsNavRow(
                icon = Icons.Rounded.Info,
                title = "About",
                subtitle = "v${BuildConfig.VERSION_NAME} · Features & Developer",
                cardColor = cardColor, cardBorder = cardBorder,
                primaryText = primaryText, mutedText = mutedText, accent = accent
            ) {
                activeScreen = SettingsScreen.ABOUT
            }
        }
            }
    } else {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(bgColor)
                .statusBarsPadding()
                .navigationBarsPadding()
                .imePadding()
        ) {
            // Sub-screen Top Navigation Bar with Back Button
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(cardColor)
                        .border(1.dp, cardBorder, CircleShape)
                        .clickable { activeScreen = null },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                        contentDescription = "Back",
                        tint = primaryText,
                        modifier = Modifier.size(20.dp)
                    )
                }
                Spacer(Modifier.width(14.dp))
                Text(
                    text = screen.title,
                    color = primaryText,
                    fontSize = 19.sp,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = 0.1.sp
                )
            }

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp)
                    .padding(top = 6.dp, bottom = 36.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                when (screen) {
                    SettingsScreen.APPEARANCE -> {
                        Text("THEMES · ${AureliaThemes.ALL.size} FINISHES", color = mutedText, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 1.3.sp)
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(ThemeCategory.entries, key = { it.id }) { cat ->
                                val isCat = selectedCategory == cat
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(20.dp))
                                        .background(if (isCat) accent else cardColor)
                                        .border(1.dp, if (isCat) Color.Transparent else cardBorder, RoundedCornerShape(20.dp))
                                        .clickable { selectedCategory = cat }
                                        .padding(horizontal = 13.dp, vertical = 7.dp)
                                ) {
                                    Text(
                                        text = cat.label,
                                        color = if (isCat) activeTheme.accentText.toComposeColor() else mutedText,
                                        fontSize = 12.sp,
                                        fontWeight = if (isCat) FontWeight.SemiBold else FontWeight.Medium
                                    )
                                }
                            }
                        }
                        val categoryThemes = remember(selectedCategory, uiMode) {
                            AureliaThemes.byCategory(selectedCategory).map { spec ->
                                if (spec.isDynamicAdaptive) AureliaThemes.resolve(spec.id, context) else spec
                            }
                        }
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            items(categoryThemes, key = { it.id }) { spec ->
                                ThemeFinishCard(
                                    spec = spec,
                                    isSelected = spec.id == settings.themeId,
                                    onClick = { prefs.update { it.copy(themeId = spec.id) } }
                                )
                            }
                        }
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(18.dp))
                                .background(cardColor)
                                .border(1.dp, cardBorder, RoundedCornerShape(18.dp))
                                .padding(horizontal = 16.dp, vertical = 14.dp)
                        ) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text("Key Height", color = primaryText, fontSize = 13.5.sp, fontWeight = FontWeight.Medium)
                                Text("${(settings.keyHeightScale * 100).roundToInt()}%", color = accent, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                            }
                            OpticalGlassDialSlider(
                                value = settings.keyHeightScale,
                                valueRange = 0.65f..1.15f,
                                isLight = activeTheme.isLight,
                                displayScale = 100f,
                                tickUnitStep = 2f,
                                tapDeltaUnits = 2,
                                dpPerUnit = 5.0.dp,
                                detentEvery = 2,
                                height = 72.dp,
                                onValueChange = { v -> prefs.update { it.copy(keyHeightScale = v) } },
                                modifier = Modifier.padding(top = 8.dp, bottom = 14.dp)
                            )
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text("Corner Softness", color = primaryText, fontSize = 13.5.sp, fontWeight = FontWeight.Medium)
                                Text("${settings.cornerRadiusDp.roundToInt()} dp", color = accent, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                            }
                            OpticalGlassDialSlider(
                                value = settings.cornerRadiusDp,
                                valueRange = 0.0f..22.0f,
                                isLight = activeTheme.isLight,
                                displayScale = 1f,
                                tickUnitStep = 1f,
                                tapDeltaUnits = 1,
                                dpPerUnit = 10.5.dp,
                                detentEvery = 1,
                                height = 72.dp,
                                onValueChange = { v -> prefs.update { it.copy(cornerRadiusDp = v) } },
                                modifier = Modifier.padding(top = 8.dp, bottom = 14.dp)
                            )
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text("Bottom Lift (Extra)", color = primaryText, fontSize = 13.5.sp, fontWeight = FontWeight.Medium)
                                Text(
                                    text = if (settings.bottomOffsetDp < 1f) "Auto" else "+${settings.bottomOffsetDp.roundToInt()} dp",
                                    color = accent,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                            OpticalGlassDialSlider(
                                value = settings.bottomOffsetDp,
                                valueRange = 0f..36f,
                                isLight = activeTheme.isLight,
                                displayScale = 1f,
                                tickUnitStep = 1f,
                                tapDeltaUnits = 2,
                                dpPerUnit = 7.5.dp,
                                detentEvery = 1,
                                height = 72.dp,
                                onValueChange = { v -> prefs.update { it.copy(bottomOffsetDp = v) } },
                                modifier = Modifier.padding(top = 8.dp, bottom = 2.dp)
                            )
                        }
                    }

                    SettingsScreen.TYPING -> {
                        SubScreenCard(cardColor, cardBorder) {
                            ToggleRow("Auto-Correct on Space", "Fix typos automatically (Backspace undoes)", settings.autoCorrectOnSpace, primaryText, mutedText, accent) {
                                prefs.update { s -> s.copy(autoCorrectOnSpace = it) }
                            }
                            RowDivider(cardBorder)
                            ToggleRow("Glide Typing", "Single-finger swipe across letters", settings.enableGlideTyping, primaryText, mutedText, accent) {
                                prefs.update { s -> s.copy(enableGlideTyping = it) }
                            }
                            RowDivider(cardBorder)
                            ToggleRow("Dedicated Number Row", "Permanent 1–0 row above QWERTY", settings.showNumberRow, primaryText, mutedText, accent) {
                                prefs.update { s -> s.copy(showNumberRow = it) }
                            }
                            RowDivider(cardBorder)
                            ToggleRow("Auto-Capitalize", "Capitalize start of sentences & new lines", settings.autoCapitalize, primaryText, mutedText, accent) {
                                prefs.update { s -> s.copy(autoCapitalize = it) }
                            }
                            RowDivider(cardBorder)
                            ToggleRow("Double-Space Period", "Insert period on double-tap space", settings.doubleSpacePeriod, primaryText, mutedText, accent) {
                                prefs.update { s -> s.copy(doubleSpacePeriod = it) }
                            }
                        }
                    }

                    SettingsScreen.CURSOR -> {
                        SubScreenCard(cardColor, cardBorder) {
                            ToggleRow("Key Press Popup", "Floating unclipped bubble while holding keys", settings.showKeyPopup, primaryText, mutedText, accent) {
                                prefs.update { s -> s.copy(showKeyPopup = it) }
                            }
                            RowDivider(cardBorder)
                            ToggleRow("Popup Morph Animation", "Crisp instant-snap pop animation on key press", settings.popupMorphAnimation, primaryText, mutedText, accent) {
                                prefs.update { s -> s.copy(popupMorphAnimation = it) }
                            }
                        }
                    }

                    SettingsScreen.SUGGESTIONS -> {
                        SubScreenCard(cardColor, cardBorder) {
                            ToggleRow("Show Suggestion Strip", "Display top prediction bar above keys", settings.showSuggestionStrip, primaryText, mutedText, accent) {
                                prefs.update { s -> s.copy(showSuggestionStrip = it) }
                            }
                            Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                    Text(
                                        text = "Suggestion Strip Height",
                                        color = if (settings.showSuggestionStrip) primaryText else mutedText,
                                        fontSize = 13.5.sp,
                                        fontWeight = FontWeight.Medium
                                    )
                                    Text(
                                        text = if (settings.showSuggestionStrip) "${settings.suggestionStripHeightDp.roundToInt()} dp" else "Hidden",
                                        color = if (settings.showSuggestionStrip) accent else mutedText,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                                OpticalGlassDialSlider(
                                    value = settings.suggestionStripHeightDp,
                                    valueRange = 22f..56f,
                                    enabled = settings.showSuggestionStrip,
                                    isLight = activeTheme.isLight,
                                    displayScale = 1f,
                                    tickUnitStep = 1f,
                                    tapDeltaUnits = 2,
                                    dpPerUnit = 7.5.dp,
                                    detentEvery = 1,
                                    height = 72.dp,
                                    onValueChange = { v -> prefs.update { it.copy(suggestionStripHeightDp = v) } },
                                    modifier = Modifier.padding(top = 8.dp, bottom = 2.dp)
                                )
                            }
                        }
                    }

                    SettingsScreen.BOTTOM_ROW -> {
                        SubScreenCard(cardColor, cardBorder) {
                            ToggleRow("Show Comma (,)", "Display comma key left of spacebar", settings.showCommaKey, primaryText, mutedText, accent) {
                                prefs.update { s -> s.copy(showCommaKey = it) }
                            }
                            RowDivider(cardBorder)
                            ToggleRow("Show Emoji Button", "Tap for Emoji · Long-press for Clipboard", settings.showEmojiKey, primaryText, mutedText, accent) {
                                prefs.update { s -> s.copy(showEmojiKey = it) }
                            }
                            RowDivider(cardBorder)
                            ToggleRow("Show Full Stop (.)", "Display period key right of spacebar", settings.showPeriodKey, primaryText, mutedText, accent) {
                                prefs.update { s -> s.copy(showPeriodKey = it) }
                            }
                            RowDivider(cardBorder)
                            ToggleRow("Reveal Hidden Keys on Shift", "Temporarily show hidden keys when Shift is pressed", settings.revealHiddenOnShift, primaryText, mutedText, accent) {
                                prefs.update { s -> s.copy(revealHiddenOnShift = it) }
                            }
                        }
                    }

                    SettingsScreen.SOUND -> {
                        SubScreenCard(cardColor, cardBorder) {
                            ToggleRow(
                                title = "Key Sound",
                                subtitle = "Crisp tactile sounds (standard, space, delete, return)",
                                checked = settings.keySoundEnabled,
                                primaryColor = primaryText,
                                mutedColor = mutedText,
                                accent = accent
                            ) { enabledSound ->
                                prefs.update { it.copy(keySoundEnabled = enabledSound) }
                                if (enabledSound) {
                                    tactile.perform(hostView, TactileFeedbackEngine.EventKind.KEY, settings.hapticLevel, true, settings.keySoundVolume)
                                }
                            }
                            RowDivider(cardBorder)
                            Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                    Text(
                                        text = "Key Sound Volume",
                                        color = if (settings.keySoundEnabled) primaryText else mutedText,
                                        fontSize = 13.5.sp,
                                        fontWeight = FontWeight.Medium
                                    )
                                    Text(
                                        text = if (settings.keySoundEnabled) "${(settings.keySoundVolume * 100).roundToInt()}%" else "Muted",
                                        color = if (settings.keySoundEnabled) accent else mutedText,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                                OpticalGlassDialSlider(
                                    value = settings.keySoundVolume,
                                    valueRange = 0.05f..1.0f,
                                    enabled = settings.keySoundEnabled,
                                    isLight = activeTheme.isLight,
                                    onValueChange = { v -> prefs.update { it.copy(keySoundVolume = v) } },
                                    onStepPreview = { v ->
                                        if (settings.keySoundEnabled) {
                                            tactile.perform(hostView, TactileFeedbackEngine.EventKind.KEY, HapticLevel.OFF, true, v)
                                        }
                                    },
                                    onValueChangeFinished = {
                                        if (settings.keySoundEnabled) {
                                            tactile.perform(hostView, TactileFeedbackEngine.EventKind.KEY, HapticLevel.OFF, true, settings.keySoundVolume)
                                        }
                                    },
                                    modifier = Modifier.padding(top = 8.dp, bottom = 4.dp)
                                )
                            }
                            RowDivider(cardBorder)
                            Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
                                Text("Haptic Feedback", color = primaryText, fontSize = 13.5.sp, fontWeight = FontWeight.Medium)
                                Spacer(Modifier.height(10.dp))
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    HapticLevel.entries.forEach { level ->
                                        val active = settings.hapticLevel == level
                                        Box(
                                            modifier = Modifier
                                                .weight(1f)
                                                .clip(RoundedCornerShape(12.dp))
                                                .background(if (active) accent.copy(alpha = 0.18f) else bgColor)
                                                .border(1.dp, if (active) accent else cardBorder, RoundedCornerShape(12.dp))
                                                .clickable {
                                                    prefs.update { it.copy(hapticLevel = level) }
                                                    tactile.perform(hostView, TactileFeedbackEngine.EventKind.KEY, level, false)
                                                }
                                                .padding(vertical = 10.dp),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Text(
                                                text = level.label,
                                                color = if (active) primaryText else mutedText,
                                                fontSize = 11.5.sp,
                                                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                                                maxLines = 1
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    SettingsScreen.CLIPBOARD -> {
                        val retOpt = ClipboardRetention.fromMinutes(settings.clipboardRetentionMinutes)
                        SubScreenCard(cardColor, cardBorder) {
                            ToggleRow(
                                title = "Enable Inbuilt Clipboard",
                                subtitle = "Long-press Emoji or open Clips tab to paste saved text",
                                checked = settings.clipboardEnabled,
                                primaryColor = primaryText,
                                mutedColor = mutedText,
                                accent = accent
                            ) { enabledClip ->
                                prefs.update { s -> s.copy(clipboardEnabled = enabledClip) }
                            }
                            RowDivider(cardBorder)
                            Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                    Text(
                                        text = "Auto-Delete Unpinned Clips",
                                        color = if (settings.clipboardEnabled) primaryText else mutedText,
                                        fontSize = 13.5.sp,
                                        fontWeight = FontWeight.Medium
                                    )
                                    Text(
                                        text = retOpt.label,
                                        color = if (settings.clipboardEnabled) accent else mutedText,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                                Spacer(Modifier.height(10.dp))
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    ClipboardRetention.entries.forEach { opt ->
                                        val selectedOpt = settings.clipboardRetentionMinutes == opt.minutes
                                        Box(
                                            modifier = Modifier
                                                .weight(1f)
                                                .clip(RoundedCornerShape(10.dp))
                                                .background(if (selectedOpt) accent.copy(alpha = 0.18f) else bgColor)
                                                .border(1.dp, if (selectedOpt) accent else cardBorder, RoundedCornerShape(10.dp))
                                                .clickable(enabled = settings.clipboardEnabled) {
                                                    prefs.update { it.copy(clipboardRetentionMinutes = opt.minutes) }
                                                    clipboardItems = prefs.getClipboardItems()
                                                }
                                                .padding(vertical = 8.dp),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Text(
                                                text = opt.shortLabel,
                                                color = if (!settings.clipboardEnabled) mutedText.copy(alpha = 0.5f) else if (selectedOpt) primaryText else mutedText,
                                                fontSize = 10.5.sp,
                                                fontWeight = if (selectedOpt) FontWeight.SemiBold else FontWeight.Normal,
                                                maxLines = 1
                                            )
                                        }
                                    }
                                }
                            }
                            RowDivider(cardBorder)
                            Column(
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text("Saved Clips (${clipboardItems.size})", color = primaryText, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                                    if (clipboardItems.any { !it.pinned }) {
                                        Text(
                                            text = "Clear Unpinned",
                                            color = accent,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(8.dp))
                                                .clickable {
                                                    prefs.clearClipboard(keepPinned = true)
                                                    clipboardItems = prefs.getClipboardItems()
                                                }
                                                .padding(horizontal = 6.dp, vertical = 2.dp)
                                        )
                                    }
                                }
                                if (clipboardItems.isEmpty()) {
                                    Text(
                                        text = "No saved clips yet. Copy any text on your phone and it will appear here and in the keyboard Clips tab.",
                                        color = mutedText,
                                        fontSize = 11.5.sp,
                                        lineHeight = 16.sp
                                    )
                                } else {
                                    clipboardItems.forEach { clip ->
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clip(RoundedCornerShape(10.dp))
                                                .background(bgColor)
                                                .border(1.dp, cardBorder, RoundedCornerShape(10.dp))
                                                .padding(horizontal = 11.dp, vertical = 8.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(
                                                text = clip.text,
                                                color = primaryText,
                                                fontSize = 12.sp,
                                                maxLines = 2,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.weight(1f).padding(end = 6.dp)
                                            )
                                            Box(
                                                modifier = Modifier
                                                    .size(30.dp)
                                                    .clip(CircleShape)
                                                    .clickable {
                                                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                                        cm?.setPrimaryClip(ClipData.newPlainText("clip", clip.text))
                                                        tactile.perform(hostView, TactileFeedbackEngine.EventKind.TICK, settings.hapticLevel, settings.keySoundEnabled, settings.keySoundVolume)
                                                    },
                                                contentAlignment = Alignment.Center
                                            ) {
                                                Icon(
                                                    painter = painterResource(id = R.drawable.ic_copy),
                                                    contentDescription = "Copy",
                                                    tint = accent,
                                                    modifier = Modifier.size(16.dp)
                                                )
                                            }
                                            Text(
                                                text = if (clip.pinned) "★" else "☆",
                                                color = if (clip.pinned) accent else mutedText,
                                                fontSize = 15.sp,
                                                modifier = Modifier
                                                    .clickable {
                                                        prefs.togglePinClip(clip.text)
                                                        clipboardItems = prefs.getClipboardItems()
                                                    }
                                                    .padding(horizontal = 5.dp, vertical = 2.dp)
                                            )
                                            Text(
                                                text = "×",
                                                color = mutedText,
                                                fontSize = 16.sp,
                                                modifier = Modifier
                                                    .clickable {
                                                        prefs.deleteClipboardClip(clip.text)
                                                        clipboardItems = prefs.getClipboardItems()
                                                    }
                                                    .padding(horizontal = 4.dp, vertical = 2.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    SettingsScreen.UPDATES -> {
                        // Status & Actions card
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(18.dp))
                                .background(cardColor)
                                .border(1.dp, cardBorder, RoundedCornerShape(18.dp))
                                .padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
                                    Text(
                                        text = "Patrick's Keyboard v${BuildConfig.VERSION_NAME}",
                                        color = primaryText,
                                        fontSize = 15.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    Spacer(Modifier.height(2.dp))
                                    Text(
                                        text = when (val st = updateState) {
                                            UpdateState.Idle -> "Ready to check for updates"
                                            UpdateState.Checking -> "Checking for updates…"
                                            UpdateState.UpToDate -> "You're on the latest version"
                                            is UpdateState.Available -> "Update v${st.info.versionName} available"
                                            is UpdateState.Downloading -> if (st.progress >= 0) {
                                                val dlMb = String.format("%.2f", st.downloadedBytes / (1024f * 1024f))
                                                val totMb = String.format("%.2f", st.totalBytes / (1024f * 1024f))
                                                "Downloading v${st.info.versionName} · ${st.progress}% ($dlMb / $totMb MB)"
                                            } else "Downloading v${st.info.versionName}…"
                                            is UpdateState.ReadyToInstall -> "v${st.info.versionName} downloaded — ready to install"
                                            is UpdateState.NeedsInstallPermission -> "Allow unknown apps permission to install v${st.info.versionName}"
                                            is UpdateState.Error -> st.message
                                        },
                                        color = when (updateState) {
                                            is UpdateState.Available, is UpdateState.ReadyToInstall -> accent
                                            is UpdateState.Error -> Color(0xFFEF4444)
                                            else -> mutedText
                                        },
                                        fontSize = 12.sp
                                    )
                                }
                                when (val st = updateState) {
                                    UpdateState.Idle, UpdateState.UpToDate, is UpdateState.Error -> {
                                        Box(
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(12.dp))
                                                .background(accent.copy(alpha = 0.14f))
                                                .border(1.dp, accent.copy(alpha = 0.4f), RoundedCornerShape(12.dp))
                                                .clickable { triggerUpdateCheck(showPopupIfAvailable = false) }
                                                .padding(horizontal = 14.dp, vertical = 8.dp)
                                        ) {
                                            Text("Check", color = accent, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
                                        }
                                    }
                                    is UpdateState.Available -> {
                                        Box(
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(12.dp))
                                                .background(accent)
                                                .clickable { startUpdateDownload(st.info) }
                                                .padding(horizontal = 14.dp, vertical = 8.dp)
                                        ) {
                                            Text("Update", color = activeTheme.accentText.toComposeColor(), fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
                                        }
                                    }
                                    is UpdateState.ReadyToInstall -> {
                                        Box(
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(12.dp))
                                                .background(accent)
                                                .clickable { AppUpdateManager.launchInstaller(context, st.apkFile) }
                                                .padding(horizontal = 14.dp, vertical = 8.dp)
                                        ) {
                                            Text("Install", color = activeTheme.accentText.toComposeColor(), fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
                                        }
                                    }
                                    is UpdateState.NeedsInstallPermission -> {
                                        Box(
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(12.dp))
                                                .background(accent)
                                                .clickable { AppUpdateManager.openInstallPermissionSettings(context) }
                                                .padding(horizontal = 14.dp, vertical = 8.dp)
                                        ) {
                                            Text("Allow", color = activeTheme.accentText.toComposeColor(), fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
                                        }
                                    }
                                    else -> Unit
                                }
                            }
                            if (updateState is UpdateState.Downloading) {
                                val dl = updateState as UpdateState.Downloading
                                if (dl.progress >= 0) {
                                    LinearProgressIndicator(
                                        progress = { dl.progress / 100f },
                                        modifier = Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(4.dp)),
                                        color = accent,
                                        trackColor = cardBorder
                                    )
                                } else {
                                    LinearProgressIndicator(
                                        modifier = Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(4.dp)),
                                        color = accent,
                                        trackColor = cardBorder
                                    )
                                }
                            }
                        }

                        // Strictly CURRENT version What's New only inside Updates screen
                        val curNote = AppUpdateManager.currentVersionNote()
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(18.dp))
                                .background(cardColor)
                                .border(1.dp, cardBorder, RoundedCornerShape(18.dp))
                                .padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = "WHAT'S NEW IN v${BuildConfig.VERSION_NAME}",
                                color = mutedText,
                                fontSize = 10.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                letterSpacing = 1.2.sp
                            )
                            Text(
                                text = curNote.title,
                                color = primaryText,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = curNote.highlights.joinToString("\n") { "• $it" },
                                color = primaryText,
                                fontSize = 12.5.sp,
                                lineHeight = 18.sp
                            )
                        }
                    }

                    SettingsScreen.ABOUT -> {
                        // App Identity Card
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(18.dp))
                                .background(cardColor)
                                .border(1.dp, cardBorder, RoundedCornerShape(18.dp))
                                .padding(18.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(
                                text = "Patrick's Keyboard",
                                color = primaryText,
                                fontSize = 18.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = "Version ${BuildConfig.VERSION_NAME} (Build ${BuildConfig.VERSION_CODE})",
                                color = accent,
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.Medium
                            )
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = "A fast, private, flat-minimal Android keyboard engineered for effortless typing, smooth motion, and ultra-low battery consumption.",
                                color = mutedText,
                                fontSize = 12.5.sp,
                                lineHeight = 18.sp
                            )
                        }

                        // Developer Credit Card
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(18.dp))
                                .background(cardColor)
                                .border(1.dp, cardBorder, RoundedCornerShape(18.dp))
                                .padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(
                                text = "DEVELOPER",
                                color = mutedText,
                                fontSize = 10.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                letterSpacing = 1.2.sp
                            )
                            Text(
                                text = "Abhishek Patrick",
                                color = primaryText,
                                fontSize = 16.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }

                        // Privacy First Card
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(18.dp))
                                .background(cardColor)
                                .border(1.dp, accent.copy(alpha = 0.38f), RoundedCornerShape(18.dp))
                                .padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = "PRIVACY FIRST",
                                color = accent,
                                fontSize = 10.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                letterSpacing = 1.2.sp
                            )
                            Text(
                                text = "Your typing stays 100% on your device",
                                color = primaryText,
                                fontSize = 14.5.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = listOf(
                                    "100% offline typing, predictions, autocorrect & glide decoding — nothing you type ever leaves your phone",
                                    "Zero ads, zero analytics, zero tracking & zero third-party data sharing",
                                    "Clipboard history is stored locally with automatic expiry (15m–7d or Never)",
                                    "Cloud backup is disabled (allowBackup=false) to keep personal words & clips private"
                                ).joinToString("\n") { "• $it" },
                                color = mutedText,
                                fontSize = 12.sp,
                                lineHeight = 17.5.sp
                            )
                        }

                        // Complete Features Card
                        val appFeatures = listOf(
                            "Adaptive & Curated Themes" to "Dynamic Light/Dark System Adaptive theme plus multiple curated finishes with Key Height, Corner Softness & Bottom Lift optical dial sliders.",
                            "Fast-Typing Engine" to "Multi-touch FIFO tap ordering, nearest-edge hit bias, chorded Shift+Key support, auto-capitalize & double-space period.",
                            "Accurate Glide Typing" to "Full untruncated swipe path capture with monotonic waypoint order and direction-cosine scoring.",
                            "Smart Predictions & Typo Recovery" to "Multi-layer offline English & Hinglish engine (935K+ lexicon, bigrams, trigrams, phonetic & consonant-skeleton typo recovery, on-device learning & Backspace undo auto-correct).",
                            "Clean Suggestion Strip" to "Smart starter suggestions on empty fields, live predictions while typing, adjustable height (22–56 dp) & hide/unhide control.",
                            "One-Tap Clipboard & History" to "Freshly copied clip chip in the strip for instant paste, built-in Clips drawer with copy icon, pin, delete & auto-delete timer (15m–7d / Never).",
                            "Smart Number Pad & Email Mode" to "Automatic dialer-style Number, Phone & Decimal keypad in numeric fields and @ / @gmail.com / .com domain suggestions in email fields.",
                            "2D Cursor Trackpad" to "Hold & slide the spacebar with a clean morphing 'Move cursor' overlay for smooth Up, Down, Left & Right cursor control.",
                            "Instant Floating Key Popups" to "Unclipped overlay popups across every row that stay visible until release, with optional morph animation.",
                            "Key Sound & Haptics" to "Crisp tactile sounds (standard, space, delete, return) with volume dial (5–100%) and Off / Light / Crisp / Strong haptic presets.",
                            "Customizable Bottom Row" to "Independent toggles for Comma, Emoji & Full Stop keys with optional reveal on Shift, plus Emoji & Clips drawer.",
                            "Luxury Glide Motion & Rounded Edges" to "Quintic-out keyboard open/close animation with staggered micro-lift, smooth Enter newline behavior in chats & transparent rounded top corners.",
                            "Built-In OTA Updater" to "Background checks, in-notification Update → Download → Install flow, immutable version-tagged downloads, strict APK version verification & What's New page.",
                            "Battery & Privacy Friendly" to "100% offline typing engine, RAM-cached learning & clipboard, battery-aware update checks, and app cloud backup disabled (allowBackup=false)."
                        )

                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(18.dp))
                                .background(cardColor)
                                .border(1.dp, cardBorder, RoundedCornerShape(18.dp))
                                .padding(vertical = 12.dp)
                        ) {
                            Text(
                                text = "FEATURES",
                                color = mutedText,
                                fontSize = 10.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                letterSpacing = 1.2.sp,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
                            )
                            appFeatures.forEachIndexed { idx, (title, desc) ->
                                if (idx > 0) {
                                    RowDivider(cardBorder)
                                }
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 16.dp, vertical = 10.dp),
                                    verticalArrangement = Arrangement.spacedBy(2.dp)
                                ) {
                                    Text(
                                        text = title,
                                        color = primaryText,
                                        fontSize = 13.5.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    Text(
                                        text = desc,
                                        color = mutedText,
                                        fontSize = 11.8.sp,
                                        lineHeight = 16.5.sp
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    }

    if (showUpdateDialog && updateState !is UpdateState.Idle && updateState !is UpdateState.UpToDate && updateState !is UpdateState.Checking) {
        val isBusyDownloading = updateState is UpdateState.Downloading
        Dialog(
            onDismissRequest = { if (!isBusyDownloading) showUpdateDialog = false },
            properties = DialogProperties(
                dismissOnBackPress = !isBusyDownloading,
                dismissOnClickOutside = !isBusyDownloading
            )
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(22.dp))
                    .background(cardColor)
                    .border(1.dp, cardBorder, RoundedCornerShape(22.dp))
                    .padding(horizontal = 20.dp, vertical = 20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .background(accent.copy(alpha = 0.14f))
                            .border(1.dp, accent.copy(alpha = 0.35f), CircleShape),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.AutoAwesome,
                            contentDescription = null,
                            tint = accent,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = when (updateState) {
                                is UpdateState.Downloading -> "Downloading Update…"
                                is UpdateState.ReadyToInstall -> "Ready to Install"
                                is UpdateState.NeedsInstallPermission -> "Permission Needed"
                                is UpdateState.Error -> "Update Failed"
                                else -> "New Update Available"
                            },
                            color = primaryText,
                            fontSize = 16.5.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        val verText = when (val st = updateState) {
                            is UpdateState.Available -> "v${BuildConfig.VERSION_NAME} → v${st.info.versionName}"
                            is UpdateState.Downloading -> "v${st.info.versionName}"
                            is UpdateState.ReadyToInstall -> "v${st.info.versionName} downloaded"
                            is UpdateState.NeedsInstallPermission -> "Allow unknown apps to install v${st.info.versionName}"
                            is UpdateState.Error -> st.message
                            else -> ""
                        }
                        if (verText.isNotEmpty()) {
                            Text(
                                text = verText,
                                color = if (updateState is UpdateState.Error) Color(0xFFEF4444) else accent,
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.Medium
                            )
                        }
                    }
                }

                val popupChangelog = when (val st = updateState) {
                    is UpdateState.Available -> st.info.changelog
                    is UpdateState.Downloading -> st.info.changelog
                    is UpdateState.ReadyToInstall -> st.info.changelog
                    is UpdateState.NeedsInstallPermission -> st.info.changelog
                    else -> ""
                }
                if (popupChangelog.isNotBlank()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(bgColor)
                            .border(1.dp, cardBorder, RoundedCornerShape(14.dp))
                            .padding(12.dp)
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(
                                text = "WHAT'S NEW",
                                color = mutedText,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.SemiBold,
                                letterSpacing = 1.2.sp
                            )
                            Text(
                                text = popupChangelog,
                                color = primaryText,
                                fontSize = 12.5.sp,
                                lineHeight = 18.sp
                            )
                        }
                    }
                }

                when (val st = updateState) {
                    is UpdateState.Downloading -> {
                        val sub = if (st.progress >= 0) {
                            val dlMb = String.format("%.2f", st.downloadedBytes / (1024f * 1024f))
                            val totMb = String.format("%.2f", st.totalBytes / (1024f * 1024f))
                            "${st.progress}% · $dlMb / $totMb MB"
                        } else {
                            "Preparing download…"
                        }
                        Text(sub, color = mutedText, fontSize = 12.5.sp)
                        if (st.progress >= 0) {
                            LinearProgressIndicator(
                                progress = { st.progress / 100f },
                                modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(4.dp)),
                                color = accent,
                                trackColor = cardBorder
                            )
                        } else {
                            LinearProgressIndicator(
                                modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(4.dp)),
                                color = accent,
                                trackColor = cardBorder
                            )
                        }
                    }
                    is UpdateState.ReadyToInstall -> {
                        Text(
                            text = "Tap Install below to update Patrick's Keyboard without losing any settings.",
                            color = mutedText,
                            fontSize = 12.5.sp,
                            lineHeight = 17.sp
                        )
                    }
                    is UpdateState.NeedsInstallPermission -> {
                        Text(
                            text = "Enable \"Install unknown apps\" for Patrick's Keyboard, then return to finish installing.",
                            color = mutedText,
                            fontSize = 12.5.sp,
                            lineHeight = 17.sp
                        )
                    }
                    else -> Unit
                }

                if (!isBusyDownloading) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(13.dp))
                                .background(bgColor)
                                .border(1.dp, cardBorder, RoundedCornerShape(13.dp))
                                .clickable { showUpdateDialog = false }
                                .padding(vertical = 11.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text("Later", color = mutedText, fontSize = 13.5.sp, fontWeight = FontWeight.Medium)
                        }

                        val (ctaLabel, ctaAction) = when (val st = updateState) {
                            is UpdateState.Available -> "Update Now" to { startUpdateDownload(st.info) }
                            is UpdateState.ReadyToInstall -> "Install" to { AppUpdateManager.launchInstaller(context, st.apkFile) }
                            is UpdateState.NeedsInstallPermission -> "Allow" to { AppUpdateManager.openInstallPermissionSettings(context) }
                            is UpdateState.Error -> "Retry" to {
                                coroutineScope.launch {
                                    updateState = UpdateState.Checking
                                    val result = AppUpdateManager.checkForUpdate()
                                    updateState = result
                                    if (result is UpdateState.Available) showUpdateDialog = true
                                }
                                Unit
                            }
                            else -> "OK" to { showUpdateDialog = false }
                        }
                        Box(
                            modifier = Modifier
                                .weight(1.25f)
                                .clip(RoundedCornerShape(13.dp))
                                .background(accent)
                                .clickable { ctaAction() }
                                .padding(vertical = 11.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(ctaLabel, color = activeTheme.accentText.toComposeColor(), fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
        }
    }

    if (showWhatsNewDialog) {
        val dismissWhatsNew = {
            prefs.setLastSeenVersionCode(BuildConfig.VERSION_CODE)
            showWhatsNewDialog = false
        }
        Dialog(onDismissRequest = dismissWhatsNew) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(22.dp))
                    .background(cardColor)
                    .border(1.dp, cardBorder, RoundedCornerShape(22.dp))
                    .padding(horizontal = 20.dp, vertical = 20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .background(accent.copy(alpha = 0.14f))
                            .border(1.dp, accent.copy(alpha = 0.35f), CircleShape),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.AutoAwesome,
                            contentDescription = null,
                            tint = accent,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "What's New",
                            color = primaryText,
                            fontSize = 17.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = "Patrick's Keyboard v${BuildConfig.VERSION_NAME}",
                            color = accent,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 360.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    AppUpdateManager.RECENT_RELEASE_NOTES.forEach { note ->
                        val isCurrent = note.versionCode == BuildConfig.VERSION_CODE
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(bgColor)
                                .border(
                                    1.dp,
                                    if (isCurrent) accent.copy(alpha = 0.45f) else cardBorder,
                                    RoundedCornerShape(14.dp)
                                )
                                .padding(12.dp)
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = "v${note.versionName} · ${note.title}",
                                        color = primaryText,
                                        fontSize = 12.5.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        modifier = Modifier.weight(1f).padding(end = 6.dp)
                                    )
                                    if (isCurrent) {
                                        Box(
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(8.dp))
                                                .background(accent.copy(alpha = 0.16f))
                                                .padding(horizontal = 6.dp, vertical = 2.dp)
                                        ) {
                                            Text(
                                                text = "NEW",
                                                color = accent,
                                                fontSize = 9.5.sp,
                                                fontWeight = FontWeight.Bold,
                                                letterSpacing = 0.8.sp
                                            )
                                        }
                                    }
                                }
                                note.highlights.forEach { line ->
                                    Text(
                                        text = "• $line",
                                        color = mutedText,
                                        fontSize = 12.sp,
                                        lineHeight = 16.5.sp
                                    )
                                }
                            }
                        }
                    }
                }

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(13.dp))
                        .background(accent)
                        .clickable { dismissWhatsNew() }
                        .padding(vertical = 11.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "Got it",
                        color = activeTheme.accentText.toComposeColor(),
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }
    }
}

@Composable
private fun SectionLabel(text: String, color: Color) {
    Text(
        text = text,
        color = color,
        fontSize = 11.sp,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = 1.4.sp,
        modifier = Modifier.padding(horizontal = 22.dp)
    )
}

@Composable
private fun ThemeFinishCard(
    spec: AureliaThemeSpec,
    isSelected: Boolean,
    onClick: () -> Unit
) {
    Column(
        modifier = Modifier
            .width(146.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(spec.trayTop.toComposeColor())
            .border(
                width = if (isSelected) 2.dp else 0.75.dp,
                color = if (isSelected) spec.accentStart.toComposeColor() else spec.stripDivider.toComposeColor(),
                shape = RoundedCornerShape(16.dp)
            )
            .clickable(onClick = onClick)
            .padding(11.dp)
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.fillMaxWidth()) {
            listOf("Q", "W", "E", "R").forEach { letter ->
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(26.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(spec.keyTop.toComposeColor()),
                    contentAlignment = Alignment.Center
                ) {
                    Text(letter, color = spec.keyText.toComposeColor(), fontSize = 10.5.sp, fontWeight = FontWeight.Medium)
                }
            }
        }
        Spacer(Modifier.height(5.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.fillMaxWidth()) {
            Box(Modifier.weight(1f).height(11.dp).clip(RoundedCornerShape(4.dp)).background(spec.modTop.toComposeColor()))
            Box(Modifier.weight(2.2f).height(11.dp).clip(RoundedCornerShape(4.dp)).background(spec.keyTop.toComposeColor()))
            Box(Modifier.weight(1.1f).height(11.dp).clip(RoundedCornerShape(4.dp)).background(spec.accentStart.toComposeColor()))
        }
        Spacer(Modifier.height(9.dp))
        Text(
            text = spec.displayName,
            color = spec.keyText.toComposeColor(),
            fontSize = 12.5.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            text = spec.subtitle,
            color = spec.keyHintText.toComposeColor(),
            fontSize = 9.5.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun SettingsNavRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    showBadge: Boolean = false,
    cardColor: Color,
    cardBorder: Color,
    primaryText: Color,
    mutedText: Color,
    accent: Color,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(cardColor)
            .border(1.dp, if (showBadge) accent.copy(alpha = 0.45f) else cardBorder, RoundedCornerShape(18.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Box(
            modifier = Modifier
                .size(36.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(accent.copy(alpha = 0.13f)),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = accent,
                modifier = Modifier.size(19.dp)
            )
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                color = primaryText,
                fontSize = 14.5.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = subtitle,
                color = mutedText,
                fontSize = 11.5.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        if (showBadge) {
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(accent)
            )
        }
        Icon(
            imageVector = Icons.Rounded.ChevronRight,
            contentDescription = null,
            tint = mutedText,
            modifier = Modifier.size(20.dp)
        )
    }
}

@Composable
private fun SubScreenCard(
    cardColor: Color,
    cardBorder: Color,
    content: @Composable () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(cardColor)
            .border(1.dp, cardBorder, RoundedCornerShape(18.dp))
    ) {
        content()
    }
}

@Composable
private fun RowDivider(color: Color) {
    HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp), thickness = 0.6.dp, color = color)
}

@Composable
private fun ToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    primaryColor: Color,
    mutedColor: Color,
    accent: Color,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) }
            .padding(horizontal = 16.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, color = primaryColor, fontSize = 13.5.sp, fontWeight = FontWeight.Medium)
            Text(subtitle, color = mutedColor, fontSize = 11.sp)
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color.White,
                checkedTrackColor = accent,
                uncheckedTrackColor = mutedColor.copy(alpha = 0.22f),
                uncheckedBorderColor = Color.Transparent
            )
        )
    }
}
