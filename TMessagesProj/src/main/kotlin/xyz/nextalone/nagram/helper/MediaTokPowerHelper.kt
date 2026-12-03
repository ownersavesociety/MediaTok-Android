package xyz.nextalone.nagram.helper

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Build
import android.text.InputType
import android.util.Base64
import android.util.TypedValue
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.ApplicationLoader
import org.telegram.messenger.FileLog
import org.telegram.messenger.MessagesController
import org.telegram.messenger.SendMessagesHelper
import org.telegram.tgnet.ConnectionsManager
import org.telegram.tgnet.TLRPC
import org.telegram.tgnet.tl.TL_account
import org.telegram.ui.ActionBar.ActionBar
import org.telegram.ui.ActionBar.AlertDialog
import org.telegram.ui.ActionBar.Theme
import org.telegram.ui.Components.EditTextBoldCursor
import org.telegram.ui.Components.LayoutHelper
import java.io.File
import java.math.BigDecimal
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLDecoder
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Collections
import java.util.Date
import java.util.Locale

object MediaTokPowerHelper {

    private const val PREFS_NAME = "mediatok_prefs"
    private const val KEY_LIQUID_BAR = "mt_ios27_liquid_bar_v2"
    private const val KEY_OTC_BLACKLIST = "mt_otc_blacklist_v1"
    private const val KEY_TEXT_SNIPPETS = "mt_text_snippets_v1"
    private const val KEY_STREAM_MODE = "mt_stream_mode_v1"
    private const val KEY_USERNAME_HISTORY = "mt_username_history_v1"
    private const val KEY_LAST_CRYPTO = "mt_last_trusted_crypto_v1"
    private val guardBypassTexts = Collections.synchronizedSet(HashSet<String>())

    @JvmStatic
    fun isStreamModeEnabled(): Boolean = prefs().getBoolean(KEY_STREAM_MODE, false)

    @JvmStatic
    fun toggleStreamMode(): Boolean {
        val next = !isStreamModeEnabled()
        prefs().edit().putBoolean(KEY_STREAM_MODE, next).apply()
        return next
    }

    @JvmStatic
    fun maskSensitiveValue(value: String): String {
        val t = value.trim()
        return if (t.length <= 4) "••••" else "${t.take(2)}••••${t.takeLast(2)}"
    }

    private fun prefs(): SharedPreferences =
        ApplicationLoader.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    // MARK: - iOS 27 Liquid Glass Iridescent Prismatic Top Bar

    @JvmStatic
    fun isLiquidGlassBarEnabled(): Boolean = prefs().getBoolean(KEY_LIQUID_BAR, false)

    @JvmStatic
    fun setLiquidGlassBarEnabled(enabled: Boolean) {
        prefs().edit().putBoolean(KEY_LIQUID_BAR, enabled).apply()
    }

    private class LiquidGlassBarDrawable(private val baseColor: Int) : Drawable() {
        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val glassPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private var lastW = 0
        private var lastH = 0

        override fun draw(canvas: Canvas) {
            val b = bounds
            if (b.width() <= 0 || b.height() <= 0) return
            val isDark = AndroidUtilities.computePerceivedBrightness(baseColor) < 0.5f

            if (b.width() != lastW || b.height() != lastH) {
                lastW = b.width()
                lastH = b.height()
                val colors = if (isDark) {
                    intArrayOf(
                        0xFF141826.toInt(),
                        0xFF1C2340.toInt(),
                        0xFF281F44.toInt(),
                        0xFF1B2B3F.toInt(),
                        0xFF141826.toInt()
                    )
                } else {
                    intArrayOf(
                        0xFFF0F4FF.toInt(),
                        0xFFE6EEFF.toInt(),
                        0xFFF4E8FF.toInt(),
                        0xFFE4F6FF.toInt(),
                        0xFFF0F4FF.toInt()
                    )
                }
                fillPaint.shader = LinearGradient(
                    0f, 0f, b.width().toFloat(), b.height().toFloat(),
                    colors, floatArrayOf(0f, 0.28f, 0.54f, 0.78f, 1f),
                    Shader.TileMode.CLAMP
                )
                val sheenColors = if (isDark) {
                    intArrayOf(0x2A7CE7FF, 0x22C084FC, 0x20FF87C3, 0x2664F4E6)
                } else {
                    intArrayOf(0x3050C8FF, 0x26A855F7, 0x24FF66B2, 0x2A22D3EE)
                }
                glassPaint.shader = LinearGradient(
                    0f, 0f, b.width().toFloat(), 0f,
                    sheenColors, null, Shader.TileMode.CLAMP
                )
                linePaint.color = if (isDark) 0x33FFFFFF else 0x26000000
                linePaint.strokeWidth = AndroidUtilities.dpf2(0.8f)
            }

            canvas.drawRect(b, fillPaint)
            canvas.drawRect(b, glassPaint)
            val y = b.bottom - AndroidUtilities.dpf2(0.4f)
            canvas.drawLine(b.left.toFloat(), y, b.right.toFloat(), y, linePaint)
        }

        override fun setAlpha(alpha: Int) {
            fillPaint.alpha = alpha
            glassPaint.alpha = alpha
        }

        override fun setColorFilter(colorFilter: ColorFilter?) {
            fillPaint.colorFilter = colorFilter
        }

