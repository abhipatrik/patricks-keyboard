package com.aurelia.keyboard.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.inputmethod.InputMethodManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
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
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material.icons.rounded.Tune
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
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.aurelia.keyboard.BuildConfig
import com.aurelia.keyboard.data.AureliaPreferences
import com.aurelia.keyboard.data.HapticLevel
import com.aurelia.keyboard.ime.AureliaKeyboardView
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
import kotlin.math.roundToInt

class MainActivity : ComponentActivity() {
    private val autoUpdateTrigger = MutableStateFlow(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (intent?.getBooleanExtra(UpdateNotificationHelper.EXTRA_AUTO_UPDATE, false) == true) {
            autoUpdateTrigger.value += 1
        }
        val prefs = AureliaPreferences.getInstance(this)
        setContent {
            MaterialTheme {
                PatricksKeyboardStudio(prefs = prefs, autoUpdateTrigger = autoUpdateTrigger)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.getBooleanExtra(UpdateNotificationHelper.EXTRA_AUTO_UPDATE, false)) {
            autoUpdateTrigger.value += 1
        }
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
    autoUpdateTrigger: MutableStateFlow<Int>
) {
    val context = LocalContext.current
    val hostView = LocalView.current
    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    val coroutineScope = rememberCoroutineScope()
    val settings by prefs.settings.collectAsState()
    val activeTheme = remember(settings.themeId, context.resources.configuration.uiMode) {
        AureliaThemes.resolve(settings.themeId, context)
    }
    val tactile = remember(context) { TactileFeedbackEngine(context) }

    var enabled by remember { mutableStateOf(isKeyboardEnabled(context)) }
    var selected by remember { mutableStateOf(isKeyboardSelected(context)) }
    var sandboxText by remember { mutableStateOf("") }
    var selectedCategory by remember { mutableStateOf(activeTheme.category) }
    var updateState by remember { mutableStateOf<UpdateState>(UpdateState.Idle) }
    var showUpdateDialog by remember { mutableStateOf(false) }
    var showWhatsNewDialog by remember { mutableStateOf(false) }
    val pendingAutoUpdate by autoUpdateTrigger.collectAsState()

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
                if (autoUpdateTrigger.value > 0) {
                    startUpdateDownload(result.info)
                }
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

    // Handle tapping the permanent notification's single "Update" button while app is already open
    LaunchedEffect(pendingAutoUpdate) {
        if (pendingAutoUpdate <= 0) return@LaunchedEffect
        val current = updateState
        if (current is UpdateState.Available) {
            showUpdateDialog = true
            startUpdateDownload(current.info)
        } else if (current is UpdateState.ReadyToInstall) {
            showUpdateDialog = true
            AppUpdateManager.launchInstaller(context, current.apkFile)
        } else if (current !is UpdateState.Idle && current !is UpdateState.Downloading && current !is UpdateState.Checking) {
            updateState = UpdateState.Checking
            val result = AppUpdateManager.checkForUpdate()
            updateState = result
            if (result is UpdateState.Available) {
                UpdateNotificationHelper.showPersistentUpdateNotification(context, result.info)
                showUpdateDialog = true
                startUpdateDownload(result.info)
            } else if (result is UpdateState.UpToDate) {
                UpdateNotificationHelper.clearUpdateNotification(context)
            }
        }
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                enabled = isKeyboardEnabled(context)
                selected = isKeyboardSelected(context)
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

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(bgColor)
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding()
            .verticalScroll(rememberScrollState())
            .padding(bottom = 36.dp)
    ) {
        // Editorial Header
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 18.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
                Text(
                    text = "Patrick's Keyboard",
                    color = primaryText,
                    fontSize = 21.sp,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = 0.2.sp
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = "${activeTheme.displayName} · Flat Minimal Studio",
                    color = mutedText,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            val statusLabel = when {
                selected -> "ACTIVE"
                enabled -> "SELECT"
                else -> "SETUP"
            }
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(20.dp))
                    .background(if (selected) accent.copy(alpha = 0.16f) else cardColor)
                    .border(1.dp, if (selected) accent.copy(alpha = 0.45f) else cardBorder, RoundedCornerShape(20.dp))
                    .padding(horizontal = 11.dp, vertical = 5.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(6.dp)
                            .clip(CircleShape)
                            .background(if (selected) Color(0xFF34D399) else accent)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = statusLabel,
                        color = if (selected) primaryText else mutedText,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold,
                        letterSpacing = 1.2.sp
                    )
                }
            }
        }

