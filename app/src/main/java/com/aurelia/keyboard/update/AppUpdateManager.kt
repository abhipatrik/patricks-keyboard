package com.aurelia.keyboard.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import com.aurelia.keyboard.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

data class UpdateInfo(
    val versionCode: Int,
    val versionName: String,
    val apkUrl: String,
    val changelog: String
)

data class ReleaseNote(
    val versionCode: Int,
    val versionName: String,
    val title: String,
    val highlights: List<String>
)

sealed class UpdateState {
    data object Idle : UpdateState()
    data object Checking : UpdateState()
    data object UpToDate : UpdateState()
    data class Available(val info: UpdateInfo) : UpdateState()
    data class Downloading(val info: UpdateInfo, val progress: Int, val downloadedBytes: Long, val totalBytes: Long) : UpdateState()
    data class ReadyToInstall(val info: UpdateInfo, val apkFile: File) : UpdateState()
    data class NeedsInstallPermission(val info: UpdateInfo, val apkFile: File) : UpdateState()
    data class Error(val message: String) : UpdateState()
}

/**
 * Inbuilt OTA Update Engine for Patrick's Keyboard.
 * Checks version.json directly on GitHub, downloads the compact APK with live progress,
 * requests unknown-source install permission when needed, and opens the Android installer.
 */
object AppUpdateManager {

    private const val VERSION_API_URL =
        "https://api.github.com/repos/abhipatrik/patricks-keyboard/contents/version.json"
    private const val VERSION_JSON_URL =
        "https://raw.githubusercontent.com/abhipatrik/patricks-keyboard/main/version.json"

