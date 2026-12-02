package xyz.nextalone.nagram.helper

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.util.TypedValue
import android.view.Gravity
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.FileProvider
import org.json.JSONObject
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.ApplicationLoader
import org.telegram.messenger.BuildConfig
import org.telegram.messenger.FileLog
import org.telegram.ui.ActionBar.AlertDialog
import org.telegram.ui.ActionBar.Theme
import org.telegram.ui.Components.LayoutHelper
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.lang.ref.WeakReference
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.atomic.AtomicBoolean

object MediaTokUpdater {

    private const val PREFS_NAME = "mediatok_prefs"
    private const val KEY_AUTO_CHECK = "mt_updater_auto_check_v1"
    private const val KEY_INSTALLED_TAG = "mt_updater_installed_tag"
    private const val KEY_PENDING_TAG = "mt_updater_pending_tag"
    private const val KEY_PENDING_BUILD_TS = "mt_updater_pending_build_ts"
    private const val KEY_PENDING_PRE_INSTALL_TIME = "mt_updater_pending_pre_install_time"
    private const val KEY_LAST_TAG = "mt_updater_last_tag"
    private const val KEY_LAST_NOTES = "mt_updater_last_notes"
    private const val KEY_LAST_VERSION = "mt_updater_last_version"

    private const val LATEST_RELEASE_API =
        "https://api.github.com/repos/ownersavesociety/MediaTok-Android/releases/latest"
    private const val MAX_APK_BYTES = 250L * 1024L * 1024L
    private const val MIN_APK_BYTES = 100L * 1024L

    private val startupChecked = AtomicBoolean(false)
    private val checkInFlight = AtomicBoolean(false)
    private val downloadInFlight = AtomicBoolean(false)

    data class ReleaseInfo(
        val tagName: String,
        val displayVersion: String,
        val changelog: String,
        val publishedAtMs: Long,
        val apkName: String,
        val apkUrl: String,
        val apkSizeBytes: Long,
        val apkSha256: String = ""
    )

    private fun prefs(): SharedPreferences =
        ApplicationLoader.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private fun isActivityAlive(activity: Activity?): Boolean =
        activity != null && !activity.isFinishing && !activity.isDestroyed

    @JvmStatic
    fun isAutoCheckEnabled(): Boolean {
        val sp = prefs()
        if (sp.contains(KEY_AUTO_CHECK)) {
            return sp.getBoolean(KEY_AUTO_CHECK, true)
        }
        return tw.nekomimi.nekogram.NekoXConfig.autoUpdateReleaseChannel != 0
    }

    @JvmStatic
    fun setAutoCheckEnabled(enabled: Boolean) {
        val sp = prefs()
        if (!sp.contains(KEY_AUTO_CHECK) || sp.getBoolean(KEY_AUTO_CHECK, true) != enabled) {
            sp.edit().putBoolean(KEY_AUTO_CHECK, enabled).apply()
        }
        val curChannel = tw.nekomimi.nekogram.NekoXConfig.autoUpdateReleaseChannel
        if (!enabled && curChannel != 0) {
            tw.nekomimi.nekogram.NekoXConfig.setAutoUpdateReleaseChannel(0)
        } else if (enabled && curChannel == 0) {
            tw.nekomimi.nekogram.NekoXConfig.setAutoUpdateReleaseChannel(1)
        }
    }

    @JvmStatic
    fun checkOnStartup(activity: Activity?) {
        if (!isActivityAlive(activity)) return
        if (!isAutoCheckEnabled()) return
        if (!startupChecked.compareAndSet(false, true)) return
        checkForUpdate(activity, manual = false)
    }