        @Deprecated("Deprecated in Java")
        override fun getOpacity(): Int = PixelFormat.OPAQUE
    }

    @JvmStatic
    fun createActionBarBackgroundIfEnabled(baseColor: Int): Drawable? {
        if (!isLiquidGlassBarEnabled()) return null
        if (baseColor == 0 || (baseColor ushr 24) < 200) return null
        return LiquidGlassBarDrawable(baseColor)
    }

    // MARK: - Command Dispatch (.integrations, .ios27bar, .tonpay, .jbcheck/.rootcheck, .bincheck, .songlink, .spin, .prostore)

    @JvmStatic
    fun handleCommand(
        activity: Activity?,
        account: Int,
        dialogId: Long,
        cmdLower: String,
        arg: String,
        params: SendMessagesHelper.SendMessageParams?
    ): Boolean {
        return when (cmdLower) {
            ".integrations", ".steam", ".spotify", ".connections" -> {
                AndroidUtilities.runOnUIThread {
                    MediaTokIntegrationsHelper.openIntegrationsDialog(activity, account, dialogId)
                }
                true
            }
            ".ios27bar", ".liquidbar" -> {
                val next = !isLiquidGlassBarEnabled()
                setLiquidGlassBarEnabled(next)
                toast(if (next) "iOS 27 Liquid Glass верхний бар ВКЛ (обнови экран)" else "iOS 27 Liquid Glass верхний бар ВЫКЛ")
                true
            }
            ".tonpay", ".xrocket" -> {
                AndroidUtilities.runOnUIThread { openTonPayDialog(activity, arg) }
                true
            }
            ".tonkeeper", ".tk" -> {
                AndroidUtilities.runOnUIThread { MediaTokWavesHelper.openTonkeeperWalletDialog(activity) }
                true
            }
            ".jbcheck", ".rootcheck", ".antijb" -> {
                AndroidUtilities.runOnUIThread { showAntiRootReport(activity) }
                true
            }
            ".bincheck" -> {
                val target = arg.ifBlank { readClipboard() }
                AndroidUtilities.runOnUIThread { showBinCheckDialog(activity, target) }
                true
            }
            ".songlink" -> {
                val target = arg.ifBlank { readClipboard() }
                resolveSonglink(activity, account, dialogId, target)
                true
            }
            ".spin" -> {
                if (arg.isBlank()) {
                    toast("Формат: .spin {Привет|Здарова} {друг|бро}!")
                } else {
                    val expanded = expandSpinSyntax(arg)
                    val p = SendMessagesHelper.SendMessageParams.of(expanded, dialogId)
                    p.replyToMsg = params?.replyToMsg
                    p.replyToTopMsg = params?.replyToTopMsg
                    SendMessagesHelper.getInstance(account).sendMessage(p)
                }
                true
            }
            ".prostore", ".tribute" -> {
                openUrl(activity, "https://t.me/tribute")
                true
            }
            ".diff" -> {
                AndroidUtilities.runOnUIThread { showTextDiffDialog(activity, arg) }
                true
            }
            ".blacklist", ".bl" -> {
                AndroidUtilities.runOnUIThread { handleBlacklistCommand(activity, dialogId, arg) }
                true
            }
            ".snippets" -> {
                AndroidUtilities.runOnUIThread { handleSnippetsCommand(activity, arg) }
                true
            }
            ".diag" -> {
                AndroidUtilities.runOnUIThread { showDiagnosticsDialog(activity, account, dialogId) }
                true
            }
            ".history" -> {
                AndroidUtilities.runOnUIThread { showUsernameHistoryDialog(activity, account, dialogId) }
                true
            }
            ".guard" -> {
                val target = arg.ifBlank { readClipboard() }
                AndroidUtilities.runOnUIThread { showCryptoGuardDialog(activity, target) }
                true
            }
            ".stream" -> {
                val next = toggleStreamMode()
                toast(if (next) "Stream Mode ВКЛ: ID, балансы и адреса скрыты (#3015)" else "Stream Mode ВЫКЛ")
                true
            }
            ".sessions" -> {
                showSessionsAuditDialog(activity, account)
                true
            }
            ".clean" -> {
                val target = arg.ifBlank { readClipboard() }
                AndroidUtilities.runOnUIThread { showCleanTextDialog(activity, target) }
                true
            }
            ".fragment" -> {
                val target = arg.ifBlank { readClipboard() }
                openFragmentLookup(activity, target)
                true
            }
            ".decode" -> {
                val target = arg.ifBlank { readClipboard() }
                AndroidUtilities.runOnUIThread { showOfflineDecodeDialog(activity, target) }
                true
            }
            else -> false
        }
    }

    @JvmStatic
    fun resolveSnippetExpansion(raw: String): String? {
        val key = raw.trim()
        if (key.isEmpty() || key.startsWith(".")) return null
        val jsonStr = prefs().getString(KEY_TEXT_SNIPPETS, null) ?: return null
        return try {
            val obj = JSONObject(jsonStr)
            if (obj.has(key)) obj.optString(key).takeIf { it.isNotBlank() && it != key } else null
        } catch (_: Throwable) {
            null
        }
    }