    val RECENT_RELEASE_NOTES: List<ReleaseNote> = listOf(
        ReleaseNote(
            versionCode = 40,
            versionName = "1.2.2",
            title = "Alabaster Adaptive Light & Dark Theme",
            highlights = listOf(
                "Added Alabaster Adaptive under the Adaptive category — automatically switches strictly between crisp Alabaster Pearl Light and a matching slate-dark Alabaster Pearl Dark palette (without wallpaper color tinting)",
                "Added instant live Light/Dark mode detection inside both the keyboard service and settings app when toggling system dark mode"
            )
        ),
        ReleaseNote(
            versionCode = 39,
            versionName = "1.2.1",
            title = "New Frosted Glassmorphism App Icon",
            highlights = listOf(
                "Redesigned Patrick's Keyboard app icon in a clean frosted glassmorphism style with royal cobalt depth, Gaussian-blurred glass refraction, crisp white keys, and pure white adaptive background",
                "Engineered strictly inside the Android adaptive safe zone so circle, squircle, and teardrop launchers display the icon cleanly with zero clipping",
                "Updated all legacy launcher densities (mdpi through xxxhdpi) for sharp visuals at every screen size"
            )
        ),
        ReleaseNote(
            versionCode = 38,
            versionName = "1.2.0",
            title = "Smart Context Enter, Number Pad Switch & Nav-Mode Auto Lift",
            highlights = listOf(
                "Intelligent Enter key: inserts new line in chats, AI prompts, notes & multi-line apps (never hides keyboard), while video, payment, search & form apps execute Search / Done / Send / Go with matching icons and auto-hide keyboard",
                "Added a dedicated 3×3 Number Keypad switcher button on the special characters screen (tap to open clean Number Pad, tap ABC to return)",
                "Smart Gesture vs 3-Button navigation detection: gives Gesture Nav phones comfortable thumb lift even on first install while keeping 3-Button & OEM chin bars tight with zero extra slab"
            )
        ),
        ReleaseNote(
            versionCode = 37,
            versionName = "1.1.9",
            title = "Smart Bottom Padding & Adaptive Height Across All Phones",
            highlights = listOf(
                "Fixed double-counted bottom gap above 3-button and gesture navigation bars using real screen-overlap detection",
                "Removed blind navigation bar fallback that added ~48dp extra empty space on Samsung, OnePlus & budget phones",
                "Added smart screen-height scaling so shorter phones keep crisp compact proportions while tall phones stay unchanged"
            )
        ),
        ReleaseNote(
            versionCode = 36,
            versionName = "1.1.8",
            title = "Rich Luxury Open Animation, Privacy First & Blank-Field Suggestions",
            highlights = listOf(
                "Upgraded keyboard open animation with a visible, velvet sheet glide + subtle scale settle + staggered key grid & strip entrance",
                "Added dedicated Privacy First card inside About (100% offline typing, zero tracking/ads, local auto-expiring clipboard & no cloud backup)",
                "Restored smart starter suggestions when a text box is empty while keeping the one-tap clipboard paste chip intact"
            )
        ),
        ReleaseNote(
            versionCode = 35,
            versionName = "1.1.7",
            title = "About Page & Full Features Guide",
            highlights = listOf(
                "Added a new About sub-screen under Settings listing every feature inside Patrick's Keyboard",
                "Added Developer credit: Abhishek Patrick"
            )
        ),
        ReleaseNote(
            versionCode = 34,
            versionName = "1.1.6",
            title = "Startup Crash Hotfix",
            highlights = listOf(
                "Fixed immediate crash on opening the app and keyboard (added missing ACCESS_NETWORK_STATE permission and safe guard)",
                "Explicitly protected background update services and receivers in release builds"
            )
        ),
        ReleaseNote(
            versionCode = 33,
            versionName = "1.1.5",
            title = "Fixed Update Loop & Instant Notification Download",
            highlights = listOf(
                "Fixed old-version loop: every release now downloads from an immutable version-tagged URL (zero stale CDN cache)",
                "Added strict APK versionCode verification before install so an older version can never be installed by mistake",
                "Fixed notification panel 'Update' button: starts downloading immediately using expedited execution & explicit PendingIntent",
                "Opening the app no longer resets an active or completed notification download"
            )
        ),
        ReleaseNote(
            versionCode = 32,
            versionName = "1.1.4",
            title = "Luxury Open Glide & Ultra Battery Optimization",
            highlights = listOf(
                "Silky-smooth luxury keyboard open & close glide animation with custom quintic-out deceleration curve",
                "Synchronized staggered micro-lift entrance on key grid and suggestion strip (zero jank at 60/120Hz)",
                "RAM-cached personal words, bigrams, trigrams & clipboard history — eliminates per-keystroke disk and JSON parsing",
                "Smart suggestion & strip deduplication skips duplicate prediction work and unnecessary view rebuilds",
                "Battery-aware networking: offline guard + 10-minute typing check throttle + requires-battery-not-low background job",
                "Optimized GPU DisplayList rendering & lighter audio mixer footprint with zero changes to features or visual feel"
            )
        ),
        ReleaseNote(
            versionCode = 31,
            versionName = "1.1.3",
            title = "Key Sound Cleanup & Zero-Cache Update Checks",
            highlights = listOf(
                "Clean 'Key Sound' naming and original wording across every screen and label",
                "Zero-cache update check via GitHub Contents API (automatic raw fallback) to eliminate the ~5-minute CDN delay",
                "Added repository push workflow (.github/workflows/push-update.yml) ready for instant push notifications once Firebase is linked"
            )
        ),
        ReleaseNote(
            versionCode = 30,
            versionName = "1.1.2",
            title = "Smart Dialer & Email Mode, Accurate Glide & Minimal Studio",
            highlights = listOf(
                "Major Glide typing fix: full untruncated swipe path + strict monotonic waypoint & direction-cosine scoring for accurate words",
                "Automatic neat dialer-style number/phone/decimal keypad in numeric fields",
                "Automatic smart email recommendations (@, @gmail.com, .com & domain completion) in email fields",
                "Suggestion strip stays completely blank on empty fields — shows one-tap clipboard paste chip when text was recently copied",
                "Clean morphing 'Move cursor' overlay when holding spacebar (no special characters)",
                "Home screen cleaned: removed Live Preview, test box, green status pill & subtitle; Enable/Select buttons show only when inactive",
                "Scroll position preserved when returning from any settings sub-screen, copy icon added on clipboard entries, Popup Morph defaulted OFF, and clutter toggles hidden"
            )
        ),
        ReleaseNote(
            versionCode = 29,
            versionName = "1.1.1",
            title = "Instant Popups, Slide Settings & In-Notification Updates",
            highlights = listOf(
                "Key popups now snap instantaneously to every pressed key during fast typing with a crisp in-place morph pulse",
                "Background JobScheduler checks automatically even when the app is closed (every 15m + 2m while typing)",
                "Update notification shows ONLY the Update button (zero What's New) — tapping it downloads directly in the notification bar with progress and shows an Install button when done",
                "What's New now appears only inside the app and shows only the current version inside the new Updates page",
                "All 8 settings categories now open as smooth slide-in sub-screens with a top Back button",
                "Disabled app backup (allowBackup=false) for stronger keyboard & clipboard privacy"
            )
        ),
        ReleaseNote(
            versionCode = 28,
            versionName = "1.1.0",
            title = "Major Upgrade: Morph Popups, 2D Cursor, Clipboard & Smart Settings",
            highlights = listOf(
                "Faster typing accuracy boost: nearest-edge hit detection, proper Shift+Key chord support & stricter Glide guard",
                "Smooth morph spring transition on floating key popups (pop-in, key-to-key glide morph, shrink+fade release)",
                "Enter key now inserts a clean new line everywhere (WhatsApp won't hide keyboard on Enter!) — toggleable in settings",
                "2D Spacebar Trackpad cursor moves UP, DOWN, LEFT & RIGHT smoothly",
                "Inbuilt Clipboard Manager (long-press Emoji or Clips tab) with Pin, Delete, Clear & auto-delete timer (15m–7d / Never)",
                "Smarter predictions: on-device user trigram learning, stronger context ranking & Hinglish sentence boost",
                "All settings smartly reorganized into 7 sleek collapsible sub-settings categories"
            )
        ),
        ReleaseNote(
            versionCode = 27,
            versionName = "1.0.26",
            title = "Adaptive Light & Dark Glass Dial Sliders",
            highlights = listOf(
                "All 5 optical liquid-glass dial sliders now automatically switch between frosted white (Light Mode) and obsidian black (Dark Mode)",
                "Light mode dials feature crisp dark slate ticks, optical cyan/orange prism refraction, and high-contrast amber gold needle & readout"
            )
        ),
        ReleaseNote(
            versionCode = 26,
            versionName = "1.0.25",
            title = "WhatsApp Corner Fix & Permanent Update Alert",
            highlights = listOf(
                "Automatically switches to a seamless flat top edge in WhatsApp & WhatsApp Business (eliminates white corner triangles) while keeping 24dp rounded corners in all other apps",
                "Added permanent ongoing update notification pinned in the notification panel with ONLY an 'Update' button until you update",
                "Auto-checks every 15 minutes in the background and clears the notification the instant the new update installs"
            )
        ),
        ReleaseNote(
            versionCode = 25,
            versionName = "1.0.24",
            title = "Transparent Rounded Corner Edges",
            highlights = listOf(
                "Added dedicated translucent IME window theme with PixelFormat.TRANSPARENT",
                "Clears DecorView, content, inputArea, and every ancestor wrapper view inside the IME window",
                "Disabled Android navigation bar contrast scrim & dim behind window"
            )
        ),
        ReleaseNote(
            versionCode = 24,
            versionName = "1.0.23",
            title = "Unclipped Top-Row Key Popups",
            highlights = listOf(
                "Fixed first-row (QWERTY & number row) key popups using a floating overlay PopupWindow so they never get clipped",
                "Removed the 420ms early hide timer — popups now stay visible the entire time you hold a key until release",
                "Added subtle border contrast so popups stay crisp over both light and dark apps"
            )
        ),
        ReleaseNote(
            versionCode = 23,
            versionName = "1.0.22",
            title = "All Sliders Upgraded to Glass Dial",
            highlights = listOf(
                "Upgraded Key Height, Corner Softness, Bottom Lift, and Suggestion Strip Height to match the Key Sound Volume optical liquid-glass ruler dial",
                "Each dial has custom tick spacing, smooth drag sensitivity, tap-to-nudge steps, and crisp tabular gold readouts"
            )
        ),
        ReleaseNote(
            versionCode = 22,
            versionName = "1.0.21",
            title = "Adjustable Suggestion Strip Height",
            highlights = listOf(
                "Added Suggestion Strip Height slider (22–56 dp) right under Show Suggestion Strip",
                "Suggestion text & dividers scale smoothly across compact and tall strip sizes",
                "Updates live on the open keyboard with zero restart"
            )
        ),
        ReleaseNote(
            versionCode = 21,
            versionName = "1.0.20",
            title = "Optical Glass Dial & Haptics Revert",
            highlights = listOf(
                "Redesigned Key Sound Volume slider as an optical liquid-glass ruler dial with prism edge refraction & glowing gold needle",
                "Tap left/right to nudge ±5% or drag smoothly with live audio preview",
                "Reverted Haptic engine and Off / Light / Crisp / Strong preset row back to v1.0.18"
            )
        ),
        ReleaseNote(
            versionCode = 20,
            versionName = "1.0.19",
            title = "Adjustable Haptic Strength",
            highlights = listOf(
                "Added smooth Haptic Strength slider (5%–100%) with live vibration preview",
                "Uses continuous LRA primitive scaling on Android 11+ & amplitude control on Android 8+",
                "Preset chips (Off / Light / Crisp / Strong) automatically match tuned strengths"
            )
        ),
        ReleaseNote(
            versionCode = 19,
            versionName = "1.0.18",
            title = "What's New History & Sound Volume Control",
            highlights = listOf(
                "Shows an automatic 'What's New' popup right after updating to a new version",
                "Keeps full changelog visible during download & install in the update popup",
                "Added a dedicated 'History' release notes viewer inside APP UPDATES",
                "Added Key Sound Volume slider (5%–100%) with live preview tap"
            )
        ),
        ReleaseNote(
            versionCode = 18,
            versionName = "1.0.17",
            title = "5-Layer Smart Engine & 935K Dictionary",
            highlights = listOf(
                "5-Layer prediction engine with adaptive on-device user bigram learning",
                "30,053 real Web + Hinglish bigrams & 323 mined trigrams",
                "Phonetic, consonant-skeleton, repeat-char, split-space & 2-error spatial typo recovery",
                "Expanded offline lexicon to 935,717 real words (586K English + 354K Hinglish)"
            )
        ),
        ReleaseNote(
            versionCode = 17,
            versionName = "1.0.16",
            title = "20x Dictionary Expansion",
            highlights = listOf(
                "Expanded offline English + Hinglish dictionary to 560,005 real words",
                "Zero-lag two-tier background packed binary index (~8.7MB RAM)"
            )
        ),
        ReleaseNote(
            versionCode = 16,
            versionName = "1.0.15",
            title = "Startup Update Notification Popup",
            highlights = listOf(
                "Automatic 'New Update Available' popup dialog on app launch",
                "Live download progress bar with Update Now / Install / Allow / Later buttons"
            )
        ),
        ReleaseNote(
            versionCode = 15,
            versionName = "1.0.14",
            title = "Rounded Top Corners",
            highlights = listOf(
                "Smooth 24dp rounded top-left & top-right corners on the keyboard panel",
                "Transparent outer corners with bottom edge flush above the navigation bar"
            )
        ),
        ReleaseNote(
            versionCode = 14,
            versionName = "1.0.13",
            title = "Corner Softness Fix",
            highlights = listOf(
                "Removed hard clamp so Corner Softness works smoothly from 0dp square to 22dp pill"
            )
        ),
        ReleaseNote(
            versionCode = 13,
            versionName = "1.0.12",
            title = "Real Dictionary & SHARK2 Glide Typing",
            highlights = listOf(
                "Bundled 27K English + Hinglish dictionary & bigrams offline",
                "SHARK2-style Location + Shape + proportional Waypoint glide decoder",
                "Historical swipe sampling & tap-to-replace alternate glide word"
            )
        ),
        ReleaseNote(
            versionCode = 12,
            versionName = "1.0.11",
            title = "Compact Enter Icon Key",
            highlights = listOf(
                "Shrank Return key to Backspace width & replaced text with a clean ↵ icon"
            )
        ),
        ReleaseNote(
            versionCode = 11,
            versionName = "1.0.10",
            title = "Full-Width zxcvbnm Row",
            highlights = listOf(
                "Fixed side blank margin on shift + zxcvbnm + backspace row"
            )
        )
    )

