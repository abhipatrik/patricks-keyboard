package com.aurelia.keyboard.ui

import android.content.Context
import android.content.Intent
import android.graphics.RectF
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.inputmethod.InputMethodManager
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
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
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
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
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.aurelia.keyboard.BuildConfig
import com.aurelia.keyboard.data.AureliaPreferences
import com.aurelia.keyboard.data.HapticLevel
import com.aurelia.keyboard.ime.AureliaKeyboardView
import com.aurelia.keyboard.ime.KeyPopupOverlayView
import com.aurelia.keyboard.ime.ShiftState
import com.aurelia.keyboard.ime.TactileFeedbackEngine
import com.aurelia.keyboard.theme.AureliaThemeSpec
import com.aurelia.keyboard.theme.AureliaThemes
import com.aurelia.keyboard.theme.ThemeCategory
import com.aurelia.keyboard.update.AppUpdateManager
import com.aurelia.keyboard.update.UpdateState
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val prefs = AureliaPreferences.getInstance(this)
        setContent {
            MaterialTheme {
                PatricksKeyboardStudio(prefs = prefs)
            }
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

/**
 * Signature Apple Liquid Glass surface (matching reference images 1, 2, 3 & 4):
 * - Translucent soft-tinted glass fill with luminous top sheen
 * - Crisp dual-edge optical rim catching bright light on top & bottom edges
 * - Subtle airy ambient elevation shadow
 */
private fun Modifier.liquidGlass(
    tint: Color,
    isLight: Boolean,
    shape: Shape,
    elevation: Dp = 6.dp
): Modifier {
    val fillTop = if (isLight) {
        Color.White.copy(alpha = 0.78f)
    } else {
        Color.White.copy(alpha = 0.14f)
    }
    val fillBot = if (isLight) {
        tint.copy(alpha = 0.18f)
    } else {
        tint.copy(alpha = 0.22f)
    }
    val rimTop = if (isLight) Color.White.copy(alpha = 0.96f) else Color.White.copy(alpha = 0.48f)
    val rimMid = if (isLight) Color.Black.copy(alpha = 0.10f) else Color.White.copy(alpha = 0.10f)
    val rimBot = if (isLight) Color.White.copy(alpha = 0.80f) else Color.White.copy(alpha = 0.30f)

    return this
        .shadow(
            elevation = elevation,
            shape = shape,
            ambientColor = if (isLight) Color(0x280F172A) else Color(0x66000000),
            spotColor = if (isLight) Color(0x220F172A) else Color(0x70000000)
        )
        .clip(shape)
        .background(Brush.verticalGradient(listOf(fillTop, fillBot)))
        .border(
            width = 1.dp,
            brush = Brush.verticalGradient(
                0f to rimTop,
                0.5f to rimMid,
                1f to rimBot
            ),
            shape = shape
        )
}

@Composable
private fun PatricksKeyboardStudio(prefs: AureliaPreferences) {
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

    LaunchedEffect(Unit) {
        updateState = UpdateState.Checking
        updateState = AppUpdateManager.checkForUpdate()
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

    val isLight = activeTheme.isLight
    val bgTop by animateColorAsState(activeTheme.studioBg.toComposeColor(), tween(260), label = "bgTop")
    val primaryText by animateColorAsState(activeTheme.stripTextPrimary.toComposeColor(), tween(260), label = "fg")
    val mutedText by animateColorAsState(activeTheme.studioMuted.toComposeColor(), tween(260), label = "muted")
    val accent by animateColorAsState(activeTheme.accentStart.toComposeColor(), tween(260), label = "accent")
    val cardTint = activeTheme.studioCard.toComposeColor()
    val pillShape = RoundedCornerShape(50)
    val cardShape = RoundedCornerShape(24.dp)
    val dividerColor = activeTheme.studioCardBorder.toComposeColor()

    // Soft ambient Liquid Glass backdrop wash
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    listOf(
                        accent.copy(alpha = if (isLight) 0.12f else 0.18f),
                        bgTop,
                        bgTop
                    )
                )
            )
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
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
                        fontSize = 22.sp,
                        fontWeight = FontWeight.SemiBold,
                        letterSpacing = (-0.2).sp
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = "${activeTheme.displayName} · Liquid Glass Studio",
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
                        .liquidGlass(tint = if (selected) accent else cardTint, isLight = isLight, shape = pillShape, elevation = 4.dp)
                        .padding(horizontal = 13.dp, vertical = 7.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(6.5.dp)
                                .clip(CircleShape)
                                .background(if (selected) Color(0xFF22C55E) else accent)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = statusLabel,
                            color = primaryText,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.SemiBold,
                            letterSpacing = 1.2.sp
                        )
                    }
                }
            }

            // Liquid Glass Onboarding Pill Buttons
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .liquidGlass(
                            tint = if (!enabled) accent else cardTint,
                            isLight = isLight,
                            shape = pillShape,
                            elevation = 8.dp
                        )
                        .clickable { context.startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS)) }
                        .padding(vertical = 13.dp, horizontal = 14.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = if (enabled) Icons.Rounded.Check else Icons.Rounded.Tune,
                            contentDescription = null,
                            tint = if (!enabled && isLight) primaryText else accent,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(7.dp))
                        Text(
                            text = if (enabled) "1. Enabled" else "1. Enable",
                            color = primaryText,
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .liquidGlass(
                            tint = if (enabled && !selected) accent else cardTint,
                            isLight = isLight,
                            shape = pillShape,
                            elevation = 8.dp
                        )
                        .clickable {
                            val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
                            imm?.showInputMethodPicker()
                        }
                        .padding(vertical = 13.dp, horizontal = 14.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = if (selected) Icons.Rounded.Check else Icons.Rounded.Keyboard,
                            contentDescription = null,
                            tint = if (enabled && !selected && isLight) primaryText else accent,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(7.dp))
                        Text(
                            text = if (selected) "2. Active" else "2. Select",
                            color = primaryText,
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }

            Spacer(Modifier.height(22.dp))

            // Live Interactive Preview (with unclipped Row 1 popup overlay!)
            SectionLabel("LIVE PREVIEW", mutedText)
            Spacer(Modifier.height(8.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .liquidGlass(tint = activeTheme.trayTop.toComposeColor(), isLight = isLight, shape = cardShape, elevation = 10.dp)
                    .padding(top = 8.dp)
            ) {
                AndroidView(
                    factory = { ctx ->
                        val topMargin = (36 * ctx.resources.displayMetrics.density).toInt()
                        val frame = object : FrameLayout(ctx) {
                            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                                val kbChild = if (childCount > 0) getChildAt(0) else null
                                if (kbChild == null) {
                                    super.onMeasure(widthMeasureSpec, heightMeasureSpec)
                                    return
                                }
                                val wSpec = MeasureSpec.makeMeasureSpec(MeasureSpec.getSize(widthMeasureSpec), MeasureSpec.EXACTLY)
                                kbChild.measure(wSpec, MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
                                val w = kbChild.measuredWidth
                                val h = kbChild.measuredHeight + topMargin
                                setMeasuredDimension(w, h)
                                if (childCount > 1) {
                                    getChildAt(1).measure(
                                        MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY),
                                        MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY)
                                    )
                                }
                            }
                        }.apply {
                            clipChildren = false
                            clipToPadding = false
                        }
                        val overlay = KeyPopupOverlayView(ctx)
                        val kb = AureliaKeyboardView(ctx).apply {
                            useExternalPopupOverlay = true
                            applyConfig(activeTheme, settings)
                            listener = object : AureliaKeyboardView.Listener {
                                override fun onKeyOutput(text: String) {}
                                override fun onBackspace() {}
                                override fun onBackspaceWord() {}
                                override fun onReturn() {}
                                override fun onEmojiPanelRequested() {}
                                override fun onMoveCursor(steps: Int) {}
                                override fun onGlideWord(trail: List<android.graphics.PointF>, keyCenters: Map<String, android.graphics.PointF>, keyUnitWidth: Float) {}
                                override fun onShiftChanged(state: ShiftState) {}
                                override fun onSpacebarDoubleTap() {}
                                override fun onTactileEvent(kind: TactileFeedbackEngine.EventKind) {
                                    tactile.perform(this@apply, kind, settings.hapticLevel, settings.keySoundEnabled)
                                }
                                override fun onPopupShown(label: String, keyRect: RectF) {
                                    overlay.show(label, RectF(keyRect.left, keyRect.top + top, keyRect.right, keyRect.bottom + top))
                                }
                                override fun onPopupHidden(immediate: Boolean) {
                                    overlay.hide(immediate)
                                }
                            }
                        }
                        frame.addView(kb, FrameLayout.LayoutParams(
                            FrameLayout.LayoutParams.MATCH_PARENT,
                            FrameLayout.LayoutParams.WRAP_CONTENT,
                            Gravity.BOTTOM
                        ).apply { this.topMargin = topMargin })
                        frame.addView(overlay, FrameLayout.LayoutParams(
                            FrameLayout.LayoutParams.MATCH_PARENT,
                            FrameLayout.LayoutParams.WRAP_CONTENT
                        ))
                        frame.tag = kb to overlay
                        frame
                    },
                    update = { frame ->
                        @Suppress("UNCHECKED_CAST")
                        val pair = frame.tag as Pair<AureliaKeyboardView, KeyPopupOverlayView>
                        pair.first.applyConfig(activeTheme, settings)
                        pair.second.setTheme(activeTheme)
                    },
                    modifier = Modifier.fillMaxWidth()
                )
            }

            Spacer(Modifier.height(14.dp))

            // Liquid Glass Test Input Capsule
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .liquidGlass(tint = cardTint, isLight = isLight, shape = pillShape, elevation = 6.dp)
                    .padding(horizontal = 18.dp, vertical = 14.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.AutoAwesome, null, tint = accent, modifier = Modifier.size(17.dp))
                    Spacer(Modifier.width(10.dp))
                    Box(modifier = Modifier.weight(1f)) {
                        if (sandboxText.isEmpty()) {
                            Text("Tap here to test Patrick's Keyboard…", color = mutedText, fontSize = 13.5.sp)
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

            // Liquid Glass Theme Categories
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
                            .liquidGlass(
                                tint = if (isCat) accent else cardTint,
                                isLight = isLight,
                                shape = pillShape,
                                elevation = if (isCat) 6.dp else 3.dp
                            )
                            .clickable { selectedCategory = cat }
                            .padding(horizontal = 16.dp, vertical = 9.dp)
                    ) {
                        Text(
                            text = cat.label,
                            color = if (isCat) primaryText else mutedText,
                            fontSize = 12.5.sp,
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

            // Sound & Haptics (Single Real iOS 10 Sound + Taptic Pills)
            SectionLabel("SOUND & HAPTICS", mutedText)
            Spacer(Modifier.height(10.dp))
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .liquidGlass(tint = cardTint, isLight = isLight, shape = cardShape, elevation = 6.dp)
            ) {
                ToggleRow(
                    title = "iOS 10 Key Sound",
                    subtitle = "Real iPhone sounds (standard, space, delete, return)",
                    checked = settings.keySoundEnabled,
                    primaryColor = primaryText,
                    mutedColor = mutedText,
                    accent = accent
                ) { isOn ->
                    prefs.update { it.copy(keySoundEnabled = isOn) }
                    if (isOn) tactile.perform(hostView, TactileFeedbackEngine.EventKind.KEY, settings.hapticLevel, true)
                }
            }

            Spacer(Modifier.height(14.dp))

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
                            .liquidGlass(
                                tint = if (active) accent else cardTint,
                                isLight = isLight,
                                shape = pillShape,
                                elevation = if (active) 6.dp else 2.dp
                            )
                            .clickable {
                                prefs.update { it.copy(hapticLevel = level) }
                                tactile.perform(hostView, TactileFeedbackEngine.EventKind.KEY, level, false)
                            }
                            .padding(vertical = 11.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = level.label,
                            color = if (active) primaryText else mutedText,
                            fontSize = 11.5.sp,
                            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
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
                    .liquidGlass(tint = cardTint, isLight = isLight, shape = cardShape, elevation = 6.dp)
                    .padding(horizontal = 18.dp, vertical = 14.dp)
            ) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Key Height", color = primaryText, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                    Text("${(settings.keyHeightScale * 100).roundToInt()}%", color = accent, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold)
                }
                Slider(
                    value = settings.keyHeightScale,
                    onValueChange = { v -> prefs.update { it.copy(keyHeightScale = v) } },
                    valueRange = 0.80f..1.12f,
                    colors = SliderDefaults.colors(thumbColor = accent, activeTrackColor = accent, inactiveTrackColor = dividerColor)
                )
                Spacer(Modifier.height(6.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Corner Softness", color = primaryText, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                    Text("${settings.cornerRadiusDp.roundToInt()} dp", color = accent, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold)
                }
                Slider(
                    value = settings.cornerRadiusDp,
                    onValueChange = { v -> prefs.update { it.copy(cornerRadiusDp = v) } },
                    valueRange = 6.0f..13.5f,
                    colors = SliderDefaults.colors(thumbColor = accent, activeTrackColor = accent, inactiveTrackColor = dividerColor)
                )
                Spacer(Modifier.height(6.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Bottom Lift (Extra)", color = primaryText, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                    Text(
                        text = if (settings.bottomOffsetDp < 1f) "Auto" else "+${settings.bottomOffsetDp.roundToInt()} dp",
                        color = accent, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold
                    )
                }
                Slider(
                    value = settings.bottomOffsetDp,
                    onValueChange = { v -> prefs.update { it.copy(bottomOffsetDp = v) } },
                    valueRange = 0f..36f,
                    colors = SliderDefaults.colors(thumbColor = accent, activeTrackColor = accent, inactiveTrackColor = dividerColor)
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
                    .liquidGlass(tint = cardTint, isLight = isLight, shape = cardShape, elevation = 6.dp)
            ) {
                ToggleRow("Show Comma (,)", "Display comma pill left of spacebar", settings.showCommaKey, primaryText, mutedText, accent) {
                    prefs.update { s -> s.copy(showCommaKey = it) }
                }
                RowDivider(dividerColor)
                ToggleRow("Show Emoji Button", "Display emoji pill on bottom row", settings.showEmojiKey, primaryText, mutedText, accent) {
                    prefs.update { s -> s.copy(showEmojiKey = it) }
                }
                RowDivider(dividerColor)
                ToggleRow("Show Full Stop (.)", "Display period pill right of spacebar", settings.showPeriodKey, primaryText, mutedText, accent) {
                    prefs.update { s -> s.copy(showPeriodKey = it) }
                }
                RowDivider(dividerColor)
                ToggleRow("Reveal Hidden Keys on Shift", "Show hidden , emoji . when Shift is pressed", settings.revealHiddenOnShift, primaryText, mutedText, accent) {
                    prefs.update { s -> s.copy(revealHiddenOnShift = it) }
                }
            }

            Spacer(Modifier.height(24.dp))

            // Intelligence & Layout Toggles
            SectionLabel("INTELLIGENCE & LAYOUT", mutedText)
            Spacer(Modifier.height(10.dp))
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .liquidGlass(tint = cardTint, isLight = isLight, shape = cardShape, elevation = 6.dp)
            ) {
                ToggleRow("Show Suggestion Strip", "Floating Liquid Glass suggestion capsule", settings.showSuggestionStrip, primaryText, mutedText, accent) {
                    prefs.update { s -> s.copy(showSuggestionStrip = it) }
                }
                RowDivider(dividerColor)
                ToggleRow("Auto-Correct on Space", "Automatically fix typos (Backspace undoes)", settings.autoCorrectOnSpace, primaryText, mutedText, accent) {
                    prefs.update { s -> s.copy(autoCorrectOnSpace = it) }
                }
                RowDivider(dividerColor)
                ToggleRow("Glide Typing", "Single-finger swipe across letters", settings.enableGlideTyping, primaryText, mutedText, accent) {
                    prefs.update { s -> s.copy(enableGlideTyping = it) }
                }
                RowDivider(dividerColor)
                ToggleRow("Key Press Popup", "Floating glass bubble above every row", settings.showKeyPopup, primaryText, mutedText, accent) {
                    prefs.update { s -> s.copy(showKeyPopup = it) }
                }
                RowDivider(dividerColor)
                ToggleRow("Spacebar Trackpad Cursor", "Slide horizontally to move cursor", settings.enableSpaceTrackpad, primaryText, mutedText, accent) {
                    prefs.update { s -> s.copy(enableSpaceTrackpad = it) }
                }
                RowDivider(dividerColor)
                ToggleRow("Dedicated Number Row", "Permanent 1–0 row above QWERTY", settings.showNumberRow, primaryText, mutedText, accent) {
                    prefs.update { s -> s.copy(showNumberRow = it) }
                }
                RowDivider(dividerColor)
                ToggleRow("Auto-Capitalize", "Capitalize start of sentences", settings.autoCapitalize, primaryText, mutedText, accent) {
                    prefs.update { s -> s.copy(autoCapitalize = it) }
                }
                RowDivider(dividerColor)
                ToggleRow("Double-Space Period", "Insert period on double-tap space", settings.doubleSpacePeriod, primaryText, mutedText, accent) {
                    prefs.update { s -> s.copy(doubleSpacePeriod = it) }
                }
            }

            Spacer(Modifier.height(24.dp))

            // Inbuilt OTA App Updates Card (Liquid Glass)
            SectionLabel("APP UPDATES", mutedText)
            Spacer(Modifier.height(10.dp))
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .liquidGlass(tint = cardTint, isLight = isLight, shape = cardShape, elevation = 8.dp)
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
                            color = primaryText, fontSize = 14.sp, fontWeight = FontWeight.SemiBold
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
                                is UpdateState.ReadyToInstall -> "v${st.info.versionName} ready to install"
                                is UpdateState.NeedsInstallPermission -> "Allow install permission for v${st.info.versionName}"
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
                            GlassActionPill("Check", cardTint, isLight, accent) {
                                coroutineScope.launch {
                                    updateState = UpdateState.Checking
                                    updateState = AppUpdateManager.checkForUpdate()
                                }
                            }
                        }
                        is UpdateState.Available -> {
                            GlassActionPill("Update", accent, isLight, primaryText) {
                                coroutineScope.launch {
                                    updateState = UpdateState.Downloading(st.info, 0, 0L, -1L)
                                    val res = AppUpdateManager.downloadUpdate(context, st.info) { dl, tot, pct ->
                                        updateState = UpdateState.Downloading(st.info, pct, dl, tot)
                                    }
                                    res.fold(
                                        onSuccess = { file ->
                                            if (AppUpdateManager.canInstallPackages(context)) {
                                                updateState = UpdateState.ReadyToInstall(st.info, file)
                                                AppUpdateManager.launchInstaller(context, file)
                                            } else {
                                                updateState = UpdateState.NeedsInstallPermission(st.info, file)
                                                AppUpdateManager.openInstallPermissionSettings(context)
                                            }
                                        },
                                        onFailure = { err ->
                                            updateState = UpdateState.Error(err.localizedMessage ?: "Download failed")
                                        }
                                    )
                                }
                            }
                        }
                        is UpdateState.ReadyToInstall -> {
                            GlassActionPill("Install", accent, isLight, primaryText) {
                                AppUpdateManager.launchInstaller(context, st.apkFile)
                            }
                        }
                        is UpdateState.NeedsInstallPermission -> {
                            GlassActionPill("Allow", accent, isLight, primaryText) {
                                AppUpdateManager.openInstallPermissionSettings(context)
                            }
                        }
                        else -> Unit
                    }
                }

                val current = updateState
                if (current is UpdateState.Available && current.info.changelog.isNotBlank()) {
                    Text(current.info.changelog, color = mutedText, fontSize = 11.5.sp, lineHeight = 16.sp)
                }
                if (current is UpdateState.Downloading) {
                    if (current.progress >= 0) {
                        LinearProgressIndicator(
                            progress = { current.progress / 100f },
                            modifier = Modifier.fillMaxWidth().height(5.dp).clip(pillShape),
                            color = accent, trackColor = dividerColor
                        )
                    } else {
                        LinearProgressIndicator(
                            modifier = Modifier.fillMaxWidth().height(5.dp).clip(pillShape),
                            color = accent, trackColor = dividerColor
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun GlassActionPill(label: String, tint: Color, isLight: Boolean, textColor: Color, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .liquidGlass(tint = tint, isLight = isLight, shape = RoundedCornerShape(50), elevation = 5.dp)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 9.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(label, color = textColor, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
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
        modifier = Modifier.padding(horizontal = 24.dp)
    )
}

@Composable
private fun ThemeFinishCard(spec: AureliaThemeSpec, isSelected: Boolean, onClick: () -> Unit) {
    Column(
        modifier = Modifier
            .width(150.dp)
            .shadow(if (isSelected) 8.dp else 4.dp, RoundedCornerShape(20.dp))
            .clip(RoundedCornerShape(20.dp))
            .background(spec.trayTop.toComposeColor())
            .border(
                width = if (isSelected) 2.dp else 1.dp,
                color = if (isSelected) spec.accentStart.toComposeColor() else (if (spec.isLight) Color.White.copy(alpha = 0.85f) else Color.White.copy(alpha = 0.22f)),
                shape = RoundedCornerShape(20.dp)
            )
            .clickable(onClick = onClick)
            .padding(11.dp)
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.fillMaxWidth()) {
            listOf("q", "w", "e", "r").forEach { letter ->
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(26.dp)
                        .clip(RoundedCornerShape(7.dp))
                        .background(spec.keyTop.toComposeColor())
                        .border(0.6.dp, if (spec.isLight) Color.White else Color.White.copy(alpha = 0.2f), RoundedCornerShape(7.dp)),
                    contentAlignment = Alignment.Center
                ) {
                    Text(letter, color = spec.keyText.toComposeColor(), fontSize = 11.sp, fontWeight = FontWeight.Normal)
                }
            }
        }
        Spacer(Modifier.height(5.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.fillMaxWidth()) {
            Box(Modifier.weight(1f).height(12.dp).clip(RoundedCornerShape(50)).background(spec.modTop.toComposeColor()))
            Box(Modifier.weight(2.2f).height(12.dp).clip(RoundedCornerShape(50)).background(spec.keyTop.toComposeColor()))
            Box(Modifier.weight(1.2f).height(12.dp).clip(RoundedCornerShape(50)).background(spec.accentStart.toComposeColor()))
        }
        Spacer(Modifier.height(9.dp))
        Text(spec.displayName, color = spec.keyText.toComposeColor(), fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(spec.subtitle, color = spec.keyHintText.toComposeColor(), fontSize = 9.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun RowDivider(color: Color) {
    HorizontalDivider(modifier = Modifier.padding(horizontal = 18.dp), thickness = 0.6.dp, color = color)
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
            .padding(horizontal = 18.dp, vertical = 12.dp),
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