    private fun showTextDiffDialog(activity: Activity?, arg: String) {
        if (activity == null || activity.isFinishing) return
        val parts = arg.split("||")
        if (parts.size < 2) {
            toast("Формат: .diff старый текст || новый текст")
            return
        }
        val left = parts[0].trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        val right = parts[1].trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        val lSet = left.toHashSet()
        val rSet = right.toHashSet()
        val removed = left.filter { !rSet.contains(it) }.map { "[-$it]" }
        val added = right.filter { !lSet.contains(it) }.map { "[+$it]" }
        val msg = if (removed.isEmpty() && added.isEmpty() && left == right) {
            "✅ Тексты полностью идентичны."
        } else {
            "− Удалено (${removed.size}): ${removed.joinToString(" ").ifEmpty { "—" }}\n\n+ Добавлено (${added.size}): ${added.joinToString(" ").ifEmpty { "—" }}"
        }
        AlertDialog.Builder(activity)
            .setTitle("Сравнение текстов (.diff)")
            .setMessage(msg)
            .setPositiveButton("Копировать") { _, _ ->
                try {
                    val cm = ApplicationLoader.applicationContext.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    cm.setPrimaryClip(ClipData.newPlainText("MediaTok Diff", msg))
                    toast("Diff скопирован")
                } catch (_: Throwable) {}
            }
            .setNegativeButton("Закрыть", null)
            .show()
    }