    fun currentVersionNote(): ReleaseNote {
        return RECENT_RELEASE_NOTES.firstOrNull { it.versionCode == BuildConfig.VERSION_CODE }
            ?: RECENT_RELEASE_NOTES.first()
    }

    private fun fetchVersionJson(urlStr: String, acceptRawApi: Boolean): String? {
        var conn: HttpURLConnection? = null
        return try {
            val url = URL("$urlStr?t=${System.currentTimeMillis()}")
            conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 9_000
                readTimeout = 9_000
                useCaches = false
                setRequestProperty("Cache-Control", "no-cache, no-store")
                setRequestProperty("Pragma", "no-cache")
                if (acceptRawApi) {
                    setRequestProperty("Accept", "application/vnd.github.raw+json")
                    setRequestProperty("User-Agent", "PatricksKeyboard-Updater")
                }
            }
            if (conn.responseCode in 200..299) {
                conn.inputStream.bufferedReader().use { it.readText() }
            } else {
                null
            }
        } catch (_: Throwable) {
            null
        } finally {
            conn?.disconnect()
        }
    }

    suspend fun checkForUpdate(): UpdateState = withContext(Dispatchers.IO) {
        try {
            // Try GitHub Contents API first (near-instant, bypasses ~5m raw CDN cache), fallback to raw
            val body = fetchVersionJson(VERSION_API_URL, acceptRawApi = true)
                ?: fetchVersionJson(VERSION_JSON_URL, acceptRawApi = false)
                ?: return@withContext UpdateState.Error("Unable to reach update server")

            val json = JSONObject(body)
            val remoteCode = json.getInt("versionCode")
            val remoteName = json.getString("versionName")
            val apkUrl = json.getString("apkUrl")
            val changelog = json.optString("changelog", "Bug fixes and improvements.")

            if (remoteCode > BuildConfig.VERSION_CODE) {
                UpdateState.Available(
                    UpdateInfo(
                        versionCode = remoteCode,
                        versionName = remoteName,
                        apkUrl = apkUrl,
                        changelog = changelog
                    )
                )
            } else {
                UpdateState.UpToDate
            }
        } catch (e: Exception) {
            UpdateState.Error(e.localizedMessage ?: "Unable to check for updates")
        }
    }

    suspend fun downloadUpdate(
        context: Context,
        info: UpdateInfo,
        emitProgressOnMain: Boolean = true,
        onProgress: (downloaded: Long, total: Long, percent: Int) -> Unit
    ): Result<File> = withContext(Dispatchers.IO) {
        val updateDir = File(context.cacheDir, "updates").apply { mkdirs() }
        // Clean up stale cached APKs from older releases
        updateDir.listFiles()?.forEach { f ->
            if (f.name != "PatricksKeyboard-${info.versionCode}-${info.versionName}.apk") {
                f.delete()
            }
        }
        val outFile = File(updateDir, "PatricksKeyboard-${info.versionCode}-${info.versionName}.apk")

        // Build candidate URLs: primary first, then immutable version tag URL as zero-cache safety net
        val tagUrl = "https://raw.githubusercontent.com/abhipatrik/patricks-keyboard/v${info.versionName}/PatricksKeyboard.apk"
        val candidateUrls = buildList {
            add(info.apkUrl)
            if (info.apkUrl != tagUrl) add(tagUrl)
        }.distinct()

        var lastError: Exception = Exception("Download failed")
        for (candidate in candidateUrls) {
            var conn: HttpURLConnection? = null
            try {
                if (outFile.exists()) outFile.delete()
                val resolvedUrl = followRedirects(candidate)
                conn = (URL(resolvedUrl).openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 15_000
                    readTimeout = 30_000
                    useCaches = false
                    instanceFollowRedirects = true
                    setRequestProperty("Cache-Control", "no-cache, no-store")
                    setRequestProperty("Pragma", "no-cache")
                    setRequestProperty("User-Agent", "PatricksKeyboard-Updater")
                }
                val code = conn.responseCode
                if (code !in 200..299) {
                    lastError = Exception("Download failed (HTTP $code)")
                    continue
                }

                val total = conn.contentLengthLong.coerceAtLeast(-1L)
                var downloaded = 0L
                val buffer = ByteArray(16 * 1024)

                conn.inputStream.use { input ->
                    FileOutputStream(outFile).use { output ->
                        var read = input.read(buffer)
                        var lastPct = -1
                        while (read != -1) {
                            output.write(buffer, 0, read)
                            downloaded += read
                            val pct = if (total > 0) ((downloaded * 100L) / total).toInt().coerceIn(0, 100) else -1
                            if (pct != lastPct || total <= 0) {
                                lastPct = pct
                                if (emitProgressOnMain) {
                                    withContext(Dispatchers.Main) {
                                        onProgress(downloaded, total, pct)
                                    }
                                } else {
                                    onProgress(downloaded, total, pct)
                                }
                            }
                            read = input.read(buffer)
                        }
                        output.flush()
                    }
                }

                if (outFile.length() < 100_000L) {
                    outFile.delete()
                    lastError = Exception("Downloaded APK appears incomplete")
                    continue
                }

                // STRICT VERSION VERIFICATION: never let a stale CDN APK enter the installer!
                val downloadedCode = readApkVersionCode(context, outFile)
                if (downloadedCode > 0 && downloadedCode < info.versionCode) {
                    outFile.delete()
                    lastError = Exception("Server served older APK (code $downloadedCode < ${info.versionCode})")
                    continue
                }

                return@withContext Result.success(outFile)
            } catch (e: Exception) {
                if (outFile.exists()) outFile.delete()
                lastError = e
            } finally {
                conn?.disconnect()
            }
        }
        Result.failure(lastError)
    }

    private fun readApkVersionCode(context: Context, apkFile: File): Int {
        return try {
            val pkgInfo = context.packageManager.getPackageArchiveInfo(apkFile.absolutePath, 0) ?: return -1
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                pkgInfo.longVersionCode.toInt()
            } else {
                @Suppress("DEPRECATION")
                pkgInfo.versionCode
            }
        } catch (_: Throwable) {
            -1
        }
    }

    private fun followRedirects(initialUrl: String): String {
        var urlStr = initialUrl
        repeat(6) {
            val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                requestMethod = "GET"
                useCaches = false
                connectTimeout = 10_000
                readTimeout = 10_000
                setRequestProperty("Cache-Control", "no-cache, no-store")
                setRequestProperty("Pragma", "no-cache")
            }
            val code = conn.responseCode
            val loc = conn.getHeaderField("Location")
            conn.disconnect()
            if (code in 300..399 && !loc.isNullOrBlank()) {
                urlStr = URL(URL(urlStr), loc).toString()
            } else {
                return urlStr
            }
        }
        return urlStr
    }

    fun canInstallPackages(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.packageManager.canRequestPackageInstalls()
        } else {
            true
        }
    }

    fun openInstallPermissionSettings(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val intent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}")
            ).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        }
    }

    fun launchInstaller(context: Context, apkFile: File) {
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            apkFile
        )
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(intent)
    }
}