    @JvmStatic
    fun checkForUpdate(activity: Activity?, manual: Boolean) {
        if (!isActivityAlive(activity)) return
        if (!checkInFlight.compareAndSet(false, true)) {
            if (manual) toast("Проверка обновлений уже выполняется…")
            return
        }
        val actRef = WeakReference(activity)
        if (manual) toast("Проверяем наличие обновлений…")

        Thread({
            try {
                val release = fetchLatestRelease()
                if (release == null) {
                    if (manual) {
                        AndroidUtilities.runOnUIThread {
                            toast("Не удалось проверить обновления. Попробуйте позже.")
                        }
                    }
                    return@Thread
                }

                prefs().edit()
                    .putString(KEY_LAST_TAG, release.tagName)
                    .putString(KEY_LAST_VERSION, release.displayVersion)
                    .putString(KEY_LAST_NOTES, release.changelog)
                    .apply()

                val newer = isRemoteNewer(release)
                AndroidUtilities.runOnUIThread {
                    val act = actRef.get()
                    if (!isActivityAlive(act) || act == null) return@runOnUIThread
                    if (newer) {
                        showUpdateAvailableDialog(act, release)
                    } else if (manual) {
                        AlertDialog.Builder(act)
                            .setTitle("Обновление MediaTok")
                            .setMessage("У вас установлена актуальная версия MediaTok (${currentVersionLabel()}).")
                            .setNeutralButton("Что нового") { _, _ ->
                                showWhatsNewDialog(act, release.displayVersion, release.changelog)
                            }
                            .setPositiveButton("OK", null)
                            .show()
                    }
                }
            } catch (e: Throwable) {
                FileLog.e(e)
                if (manual) {
                    AndroidUtilities.runOnUIThread {
                        toast("Ошибка проверки обновлений: ${e.message ?: "нет сети"}")
                    }
                }
            } finally {
                checkInFlight.set(false)
            }
        }, "MediaTokUpdater").start()
    }

    @JvmStatic
    fun openUpdateSettingsDialog(activity: Activity?) {
        if (!isActivityAlive(activity) || activity == null) return
        val ctx = activity

        val root = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            val pad = AndroidUtilities.dp(20f)
            setPadding(pad, AndroidUtilities.dp(12f), pad, AndroidUtilities.dp(8f))
        }