    private fun handleBlacklistCommand(activity: Activity?, dialogId: Long, arg: String) {
        val jsonStr = prefs().getString(KEY_OTC_BLACKLIST, "{}") ?: "{}"
        val obj = try { JSONObject(jsonStr) } catch (_: Throwable) { JSONObject() }
        val trimmed = arg.trim()
        val low = trimmed.lowercase(Locale.ROOT)
        if (low.startsWith("add ")) {
            val body = trimmed.drop(4).trim()
            val sp = body.indexOf(' ')
            val idStr = (if (sp < 0) body else body.substring(0, sp)).trim()
            val reason = (if (sp < 0) "OTC скам" else body.substring(sp + 1).trim()).ifEmpty { "OTC скам" }
            if (idStr.toLongOrNull() != null) {
                obj.put(idStr, reason)
                prefs().edit().putString(KEY_OTC_BLACKLIST, obj.toString()).apply()
                toast("ID $idStr добавлен в чёрный список OTC")
                return
            }
        } else if (low.startsWith("remove ") || low.startsWith("del ")) {
            val sp = trimmed.indexOf(' ')
            val idStr = if (sp >= 0) trimmed.substring(sp + 1).trim() else ""
            if (obj.has(idStr)) {
                obj.remove(idStr)
                prefs().edit().putString(KEY_OTC_BLACKLIST, obj.toString()).apply()
                toast("ID $idStr удалён из чёрного списка")
                return
            }
        } else if (low == "clear") {
            prefs().edit().putString(KEY_OTC_BLACKLIST, "{}").apply()
            toast("Чёрный список OTC очищен")
            return
        }
        if (activity == null || activity.isFinishing) return
        val sb = StringBuilder()
        val curStr = dialogId.toString()
        if (obj.has(curStr)) {
            sb.append("🚨 ТЕКУЩИЙ ЧАТ (ID ").append(curStr).append(") В ЧЁРНОМ СПИСКЕ:\n")
                .append(obj.optString(curStr)).append("\n\n")
        } else {
            sb.append("Текущий чат ID ").append(curStr).append(": не в ЧС.\n\n")
        }
        sb.append("Всего в ЧС: ").append(obj.length()).append('\n')
        val keys = obj.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            sb.append("• ID ").append(k).append(" — ").append(obj.optString(k)).append('\n')
        }
        sb.append("\nКоманды:\n.bl add <user_id> <причина>\n.bl remove <user_id>\n.bl clear")
        AlertDialog.Builder(activity)
            .setTitle("Чёрный список OTC (.blacklist)")
            .setMessage(sb.toString().trim())
            .setNegativeButton("Закрыть", null)
            .show()
    }

    private fun handleSnippetsCommand(activity: Activity?, arg: String) {
        val jsonStr = prefs().getString(KEY_TEXT_SNIPPETS, "{}") ?: "{}"
        val obj = try { JSONObject(jsonStr) } catch (_: Throwable) { JSONObject() }
        val trimmed = arg.trim()
        val low = trimmed.lowercase(Locale.ROOT)
        if (low.startsWith("add ")) {
            val body = trimmed.drop(4).trim()
            val arrow = body.indexOf("=>")
            if (arrow > 0) {
                val trig = body.substring(0, arrow).trim()
                val valText = body.substring(arrow + 2).trim()
                if (trig.isNotEmpty() && valText.isNotEmpty()) {
                    obj.put(trig, valText)
                    prefs().edit().putString(KEY_TEXT_SNIPPETS, obj.toString()).apply()
                    toast("Сниппет «$trig» сохранён")
                    return
                }
            }
        } else if (low.startsWith("remove ") || low.startsWith("del ")) {
            val sp = trimmed.indexOf(' ')
            val trig = if (sp >= 0) trimmed.substring(sp + 1).trim() else ""
            if (obj.has(trig)) {
                obj.remove(trig)
                prefs().edit().putString(KEY_TEXT_SNIPPETS, obj.toString()).apply()
                toast("Сниппет «$trig» удалён")
                return
            }
        }
        if (activity == null || activity.isFinishing) return
        val sb = StringBuilder()
        sb.append("Сохранённые сниппеты (").append(obj.length()).append("):\n")
        val keys = obj.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            sb.append("• ").append(k).append(" → ").append(obj.optString(k).take(55)).append('\n')
        }
        sb.append("\nКоманды:\n.snippets add /card => 2200 ...\n.snippets remove /card\n\nПри отправке одного триггера он сразу раскрывается в текст!")
        AlertDialog.Builder(activity)
            .setTitle("Быстрые сниппеты (.snippets)")
            .setMessage(sb.toString().trim())
            .setNegativeButton("Закрыть", null)
            .show()
    }

    private fun showDiagnosticsDialog(activity: Activity?, account: Int, dialogId: Long) {
        if (activity == null || activity.isFinishing) return
        val streamOn = isStreamModeEnabled()
        val idText = if (streamOn) maskSensitiveValue(dialogId.toString()) else dialogId.toString()
        val report = """
            MediaTok Android Diagnostic (.diag)
            Модель: ${Build.MANUFACTURER} ${Build.MODEL}
            Android: ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})
            Аккаунт: #$account
            Stream Mode (.stream): ${if (streamOn) "ВКЛ" else "ВЫКЛ"}
            Активный чат ID: $idText
            iOS 27 Glass Bar: ${if (isLiquidGlassBarEnabled()) "ВКЛ" else "ВЫКЛ"}
        """.trimIndent()
        AlertDialog.Builder(activity)
            .setTitle("Диагностика MediaTok (.diag)")
            .setMessage(report)
            .setPositiveButton("Копировать") { _, _ ->
                try {
                    val cm = ApplicationLoader.applicationContext.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    cm.setPrimaryClip(ClipData.newPlainText("MediaTok Diag", report))
                    toast("Диагностика скопирована")
                } catch (_: Throwable) {}
            }
            .setNegativeButton("Закрыть", null)
            .show()
    }

    @JvmStatic
    fun recordAndInspectUsernameChange(peerId: Long, username: String?): String? {
        val clean = username.orEmpty().trim().trimStart('@')
        val mapStr = prefs().getString(KEY_USERNAME_HISTORY, "{}") ?: "{}"
        val root = try { JSONObject(mapStr) } catch (_: Throwable) { JSONObject() }
        val key = peerId.toString()
        val arr = root.optJSONArray(key) ?: JSONArray()
        if (clean.isNotEmpty()) {
            val last = if (arr.length() > 0) arr.optString(arr.length() - 1) else ""
            if (!last.equals(clean, ignoreCase = true)) {
                arr.put(clean)
                while (arr.length() > 12) {
                    arr.remove(0)
                }
                root.put(key, arr)
                prefs().edit().putString(KEY_USERNAME_HISTORY, root.toString()).apply()
            }
        }
        if (arr.length() < 2) return null
        val prev = arr.optString(arr.length() - 2)
        val cur = arr.optString(arr.length() - 1)
        return "⚠️ Зафиксирована смена @username (#3002): ранее @$prev → сейчас @$cur (записей: ${arr.length()})"
    }

    private fun showUsernameHistoryDialog(activity: Activity?, account: Int, dialogId: Long) {
        if (activity == null || activity.isFinishing) return
        val user = MessagesController.getInstance(account).getUser(dialogId)
        val chat = if (user == null && dialogId < 0) MessagesController.getInstance(account).getChat(-dialogId) else null
        val curUsername = user?.username ?: chat?.username
        val warn = recordAndInspectUsernameChange(dialogId, curUsername)
        val root = try { JSONObject(prefs().getString(KEY_USERNAME_HISTORY, "{}") ?: "{}") } catch (_: Throwable) { JSONObject() }
        val arr = root.optJSONArray(dialogId.toString())
        val sb = StringBuilder()
        if (warn != null) sb.append(warn).append("\n\n")
        if (arr != null && arr.length() > 0) {
            val chain = (0 until arr.length()).joinToString(" → ") { "@${arr.optString(it)}" }
            sb.append("Цепочка @username:\n").append(chain)
        } else {
            sb.append("Для этого чата пока нет сохранённых @username.")
        }
        sb.append("\n\nВсего отслеживается профилей: ").append(root.length())
        AlertDialog.Builder(activity)
            .setTitle("Аудит @username (#3002)")
            .setMessage(sb.toString().trim())
            .setNegativeButton("Закрыть", null)
            .show()
    }

    @JvmStatic
    fun extractCryptoAddresses(text: String): List<Pair<String, String>> {
        val patterns = listOf(
            "TON" to Regex("(?<![A-Za-z0-9_-])([EU]Q[A-Za-z0-9_-]{46})(?![A-Za-z0-9_-])"),
            "EVM" to Regex("\\b0x[0-9a-fA-F]{40}\\b"),
            "TRON" to Regex("\\bT[1-9A-HJ-NP-Za-km-z]{33}\\b")
        )
        val found = ArrayList<Pair<String, String>>()
        val seen = HashSet<String>()
        for ((net, rx) in patterns) {
            rx.findAll(text).forEach { m ->
                val a = m.value
                if (seen.add(a)) found.add(net to a)
            }
        }
        return found
    }

    @JvmStatic
    fun allowPoisonBypassOnce(text: String) {
        guardBypassTexts.add(text)
    }

    @JvmStatic
    fun checkOutgoingCryptoAddressPoisoning(text: String): String? {
        if (guardBypassTexts.remove(text)) return null
        val outgoing = extractCryptoAddresses(text)
        if (outgoing.isEmpty()) return null
        val refs = ArrayList<String>()
        prefs().getString(KEY_LAST_CRYPTO, null)?.takeIf { it.isNotEmpty() }?.let { refs.add(it) }
        extractCryptoAddresses(readClipboard()).forEach { refs.add(it.second) }
        for ((net, a) in outgoing) {
            if (a.length < 16) continue
            val p = a.take(4)
            val s = a.takeLast(4)
            for (r in refs) {
                if (r.length >= 16 && r != a && r.take(4) == p && r.takeLast(4) == s) {
                    return "Обнаружен двойник-адрес ($net Address Poisoning)!\n\nОтправляемый: $a\nЭталонный: $r\n\nСовпадают начало ($p) и конец ($s), но середина отличается."
                }
            }
        }
        prefs().edit().putString(KEY_LAST_CRYPTO, outgoing.first().second).apply()
        return null
    }

    private fun showCryptoGuardDialog(activity: Activity?, source: String) {
        if (activity == null || activity.isFinishing) return
        val addrs = extractCryptoAddresses(source)
        val lastTrusted = prefs().getString(KEY_LAST_CRYPTO, "").orEmpty()
        val msg = if (addrs.isEmpty()) {
            "Крипто-адреса (TON / EVM 0x / TRON) не найдены в буфере или аргументе.\n\nЭталон: ${if (lastTrusted.isEmpty()) "—" else "${lastTrusted.take(6)}…${lastTrusted.takeLast(6)}"}"
        } else {
            addrs.joinToString("\n\n") { (net, addr) ->
                val status = if (lastTrusted.isNotEmpty() && lastTrusted != addr && addr.take(4) == lastTrusted.take(4) && addr.takeLast(4) == lastTrusted.takeLast(4)) {
                    "🚨 ОПАСНО: похож на прошлый адрес (${lastTrusted.take(6)}…${lastTrusted.takeLast(6)}), но середина ПОДМЕНЕНА!"
                } else {
                    prefs().edit().putString(KEY_LAST_CRYPTO, addr).apply()
                    "✅ Запомнен как эталон для защиты от подмены"
                }
                "Сеть: $net\nОтпечаток: ${addr.take(6)} … ${addr.takeLast(6)}\n$status\nАдрес: $addr"
            }
        }
        AlertDialog.Builder(activity)
            .setTitle("Crypto Guard (#3004)")
            .setMessage(msg)
            .setNegativeButton("Закрыть", null)
            .show()
    }

    private fun showSessionsAuditDialog(activity: Activity?, account: Int) {
        if (activity == null || activity.isFinishing || activity.isDestroyed) return
        val weakAct = java.lang.ref.WeakReference(activity)
        toast("Загружаем активные сессии Telegram…")
        val req = TL_account.getAuthorizations()
        ConnectionsManager.getInstance(account).sendRequest(req) { response, error ->
            AndroidUtilities.runOnUIThread {
                val act = weakAct.get()
                if (act == null || act.isFinishing || act.isDestroyed) return@runOnUIThread
                if (error != null || response !is TL_account.authorizations) {
                    toast("Ошибка загрузки сессий: ${error?.text ?: "unknown"}")
                    return@runOnUIThread
                }
                val nowSec = ConnectionsManager.getInstance(account).currentTime
                var curAgeSec = 0
                var foreignCount = 0
                var webDesktopCount = 0
                val lines = ArrayList<String>()
                for (auth in response.authorizations) {
                    val isCurrent = (auth.flags and 1) != 0 || auth.current
                    if (isCurrent) {
                        curAgeSec = if (auth.date_created > 0) kotlin.math.max(0, nowSec - auth.date_created) else 0
                    } else {
                        foreignCount++
                        val sig = "${auth.platform} ${auth.app_name} ${auth.device_model}".lowercase(Locale.ROOT)
                        val isWd = sig.contains("web") || sig.contains("desktop") || sig.contains("windows") || sig.contains("macos") || sig.contains("linux")
                        if (isWd) webDesktopCount++
                        lines.add("• ${auth.device_model} · ${auth.app_name} ${auth.app_version}${if (isWd) " [WEB/PC]" else ""}")
                    }
                }
                val readiness = if (curAgeSec >= 86400) {
                    "✅ Сессия старше 24ч (${curAgeSec / 3600} ч) — сброс других устройств разблокирован."
                } else {
                    val rem = kotlin.math.max(0, 86400 - curAgeSec)
                    "⏳ Сессии <24ч — до права сброса осталось ~${rem / 3600} ч ${(rem % 3600) / 60} мин."
                }
                val body = buildString {
                    append(readiness).append("\n")
                    append("Сторонних сессий: ").append(foreignCount).append(" (Web/Desktop: ").append(webDesktopCount).append(")\n\n")
                    if (lines.isEmpty()) append("Других активных сессий нет.") else append(lines.take(15).joinToString("\n"))
                }
                AlertDialog.Builder(act)
                    .setTitle("Аудит сессий и 24ч защита (#3195)")
                    .setMessage(body)
                    .setNegativeButton("Закрыть", null)
                    .show()
            }
        }
    }

    private fun showCleanTextDialog(activity: Activity?, rawInput: String) {
        if (activity == null || activity.isFinishing) return
        val input = rawInput.trim()
        if (input.isEmpty()) {
            toast("Формат: .clean <текст/ссылка> или скопируйте в буфер")
            return
        }
        val invisibleRx = Regex("[\\u200B-\\u200F\\u202A-\\u202E\\u2060-\\u2069\\uFEFF\\u00AD]")
        var hiddenRemoved = 0
        var cleaned = invisibleRx.replace(input) {
            hiddenRemoved++
            ""
        }
        var trackersRemoved = 0
        val urlRx = Regex("https?://[^\\s<>\"'()]+")
        cleaned = urlRx.replace(cleaned) { m ->
            val res = MediaTokPhishingInspector.stripTrackingParameters(m.value)
            trackersRemoved += res.second
            res.first
        }
        copyText(cleaned)
        val summary = "Очищено и скопировано в буфер!\n• Удалено скрытых/Bidi символов: $hiddenRemoved\n• Удалено трекеров в ссылках: $trackersRemoved\n\n$cleaned"
        AlertDialog.Builder(activity)
            .setTitle("Чистый текст (.clean)")
            .setMessage(summary)
            .setNegativeButton("Закрыть", null)
            .show()
    }

    private fun openFragmentLookup(activity: Activity?, rawQuery: String) {
        val clean = rawQuery.trim().trimStart('@', '+')
        if (clean.isEmpty()) {
            openUrl(activity, "https://fragment.com")
            return
        }
        val url = when {
            clean.startsWith("888") && clean.all { it.isDigit() } -> "https://fragment.com/number/$clean"
            clean.matches(Regex("[A-Za-z0-9_]{4,32}")) -> "https://fragment.com/username/$clean"
            else -> "https://fragment.com/?query=${URLEncoder.encode(clean, "UTF-8")}"
        }
        openUrl(activity, url)
    }

    private fun showOfflineDecodeDialog(activity: Activity?, rawInput: String) {
        if (activity == null || activity.isFinishing) return
        val s = rawInput.trim()
        if (s.isEmpty()) {
            toast("Формат: .decode <JWT / Base64 / URL>")
            return
        }
        val out = StringBuilder()
        val jwtParts = s.split('.')
        if (jwtParts.size == 3) {
            try {
                val hdr = String(Base64.decode(jwtParts[0], Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP), Charsets.UTF_8)
                val pay = String(Base64.decode(jwtParts[1], Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP), Charsets.UTF_8)
                out.append("JWT Header:\n").append(JSONObject(hdr).toString(2)).append("\n\n")
                val payObj = JSONObject(pay)
                out.append("JWT Payload:\n").append(payObj.toString(2))
                if (payObj.has("exp")) {
                    val expSec = payObj.optLong("exp", 0L)
                    if (expSec > 0) {
                        val dt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(Date(expSec * 1000L))
                        out.append("\n\nИстекает (exp): ").append(dt)
                    }
                }
            } catch (_: Throwable) {}
        }
        if (out.isEmpty()) {
            try {
                if (s.startsWith("{") || s.startsWith("[")) {
                    out.append("JSON:\n").append(if (s.startsWith("{")) JSONObject(s).toString(2) else JSONArray(s).toString(2))
                }
            } catch (_: Throwable) {}
        }
        if (out.isEmpty() && s.contains('%')) {
            try {
                val dec = URLDecoder.decode(s, "UTF-8")
                if (dec != s) out.append("URL Decode:\n").append(dec)
            } catch (_: Throwable) {}
        }
        if (out.isEmpty()) {
            try {
                val flags = if (s.contains('-') || s.contains('_')) (Base64.URL_SAFE or Base64.NO_PADDING) else Base64.DEFAULT
                val bytes = Base64.decode(s, flags)
                val decoded = String(bytes, Charsets.UTF_8)
                out.append("Base64 Decode (${bytes.size} байт):\n").append(decoded)
            } catch (_: Throwable) {
                out.append("Не удалось декодировать как JWT / JSON / URL / Base64.")
            }
        }
        val resText = out.toString()
        AlertDialog.Builder(activity)
            .setTitle("Декодер (.decode)")
            .setMessage(resText)
            .setPositiveButton("Копировать") { _, _ ->
                copyText(resText)
                toast("Скопировано")
            }
            .setNegativeButton("Закрыть", null)
            .show()
    }

    // MARK: - Tonkeeper + xRocket Transfer by Address with Comment/Memo

    @JvmStatic
    fun openTonPayDialog(activity: Activity?, prefillAddress: String = "") {
        if (activity == null || activity.isFinishing) return
        val box = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(AndroidUtilities.dp(20f), AndroidUtilities.dp(10f), AndroidUtilities.dp(20f), AndroidUtilities.dp(4f))
        }
        val addrEt = EditTextBoldCursor(activity).apply {
            hint = "Адрес TON (EQ... / UQ... / name.ton)"
            setText(prefillAddress)
            setSingleLine(true)
            setTextColor(Theme.getColor(Theme.key_dialogTextBlack))
            setHintTextColor(Theme.getColor(Theme.key_dialogTextHint))
        }
        val amountEt = EditTextBoldCursor(activity).apply {
            hint = "Сумма в TON (напр. 1.5)"
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
            setSingleLine(true)
            setTextColor(Theme.getColor(Theme.key_dialogTextBlack))
            setHintTextColor(Theme.getColor(Theme.key_dialogTextHint))
        }
        val memoEt = EditTextBoldCursor(activity).apply {
            hint = "Комментарий / Memo (необязательно)"
            setSingleLine(true)
            setTextColor(Theme.getColor(Theme.key_dialogTextBlack))
            setHintTextColor(Theme.getColor(Theme.key_dialogTextHint))
        }
        box.addView(addrEt, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0f, 0f, 0f, 8f))
        box.addView(amountEt, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0f, 0f, 0f, 8f))
        box.addView(memoEt, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT))

        AlertDialog.Builder(activity)
            .setTitle("Перевод TON (Tonkeeper / xRocket)")
            .setView(box)
            .setPositiveButton("Tonkeeper") { _, _ ->
                val addr = addrEt.text?.toString()?.trim().orEmpty()
                val amtStr = amountEt.text?.toString()?.trim()?.replace(',', '.').orEmpty()
                val memo = memoEt.text?.toString()?.trim().orEmpty()
                if (addr.isEmpty()) {
                    toast("Укажите TON-адрес получателя")
                    return@setPositiveButton
                }
                val nano = try {
                    BigDecimal(amtStr).multiply(BigDecimal("1000000000")).toBigInteger().toString()
                } catch (_: Throwable) {
                    "0"
                }
                val q = StringBuilder()
                if (nano != "0") q.append("amount=").append(nano)
                if (memo.isNotEmpty()) {
                    if (q.isNotEmpty()) q.append('&')
                    q.append("text=").append(URLEncoder.encode(memo, "UTF-8"))
                }
                val queryPart = if (q.isNotEmpty()) "?$q" else ""
                val deepUri = "ton://transfer/$addr$queryPart"
                val webUri = "https://app.tonkeeper.com/transfer/$addr$queryPart"
                try {
                    activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(deepUri)))
                } catch (_: Throwable) {
                    openUrl(activity, webUri)
                }
            }
            .setNeutralButton("xRocket") { _, _ ->
                val addr = addrEt.text?.toString()?.trim().orEmpty()
                val amtStr = amountEt.text?.toString()?.trim().orEmpty()
                val memo = memoEt.text?.toString()?.trim().orEmpty()
                val summary = listOfNotNull(
                    addr.takeIf { it.isNotEmpty() },
                    amtStr.takeIf { it.isNotEmpty() }?.let { "$it TON" },
                    memo.takeIf { it.isNotEmpty() }?.let { "Комментарий: $it" }
                ).joinToString(" | ")
                if (summary.isNotEmpty()) copyText(summary)
                toast("Реквизиты скопированы — открываю @xrocket")
                openUrl(activity, "https://t.me/xrocket")
            }
            .setNegativeButton("Отмена", null)
            .show()
    }

    // MARK: - Multi-Layer Anti-Root & Anti-Hook Shield

    @JvmStatic
    fun performRootScan(): Pair<Boolean, List<String>> {
        val reasons = ArrayList<String>()
        val paths = arrayOf(
            "/system/bin/su", "/system/xbin/su", "/sbin/su",
            "/data/local/su", "/data/local/bin/su", "/sbin/.magisk",
            "/data/adb/magisk", "/data/adb/ksu", "/data/adb/ap"
        )
        for (p in paths) {
            if (File(p).exists()) {
                reasons.add("FS:${File(p).name}")
                break
            }
        }
        val tags = Build.TAGS.orEmpty()
        if (tags.contains("test-keys")) {
            reasons.add("Build:test-keys")
        }
        try {
            val maps = File("/proc/self/maps").readText().lowercase(Locale.ROOT)
            val hooks = arrayOf("frida", "xposed", "lsposed", "edxposed", "substrate", "zygisk")
            for (h in hooks) {
                if (maps.contains(h)) {
                    reasons.add("Hook:$h")
                    break
                }
            }
        } catch (_: Throwable) {
        }
        return Pair(reasons.isNotEmpty(), reasons)
    }

    private fun showAntiRootReport(activity: Activity?) {
        if (activity == null || activity.isFinishing) return
        val (compromised, reasons) = performRootScan()
        val msg = if (compromised) {
            "Обнаружены признаки Root / Hook:\n• ${reasons.joinToString("\n• ")}"
        } else {
            "Окружение чистое: Root, Magisk, KernelSU, Frida и LSPosed не обнаружены."
        }
        AlertDialog.Builder(activity)
            .setTitle("Anti-Root & Anti-Hook Shield")
            .setMessage(msg)
            .setPositiveButton("ОК", null)
            .show()
    }

    // MARK: - Luhn & BIN Card Validator (.bincheck)

    private fun showBinCheckDialog(activity: Activity?, raw: String) {
        if (activity == null || activity.isFinishing) return
        val digits = raw.filter { it.isDigit() }
        if (digits.length < 6) {
            toast("Укажите минимум 6 цифр карты (.bincheck <номер>)")
            return
        }
        var sum = 0
        var alt = false
        for (i in digits.length - 1 downTo 0) {
            var n = digits[i] - '0'
            if (alt) {
                n *= 2
                if (n > 9) n -= 9
            }
            sum += n
            alt = !alt
        }
        val luhnOk = digits.length in 13..19 && (sum % 10 == 0)
        val network = when {
            digits.startsWith("220") -> "МИР"
            digits.startsWith("4") -> "Visa"
            digits.startsWith("5") || digits.startsWith("2") -> "Mastercard"
            digits.startsWith("34") || digits.startsWith("37") -> "American Express"
            digits.startsWith("62") -> "UnionPay"
            else -> "Неизвестная сеть"
        }
        AlertDialog.Builder(activity)
            .setTitle("Проверка BIN / Luhn")
            .setMessage("BIN: ${digits.take(6)}\nСеть: $network\nКонтрольная сумма Luhn: ${if (luhnOk) "Валидна ✓" else "Не пройдена"}")
            .setPositiveButton("ОК", null)
            .show()
    }

    // MARK: - Songlink Universal Music Resolver (.songlink)

    private fun resolveSonglink(activity: Activity?, account: Int, dialogId: Long, rawUrl: String) {
        val url = rawUrl.trim()
        if (!url.startsWith("http")) {
            toast("Укажите ссылку на трек (.songlink <url>)")
            return
        }
        toast("Ищу трек на всех площадках...")
        Thread {
            var conn: HttpURLConnection? = null
            try {
                val api = "https://api.song.link/v1-alpha.1/links?url=${URLEncoder.encode(url, "UTF-8")}"
                conn = (URL(api).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 10000
                    readTimeout = 10000
                    setRequestProperty("User-Agent", "MediaTok/Songlink")
                }
                val obj = JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
                val pageUrl = obj.optString("pageUrl", "")
                val links = obj.optJSONObject("linksByPlatform")
                val lines = ArrayList<String>()
                if (pageUrl.isNotEmpty()) lines.add("Songlink: $pageUrl")
                listOf("spotify" to "Spotify", "appleMusic" to "Apple Music", "youtubeMusic" to "YouTube Music", "yandex" to "Яндекс Музыка").forEach { (k, label) ->
                    val u = links?.optJSONObject(k)?.optString("url", "").orEmpty()
                    if (u.isNotEmpty()) lines.add("$label: $u")
                }
                val out = lines.joinToString("\n")
                if (out.isNotEmpty()) {
                    val weakAct = java.lang.ref.WeakReference(activity)
                    AndroidUtilities.runOnUIThread {
                        copyText(out)
                        val act = weakAct.get()
                        if (act != null && !act.isFinishing && !act.isDestroyed) {
                            AlertDialog.Builder(act)
                                .setTitle("Ссылки на трек (скопировано)")
                                .setMessage(out)
                                .setPositiveButton("Отправить в чат") { _, _ ->
                                    SendMessagesHelper.getInstance(account).sendMessage(
                                        SendMessagesHelper.SendMessageParams.of(out, dialogId)
                                    )
                                }
                                .setNegativeButton("Закрыть", null)
                                .show()
                        }
                    }
                } else {
                    toast("Трек не найден в Songlink")
                }
            } catch (e: Throwable) {
                FileLog.e(e)
                toast("Ошибка Songlink")
            } finally {
                conn?.disconnect()
            }
        }.start()
    }

    @JvmStatic
    fun expandSpinSyntax(template: String): String {
        val regex = Regex("\\{([^{}]+)\\}")
        var res = template
        var guard = 0
        while (regex.containsMatchIn(res) && guard < 12) {
            res = regex.replace(res) { m ->
                val opts = m.groupValues[1].split('|')
                opts.randomOrNull().orEmpty()
            }
            guard++
        }
        return res
    }

    private fun readClipboard(): String {
        return try {
            val cm = ApplicationLoader.applicationContext.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            val clip = cm?.primaryClip
            if (clip != null && clip.itemCount > 0) {
                clip.getItemAt(0)?.coerceToText(ApplicationLoader.applicationContext)?.toString().orEmpty()
            } else {
                ""
            }
        } catch (_: Throwable) {
            ""
        }
    }

    private fun copyText(text: String) {
        try {
            val cm = ApplicationLoader.applicationContext.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            cm?.setPrimaryClip(ClipData.newPlainText("MediaTok", text))
        } catch (_: Throwable) {
        }
    }

    private fun openUrl(activity: Activity?, url: String) {
        try {
            val ctx = activity ?: ApplicationLoader.applicationContext
            val i = Intent(Intent.ACTION_VIEW, Uri.parse(url))
            if (activity == null) i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            ctx.startActivity(i)
        } catch (_: Throwable) {
        }
    }

    private fun toast(msg: String) {
        AndroidUtilities.runOnUIThread {
            Toast.makeText(ApplicationLoader.applicationContext, msg, Toast.LENGTH_SHORT).show()
        }
    }
}