        // Onboarding Action Bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp),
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
                    .background(if (enabled && !selected) accent else cardColor)
                    .border(1.dp, if (enabled && !selected) Color.Transparent else cardBorder, RoundedCornerShape(14.dp))
                    .clickable {
                        val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
                        imm?.showInputMethodPicker()
                    }
                    .padding(vertical = 12.dp, horizontal = 12.dp),
                contentAlignment = Alignment.Center
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = if (selected) Icons.Rounded.Check else Icons.Rounded.Keyboard,
                        contentDescription = null,
                        tint = if (enabled && !selected) activeTheme.accentText.toComposeColor() else accent,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = if (selected) "2. Active" else "2. Select",
                        color = if (enabled && !selected) activeTheme.accentText.toComposeColor() else primaryText,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium
                    )
                }
            }
        }

        Spacer(Modifier.height(20.dp))

        // Live Keyboard Preview
        SectionLabel("LIVE PREVIEW", mutedText)
        Spacer(Modifier.height(8.dp))
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .clip(RoundedCornerShape(18.dp))
                .border(1.dp, cardBorder, RoundedCornerShape(18.dp))
        ) {
            AndroidView(
                factory = { ctx ->
                    AureliaKeyboardView(ctx).apply {
                        applyConfig(activeTheme, settings)
                    }
                },
                update = { view ->
                    view.applyConfig(activeTheme, settings)
                },
                modifier = Modifier.fillMaxWidth()
            )
        }

        Spacer(Modifier.height(12.dp))

        // Test Playground
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(cardColor)
                .border(1.dp, cardBorder, RoundedCornerShape(14.dp))
                .padding(horizontal = 14.dp, vertical = 13.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Rounded.AutoAwesome,
                    contentDescription = null,
                    tint = accent,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(Modifier.width(10.dp))
                Box(modifier = Modifier.weight(1f)) {
                    if (sandboxText.isEmpty()) {
                        Text(
                            text = "Tap here to test Patrick's Keyboard…",
                            color = mutedText,
                            fontSize = 13.5.sp
                        )
                    }
                    BasicTextField(
                        value = sandboxText,
                        onValueChange = { sandboxText = it },
                        textStyle = TextStyle(color = primaryText, fontSize = 14.sp),
                        cursorBrush = SolidColor(accent),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }

        Spacer(Modifier.height(24.dp))

        // Theme Categories (24 Themes across 5 categories!)
        SectionLabel("THEMES · ${AureliaThemes.ALL.size} FINISHES", mutedText)
        Spacer(Modifier.height(10.dp))
        LazyRow(
            contentPadding = PaddingValues(horizontal = 20.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(ThemeCategory.entries, key = { it.id }) { cat ->
                val isCat = selectedCategory == cat
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(20.dp))
                        .background(if (isCat) accent else cardColor)
                        .border(1.dp, if (isCat) Color.Transparent else cardBorder, RoundedCornerShape(20.dp))
                        .clickable { selectedCategory = cat }
                        .padding(horizontal = 14.dp, vertical = 8.dp)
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
        Spacer(Modifier.height(12.dp))
        val categoryThemes = remember(selectedCategory, context.resources.configuration.uiMode) {
            AureliaThemes.byCategory(selectedCategory).map { spec ->
                if (spec.isDynamicAdaptive) AureliaThemes.resolve(spec.id, context) else spec
            }
        }
        LazyRow(
            contentPadding = PaddingValues(horizontal = 20.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            items(categoryThemes, key = { it.id }) { spec ->
                ThemeFinishCard(
                    spec = spec,
                    isSelected = spec.id == settings.themeId,
                    onClick = { prefs.update { it.copy(themeId = spec.id) } }
                )
            }
        }

        Spacer(Modifier.height(24.dp))

        // Single Authentic iPhone Keyboard Sound
        SectionLabel("SOUND & HAPTICS", mutedText)
        Spacer(Modifier.height(10.dp))
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .clip(RoundedCornerShape(18.dp))
                .background(cardColor)
                .border(1.dp, cardBorder, RoundedCornerShape(18.dp))
        ) {
            ToggleRow(
                title = "iOS 10 Key Sound",
                subtitle = "Real iPhone sounds (standard, space, delete, return)",
                checked = settings.keySoundEnabled,
                primaryColor = primaryText,
                mutedColor = mutedText,
                accent = accent
            ) { enabled ->
                prefs.update { it.copy(keySoundEnabled = enabled) }
                if (enabled) {
                    tactile.perform(hostView, TactileFeedbackEngine.EventKind.KEY, settings.hapticLevel, true, settings.keySoundVolume)
                }
            }
            RowDivider(cardBorder)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp)
            ) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(
                        text = "Key Sound Volume",
                        color = if (settings.keySoundEnabled) primaryText else mutedText,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium
                    )
                    Text(
                        text = if (settings.keySoundEnabled) "${(settings.keySoundVolume * 100).roundToInt()}%" else "Muted",
                        color = if (settings.keySoundEnabled) accent else mutedText,
                        fontSize = 13.5.sp,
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
                            tactile.perform(
                                hostView,
                                TactileFeedbackEngine.EventKind.KEY,
                                HapticLevel.OFF,
                                true,
                                v
                            )
                        }
                    },
                    onValueChangeFinished = {
                        if (settings.keySoundEnabled) {
                            tactile.perform(
                                hostView,
                                TactileFeedbackEngine.EventKind.KEY,
                                HapticLevel.OFF,
                                true,
                                settings.keySoundVolume
                            )
                        }
                    },
                    modifier = Modifier.padding(top = 10.dp, bottom = 4.dp)
                )
            }
        }

        Spacer(Modifier.height(14.dp))

        // Haptic Weight Selector
        SectionLabel("HAPTIC FEEDBACK (TAPTIC FEEL)", mutedText)
        Spacer(Modifier.height(10.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            HapticLevel.entries.forEach { level ->
                val active = settings.hapticLevel == level
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(12.dp))
                        .background(if (active) accent.copy(alpha = 0.18f) else cardColor)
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

        Spacer(Modifier.height(24.dp))

        // Keycap Geometry Sliders
        SectionLabel("KEYCAP GEOMETRY", mutedText)
        Spacer(Modifier.height(10.dp))
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .clip(RoundedCornerShape(18.dp))
                .background(cardColor)
                .border(1.dp, cardBorder, RoundedCornerShape(18.dp))
                .padding(horizontal = 16.dp, vertical = 14.dp)
        ) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Key Height", color = primaryText, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                Text("${(settings.keyHeightScale * 100).roundToInt()}%", color = accent, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold)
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
                Text("Corner Softness", color = primaryText, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                Text("${settings.cornerRadiusDp.roundToInt()} dp", color = accent, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold)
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
                Text("Bottom Lift (Extra)", color = primaryText, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                Text(
                    text = if (settings.bottomOffsetDp < 1f) "Auto" else "+${settings.bottomOffsetDp.roundToInt()} dp",
                    color = accent,
                    fontSize = 13.5.sp,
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

        Spacer(Modifier.height(24.dp))

        // Separate Bottom Row Key Controls
        SectionLabel("BOTTOM ROW KEYS", mutedText)
        Spacer(Modifier.height(10.dp))
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .clip(RoundedCornerShape(18.dp))
                .background(cardColor)
                .border(1.dp, cardBorder, RoundedCornerShape(18.dp))
        ) {
            ToggleRow("Show Comma (,)", "Display comma key left of spacebar", settings.showCommaKey, primaryText, mutedText, accent) {
                prefs.update { s -> s.copy(showCommaKey = it) }
            }
            RowDivider(cardBorder)
            ToggleRow("Show Emoji Button", "Display emoji picker key on bottom row", settings.showEmojiKey, primaryText, mutedText, accent) {
                prefs.update { s -> s.copy(showEmojiKey = it) }
            }
            RowDivider(cardBorder)
            ToggleRow("Show Full Stop (.)", "Display period key right of spacebar", settings.showPeriodKey, primaryText, mutedText, accent) {
                prefs.update { s -> s.copy(showPeriodKey = it) }
            }
            RowDivider(cardBorder)
            ToggleRow("Reveal Hidden Keys on Shift", "Temporarily show hidden , emoji . when Shift is pressed", settings.revealHiddenOnShift, primaryText, mutedText, accent) {
                prefs.update { s -> s.copy(revealHiddenOnShift = it) }
            }
        }

        Spacer(Modifier.height(24.dp))

        // Layout & Intelligence Toggles
        SectionLabel("INTELLIGENCE & LAYOUT", mutedText)
        Spacer(Modifier.height(10.dp))
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .clip(RoundedCornerShape(18.dp))
                .background(cardColor)
                .border(1.dp, cardBorder, RoundedCornerShape(18.dp))
        ) {
            ToggleRow("Show Suggestion Strip", "Toggle top Gboard-style word bar", settings.showSuggestionStrip, primaryText, mutedText, accent) {
                prefs.update { s -> s.copy(showSuggestionStrip = it) }
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .padding(bottom = 12.dp)
            ) {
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
            RowDivider(cardBorder)
            ToggleRow("Auto-Correct on Space", "Automatically fix typos (Backspace undoes)", settings.autoCorrectOnSpace, primaryText, mutedText, accent) {
                prefs.update { s -> s.copy(autoCorrectOnSpace = it) }
            }
            RowDivider(cardBorder)
            ToggleRow("Glide Typing", "Single-finger swipe across letters", settings.enableGlideTyping, primaryText, mutedText, accent) {
                prefs.update { s -> s.copy(enableGlideTyping = it) }
            }
            RowDivider(cardBorder)
            ToggleRow("Key Press Popup", "Floating bubble when tapping keys", settings.showKeyPopup, primaryText, mutedText, accent) {
                prefs.update { s -> s.copy(showKeyPopup = it) }
            }
            RowDivider(cardBorder)
            ToggleRow("Spacebar Trackpad Cursor", "Slide horizontally to move cursor", settings.enableSpaceTrackpad, primaryText, mutedText, accent) {
                prefs.update { s -> s.copy(enableSpaceTrackpad = it) }
            }
            RowDivider(cardBorder)
            ToggleRow("Dedicated Number Row", "Permanent 1–0 row above QWERTY", settings.showNumberRow, primaryText, mutedText, accent) {
                prefs.update { s -> s.copy(showNumberRow = it) }
            }
            RowDivider(cardBorder)
            ToggleRow("Auto-Capitalize", "Capitalize start of sentences", settings.autoCapitalize, primaryText, mutedText, accent) {
                prefs.update { s -> s.copy(autoCapitalize = it) }
            }
            RowDivider(cardBorder)
            ToggleRow("Double-Space Period", "Insert period on double-tap space", settings.doubleSpacePeriod, primaryText, mutedText, accent) {
                prefs.update { s -> s.copy(doubleSpacePeriod = it) }
            }
        }

        Spacer(Modifier.height(24.dp))

        // Inbuilt Over-The-Air App Update Engine Card
        SectionLabel("APP UPDATES", mutedText)
        Spacer(Modifier.height(10.dp))
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .clip(RoundedCornerShape(18.dp))
                .background(cardColor)
                .border(1.dp, cardBorder, RoundedCornerShape(18.dp))
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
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
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = when (val st = updateState) {
                            UpdateState.Idle -> "Tap Check to look for new releases"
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
                                .clickable {
                                    coroutineScope.launch {
                                        updateState = UpdateState.Checking
                                        val result = AppUpdateManager.checkForUpdate()
                                        updateState = result
                                        if (result is UpdateState.Available) {
                                            UpdateNotificationHelper.showPersistentUpdateNotification(context, result.info)
                                            showUpdateDialog = true
                                        } else if (result is UpdateState.UpToDate) {
                                            UpdateNotificationHelper.clearUpdateNotification(context)
                                        }
                                    }
                                }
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

            val current = updateState
            val cardNoteTitle = when (current) {
                is UpdateState.Available -> "WHAT'S NEW IN v${current.info.versionName}"
                is UpdateState.Downloading -> "WHAT'S NEW IN v${current.info.versionName}"
                is UpdateState.ReadyToInstall -> "WHAT'S NEW IN v${current.info.versionName}"
                is UpdateState.NeedsInstallPermission -> "WHAT'S NEW IN v${current.info.versionName}"
                else -> "WHAT'S NEW IN v${BuildConfig.VERSION_NAME}"
            }
            val cardNoteBody = when (current) {
                is UpdateState.Available -> current.info.changelog
                is UpdateState.Downloading -> current.info.changelog
                is UpdateState.ReadyToInstall -> current.info.changelog
                is UpdateState.NeedsInstallPermission -> current.info.changelog
                else -> AppUpdateManager.currentVersionNote().highlights.joinToString("\n") { "• $it" }
            }
            if (cardNoteBody.isNotBlank()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(bgColor)
                        .border(1.dp, cardBorder, RoundedCornerShape(12.dp))
                        .padding(horizontal = 12.dp, vertical = 10.dp)
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = cardNoteTitle,
                                color = mutedText,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.SemiBold,
                                letterSpacing = 1.1.sp
                            )
                            Text(
                                text = "History",
                                color = accent,
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable { showWhatsNewDialog = true }
                                    .padding(horizontal = 4.dp, vertical = 1.dp)
                            )
                        }
                        Text(
                            text = cardNoteBody,
                            color = primaryText,
                            fontSize = 12.sp,
                            lineHeight = 17.sp
                        )
                    }
                }
            }
            if (current is UpdateState.Downloading) {
                if (current.progress >= 0) {
                    LinearProgressIndicator(
                        progress = { current.progress / 100f },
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