        val verText = TextView(ctx).apply {
            text = "Текущая версия: MediaTok ${currentVersionLabel()}"
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14f)
            setTextColor(Theme.getColor(Theme.key_dialogTextBlack))
            setTypeface(Typeface.DEFAULT_BOLD)
        }
        root.addView(verText, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0f, 0f, 0f, 6f))

        val lastTag = prefs().getString(KEY_LAST_VERSION, "").orEmpty()
        val subText = TextView(ctx).apply {
            text = if (lastTag.isNotBlank()) {
                "Последний известный выпуск: $lastTag"
            } else {
                "Проверка новых версий при входе в приложение."
            }
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13f)
            setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText))
        }
        root.addView(subText, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0f, 0f, 0f, 12f))

        val autoCheckBox = CheckBox(ctx).apply {
            text = "Проверять при запуске"
            isChecked = isAutoCheckEnabled()
            setTextColor(Theme.getColor(Theme.key_dialogTextBlack))
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14.5f)
            setOnCheckedChangeListener { _, checked ->
                setAutoCheckEnabled(checked)
            }
        }
        root.addView(autoCheckBox, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0f, 0f, 0f, 12f))

        var dialogRef: AlertDialog? = null

        val infoBtn = TextView(ctx).apply {
            text = "ⓘ  Что нового в последнем выпуске"
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14f)
            setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlueText))
            setPadding(AndroidUtilities.dp(10f), AndroidUtilities.dp(10f), AndroidUtilities.dp(10f), AndroidUtilities.dp(10f))
            background = Theme.createSelectorDrawable(
                Theme.getColor(Theme.key_listSelector),
                Theme.RIPPLE_MASK_ROUNDRECT_6DP
            )
            isClickable = true
            setOnClickListener {
                val cachedVer = prefs().getString(KEY_LAST_VERSION, "").orEmpty()
                val cachedNotes = prefs().getString(KEY_LAST_NOTES, "").orEmpty()
                if (cachedNotes.isNotBlank()) {
                    showWhatsNewDialog(ctx, cachedVer.ifBlank { currentVersionLabel() }, cachedNotes)
                } else {
                    toast("Загружаем описание последнего выпуска…")
                    val actRef = WeakReference(ctx)
                    Thread {
                        val rel = try { fetchLatestRelease() } catch (_: Throwable) { null }
                        AndroidUtilities.runOnUIThread {
                            val act = actRef.get()
                            if (!isActivityAlive(act) || act == null) return@runOnUIThread
                            if (rel != null) {
                                prefs().edit()
                                    .putString(KEY_LAST_TAG, rel.tagName)
                                    .putString(KEY_LAST_VERSION, rel.displayVersion)
                                    .putString(KEY_LAST_NOTES, rel.changelog)
                                    .apply()
                                showWhatsNewDialog(act, rel.displayVersion, rel.changelog)
                            } else {
                                toast("Не удалось загрузить список изменений")
                            }
                        }
                    }.start()
                }
            }
        }
        root.addView(infoBtn, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT))

        val dlg = AlertDialog.Builder(ctx)
            .setTitle("Обновление")
            .setView(root)
            .setPositiveButton("Проверить сейчас") { _, _ ->
                dialogRef?.dismiss()
                checkForUpdate(ctx, manual = true)
            }
            .setNegativeButton("Закрыть", null)
            .create()
        dialogRef = dlg
        dlg.show()
    }

    private fun showWhatsNewDialog(activity: Activity, version: String, notes: String) {
        if (!isActivityAlive(activity)) return
        val scroll = ScrollView(activity).apply {
            val pad = AndroidUtilities.dp(20f)
            setPadding(pad, AndroidUtilities.dp(10f), pad, AndroidUtilities.dp(4f))
        }
        val tv = TextView(activity).apply {
            text = notes.ifBlank { "Улучшения стабильности, скорости работы и безопасности." }
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14f)
            setTextColor(Theme.getColor(Theme.key_dialogTextBlack))
            setLineSpacing(AndroidUtilities.dp(2f).toFloat(), 1.0f)
        }
        scroll.addView(tv)

        AlertDialog.Builder(activity)
            .setTitle("Что нового — $version")
            .setView(scroll)
            .setPositiveButton("Понятно", null)
            .show()
    }

    private fun showUpdateAvailableDialog(activity: Activity, release: ReleaseInfo) {
        if (!isActivityAlive(activity)) return
        val scroll = ScrollView(activity)
        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            val pad = AndroidUtilities.dp(20f)
            setPadding(pad, AndroidUtilities.dp(10f), pad, AndroidUtilities.dp(6f))
        }
        scroll.addView(root)

        val metaPill = TextView(activity).apply {
            val sizeLabel = formatFileSize(release.apkSizeBytes)
            text = if (sizeLabel.isNotBlank()) {
                "MediaTok ${release.displayVersion}  •  $sizeLabel"
            } else {
                "MediaTok ${release.displayVersion}"
            }
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13.5f)
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlueText))
            setPadding(AndroidUtilities.dp(12f), AndroidUtilities.dp(7f), AndroidUtilities.dp(12f), AndroidUtilities.dp(7f))
            background = GradientDrawable().apply {
                cornerRadius = AndroidUtilities.dp(8f).toFloat()
                setColor((Theme.getColor(Theme.key_windowBackgroundWhiteBlueText) and 0x00FFFFFF) or 0x1A000000)
            }
        }
        root.addView(metaPill, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, 0f, 0f, 0f, 12f))

        val header = TextView(activity).apply {
            text = "Что нового"
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14f)
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(Theme.getColor(Theme.key_dialogTextBlack))
        }
        root.addView(header, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0f, 0f, 0f, 6f))

        val notesView = TextView(activity).apply {
            text = release.changelog.ifBlank { "Исправления ошибок, оптимизация работы и новые возможности MediaTok." }
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14f)
            setTextColor(Theme.getColor(Theme.key_dialogTextBlack))
            setLineSpacing(AndroidUtilities.dp(2f).toFloat(), 1.0f)
        }
        root.addView(notesView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT))

        AlertDialog.Builder(activity)
            .setTitle("Доступно обновление")
            .setView(scroll)
            .setPositiveButton("Обновить") { _, _ ->
                downloadAndInstall(activity, release)
            }
            .setNegativeButton("Позже", null)
            .show()
    }

    private fun downloadAndInstall(activity: Activity, release: ReleaseInfo) {
        if (!isActivityAlive(activity)) return
        if (!downloadInFlight.compareAndSet(false, true)) {
            toast("Загрузка обновления уже идёт…")
            return
        }

        val cancelled = AtomicBoolean(false)
        val actRef = WeakReference(activity)

        val box = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            val pad = AndroidUtilities.dp(20f)
            setPadding(pad, AndroidUtilities.dp(12f), pad, AndroidUtilities.dp(8f))
        }
        val statusTv = TextView(activity).apply {
            text = "Подготовка загрузки…"
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14f)
            setTextColor(Theme.getColor(Theme.key_dialogTextBlack))
        }
        val progressBar = ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progress = 0
            isIndeterminate = true
        }
        box.addView(statusTv, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0f, 0f, 0f, 10f))
        box.addView(progressBar, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT))

        val progressDialog = AlertDialog.Builder(activity)
            .setTitle("Загрузка обновления")
            .setView(box)
            .setNegativeButton("Отмена") { _, _ ->
                cancelled.set(true)
            }
            .create()
        progressDialog.setCanceledOnTouchOutside(false)
        progressDialog.setOnCancelListener { cancelled.set(true) }
        progressDialog.show()

        Thread({
            val ctx = ApplicationLoader.applicationContext
            val updatesDir = File(ctx.cacheDir, "updates").apply { if (!exists()) mkdirs() }
            val outFile = File(updatesDir, "MediaTok-update.apk")
            if (outFile.exists()) outFile.delete()

            try {
                val conn = openAllowedHttpsConnection(release.apkUrl)
                try {
                    val code = conn.responseCode
                    if (code !in 200..299) {
                        throw IllegalStateException("HTTP $code")
                    }
                    val contentLen = conn.getHeaderField("Content-Length")?.toLongOrNull()
                        ?: release.apkSizeBytes
                    if (contentLen > MAX_APK_BYTES) {
                        throw IllegalStateException("Файл слишком большой")
                    }

                    var downloaded = 0L
                    var lastUiMs = 0L
                    val buf = ByteArray(32 * 1024)
                    BufferedInputStream(conn.inputStream).use { input ->
                        FileOutputStream(outFile).use { output ->
                            while (true) {
                                if (cancelled.get()) {
                                    throw InterruptedException("cancelled")
                                }
                                val read = input.read(buf)
                                if (read <= 0) break
                                output.write(buf, 0, read)
                                downloaded += read
                                if (downloaded > MAX_APK_BYTES) {
                                    throw IllegalStateException("Превышен размер файла")
                                }
                                val now = System.currentTimeMillis()
                                if (now - lastUiMs >= 120L) {
                                    lastUiMs = now
                                    val dlSnap = downloaded
                                    val totalSnap = contentLen
                                    AndroidUtilities.runOnUIThread {
                                        if (!isActivityAlive(actRef.get()) || !progressDialog.isShowing) return@runOnUIThread
                                        if (totalSnap > 0L) {
                                            val pct = ((dlSnap * 100L) / totalSnap).toInt().coerceIn(0, 100)
                                            progressBar.isIndeterminate = false
                                            progressBar.progress = pct
                                            statusTv.text = "Загружено ${formatFileSize(dlSnap)} из ${formatFileSize(totalSnap)} ($pct%)"
                                        } else {
                                            statusTv.text = "Загружено ${formatFileSize(dlSnap)}…"
                                        }
                                    }
                                }
                            }
                            output.flush()
                        }
                    }

                    if (!isValidApkFile(outFile)) {
                        outFile.delete()
                        throw IllegalStateException("Файл обновления повреждён")
                    }

                    if (release.apkSha256.isNotEmpty()) {
                        val actualSha = computeFileSha256(outFile)
                        if (!actualSha.equals(release.apkSha256, ignoreCase = true)) {
                            outFile.delete()
                            throw IllegalStateException("Контрольная сумма APK (SHA-256) не совпала")
                        }
                    }

                    AndroidUtilities.runOnUIThread {
                        val act = actRef.get()
                        if (isActivityAlive(act)) {
                            try { if (progressDialog.isShowing) progressDialog.dismiss() } catch (_: Throwable) {}
                            if (act != null) {
                                val preInstallTime = currentPkgLastUpdateTime()
                                prefs().edit()
                                    .putString(KEY_PENDING_TAG, release.tagName)
                                    .putLong(KEY_PENDING_BUILD_TS, BuildConfig.BUILD_TIMESTAMP)
                                    .putLong(KEY_PENDING_PRE_INSTALL_TIME, preInstallTime)
                                    .apply()
                                launchApkInstaller(act, outFile)
                            }
                        }
                    }
                } finally {
                    conn.disconnect()
                }
            } catch (_: InterruptedException) {
                if (outFile.exists()) outFile.delete()
                AndroidUtilities.runOnUIThread {
                    if (isActivityAlive(actRef.get())) {
                        try { if (progressDialog.isShowing) progressDialog.dismiss() } catch (_: Throwable) {}
                    }
                    toast("Загрузка обновления отменена")
                }
            } catch (e: Throwable) {
                FileLog.e(e)
                if (outFile.exists()) outFile.delete()
                AndroidUtilities.runOnUIThread {
                    if (isActivityAlive(actRef.get())) {
                        try { if (progressDialog.isShowing) progressDialog.dismiss() } catch (_: Throwable) {}
                    }
                    toast("Не удалось загрузить обновление: ${e.message ?: "ошибка сети"}")
                }
            } finally {
                downloadInFlight.set(false)
            }
        }, "MediaTokUpdaterDL").start()
    }

    private fun computeFileSha256(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(32 * 1024)
        FileInputStream(file).use { fis ->
            while (true) {
                val read = fis.read(buf)
                if (read <= 0) break
                md.update(buf, 0, read)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    private fun currentPkgLastUpdateTime(): Long {
        return try {
            val ctx = ApplicationLoader.applicationContext
            @Suppress("DEPRECATION")
            val pi = ctx.packageManager.getPackageInfo(ctx.packageName, 0)
            pi.lastUpdateTime
        } catch (_: Throwable) {
            0L
        }
    }

    private fun promotePendingInstallIfNeeded() {
        val sp = prefs()
        val pendingTag = sp.getString(KEY_PENDING_TAG, "").orEmpty()
        if (pendingTag.isEmpty()) return
        val pendingBuildTs = sp.getLong(KEY_PENDING_BUILD_TS, 0L)
        val pendingPreTime = sp.getLong(KEY_PENDING_PRE_INSTALL_TIME, 0L)
        val curUpdateTime = currentPkgLastUpdateTime()
        val pkgUpdated = pendingPreTime > 0L && curUpdateTime > pendingPreTime
        val buildChanged = pendingBuildTs != 0L && BuildConfig.BUILD_TIMESTAMP != pendingBuildTs
        if (pkgUpdated || buildChanged) {
            sp.edit()
                .putString(KEY_INSTALLED_TAG, pendingTag)
                .remove(KEY_PENDING_TAG)
                .remove(KEY_PENDING_BUILD_TS)
                .remove(KEY_PENDING_PRE_INSTALL_TIME)
                .apply()
        }
    }

    private fun isValidApkFile(file: File): Boolean {
        if (!file.exists() || file.length() < MIN_APK_BYTES) return false
        return try {
            val magic = ByteArray(2)
            val read = FileInputStream(file).use { it.read(magic) }
            read == 2 && magic[0] == 0x50.toByte() && magic[1] == 0x4B.toByte()
        } catch (_: Throwable) {
            false
        }
    }

    private fun launchApkInstaller(activity: Activity, apkFile: File) {
        if (!isActivityAlive(activity)) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val canInstall = try {
                activity.packageManager.canRequestPackageInstalls()
            } catch (_: Throwable) {
                true
            }
            if (!canInstall) {
                AlertDialog.Builder(activity)
                    .setTitle("Разрешение на установку")
                    .setMessage("Чтобы установить обновление, разрешите установку приложений из этого источника для MediaTok.")
                    .setPositiveButton("Открыть настройки") { _, _ ->
                        try {
                            val permIntent = Intent(
                                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                                Uri.parse("package:" + activity.packageName)
                            )
                            activity.startActivity(permIntent)
                        } catch (e: Throwable) {
                            FileLog.e(e)
                            toast("Не удалось открыть настройки разрешений")
                        }
                    }
                    .setNeutralButton("Установить") { _, _ ->
                        startInstallIntent(activity, apkFile)
                    }
                    .setNegativeButton("Отмена", null)
                    .show()
                return
            }
        }
        startInstallIntent(activity, apkFile)
    }

    private fun startInstallIntent(activity: Activity, apkFile: File) {
        try {
            val uri = FileProvider.getUriForFile(
                activity,
                ApplicationLoader.getApplicationId() + ".provider",
                apkFile
            )
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            activity.startActivity(intent)
        } catch (e: Throwable) {
            FileLog.e(e)
            toast("Не удалось открыть установщик: ${e.message ?: "ошибка"}")
        }
    }

    private fun fetchLatestRelease(): ReleaseInfo? {
        val conn = openAllowedHttpsConnection(LATEST_RELEASE_API, acceptGithubJson = true)
        return try {
            val code = conn.responseCode
            if (code !in 200..299) return null
            val body = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            val json = JSONObject(body)
            val tag = json.optString("tag_name", "").trim()
            if (tag.isEmpty()) return null
            val title = json.optString("name", "").trim()
            val rawNotes = json.optString("body", "").trim()
            val publishedMs = parseIso8601Utc(json.optString("published_at", ""))
            val assets = json.optJSONArray("assets") ?: return null

            data class ApkCandidate(val name: String, val url: String, val size: Long, val sha256: String)
            val apks = ArrayList<ApkCandidate>()
            for (i in 0 until assets.length()) {
                val a = assets.optJSONObject(i) ?: continue
                val name = a.optString("name", "").trim()
                val dlUrl = a.optString("browser_download_url", "").trim()
                val size = a.optLong("size", 0L)
                val rawDigest = a.optString("digest", "").trim()
                val sha256 = if (rawDigest.startsWith("sha256:", ignoreCase = true)) {
                    val hex = rawDigest.substring(7).trim().lowercase(Locale.ROOT)
                    if (Regex("^[0-9a-f]{64}$").matches(hex)) hex else ""
                } else {
                    ""
                }
                if (name.endsWith(".apk", ignoreCase = true) && isAllowedHost(dlUrl)) {
                    apks.add(ApkCandidate(name, dlUrl, size, sha256))
                }
            }
            if (apks.isEmpty()) return null

            val chosen = selectBestApkForDevice(apks) { it.name } ?: return null
            val displayVer = formatDisplayVersion(tag, title)
            ReleaseInfo(
                tagName = tag,
                displayVersion = displayVer,
                changelog = cleanReleaseNotes(rawNotes),
                publishedAtMs = publishedMs,
                apkName = chosen.name,
                apkUrl = chosen.url,
                apkSizeBytes = chosen.size,
                apkSha256 = chosen.sha256
            )
        } finally {
            conn.disconnect()
        }
    }

    private fun <T> selectBestApkForDevice(items: List<T>, nameOf: (T) -> String): T? {
        if (items.isEmpty()) return null
        val abis = Build.SUPPORTED_ABIS.map { it.lowercase(Locale.ROOT) }
        val primary = abis.firstOrNull().orEmpty()

        fun findMatch(vararg keywords: String): T? {
            return items.firstOrNull { item ->
                val lower = nameOf(item).lowercase(Locale.ROOT)
                keywords.any { lower.contains(it) }
            }
        }

        if (primary.contains("arm64")) {
            findMatch("arm64-v8a", "arm64")?.let { return it }
        } else if (primary.contains("armeabi-v7a") || primary.contains("armv7")) {
            findMatch("armeabi-v7a", "armv7", "armeabi")?.let { return it }
        } else if (primary.contains("x86_64")) {
            findMatch("x86_64")?.let { return it }
        } else if (primary.contains("x86")) {
            findMatch("x86")?.let { return it }
        }

        for (abi in abis) {
            if (abi.contains("arm64")) findMatch("arm64-v8a", "arm64")?.let { return it }
            if (abi.contains("armeabi-v7a")) findMatch("armeabi-v7a", "armv7")?.let { return it }
        }

        return findMatch("universal") ?: items.first()
    }

    private fun isRemoteNewer(release: ReleaseInfo): Boolean {
        promotePendingInstallIfNeeded()

        val installedTag = prefs().getString(KEY_INSTALLED_TAG, "").orEmpty()
        if (installedTag.isNotEmpty() && installedTag.equals(release.tagName, ignoreCase = true)) {
            return false
        }

        // 1. Check semantic version if tag contains major.minor.patch
        val remoteSemver = extractSemver(release.tagName) ?: extractSemver(release.displayVersion)
        val localSemver = extractSemver(BuildConfig.VERSION_NAME)
        if (remoteSemver != null && localSemver != null) {
            val cmp = compareSemver(remoteSemver, localSemver)
            if (cmp > 0) return true
            if (cmp < 0) return false
        }

        // 2. Check CI build number when MEDIATOK_BUILD_NUMBER is embedded (> 0)
        val remoteRun = extractAndroidRunNumber(release.tagName)
        if (BuildConfig.MEDIATOK_BUILD_NUMBER > 0 && remoteRun != null && remoteRun > 0) {
            return remoteRun > BuildConfig.MEDIATOK_BUILD_NUMBER
        }

        // 3. Check explicit versionCode / build number (>= 1000) in tag or title
        val remoteCode = extractBuildCode(release.tagName) ?: extractBuildCode(release.displayVersion)
        if (remoteCode != null && remoteCode > BuildConfig.VERSION_CODE) {
            return true
        }

        // 4. Compare release publish timestamp against compiled APK BUILD_TIMESTAMP (+10 min grace)
        val buildTs = BuildConfig.BUILD_TIMESTAMP
        if (release.publishedAtMs > 0L && buildTs in 1_600_000_000_000L..1_999_000_000_000L) {
            val curUpdateTime = currentPkgLastUpdateTime()
            if (curUpdateTime >= release.publishedAtMs && buildTs >= release.publishedAtMs - 90L * 60L * 1000L) {
                return false
            }
            return release.publishedAtMs > buildTs + 10L * 60L * 1000L
        }

        return false
    }

    private fun extractAndroidRunNumber(tag: String): Int? {
        val m = Regex("^android-v(\\d+)$", RegexOption.IGNORE_CASE).matchEntire(tag.trim()) ?: return null
        return m.groupValues[1].toIntOrNull()
    }

    private fun extractSemver(raw: String): IntArray? {
        val m = Regex("(\\d+)\\.(\\d+)\\.(\\d+)").find(raw) ?: return null
        return intArrayOf(
            m.groupValues[1].toIntOrNull() ?: 0,
            m.groupValues[2].toIntOrNull() ?: 0,
            m.groupValues[3].toIntOrNull() ?: 0
        )
    }

    private fun compareSemver(a: IntArray, b: IntArray): Int {
        for (i in 0 until 3) {
            if (a[i] != b[i]) return a[i].compareTo(b[i])
        }
        return 0
    }

    private fun extractBuildCode(raw: String): Int? {
        val m = Regex("(?:^|[^0-9])(?:b|build\\s*#?|v)(\\d{4,7})(?:[^0-9]|$)", RegexOption.IGNORE_CASE).find(raw)
            ?: return null
        return m.groupValues[1].toIntOrNull()
    }

    private fun parseIso8601Utc(raw: String): Long {
        if (raw.isBlank()) return 0L
        return try {
            val clean = raw.trim().replace(Regex("\\.\\d+Z$"), "Z")
            val sdf = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US)
            sdf.timeZone = TimeZone.getTimeZone("UTC")
            sdf.parse(clean)?.time ?: 0L
        } catch (_: Throwable) {
            0L
        }
    }

    private fun formatDisplayVersion(tag: String, title: String): String {
        val androidRun = Regex("^android-v(\\d+)$", RegexOption.IGNORE_CASE).matchEntire(tag)
        if (androidRun != null) {
            return "v${BuildConfig.VERSION_NAME} (сборка #${androidRun.groupValues[1]})"
        }
        return tag.ifBlank { title.ifBlank { "новая версия" } }
    }

    private fun cleanReleaseNotes(raw: String): String {
        if (raw.isBlank()) return ""
        val lines = raw.lines().map { line ->
            line.trim()
                .replace(Regex("^#+\\s*"), "")
                .replace(Regex("^[-*]\\s+"), "• ")
                .replace("**", "")
                .replace("`", "")
        }.filter { it.isNotBlank() }
        return lines.take(14).joinToString("\n")
    }

    private fun currentVersionLabel(): String = "v${BuildConfig.VERSION_NAME}"

    private fun formatFileSize(bytes: Long): String {
        if (bytes <= 0L) return ""
        val mb = bytes / (1024.0 * 1024.0)
        return String.format(Locale.US, "%.1f МБ", mb)
    }

    private fun isAllowedHost(urlStr: String): Boolean {
        return try {
            val u = URL(urlStr)
            if (!u.protocol.equals("https", ignoreCase = true)) return false
            val host = u.host.lowercase(Locale.ROOT)
            host == "api.github.com" ||
                host == "github.com" ||
                host.endsWith(".githubusercontent.com")
        } catch (_: Throwable) {
            false
        }
    }

    private fun openAllowedHttpsConnection(urlStr: String, acceptGithubJson: Boolean = false): HttpURLConnection {
        var current = urlStr
        var redirects = 0
        while (redirects <= 5) {
            if (!isAllowedHost(current)) {
                throw SecurityException("Недоверенный источник загрузки")
            }
            val conn = (URL(current).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                instanceFollowRedirects = false
                connectTimeout = 10_000
                readTimeout = 25_000
                setRequestProperty("User-Agent", "MediaTok-Android/${BuildConfig.VERSION_NAME}")
                if (acceptGithubJson) {
                    setRequestProperty("Accept", "application/vnd.github+json")
                }
            }
            val code = try {
                conn.responseCode
            } catch (e: Throwable) {
                conn.disconnect()
                throw e
            }
            if (code == HttpURLConnection.HTTP_MOVED_PERM ||
                code == HttpURLConnection.HTTP_MOVED_TEMP ||
                code == HttpURLConnection.HTTP_SEE_OTHER ||
                code == 307 || code == 308
            ) {
                val loc = conn.getHeaderField("Location").orEmpty()
                conn.disconnect()
                if (loc.isBlank()) throw IllegalStateException("Пустой редирект")
                current = URL(URL(current), loc).toString()
                redirects++
                continue
            }
            return conn
        }
        throw IllegalStateException("Слишком много перенаправлений")
    }

    private fun toast(msg: String) {
        AndroidUtilities.runOnUIThread {
            Toast.makeText(ApplicationLoader.applicationContext, msg, Toast.LENGTH_SHORT).show()
        }
    }
}
