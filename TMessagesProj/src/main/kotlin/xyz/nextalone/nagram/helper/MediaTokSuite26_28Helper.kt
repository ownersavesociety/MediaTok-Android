package xyz.nextalone.nagram.helper

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.ApplicationLoader
import org.telegram.messenger.DialogObject
import org.telegram.messenger.FileLog
import org.telegram.messenger.LocaleController
import org.telegram.messenger.MessageObject
import org.telegram.messenger.MessagesController
import org.telegram.messenger.R
import org.telegram.messenger.SendMessagesHelper
import org.telegram.messenger.SharedConfig
import org.telegram.messenger.UserConfig
import org.telegram.tgnet.ConnectionsManager
import org.telegram.tgnet.TLRPC
import org.telegram.tgnet.tl.TL_account
import org.telegram.ui.ActionBar.AlertDialog
import org.telegram.ui.ActionBar.Theme
import org.telegram.ui.Components.EditTextBoldCursor
import org.telegram.ui.Components.LayoutHelper
import org.telegram.utils.proxy.ProxySettings
import java.io.OutputStreamWriter
import java.lang.ref.WeakReference
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.URI
import java.net.URL
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToLong

/**
 * Cross-platform parity suite for MediaTok Android (matching MediaTok iOS & Windows):
 * - Feature Showcase («Витрина топ-фич MediaTok», .showcase / .top)
 * - Wave 28 Multi-Wallets (@gram, @send CryptoBot + Crypto Pay API, @xrocket + Rocket Pay API, Tonkeeper + TonAPI v2)
 * - Wave 26 Security & Userbot (.lockdown 777000 shield, .adminlog, .giveaways, .hidetag, .killbio, .proxy1tap)
 * - Wave 27 Pro, P2P, Finance, Wishlist & Local AI (.godmode/.pro, .p2p, .finance, .wishlist, .mindmap, .ollama)
 */
object MediaTokSuite26_28Helper {

    private const val PREFS_NAME = "mediatok_prefs"
    private const val KEY_LOCKDOWN_777000 = "mt_w26_lockdown_777000"
    private const val KEY_ADMIN_LOG = "mt_w26_admin_log_json"
    private const val KEY_PRO_ACTIVE = "mt_w27_pro_active"
    private const val KEY_PRO_TOKEN = "mt_w27_pro_token"
    private const val KEY_PRO_TRIAL_UNTIL = "mt_w27_pro_trial_until"
    private const val KEY_FINANCE_GOALS = "mt_w27_finance_goals_json"
    private const val KEY_WISHLIST_JSON = "mt_w27_wishlist_json"
    private const val KEY_OLLAMA_ENDPOINT = "mt_w27_ollama_endpoint"
    private const val KEY_OLLAMA_MODEL = "mt_w27_ollama_model"

    private const val KEY_WALLET_PROVIDER = "mt_w28_active_provider"
    private const val KEY_WALLET_SHOW_RUB = "mt_w28_show_rub"
    private const val KEY_WALLET_REAL_MODE = "mt_w28_real_mode"
    private const val KEY_CRYPTOPAY_TOKEN = "mt_w28_cryptopay_token"
    private const val KEY_ROCKETPAY_KEY = "mt_w28_rocketpay_key"
    private const val KEY_TON_ADDRESS = "mt_tk_address"

    private const val GRAM_JETTON_MASTER = "EQC47093oX5Xhb0xuk2lCr2RhS8rj-vul61u4W2UH5ORmG_O"
    private const val USDT_JETTON_MASTER = "EQCxE6mUtQJKFnGfaROTKOt1lZbDiiX1kCixRv7Nw2Id_sDs"

    @Volatile private var tonUsd = 5.40
    @Volatile private var tonRub = 510.0
    @Volatile private var usdtRub = 94.5
    @Volatile private var gramUsd = 0.0028
    @Volatile private var notUsd = 0.0075
    @Volatile private var ratesFetchedAtMs = 0L

    private val adminEvents = CopyOnWriteArrayList<String>()

    enum class WalletProvider(val id: String, val title: String, val botHandle: String, val accentColor: Int) {
        GRAM("gram", "Gram Wallet", "@gram", 0xFF2AABEE.toInt()),
        SEND("send", "CryptoBot", "@send", 0xFF38BDF8.toInt()),
        XROCKET("xrocket", "xRocket", "@xrocket", 0xFFF97316.toInt()),
        TONKEEPER("tonkeeper", "Tonkeeper", "ton://", 0xFF45AEF5.toInt());

        companion object {
            fun fromId(raw: String?): WalletProvider {
                val clean = raw?.trim()?.lowercase(Locale.ROOT).orEmpty()
                return entries.firstOrNull { it.id == clean } ?: SEND
            }
        }
    }

    private fun prefs(): SharedPreferences =
        ApplicationLoader.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private fun isActivityAlive(activity: Activity?): Boolean =
        activity != null && !activity.isFinishing && !activity.isDestroyed

    private fun toast(msg: String) {
        AndroidUtilities.runOnUIThread {
            Toast.makeText(ApplicationLoader.applicationContext, msg, Toast.LENGTH_SHORT).show()
        }
    }

    private fun copyText(text: String) {
        AndroidUtilities.runOnUIThread {
            try {
                val cm = ApplicationLoader.applicationContext.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                cm?.setPrimaryClip(ClipData.newPlainText("MediaTok", text))
            } catch (e: Throwable) {
                FileLog.e(e)
            }
        }
    }

    // MARK: - Command Router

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
            ".showcase", ".top", ".features" -> {
                AndroidUtilities.runOnUIThread { openFeatureShowcaseDialog(activity, account, dialogId) }
                true
            }
            ".wallets", ".wallet" -> {
                AndroidUtilities.runOnUIThread { openMultiWalletsHubDialog(activity, account, dialogId, null) }
                true
            }
            ".gram" -> {
                AndroidUtilities.runOnUIThread { openMultiWalletsHubDialog(activity, account, dialogId, WalletProvider.GRAM) }
                true
            }
            ".send", ".cryptobot", ".cbot" -> {
                AndroidUtilities.runOnUIThread { openMultiWalletsHubDialog(activity, account, dialogId, WalletProvider.SEND) }
                true
            }
            ".xr" -> {
                AndroidUtilities.runOnUIThread { openMultiWalletsHubDialog(activity, account, dialogId, WalletProvider.XROCKET) }
                true
            }
            ".cheque", ".check" -> {
                AndroidUtilities.runOnUIThread { openCreateChequeDialog(activity, account, dialogId, activeProvider()) }
                true
            }
            ".w26", ".w27", ".power" -> {
                AndroidUtilities.runOnUIThread { openWave26_27HubDialog(activity, account, dialogId) }
                true
            }
            ".lockdown", ".777000" -> {
                val next = when (arg.trim().lowercase(Locale.ROOT)) {
                    "on", "1", "вкл" -> true
                    "off", "0", "выкл" -> false
                    else -> !isLockdownEnabled()
                }
                setLockdownEnabled(next)
                toast(if (next) "Защита 777000 Lockdown ВКЛ: коды входа под охраной" else "Защита 777000 Lockdown ВЫКЛ")
                true
            }
            ".adminlog" -> {
                AndroidUtilities.runOnUIThread { openAdminLogDialog(activity) }
                true
            }
            ".giveaways", ".giveaway" -> {
                scanChatGiveaways(activity, account, dialogId)
                true
            }
            ".hidetag", ".all" -> {
                sendHiddenTagToAll(account, dialogId, arg.ifBlank { "Внимание!" }, params)
                true
            }
            ".killbio" -> {
                clearOwnBioNow(account)
                true
            }
            ".proxy1tap" -> {
                applyOneTapProxyCommand(activity, arg)
                true
            }
            ".godmode", ".pro" -> {
                AndroidUtilities.runOnUIThread { openMediaTokProDialog(activity) }
                true
            }
            ".p2p", ".rates" -> {
                AndroidUtilities.runOnUIThread { openP2PCalculatorDialog(activity, arg) }
                true
            }
            ".finance", ".goals" -> {
                AndroidUtilities.runOnUIThread { openFinanceGoalsDialog(activity) }
                true
            }
            ".wishlist", ".wish" -> {
                AndroidUtilities.runOnUIThread { openGiftWishlistDialog(activity, account, dialogId) }
                true
            }
            ".mindmap", ".mm" -> {
                val src = arg.ifBlank { extractReplyText(params?.replyToMsg) }
                AndroidUtilities.runOnUIThread { openMindMapDialog(activity, account, dialogId, src) }
                true
            }
            ".ollama", ".localai" -> {
                if (arg.isBlank()) {
                    AndroidUtilities.runOnUIThread { openOllamaConfigDialog(activity, account, dialogId) }
                } else {
                    runOllamaGenerate(activity, account, dialogId, arg)
                }
                true
            }
            else -> false
        }
    }

    // MARK: - Incoming 777000 Lockdown & Admin Event Hook

    @JvmStatic
    fun isLockdownEnabled(): Boolean = prefs().getBoolean(KEY_LOCKDOWN_777000, true)

    @JvmStatic
    fun setLockdownEnabled(enabled: Boolean) {
        prefs().edit().putBoolean(KEY_LOCKDOWN_777000, enabled).apply()
    }

    @JvmStatic
    fun onIncomingMessages(account: Int, dialogId: Long, messages: List<MessageObject>) {
        if (messages.isEmpty()) return
        if (dialogId == 777000L && isLockdownEnabled()) {
            for (m in messages) {
                val txt = (m.messageText?.toString() ?: m.messageOwner?.message).orEmpty()
                if (txt.contains("code", ignoreCase = true) || txt.contains("код", ignoreCase = true) || Regex("\\b\\d{5}\\b").containsMatchIn(txt)) {
                    recordAdminEvent("777000: зафиксирован входящий код входа Telegram (Lockdown активен)")
                    toast("⚠️ Lockdown 777000: пришёл код входа! Никому не пересылайте это сообщение.")
                    break
                }
            }
        }
        for (m in messages) {
            val action = m.messageOwner?.action ?: continue
            val stamp = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())
            val desc = when (action) {
                is TLRPC.TL_messageActionChatDeleteUser -> "[$stamp] Чат $dialogId: удалён участник ${action.user_id}"
                is TLRPC.TL_messageActionChatAddUser -> "[$stamp] Чат $dialogId: добавлены участники ${action.users}"
                is TLRPC.TL_messageActionPinMessage -> "[$stamp] Чат $dialogId: закреплено сообщение #${m.replyMessageObject?.id ?: m.id}"
                is TLRPC.TL_messageActionChatEditTitle -> "[$stamp] Чат $dialogId: изменено название на «${action.title}»"
                else -> null
            }
            if (desc != null) {
                recordAdminEvent(desc)
            }
        }
    }

    private fun recordAdminEvent(entry: String) {
        synchronized(adminEvents) {
            if (adminEvents.isEmpty()) {
                val raw = prefs().getString(KEY_ADMIN_LOG, "").orEmpty()
                if (raw.isNotBlank()) {
                    try {
                        val arr = JSONArray(raw)
                        for (i in 0 until min(arr.length(), 100)) {
                            adminEvents.add(arr.optString(i, ""))
                        }
                    } catch (_: Throwable) {
                    }
                }
            }
            adminEvents.add(0, entry)
            while (adminEvents.size > 100) {
                adminEvents.removeAt(adminEvents.size - 1)
            }
            val out = JSONArray()
            for (e in adminEvents) out.put(e)
            prefs().edit().putString(KEY_ADMIN_LOG, out.toString()).apply()
        }
    }

    // MARK: - 1. Feature Showcase («Витрина топ-фич MediaTok»)

    @JvmStatic
    fun openFeatureShowcaseDialog(activity: Activity?, account: Int = UserConfig.selectedAccount, dialogId: Long = 0L) {
        if (!isActivityAlive(activity)) return
        val act = activity!!
        val weakAct = WeakReference(act)

        val scroll = ScrollView(act)
        val root = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            val p = AndroidUtilities.dp(16f)
            setPadding(p, AndroidUtilities.dp(10f), p, p)
        }
        scroll.addView(root)

        val subtitle = TextView(act).apply {
            text = "Быстрый запуск лучших функций MediaTok в 1 тап (единый стандарт iOS • Windows • Android):"
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13.5f)
            setTextColor(Theme.getColor(Theme.key_dialogTextGray2))
            setPadding(0, 0, 0, AndroidUtilities.dp(10f))
        }
        root.addView(subtitle)

        var dialogRef: AlertDialog? = null

        fun addCategoryHeader(title: String) {
            val tv = TextView(act).apply {
                text = title
                setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14f)
                typeface = AndroidUtilities.bold()
                setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlueHeader))
                setPadding(0, AndroidUtilities.dp(10f), 0, AndroidUtilities.dp(6f))
            }
            root.addView(tv)
        }

        fun addCard(badge: String, title: String, desc: String, onClick: (Activity) -> Unit) {
            val card = LinearLayout(act).apply {
                orientation = LinearLayout.VERTICAL
                val padH = AndroidUtilities.dp(14f)
                val padV = AndroidUtilities.dp(11f)
                setPadding(padH, padV, padH, padV)
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = AndroidUtilities.dp(12f).toFloat()
                    setColor(Theme.getColor(Theme.key_windowBackgroundGray))
                }
                isClickable = true
                setOnClickListener {
                    dialogRef?.dismiss()
                    weakAct.get()?.takeIf { isActivityAlive(it) }?.let(onClick)
                }
            }
            val topTv = TextView(act).apply {
                text = "$badge  $title"
                setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15f)
                typeface = AndroidUtilities.bold()
                setTextColor(Theme.getColor(Theme.key_dialogTextBlack))
            }
            val subTv = TextView(act).apply {
                text = desc
                setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12.5f)
                setTextColor(Theme.getColor(Theme.key_dialogTextGray2))
                setPadding(0, AndroidUtilities.dp(3f), 0, 0)
            }
            card.addView(topTv)
            card.addView(subTv)
            root.addView(card, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0f, 0f, 0f, 8f))
        }

        addCategoryHeader("Оформление и Кастомизация")
        addCard("✨", "Liquid Glass шапка (.liquidbar)", "Переливающийся призматический верхний бар в стиле iOS 27") {
            val next = !MediaTokPowerHelper.isLiquidGlassBarEnabled()
            MediaTokPowerHelper.setLiquidGlassBarEnabled(next)
            toast(if (next) "Liquid Glass верхний бар ВКЛ" else "Liquid Glass верхний бар ВЫКЛ")
        }
        addCard("🔤", "Студия 80+ шрифтов и .ttf конструктор", "Кастомные шрифты интерфейса, 32 стиля чата и генератор своих .ttf") { a ->
            MediaTokFontHelper.openFontStudioDialog(a, 0)
        }
        addCard("🌍", "Языковая студия (66 паков)", "Мгновенная смена сленговых паков и live-редактор всех строк") { a ->
            MediaTokLangHelper.openLanguageStudioDialog(a, 0)
        }
        addCard("🎮", "Интеграции профиля (Steam / Spotify / Discord)", "Привязка игровых и музыкальных карточек с облачной синхронизацией") { a ->
            val targetPeer = if (dialogId != 0L) dialogId else UserConfig.getInstance(account).getClientUserId()
            MediaTokIntegrationsHelper.openIntegrationsDialog(a, account, targetPeer)
        }

        addCategoryHeader("Кошельки, Крипта и Финансы")
        addCard("💎", "Мульти-кошельки (@gram • @send • @xrocket)", "Портфель, реальные балансы Crypto Pay / Rocket Pay / TonAPI v2 и отправка чеков") { a ->
            openMultiWalletsHubDialog(a, account, dialogId, null)
        }
        addCard("💱", "Калькулятор P2P и Биржевых курсов (.p2p)", "Живой пересчёт TON / USDT в RUB, USD, KZT и UAH (CoinGecko + Bybit)") { a ->
            openP2PCalculatorDialog(a, "")
        }
        addCard("🎯", "Финансовые цели (.finance) и Вишлист (.wishlist)", "Личные крипто-цели накопления и синхронизируемый список желаемых подарков") { a ->
            openFinanceGoalsDialog(a)
        }

        addCategoryHeader("Безопасность и Приватность")
        addCard("🛡️", "Защита 777000 Lockdown и Центр Волн 26–27", "Охрана кодов входа, журнал админов, сканер розыгрышей и Pro-режим") { a ->
            openWave26_27HubDialog(a, account, dialogId)
        }
        addCard("🔍", "Анти-Казино щит и Фильтр спама", "Автоблокировка казино-рекламы и стоп-слов во всех чатах") { a ->
            MediaTokWavesHelper.openAntiCasinoDialog(a)
        }
        addCard("🌐", "Встроенные 1-тап Прокси (MTProto / SOCKS5)", "Быстрое подключение без системного VPN") { a ->
            MediaTokWavesHelper.openProxyHubDialog(a)
        }

        addCategoryHeader("ИИ и Умные Инструменты")
        addCard("🤖", "Локальный ИИ Ollama (.ollama) и Майндмэпы", "Приватная LAN-нейросеть без облака и генератор древовидных схем (.mindmap)") { a ->
            openOllamaConfigDialog(a, account, dialogId)
        }
        addCard("⚡", "Настройки Gemini AI и Команд (.mt)", "Ключ Gemini, авто-удаление .autodel / .wipe и центр обновлений") { a ->
            MediaTokHelper.openSettingsDialog(a)
        }

        dialogRef = AlertDialog.Builder(act)
            .setTitle("Витрина топ-фич MediaTok")
            .setView(scroll)
            .setNegativeButton(LocaleController.getString(R.string.Close), null)
            .create()
        dialogRef?.show()
    }

    // MARK: - 2. Wave 28 Multi-Wallets (@gram, @send, @xrocket, Tonkeeper)

    private fun activeProvider(): WalletProvider =
        WalletProvider.fromId(prefs().getString(KEY_WALLET_PROVIDER, WalletProvider.SEND.id))

    private fun setActiveProvider(p: WalletProvider) {
        prefs().edit().putString(KEY_WALLET_PROVIDER, p.id).apply()
    }

    private fun getVisBalance(p: WalletProvider, asset: String, def: Double): Double {
        val raw = prefs().getString("mt_w28_bal_${p.id}_${asset.uppercase(Locale.ROOT)}", null)?.toDoubleOrNull()
        return if (raw != null && raw.isFinite() && raw >= 0.0) raw else def
    }

    private fun setVisBalance(p: WalletProvider, asset: String, value: Double) {
        val safe = if (value.isFinite() && value >= 0.0) min(value, 1e12) else 0.0
        prefs().edit().putString("mt_w28_bal_${p.id}_${asset.uppercase(Locale.ROOT)}", safe.toString()).apply()
    }

    private fun refreshLiveRatesAsync(onUpdated: (() -> Unit)? = null) {
        val now = System.currentTimeMillis()
        if (now - ratesFetchedAtMs < 45_000L) {
            onUpdated?.let { AndroidUtilities.runOnUIThread(it) }
            return
        }
        ratesFetchedAtMs = now
        Thread {
            var conn: HttpURLConnection? = null
            try {
                conn = (URL("https://api.coingecko.com/api/v3/simple/price?ids=the-open-network,tether&vs_currencies=usd,rub").openConnection() as HttpURLConnection).apply {
                    connectTimeout = 8000
                    readTimeout = 8000
                    setRequestProperty("User-Agent", "MediaTok/Wallets")
                }
                if (conn.responseCode in 200..299) {
                    val root = JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
                    val ton = root.optJSONObject("the-open-network")
                    val usdt = root.optJSONObject("tether")
                    val u = ton?.optDouble("usd", Double.NaN) ?: Double.NaN
                    val r = ton?.optDouble("rub", Double.NaN) ?: Double.NaN
                    val ur = usdt?.optDouble("rub", Double.NaN) ?: Double.NaN
                    if (u.isFinite() && u > 0.01) tonUsd = u
                    if (r.isFinite() && r > 0.1) tonRub = r
                    if (ur.isFinite() && ur > 1.0) usdtRub = ur
                }
            } catch (_: Throwable) {
            } finally {
                conn?.disconnect()
            }
            var bybitConn: HttpURLConnection? = null
            try {
                bybitConn = (URL("https://api.bybit.com/v5/market/tickers?category=spot&symbol=TONUSDT").openConnection() as HttpURLConnection).apply {
                    connectTimeout = 8000
                    readTimeout = 8000
                    setRequestProperty("User-Agent", "MediaTok/BybitRate")
                }
                if (bybitConn.responseCode in 200..299) {
                    val root = JSONObject(bybitConn.inputStream.bufferedReader().use { it.readText() })
                    val px = root.optJSONObject("result")?.optJSONArray("list")?.optJSONObject(0)?.optString("lastPrice", "")?.toDoubleOrNull()
                    if (px != null && px.isFinite() && px > 0.01) {
                        tonUsd = px
                    }
                }
            } catch (_: Throwable) {
            } finally {
                bybitConn?.disconnect()
            }
            onUpdated?.let { AndroidUtilities.runOnUIThread(it) }
        }.start()
    }

    private fun fiatUsdFor(asset: String, amount: Double): Double {
        if (!amount.isFinite() || amount <= 0.0) return 0.0
        return when (asset.uppercase(Locale.ROOT)) {
            "TON" -> amount * tonUsd
            "USDT" -> amount
            "GRAM" -> amount * gramUsd
            "NOT" -> amount * notUsd
            else -> 0.0
        }
    }

    @JvmStatic
    fun openMultiWalletsHubDialog(
        activity: Activity?,
        account: Int = UserConfig.selectedAccount,
        dialogId: Long = 0L,
        forcedProvider: WalletProvider? = null
    ) {
        if (!isActivityAlive(activity)) return
        val act = activity!!
        val weakAct = WeakReference(act)
        if (forcedProvider != null) setActiveProvider(forcedProvider)
        val provider = activeProvider()
        val showRub = prefs().getBoolean(KEY_WALLET_SHOW_RUB, false)
        val streamMask = MediaTokPowerHelper.isStreamModeEnabled()

        val defaultTon = when (provider) {
            WalletProvider.GRAM -> 142.5
            WalletProvider.SEND -> 85.0
            WalletProvider.XROCKET -> 64.0
            WalletProvider.TONKEEPER -> 120.0
        }
        val tonBal = getVisBalance(provider, "TON", defaultTon)
        val usdtBal = getVisBalance(provider, "USDT", 250.0)
        val gramBal = getVisBalance(provider, "GRAM", 50000.0)
        val totalUsd = fiatUsdFor("TON", tonBal) + fiatUsdFor("USDT", usdtBal) + fiatUsdFor("GRAM", gramBal)
        val totalRub = totalUsd * usdtRub

        val scroll = ScrollView(act)
        val root = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            val p = AndroidUtilities.dp(16f)
            setPadding(p, AndroidUtilities.dp(10f), p, p)
        }
        scroll.addView(root)

        var dlgRef: AlertDialog? = null

        // Provider Switcher Row
        val tabsRow = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        for (wp in WalletProvider.entries) {
            val selected = wp == provider
            val tab = TextView(act).apply {
                text = wp.title
                gravity = Gravity.CENTER
                setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12f)
                typeface = AndroidUtilities.bold()
                setTextColor(if (selected) Color.WHITE else Theme.getColor(Theme.key_dialogTextBlack))
                setPadding(AndroidUtilities.dp(8f), AndroidUtilities.dp(7f), AndroidUtilities.dp(8f), AndroidUtilities.dp(7f))
                background = GradientDrawable().apply {
                    cornerRadius = AndroidUtilities.dp(10f).toFloat()
                    setColor(if (selected) wp.accentColor else Theme.getColor(Theme.key_windowBackgroundGray))
                }
                setOnClickListener {
                    dlgRef?.dismiss()
                    weakAct.get()?.takeIf { isActivityAlive(it) }?.let { a ->
                        openMultiWalletsHubDialog(a, account, dialogId, wp)
                    }
                }
            }
            tabsRow.addView(tab, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f, 2, 0, 2, 8))
        }
        root.addView(tabsRow)

        // Hero Balance Card
        val heroCard = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            val p = AndroidUtilities.dp(16f)
            setPadding(p, p, p, p)
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(provider.accentColor, 0xFF141B29.toInt())
            ).apply {
                cornerRadius = AndroidUtilities.dp(16f).toFloat()
            }
        }
        val heroSub = TextView(act).apply {
            text = "${provider.title} (${provider.botHandle}) • Нажмите на сумму для смены USD/RUB"
            setTextColor(0xCCFFFFFF.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12f)
        }
        val formattedTotal = if (streamMask) {
            "••••••"
        } else if (showRub) {
            String.format(Locale.US, "%,.0f ₽", totalRub)
        } else {
            String.format(Locale.US, "$%,.2f", totalUsd)
        }
        val heroTotalTv = TextView(act).apply {
            text = formattedTotal
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 28f)
            typeface = AndroidUtilities.bold()
            setPadding(0, AndroidUtilities.dp(6f), 0, AndroidUtilities.dp(6f))
            setOnClickListener {
                prefs().edit().putBoolean(KEY_WALLET_SHOW_RUB, !showRub).apply()
                dlgRef?.dismiss()
                weakAct.get()?.takeIf { isActivityAlive(it) }?.let { a ->
                    openMultiWalletsHubDialog(a, account, dialogId, provider)
                }
            }
        }
        val assetsTv = TextView(act).apply {
            text = if (streamMask) {
                "TON: ••••  |  USDT: ••••  |  GRAM: ••••"
            } else {
                String.format(Locale.US, "TON: %.2f  •  USDT: %.2f  •  GRAM: %.0f", tonBal, usdtBal, gramBal)
            }
            setTextColor(0xEEFFFFFF.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13f)
        }
        heroCard.addView(heroSub)
        heroCard.addView(heroTotalTv)
        heroCard.addView(assetsTv)
        root.addView(heroCard, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0f, 4f, 0f, 10f))

        fun addActionBtn(label: String, onClick: (Activity) -> Unit) {
            val btn = TextView(act).apply {
                text = label
                setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14.5f)
                setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlueText))
                setPadding(AndroidUtilities.dp(12f), AndroidUtilities.dp(11f), AndroidUtilities.dp(12f), AndroidUtilities.dp(11f))
                background = GradientDrawable().apply {
                    cornerRadius = AndroidUtilities.dp(10f).toFloat()
                    setColor(Theme.getColor(Theme.key_windowBackgroundGray))
                }
                setOnClickListener {
                    dlgRef?.dismiss()
                    weakAct.get()?.takeIf { isActivityAlive(it) }?.let(onClick)
                }
            }
            root.addView(btn, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0f, 0f, 0f, 7f))
        }

        addActionBtn("📨 Создать и отправить чек (${provider.botHandle})") { a ->
            openCreateChequeDialog(a, account, dialogId, provider)
        }
        if (provider == WalletProvider.SEND || provider == WalletProvider.XROCKET) {
            addActionBtn("🔌 Запросить РИЛ баланс по официальному API (${provider.title})") { a ->
                openRealCustodialApiDialog(a, account, dialogId, provider)
            }
        }
        addActionBtn("⛓️ РИЛ ончейн-баланс TON / GRAM / USDT (TonAPI v2)") { a ->
            openRealOnchainTonDialog(a, account, dialogId)
        }
        addActionBtn("💸 РИЛ перевод по адресу ton://transfer (TON / USDT / GRAM)") { a ->
            openTonTransferDeepLinkDialog(a)
        }
        addActionBtn("✏️ Изменить визуальные балансы портфеля (${provider.title})") { a ->
            openEditVisualBalancesDialog(a, account, dialogId, provider)
        }

        dlgRef = AlertDialog.Builder(act)
            .setTitle("Мульти-кошельки MediaTok")
            .setView(scroll)
            .setNegativeButton(LocaleController.getString(R.string.Close), null)
            .create()
        dlgRef?.show()

        refreshLiveRatesAsync()
    }

    private fun openEditVisualBalancesDialog(activity: Activity, account: Int, dialogId: Long, provider: WalletProvider) {
        if (!isActivityAlive(activity)) return
        val weakAct = WeakReference(activity)
        val layout = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            val p = AndroidUtilities.dp(20f)
            setPadding(p, AndroidUtilities.dp(8f), p, AndroidUtilities.dp(4f))
        }
        fun field(hintText: String, initial: Double): EditTextBoldCursor {
            return EditTextBoldCursor(activity).apply {
                hint = hintText
                setText(initial.toString())
                inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
                setTextColor(Theme.getColor(Theme.key_dialogTextBlack))
                setHintTextColor(Theme.getColor(Theme.key_dialogTextGray2))
                isSingleLine = true
                layout.addView(this, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0f, 0f, 0f, 6f))
            }
        }
        val tonF = field("Баланс TON", getVisBalance(provider, "TON", 85.0))
        val usdtF = field("Баланс USDT", getVisBalance(provider, "USDT", 250.0))
        val gramF = field("Баланс GRAM", getVisBalance(provider, "GRAM", 50000.0))

        AlertDialog.Builder(activity)
            .setTitle("Балансы ${provider.title}")
            .setView(layout)
            .setPositiveButton(LocaleController.getString(R.string.Save)) { _, _ ->
                tonF.text?.toString()?.replace(',', '.')?.toDoubleOrNull()?.let { if (it.isFinite()) setVisBalance(provider, "TON", it) }
                usdtF.text?.toString()?.replace(',', '.')?.toDoubleOrNull()?.let { if (it.isFinite()) setVisBalance(provider, "USDT", it) }
                gramF.text?.toString()?.replace(',', '.')?.toDoubleOrNull()?.let { if (it.isFinite()) setVisBalance(provider, "GRAM", it) }
                toast("Балансы ${provider.title} обновлены")
                weakAct.get()?.takeIf { isActivityAlive(it) }?.let { a ->
                    openMultiWalletsHubDialog(a, account, dialogId, provider)
                }
            }
            .setNegativeButton(LocaleController.getString(R.string.Cancel), null)
            .show()
    }

    private fun openCreateChequeDialog(activity: Activity?, account: Int, dialogId: Long, provider: WalletProvider) {
        if (!isActivityAlive(activity)) return
        val act = activity!!
        val layout = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            val p = AndroidUtilities.dp(20f)
            setPadding(p, AndroidUtilities.dp(8f), p, AndroidUtilities.dp(4f))
        }
        val assetF = EditTextBoldCursor(act).apply {
            hint = "Валюта (TON, USDT, GRAM)"
            setText("TON")
            isSingleLine = true
            setTextColor(Theme.getColor(Theme.key_dialogTextBlack))
        }
        val amountF = EditTextBoldCursor(act).apply {
            hint = "Сумма чека (например 15)"
            setText("10")
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
            isSingleLine = true
            setTextColor(Theme.getColor(Theme.key_dialogTextBlack))
        }
        val commentF = EditTextBoldCursor(act).apply {
            hint = "Комментарий к чеку (необязательно)"
            isSingleLine = true
            setTextColor(Theme.getColor(Theme.key_dialogTextBlack))
        }
        layout.addView(assetF)
        layout.addView(amountF)
        layout.addView(commentF)

        AlertDialog.Builder(act)
            .setTitle("Чек ${provider.title} (${provider.botHandle})")
            .setView(layout)
            .setPositiveButton("РИЛ чек (API)") { _, _ ->
                val asset = assetF.text?.toString()?.trim()?.uppercase(Locale.ROOT).orEmpty().ifEmpty { "TON" }
                val amt = amountF.text?.toString()?.trim()?.replace(',', '.')?.toDoubleOrNull() ?: 0.0
                val comm = commentF.text?.toString()?.trim().orEmpty()
                if (!amt.isFinite() || amt <= 0.0) {
                    toast("Введите корректную сумму больше 0")
                    return@setPositiveButton
                }
                createAndSendRealApiCheque(act, account, dialogId, provider, asset, amt, comm)
            }
            .setNeutralButton("Визуал в чат") { _, _ ->
                val asset = assetF.text?.toString()?.trim()?.uppercase(Locale.ROOT).orEmpty().ifEmpty { "TON" }
                val amt = amountF.text?.toString()?.trim()?.replace(',', '.')?.toDoubleOrNull() ?: 0.0
                val comm = commentF.text?.toString()?.trim().orEmpty()
                if (!amt.isFinite() || amt <= 0.0 || dialogId == 0L) {
                    toast("Откройте чат и укажите корректную сумму")
                    return@setNeutralButton
                }
                val botLink = when (provider) {
                    WalletProvider.GRAM -> "https://t.me/gram?start=chq_${System.currentTimeMillis() % 1000000}"
                    WalletProvider.XROCKET -> "https://t.me/xrocket?start=mc_${System.currentTimeMillis() % 1000000}"
                    else -> "https://t.me/send?start=CQ${System.currentTimeMillis() % 1000000}"
                }
                val text = buildString {
                    append("💸 Чек ${provider.title}: ${String.format(Locale.US, "%.4f", amt).trimEnd('0').trimEnd('.')} $asset\n")
                    if (comm.isNotEmpty()) append("💬 $comm\n")
                    append("🔗 Получить: $botLink")
                }
                SendMessagesHelper.getInstance(account).sendMessage(SendMessagesHelper.SendMessageParams.of(text, dialogId))
            }
            .setNegativeButton(LocaleController.getString(R.string.Cancel), null)
            .show()
    }

    private fun openRealCustodialApiDialog(activity: Activity, account: Int, dialogId: Long, provider: WalletProvider) {
        if (!isActivityAlive(activity)) return
        val weakAct = WeakReference(activity)
        val isSend = provider == WalletProvider.SEND
        val prefKey = if (isSend) KEY_CRYPTOPAY_TOKEN else KEY_ROCKETPAY_KEY
        val saved = prefs().getString(prefKey, "").orEmpty()

        val layout = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            val p = AndroidUtilities.dp(20f)
            setPadding(p, AndroidUtilities.dp(8f), p, AndroidUtilities.dp(4f))
        }
        val tokenF = EditTextBoldCursor(activity).apply {
            hint = if (isSend) "Crypto-Pay-API-Token (@send -> Crypto Pay)" else "Rocket-Pay-Key (@xrocket -> Rocket Pay)"
            setText(saved)
            isSingleLine = true
            setTextColor(Theme.getColor(Theme.key_dialogTextBlack))
        }
        layout.addView(tokenF)

        AlertDialog.Builder(activity)
            .setTitle("РИЛ API ${provider.title}")
            .setView(layout)
            .setPositiveButton("Проверить баланс") { _, _ ->
                val tok = tokenF.text?.toString()?.trim().orEmpty()
                prefs().edit().putString(prefKey, tok).apply()
                if (tok.isEmpty()) {
                    toast("Введите API-ключ")
                    return@setPositiveButton
                }
                fetchRealCustodialBalanceAsync(provider, tok) { summary, err ->
                    val uiAct = weakAct.get()
                    if (!isActivityAlive(uiAct)) return@fetchRealCustodialBalanceAsync
                    AlertDialog.Builder(uiAct!!)
                        .setTitle(if (err != null) "Ошибка API" else "Баланс ${provider.title}")
                        .setMessage(err ?: summary)
                        .setPositiveButton(LocaleController.getString(R.string.OK), null)
                        .show()
                }
            }
            .setNegativeButton(LocaleController.getString(R.string.Cancel), null)
            .show()
    }

    private fun fetchRealCustodialBalanceAsync(
        provider: WalletProvider,
        apiToken: String,
        onDone: (summary: String, error: String?) -> Unit
    ) {
        Thread {
            var conn: HttpURLConnection? = null
            try {
                if (provider == WalletProvider.SEND) {
                    conn = (URL("https://pay.crypt.bot/api/getBalance").openConnection() as HttpURLConnection).apply {
                        requestMethod = "GET"
                        connectTimeout = 10000
                        readTimeout = 10000
                        setRequestProperty("Crypto-Pay-API-Token", apiToken)
                        setRequestProperty("User-Agent", "MediaTok/CryptoPayAPI")
                    }
                    val code = conn.responseCode
                    val stream = if (code in 200..299) conn.inputStream else conn.errorStream
                    val body = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
                    val obj = if (body.isNotBlank()) JSONObject(body) else JSONObject()
                    if (code !in 200..299 || !obj.optBoolean("ok", false)) {
                        val errName = obj.optJSONObject("error")?.optString("name", "").orEmpty().ifEmpty { "HTTP $code" }
                        AndroidUtilities.runOnUIThread { onDone("", "Crypto Pay API отклонил запрос: $errName") }
                        return@Thread
                    }
                    val arr = obj.optJSONArray("result") ?: JSONArray()
                    val lines = ArrayList<String>()
                    var totalUsd = 0.0
                    for (i in 0 until arr.length()) {
                        val b = arr.optJSONObject(i) ?: continue
                        val cur = b.optString("currency_code", "").uppercase(Locale.ROOT)
                        val avail = b.optString("available", "0").toDoubleOrNull()?.takeIf { it.isFinite() && it > 0.0 } ?: 0.0
                        val hold = b.optString("onhold", "0").toDoubleOrNull()?.takeIf { it.isFinite() && it > 0.0 } ?: 0.0
                        totalUsd += fiatUsdFor(cur, avail)
                        if (avail > 0.0 || hold > 0.0) {
                            lines.add("• $cur: $avail (в холде: $hold)")
                        }
                    }
                    if (lines.isEmpty()) lines.add("• Все балансы приложения Crypto Pay равны 0")
                    val report = "РИЛ баланс Crypto Pay (@send):\nИтого: $${String.format(Locale.US, "%.2f", totalUsd)} | ${String.format(Locale.US, "%.0f", totalUsd * usdtRub)} ₽\n" + lines.joinToString("\n")
                    AndroidUtilities.runOnUIThread { onDone(report, null) }
                } else {
                    conn = (URL("https://pay.xrocket.tg/app/info").openConnection() as HttpURLConnection).apply {
                        requestMethod = "GET"
                        connectTimeout = 10000
                        readTimeout = 10000
                        setRequestProperty("Rocket-Pay-Key", apiToken)
                        setRequestProperty("User-Agent", "MediaTok/xRocketPayAPI")
                    }
                    val code = conn.responseCode
                    val stream = if (code in 200..299) conn.inputStream else conn.errorStream
                    val body = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
                    val obj = if (body.isNotBlank()) JSONObject(body) else JSONObject()
                    if (code !in 200..299 || !obj.optBoolean("success", false)) {
                        val msg = obj.optString("message", "").ifEmpty { "HTTP $code" }
                        AndroidUtilities.runOnUIThread { onDone("", "xRocket Pay API отклонил запрос: $msg") }
                        return@Thread
                    }
                    val data = obj.optJSONObject("data") ?: JSONObject()
                    val arr = data.optJSONArray("balances") ?: JSONArray()
                    val lines = ArrayList<String>()
                    var totalUsd = 0.0
                    for (i in 0 until arr.length()) {
                        val b = arr.optJSONObject(i) ?: continue
                        var cur = b.optString("currency", "").uppercase(Locale.ROOT)
                        if (cur == "TONCOIN") cur = "TON"
                        val bal = b.optString("balance", "0").toDoubleOrNull()?.takeIf { it.isFinite() && it > 0.0 } ?: 0.0
                        totalUsd += fiatUsdFor(cur, bal)
                        if (bal > 0.0 || lines.size < 4) {
                            lines.add("• $cur: $bal")
                        }
                    }
                    val report = "РИЛ баланс xRocket Pay (@xrocket):\nИтого: $${String.format(Locale.US, "%.2f", totalUsd)} | ${String.format(Locale.US, "%.0f", totalUsd * usdtRub)} ₽\n" + lines.joinToString("\n")
                    AndroidUtilities.runOnUIThread { onDone(report, null) }
                }
            } catch (e: Throwable) {
                AndroidUtilities.runOnUIThread { onDone("", "Сетевая ошибка: ${e.message ?: "timeout"}") }
            } finally {
                conn?.disconnect()
            }
        }.start()
    }

    private fun isSafeChequeLink(raw: String): Boolean {
        val t = raw.trim()
        val low = t.lowercase(Locale.ROOT)
        if (!low.startsWith("https://") && !low.startsWith("tg://")) return false
        return try {
            URI(t)
            true
        } catch (_: Throwable) {
            false
        }
    }

    private fun createAndSendRealApiCheque(
        activity: Activity,
        account: Int,
        dialogId: Long,
        provider: WalletProvider,
        asset: String,
        amount: Double,
        comment: String
    ) {
        val isSend = provider != WalletProvider.XROCKET
        val token = prefs().getString(if (isSend) KEY_CRYPTOPAY_TOKEN else KEY_ROCKETPAY_KEY, "").orEmpty().trim()
        if (token.isEmpty()) {
            openRealCustodialApiDialog(activity, account, dialogId, if (isSend) WalletProvider.SEND else WalletProvider.XROCKET)
            return
        }
        val cleanAmt = max(0.0001, min(1e9, amount))
        Thread {
            var conn: HttpURLConnection? = null
            try {
                if (isSend) {
                    val payload = JSONObject().apply {
                        put("asset", asset)
                        put("amount", String.format(Locale.US, "%.6f", cleanAmt).trimEnd('0').trimEnd('.'))
                    }
                    conn = (URL("https://pay.crypt.bot/api/createCheck").openConnection() as HttpURLConnection).apply {
                        requestMethod = "POST"
                        doOutput = true
                        connectTimeout = 12000
                        readTimeout = 12000
                        setRequestProperty("Crypto-Pay-API-Token", token)
                        setRequestProperty("Content-Type", "application/json")
                    }
                    conn.outputStream.use { it.write(payload.toString().toByteArray(Charsets.UTF_8)) }
                    val code = conn.responseCode
                    val stream = if (code in 200..299) conn.inputStream else conn.errorStream
                    val root = JSONObject(stream?.bufferedReader()?.use { it.readText() }.orEmpty().ifEmpty { "{}" })
                    val res = root.optJSONObject("result")
                    if (code !in 200..299 || !root.optBoolean("ok", false) || res == null) {
                        val errName = root.optJSONObject("error")?.optString("name", "HTTP $code") ?: "HTTP $code"
                        toast("Crypto Pay отклонил создание чека: $errName")
                        return@Thread
                    }
                    val rawUrl = res.optString("bot_check_url", "").trim()
                    val safeUrl = if (isSafeChequeLink(rawUrl)) {
                        rawUrl
                    } else {
                        val safeId = res.optString("check_id", "").filter { it.isLetterOrDigit() || it == '_' || it == '-' }
                        if (safeId.isEmpty()) {
                            toast("В ответе Crypto Pay отсутствует валидная ссылка чека")
                            return@Thread
                        }
                        "https://t.me/send?start=$safeId"
                    }
                    AndroidUtilities.runOnUIThread {
                        if (dialogId != 0L) {
                            val msg = buildString {
                                append("💸 РИЛ Чек @send: $cleanAmt $asset\n")
                                if (comment.isNotEmpty()) append("💬 $comment\n")
                                append(safeUrl)
                            }
                            SendMessagesHelper.getInstance(account).sendMessage(SendMessagesHelper.SendMessageParams.of(msg, dialogId))
                        } else {
                            copyText(safeUrl)
                            toast("РИЛ чек создан и скопирован в буфер")
                        }
                    }
                } else {
                    val payload = JSONObject().apply {
                        put("currency", if (asset == "TON") "TONCOIN" else asset)
                        put("chequePerUser", cleanAmt)
                        put("usersNumber", 1)
                        put("refProgram", 0)
                    }
                    if (comment.isNotEmpty()) payload.put("description", comment)
                    conn = (URL("https://pay.xrocket.tg/multi-cheque").openConnection() as HttpURLConnection).apply {
                        requestMethod = "POST"
                        doOutput = true
                        connectTimeout = 12000
                        readTimeout = 12000
                        setRequestProperty("Rocket-Pay-Key", token)
                        setRequestProperty("Content-Type", "application/json")
                    }
                    conn.outputStream.use { it.write(payload.toString().toByteArray(Charsets.UTF_8)) }
                    val code = conn.responseCode
                    val stream = if (code in 200..299) conn.inputStream else conn.errorStream
                    val root = JSONObject(stream?.bufferedReader()?.use { it.readText() }.orEmpty().ifEmpty { "{}" })
                    val dataObj = root.optJSONObject("data")
                    if (code !in 200..299 || !root.optBoolean("success", false) || dataObj == null) {
                        val errMsg = root.optString("message", "HTTP $code")
                        toast("xRocket отклонил создание чека: $errMsg")
                        return@Thread
                    }
                    val cand = dataObj.optString("link", "").trim().ifEmpty { dataObj.optString("tgLink", "").trim() }
                    val safeUrl = if (isSafeChequeLink(cand)) {
                        cand
                    } else {
                        val safeId = dataObj.optString("id", "").filter { it.isLetterOrDigit() || it == '_' || it == '-' }
                        if (safeId.isEmpty()) {
                            toast("В ответе xRocket отсутствует валидная ссылка чека")
                            return@Thread
                        }
                        "https://t.me/xrocket?start=mc_$safeId"
                    }
                    AndroidUtilities.runOnUIThread {
                        if (dialogId != 0L) {
                            val msg = buildString {
                                append("🚀 РИЛ Чек @xrocket: $cleanAmt $asset\n")
                                if (comment.isNotEmpty()) append("💬 $comment\n")
                                append(safeUrl)
                            }
                            SendMessagesHelper.getInstance(account).sendMessage(SendMessagesHelper.SendMessageParams.of(msg, dialogId))
                        } else {
                            copyText(safeUrl)
                            toast("РИЛ чек xRocket создан и скопирован")
                        }
                    }
                }
            } catch (e: Throwable) {
                toast("Ошибка создания чека: ${e.message ?: "network"}")
            } finally {
                conn?.disconnect()
            }
        }.start()
    }

    private fun openRealOnchainTonDialog(activity: Activity, account: Int, dialogId: Long) {
        if (!isActivityAlive(activity)) return
        val weakAct = WeakReference(activity)
        val savedAddr = prefs().getString(KEY_TON_ADDRESS, "").orEmpty()
        val f = EditTextBoldCursor(activity).apply {
            hint = "TON-адрес (UQ... или EQ...)"
            setText(savedAddr)
            isSingleLine = true
            setTextColor(Theme.getColor(Theme.key_dialogTextBlack))
            val p = AndroidUtilities.dp(20f)
            setPadding(p, AndroidUtilities.dp(12f), p, AndroidUtilities.dp(8f))
        }
        AlertDialog.Builder(activity)
            .setTitle("TonAPI v2 • Ончейн-баланс")
            .setView(f)
            .setPositiveButton("Проверить") { _, _ ->
                val addr = f.text?.toString()?.trim().orEmpty()
                if (addr.isEmpty()) return@setPositiveButton
                prefs().edit().putString(KEY_TON_ADDRESS, addr).apply()
                Thread {
                    var c1: HttpURLConnection? = null
                    var c2: HttpURLConnection? = null
                    try {
                        val enc = URLEncoder.encode(addr, "UTF-8")
                        c1 = (URL("https://tonapi.io/v2/accounts/$enc").openConnection() as HttpURLConnection).apply {
                            connectTimeout = 10000; readTimeout = 10000
                            setRequestProperty("User-Agent", "MediaTok/TonAPIv2")
                        }
                        if (c1.responseCode !in 200..299) {
                            toast("TonAPI вернул HTTP ${c1.responseCode}")
                            return@Thread
                        }
                        val accObj = JSONObject(c1.inputStream.bufferedReader().use { it.readText() })
                        val nano = accObj.optString("balance", "0").toDoubleOrNull() ?: 0.0
                        val ton = if (nano.isFinite() && nano > 0.0) nano / 1e9 else 0.0
                        val status = accObj.optString("status", "active")

                        var gram = 0.0
                        var usdt = 0.0
                        c2 = (URL("https://tonapi.io/v2/accounts/$enc/jettons").openConnection() as HttpURLConnection).apply {
                            connectTimeout = 10000; readTimeout = 10000
                            setRequestProperty("User-Agent", "MediaTok/TonAPIv2")
                        }
                        if (c2.responseCode in 200..299) {
                            val jRoot = JSONObject(c2.inputStream.bufferedReader().use { it.readText() })
                            val bals = jRoot.optJSONArray("balances") ?: JSONArray()
                            for (i in 0 until bals.length()) {
                                val item = bals.optJSONObject(i) ?: continue
                                val rawUnits = item.optString("balance", "0").toDoubleOrNull() ?: continue
                                if (!rawUnits.isFinite() || rawUnits <= 0.0) continue
                                val jet = item.optJSONObject("jetton") ?: JSONObject()
                                val sym = jet.optString("symbol", "").trim().uppercase(Locale.ROOT)
                                val dec = jet.optInt("decimals", 9).coerceIn(0, 18)
                                val human = rawUnits / 10.0.pow(dec.toDouble())
                                if (!human.isFinite() || human <= 0.0) continue
                                if (sym == "GRAM") gram += human
                                else if (sym == "USDT" || sym == "USD₮" || sym == "JUSDT") usdt += human
                            }
                        }
                        val body = String.format(
                            Locale.US,
                            "Адрес: %s\nСтатус: %s\n\n• TON: %.4f TON ($%.2f)\n• USDT Jetton: %.2f USDT\n• GRAM Jetton: %.2f GRAM",
                            addr, status, ton, ton * tonUsd, usdt, gram
                        )
                        AndroidUtilities.runOnUIThread {
                            val ui = weakAct.get()
                            if (!isActivityAlive(ui)) return@runOnUIThread
                            AlertDialog.Builder(ui!!)
                                .setTitle("Ончейн-портфель TonAPI v2")
                                .setMessage(body)
                                .setPositiveButton(LocaleController.getString(R.string.OK), null)
                                .show()
                        }
                    } catch (e: Throwable) {
                        toast("Ошибка TonAPI: ${e.message ?: "timeout"}")
                    } finally {
                        c1?.disconnect()
                        c2?.disconnect()
                    }
                }.start()
            }
            .setNegativeButton(LocaleController.getString(R.string.Cancel), null)
            .show()
    }

    private fun openTonTransferDeepLinkDialog(activity: Activity) {
        if (!isActivityAlive(activity)) return
        val layout = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            val p = AndroidUtilities.dp(20f)
            setPadding(p, AndroidUtilities.dp(8f), p, AndroidUtilities.dp(4f))
        }
        val toF = EditTextBoldCursor(activity).apply {
            hint = "Адрес получателя (UQ... / EQ...)"
            isSingleLine = true
            setTextColor(Theme.getColor(Theme.key_dialogTextBlack))
        }
        val amtF = EditTextBoldCursor(activity).apply {
            hint = "Сумма (например 5)"
            setText("1")
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
            isSingleLine = true
            setTextColor(Theme.getColor(Theme.key_dialogTextBlack))
        }
        val assetF = EditTextBoldCursor(activity).apply {
            hint = "Актив: TON, USDT или GRAM"
            setText("TON")
            isSingleLine = true
            setTextColor(Theme.getColor(Theme.key_dialogTextBlack))
        }
        val memoF = EditTextBoldCursor(activity).apply {
            hint = "Комментарий (необязательно)"
            isSingleLine = true
            setTextColor(Theme.getColor(Theme.key_dialogTextBlack))
        }
        layout.addView(toF)
        layout.addView(amtF)
        layout.addView(assetF)
        layout.addView(memoF)

        AlertDialog.Builder(activity)
            .setTitle("ton://transfer")
            .setView(layout)
            .setPositiveButton("Открыть кошелёк") { _, _ ->
                val to = toF.text?.toString()?.trim().orEmpty()
                if (to.isEmpty()) {
                    toast("Укажите адрес получателя")
                    return@setPositiveButton
                }
                val rawAmt = amtF.text?.toString()?.trim()?.replace(',', '.')?.toDoubleOrNull() ?: 0.0
                val safeAmt = if (rawAmt.isFinite() && rawAmt > 0.0 && rawAmt <= 1e9) rawAmt else 0.0
                val asset = assetF.text?.toString()?.trim()?.uppercase(Locale.ROOT).orEmpty()
                val memo = memoF.text?.toString()?.trim().orEmpty()

                val builder = Uri.Builder()
                    .scheme("ton")
                    .authority("transfer")
                    .appendPath(to)
                when (asset) {
                    "USDT" -> {
                        builder.appendQueryParameter("jetton", USDT_JETTON_MASTER)
                        if (safeAmt > 0.0) builder.appendQueryParameter("amount", (safeAmt * 1e6).roundToLong().toString())
                    }
                    "GRAM" -> {
                        builder.appendQueryParameter("jetton", GRAM_JETTON_MASTER)
                        if (safeAmt > 0.0) builder.appendQueryParameter("amount", (safeAmt * 1e9).roundToLong().toString())
                    }
                    else -> {
                        if (safeAmt > 0.0) builder.appendQueryParameter("amount", (safeAmt * 1e9).roundToLong().toString())
                    }
                }
                if (memo.isNotEmpty()) builder.appendQueryParameter("text", memo)
                try {
                    activity.startActivity(Intent(Intent.ACTION_VIEW, builder.build()))
                } catch (_: Throwable) {
                    toast("На устройстве не найден TON-кошелёк для ton://transfer")
                }
            }
            .setNegativeButton(LocaleController.getString(R.string.Cancel), null)
            .show()
    }

    // MARK: - 3. Wave 26 & Wave 27 Unified Hub + Tools

    @JvmStatic
    fun openWave26_27HubDialog(activity: Activity?, account: Int = UserConfig.selectedAccount, dialogId: Long = 0L) {
        if (!isActivityAlive(activity)) return
        val act = activity!!
        val weakAct = WeakReference(act)
        val lockdownState = if (isLockdownEnabled()) "ВКЛ" else "ВЫКЛ"
        val items = arrayOf(
            "🛡️ Защита 777000 Lockdown ($lockdownState)",
            "📋 Журнал действий админов (.adminlog)",
            "🎁 Сканер розыгрышей в чате (.giveaways)",
            "👻 Невидимый тег всех участников (.hidetag)",
            "🧹 Очистить своё «О себе» в 1 тап (.killbio)",
            "👑 MediaTok Pro статус / триал (.pro)",
            "💱 Калькулятор P2P и курсов (.p2p)",
            "🎯 Личные крипто-цели (.finance)",
            "🎀 Вишлист подарков (.wishlist)",
            "🧠 Генератор майндмэпов (.mindmap)",
            "🤖 Локальный ИИ Ollama LAN (.ollama)"
        )
        AlertDialog.Builder(act)
            .setTitle("Центр Волн 26–27")
            .setItems(items) { _, which ->
                val a = weakAct.get() ?: return@setItems
                if (!isActivityAlive(a)) return@setItems
                when (which) {
                    0 -> {
                        val next = !isLockdownEnabled()
                        setLockdownEnabled(next)
                        toast(if (next) "Защита 777000 Lockdown ВКЛ" else "Защита 777000 Lockdown ВЫКЛ")
                    }
                    1 -> openAdminLogDialog(a)
                    2 -> scanChatGiveaways(a, account, dialogId)
                    3 -> if (dialogId != 0L) sendHiddenTagToAll(account, dialogId, "Внимание!", null) else toast("Откройте групповой чат")
                    4 -> clearOwnBioNow(account)
                    5 -> openMediaTokProDialog(a)
                    6 -> openP2PCalculatorDialog(a, "")
                    7 -> openFinanceGoalsDialog(a)
                    8 -> openGiftWishlistDialog(a, account, dialogId)
                    9 -> openMindMapDialog(a, account, dialogId, "")
                    10 -> openOllamaConfigDialog(a, account, dialogId)
                }
            }
            .setNegativeButton(LocaleController.getString(R.string.Close), null)
            .show()
    }

    private fun openAdminLogDialog(activity: Activity?) {
        if (!isActivityAlive(activity)) return
        val act = activity!!
        recordAdminEvent("") // ensure loaded if needed
        synchronized(adminEvents) {
            adminEvents.removeAll { it.isBlank() }
        }
        val body = if (adminEvents.isEmpty()) {
            "Локальный журнал пока пуст.\nСобытия закрепления, добавления/удаления участников и входов 777000 записываются автоматически."
        } else {
            adminEvents.take(50).joinToString("\n")
        }
        AlertDialog.Builder(act)
            .setTitle("Журнал админ-событий (.adminlog)")
            .setMessage(body)
            .setNeutralButton("Очистить") { _, _ ->
                adminEvents.clear()
                prefs().edit().remove(KEY_ADMIN_LOG).apply()
                toast("Журнал очищен")
            }
            .setPositiveButton(LocaleController.getString(R.string.Close), null)
            .show()
    }

    private fun scanChatGiveaways(activity: Activity?, account: Int, dialogId: Long) {
        if (dialogId == 0L) {
            toast("Откройте канал или чат для поиска розыгрышей (.giveaways)")
            return
        }
        val weakAct = WeakReference(activity)
        val peer = MessagesController.getInstance(account).getInputPeer(dialogId) ?: return
        toast("Сканирую последние сообщения на розыгрыши…")
        val req = TLRPC.TL_messages_getHistory().apply {
            this.peer = peer
            this.limit = 80
        }
        ConnectionsManager.getInstance(account).sendRequest(req) { response, _ ->
            val found = ArrayList<String>()
            if (response is TLRPC.messages_Messages) {
                val kws = listOf("розыгрыш", "giveaway", "приз", "победител", "участвовать", "итоги")
                for (m in response.messages) {
                    val isMediaGiveaway = m.media is TLRPC.TL_messageMediaGiveaway
                    val txt = m.message.orEmpty()
                    val hit = isMediaGiveaway || kws.any { txt.contains(it, ignoreCase = true) }
                    if (hit) {
                        val preview = if (isMediaGiveaway) "Официальный Telegram Giveaway" else txt.replace('\n', ' ').take(90)
                        found.add("• #${m.id}: $preview")
                    }
                }
            }
            AndroidUtilities.runOnUIThread {
                val ui = weakAct.get()
                if (!isActivityAlive(ui)) {
                    toast("Найдено розыгрышей: ${found.size}")
                    return@runOnUIThread
                }
                AlertDialog.Builder(ui!!)
                    .setTitle("Розыгрыши в чате (${found.size})")
                    .setMessage(if (found.isEmpty()) "В последних 80 сообщениях розыгрыши не обнаружены." else found.take(20).joinToString("\n\n"))
                    .setPositiveButton(LocaleController.getString(R.string.OK), null)
                    .show()
            }
        }
    }

    private fun sendHiddenTagToAll(account: Int, dialogId: Long, visibleText: String, params: SendMessagesHelper.SendMessageParams?) {
        if (dialogId >= 0L) {
            toast(".hidetag работает в группах")
            return
        }
        val chatId = -dialogId
        val chat = MessagesController.getInstance(account).getChat(chatId)
        if (chat == null) {
            toast("Группа не найдена")
            return
        }
        val sendWithUserIds: (List<Long>) -> Unit = { ids ->
            val capped = ids.distinct().filter { it > 0L }.take(40)
            if (capped.isEmpty()) {
                toast("Не удалось получить список участников")
            } else {
                val sb = StringBuilder()
                val entities = ArrayList<TLRPC.MessageEntity>()
                for (uid in capped) {
                    val offset = sb.length
                    sb.append('\u2060')
                    val ent = TLRPC.TL_messageEntityMentionName().apply {
                        this.offset = offset
                        this.length = 1
                        this.user_id = uid
                    }
                    entities.add(ent)
                }
                sb.append(visibleText)
                AndroidUtilities.runOnUIThread {
                    val p = SendMessagesHelper.SendMessageParams.of(sb.toString(), dialogId)
                    p.entities = entities
                    p.replyToMsg = params?.replyToMsg
                    p.replyToTopMsg = params?.replyToTopMsg
                    SendMessagesHelper.getInstance(account).sendMessage(p)
                    toast("Отправлен скрытый тег (${capped.size} уч.)")
                }
            }
        }

        if (ChatObjectCompat.isChannel(chat)) {
            val req = TLRPC.TL_channels_getParticipants().apply {
                this.channel = MessagesController.getInstance(account).getInputChannel(chatId)
                this.filter = TLRPC.TL_channelParticipantsRecent()
                this.limit = 50
            }
            ConnectionsManager.getInstance(account).sendRequest(req) { resp, _ ->
                val ids = ArrayList<Long>()
                if (resp is TLRPC.TL_channels_channelParticipants) {
                    for (p in resp.participants) {
                        val uid = DialogObject.getPeerDialogId(p.peer)
                        if (uid > 0L) ids.add(uid)
                    }
                }
                sendWithUserIds(ids)
            }
        } else {
            val full = MessagesController.getInstance(account).getChatFull(chatId)
            val ids = full?.participants?.participants?.map { it.user_id } ?: emptyList()
            sendWithUserIds(ids)
        }
    }

    private object ChatObjectCompat {
        fun isChannel(chat: TLRPC.Chat): Boolean =
            chat is TLRPC.TL_channel || chat is TLRPC.TL_channelForbidden
    }

    private fun clearOwnBioNow(account: Int) {
        val req = TL_account.updateProfile().apply {
            flags = flags or 4
            about = ""
        }
        ConnectionsManager.getInstance(account).sendRequest(req) { _, err ->
            if (err == null) toast("Раздел «О себе» мгновенно очищен (.killbio)")
            else toast("Ошибка очистки био: ${err.text}")
        }
    }

    private fun applyOneTapProxyCommand(activity: Activity?, arg: String) {
        val parts = arg.trim().split(Regex("\\s+"))
        if (parts.size < 2) {
            AndroidUtilities.runOnUIThread { MediaTokWavesHelper.openProxyHubDialog(activity) }
            return
        }
        val host = parts[0].trim()
        val port = parts[1].toIntOrNull()
        if (host.isEmpty() || port == null || port !in 1..65535) {
            toast("Формат: .proxy1tap <host> <port 1..65535> [secret]")
            return
        }
        val secret = parts.getOrNull(2)?.trim().orEmpty()
        val uri = Uri.Builder()
            .scheme("tg")
            .authority(if (secret.isNotEmpty()) "proxy" else "socks")
            .appendQueryParameter("server", host)
            .appendQueryParameter("port", port.toString())
            .apply {
                if (secret.isNotEmpty()) appendQueryParameter("secret", secret)
            }
            .build()
        AndroidUtilities.runOnUIThread {
            try {
                val builder = ProxySettings.builder()
                    .setType(if (secret.isNotEmpty()) ProxySettings.Type.MTPROTO else ProxySettings.Type.SOCKS5)
                    .setAddress(host)
                    .setPort(port)
                if (secret.isNotEmpty()) {
                    builder.setSecret(secret)
                }
                SharedConfig.addProxy(SharedConfig.ProxyInfo(builder.build()))
                toast("Прокси $host:$port добавлен в список")
            } catch (_: Throwable) {
                activity?.startActivity(Intent(Intent.ACTION_VIEW, uri))
            }
        }
    }

    // MARK: - Wave 27 Tools (Pro, P2P, Finance, Wishlist, MindMap, Ollama LAN)

    private fun openMediaTokProDialog(activity: Activity?) {
        if (!isActivityAlive(activity)) return
        val act = activity!!
        val nowSec = System.currentTimeMillis() / 1000L
        val trialUntil = prefs().getLong(KEY_PRO_TRIAL_UNTIL, 0L)
        val hasToken = prefs().getString(KEY_PRO_TOKEN, "").orEmpty().startsWith("MTPRO1.")
        val active = hasToken || trialUntil > nowSec

        val input = EditTextBoldCursor(act).apply {
            hint = "Ключ MTPRO1... (необязательно)"
            setText(prefs().getString(KEY_PRO_TOKEN, "").orEmpty())
            isSingleLine = true
            setTextColor(Theme.getColor(Theme.key_dialogTextBlack))
            val p = AndroidUtilities.dp(20f)
            setPadding(p, AndroidUtilities.dp(10f), p, AndroidUtilities.dp(6f))
        }
        val statusText = if (active) {
            if (hasToken) "Статус: MediaTok Pro АКТИВЕН (лицензия MTPRO1)"
            else "Статус: Триал активен (осталось ${max(1L, (trialUntil - nowSec) / 3600L)} ч.)"
        } else {
            "Статус: Доступен бесплатный 7-дневный триал всех Pro-функций"
        }
        AlertDialog.Builder(act)
            .setTitle("MediaTok Pro")
            .setMessage(statusText)
            .setView(input)
            .setNeutralButton("Активировать 7 дней") { _, _ ->
                if (trialUntil == 0L) {
                    prefs().edit().putLong(KEY_PRO_TRIAL_UNTIL, nowSec + 7L * 86400L).putBoolean(KEY_PRO_ACTIVE, true).apply()
                    toast("Активирован 7-дневный Pro-доступ!")
                } else {
                    toast("Триал уже использовался на этом устройстве")
                }
            }
            .setPositiveButton(LocaleController.getString(R.string.Save)) { _, _ ->
                val tok = input.text?.toString()?.trim().orEmpty()
                prefs().edit().putString(KEY_PRO_TOKEN, tok).putBoolean(KEY_PRO_ACTIVE, tok.startsWith("MTPRO1.")).apply()
                toast("Сохранено")
            }
            .setNegativeButton(LocaleController.getString(R.string.Close), null)
            .show()
    }

    private fun openP2PCalculatorDialog(activity: Activity?, initialArg: String) {
        if (!isActivityAlive(activity)) return
        val weakAct = WeakReference(activity!!)
        val initAmt = initialArg.trim().replace(',', '.').toDoubleOrNull()?.takeIf { it.isFinite() && it > 0.0 } ?: 10.0

        refreshLiveRatesAsync {
            val ui = weakAct.get()
            if (!isActivityAlive(ui)) return@refreshLiveRatesAsync
            val layout = LinearLayout(ui!!).apply {
                orientation = LinearLayout.VERTICAL
                val p = AndroidUtilities.dp(20f)
                setPadding(p, AndroidUtilities.dp(8f), p, AndroidUtilities.dp(4f))
            }
            val amtF = EditTextBoldCursor(ui).apply {
                hint = "Количество TON"
                setText(initAmt.toString())
                inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
                isSingleLine = true
                setTextColor(Theme.getColor(Theme.key_dialogTextBlack))
            }
            val summaryTv = TextView(ui).apply {
                setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14f)
                setTextColor(Theme.getColor(Theme.key_dialogTextBlack))
                setPadding(0, AndroidUtilities.dp(10f), 0, 0)
            }
            fun recalc(v: Double) {
                val safe = if (v.isFinite() && v >= 0.0) min(v, 1e12) else 0.0
                val usd = safe * tonUsd
                val rub = safe * tonRub
                val kzt = usd * 510.0
                val uah = usd * 41.5
                summaryTv.text = String.format(
                    Locale.US,
                    "Курс: 1 TON = $%.2f (%.1f ₽) • 1 USDT = %.2f ₽\n\n%.2f TON =\n• USD: $%.2f\n• RUB: %,.0f ₽\n• KZT: %,.0f ₸\n• UAH: %,.0f ₴",
                    tonUsd, tonRub, usdtRub, safe, usd, rub, kzt, uah
                )
            }
            recalc(initAmt)
            layout.addView(amtF)
            layout.addView(summaryTv)

            AlertDialog.Builder(ui)
                .setTitle("Калькулятор P2P и Курсов (.p2p)")
                .setView(layout)
                .setPositiveButton("Пересчитать") { _, _ ->
                    val nextVal = amtF.text?.toString()?.trim()?.replace(',', '.')?.toDoubleOrNull() ?: initAmt
                    openP2PCalculatorDialog(ui, nextVal.toString())
                }
                .setNegativeButton(LocaleController.getString(R.string.Close), null)
                .show()
        }
    }

    private fun openFinanceGoalsDialog(activity: Activity?) {
        if (!isActivityAlive(activity)) return
        val act = activity!!
        val raw = prefs().getString(KEY_FINANCE_GOALS, "[]").orEmpty()
        val arr = try { JSONArray(raw) } catch (_: Throwable) { JSONArray() }
        val lines = ArrayList<String>()
        for (i in 0 until arr.length()) {
            val g = arr.optJSONObject(i) ?: continue
            val name = g.optString("title", "Цель")
            val saved = g.optDouble("saved", 0.0).takeIf { it.isFinite() && it >= 0.0 } ?: 0.0
            val target = g.optDouble("target", 100.0).takeIf { it.isFinite() && it > 0.0 } ?: 100.0
            val pct = ((saved / target) * 100.0).coerceIn(0.0, 100.0).toInt()
            lines.add("• $name: $saved / $target TON ($pct%)")
        }

        val layout = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            val p = AndroidUtilities.dp(20f)
            setPadding(p, AndroidUtilities.dp(8f), p, AndroidUtilities.dp(4f))
        }
        val listTv = TextView(act).apply {
            text = if (lines.isEmpty()) "Целей пока нет. Добавьте новую ниже (формат: Название | Накоплено | Цель в TON):" else lines.joinToString("\n")
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14f)
            setTextColor(Theme.getColor(Theme.key_dialogTextBlack))
            setPadding(0, 0, 0, AndroidUtilities.dp(8f))
        }
        val input = EditTextBoldCursor(act).apply {
            hint = "Например: MacBook | 45 | 300"
            isSingleLine = true
            setTextColor(Theme.getColor(Theme.key_dialogTextBlack))
        }
        layout.addView(listTv)
        layout.addView(input)

        AlertDialog.Builder(act)
            .setTitle("Личные крипто-цели (.finance)")
            .setView(layout)
            .setNeutralButton("Очистить") { _, _ ->
                prefs().edit().remove(KEY_FINANCE_GOALS).apply()
                toast("Цели очищены")
            }
            .setPositiveButton("Добавить") { _, _ ->
                val parts = input.text?.toString()?.split('|')?.map { it.trim() }.orEmpty()
                if (parts.size >= 3) {
                    val saved = parts[1].replace(',', '.').toDoubleOrNull()?.takeIf { it.isFinite() && it >= 0.0 } ?: 0.0
                    val target = parts[2].replace(',', '.').toDoubleOrNull()?.takeIf { it.isFinite() && it > 0.0 } ?: 100.0
                    arr.put(JSONObject().apply {
                        put("title", parts[0].ifEmpty { "Цель" })
                        put("saved", min(saved, 1e12))
                        put("target", min(target, 1e12))
                    })
                    prefs().edit().putString(KEY_FINANCE_GOALS, arr.toString()).apply()
                    toast("Цель добавлена")
                } else {
                    toast("Формат: Название | Накоплено | Цель")
                }
            }
            .setNegativeButton(LocaleController.getString(R.string.Close), null)
            .show()
    }

    private fun openGiftWishlistDialog(activity: Activity?, account: Int, dialogId: Long) {
        if (!isActivityAlive(activity)) return
        val act = activity!!
        val targetPeer = if (dialogId > 0L) dialogId else UserConfig.getInstance(account).getClientUserId()
        val raw = prefs().getString("${KEY_WISHLIST_JSON}_$targetPeer", "[]").orEmpty()
        val arr = try { JSONArray(raw) } catch (_: Throwable) { JSONArray() }
        val lines = ArrayList<String>()
        for (i in 0 until arr.length()) {
            val item = arr.optString(i, "").trim()
            if (item.isNotEmpty()) lines.add("${i + 1}. 🎀 $item")
        }

        val layout = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            val p = AndroidUtilities.dp(20f)
            setPadding(p, AndroidUtilities.dp(8f), p, AndroidUtilities.dp(4f))
        }
        val tv = TextView(act).apply {
            text = if (lines.isEmpty()) "Вишлист подарков пуст." else lines.joinToString("\n")
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14f)
            setTextColor(Theme.getColor(Theme.key_dialogTextBlack))
            setPadding(0, 0, 0, AndroidUtilities.dp(8f))
        }
        val input = EditTextBoldCursor(act).apply {
            hint = "Желаемый подарок (напр. Plush Pepe / Heart Locket)"
            isSingleLine = true
            setTextColor(Theme.getColor(Theme.key_dialogTextBlack))
        }
        layout.addView(tv)
        layout.addView(input)

        AlertDialog.Builder(act)
            .setTitle("Вишлист подарков (.wishlist)")
            .setView(layout)
            .setNeutralButton("Синхр. облако") { _, _ ->
                syncWishlistToCloud(targetPeer, arr)
            }
            .setPositiveButton("Добавить") { _, _ ->
                val wish = input.text?.toString()?.trim().orEmpty()
                if (wish.isNotEmpty() && arr.length() < 30) {
                    arr.put(wish.take(80))
                    prefs().edit().putString("${KEY_WISHLIST_JSON}_$targetPeer", arr.toString()).apply()
                    syncWishlistToCloud(targetPeer, arr)
                    toast("Добавлено в вишлист")
                }
            }
            .setNegativeButton(LocaleController.getString(R.string.Close), null)
            .show()
    }

    private fun syncWishlistToCloud(peerId: Long, arr: JSONArray) {
        if (peerId <= 0L) return
        Thread {
            var conn: HttpURLConnection? = null
            try {
                val payload = JSONObject().apply {
                    put("peerId", peerId)
                    put("ts", System.currentTimeMillis() / 1000L)
                    put("items", arr)
                }
                conn = (URL("https://ntfy.sh/mtwish_v1_$peerId").openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    doOutput = true
                    connectTimeout = 10000
                    readTimeout = 10000
                    setRequestProperty("Content-Type", "application/json")
                    setRequestProperty("User-Agent", "MediaTok/Wishlist")
                }
                OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { it.write(payload.toString()) }
                val ok = conn.responseCode in 200..299
                toast(if (ok) "Вишлист синхронизирован с облаком" else "Облако вишлиста временно недоступно")
            } catch (_: Throwable) {
                toast("Сетевая ошибка синхронизации вишлиста")
            } finally {
                conn?.disconnect()
            }
        }.start()
    }

    private fun buildMindMapTree(rawText: String): String {
        val lines = rawText.lines().map { it.trim() }.filter { it.isNotEmpty() }
        if (lines.isEmpty()) return "🧠 Центральная тема\n ├── Идея 1\n └── Идея 2"
        if (lines.size == 1) {
            val sentences = lines.first().split(Regex("[.!?;]+")).map { it.trim() }.filter { it.isNotEmpty() }
            if (sentences.isEmpty()) return "🧠 ${lines.first().take(48)}"
            val root = sentences.first().take(48)
            val rest = sentences.drop(1).take(8)
            if (rest.isEmpty()) return "🧠 $root"
            return buildString {
                append("🧠 ").append(root).append('\n')
                rest.forEachIndexed { i, s ->
                    val prefix = if (i == rest.lastIndex) " └── " else " ├── "
                    append(prefix).append(s.take(64)).append('\n')
                }
            }.trimEnd()
        }
        val root = lines.first().take(48)
        val branches = lines.drop(1).take(10)
        return buildString {
            append("🧠 ").append(root).append('\n')
            branches.forEachIndexed { idx, b ->
                val p = if (idx == branches.lastIndex) " └── " else " ├── "
                append(p).append(b.take(64)).append('\n')
            }
        }.trimEnd()
    }

    private fun openMindMapDialog(activity: Activity?, account: Int, dialogId: Long, initialText: String) {
        if (!isActivityAlive(activity)) return
        val act = activity!!
        if (initialText.isNotBlank()) {
            val tree = buildMindMapTree(initialText)
            AlertDialog.Builder(act)
                .setTitle("Майндмэп (.mindmap)")
                .setMessage(tree)
                .setNeutralButton("В чат") { _, _ ->
                    if (dialogId != 0L) {
                        SendMessagesHelper.getInstance(account).sendMessage(SendMessagesHelper.SendMessageParams.of(tree, dialogId))
                    }
                }
                .setPositiveButton("Копировать") { _, _ ->
                    copyText(tree)
                    toast("Майндмэп скопирован")
                }
                .setNegativeButton(LocaleController.getString(R.string.Close), null)
                .show()
            return
        }
        val input = EditTextBoldCursor(act).apply {
            hint = "Вставьте текст или пункты для построения схемы…"
            minLines = 3
            maxLines = 6
            isSingleLine = false
            setTextColor(Theme.getColor(Theme.key_dialogTextBlack))
            val p = AndroidUtilities.dp(20f)
            setPadding(p, AndroidUtilities.dp(10f), p, AndroidUtilities.dp(6f))
        }
        AlertDialog.Builder(act)
            .setTitle("Генератор Майндмэпов (.mindmap)")
            .setView(input)
            .setPositiveButton("Построить") { _, _ ->
                val txt = input.text?.toString().orEmpty()
                openMindMapDialog(act, account, dialogId, txt.ifBlank { "План проекта. Этап 1. Этап 2. Релиз." })
            }
            .setNegativeButton(LocaleController.getString(R.string.Cancel), null)
            .show()
    }

    // Strict LAN-only host check matching iOS & Windows (blocks 192.168.evil.com, 10.attacker.org, public 100.*)
    @JvmStatic
    fun isPrivateLocalAiHostAllowed(rawEndpoint: String): Boolean {
        return try {
            val uri = URI(rawEndpoint.trim())
            val scheme = uri.scheme?.lowercase(Locale.ROOT) ?: return false
            if (scheme != "http" && scheme != "https") return false
            if (!uri.rawUserInfo.isNullOrEmpty()) return false
            val host = uri.host?.lowercase(Locale.ROOT)?.trim('[', ']').orEmpty()
            if (host.isEmpty()) return false
            if (host == "localhost" || host == "::1" || host.endsWith(".local")) return true

            val parts = host.split('.')
            if (parts.size == 4 && parts.all { p -> p.isNotEmpty() && p.all { it.isDigit() } }) {
                val octets = parts.map { it.toIntOrNull() ?: return false }
                if (octets.any { it !in 0..255 }) return false
                val a = octets[0]
                val b = octets[1]
                return a == 127 || a == 10 || (a == 192 && b == 168) || (a == 172 && b in 16..31)
            }
            if (host.contains(':')) {
                val addr = InetAddress.getByName(host)
                return addr.isLoopbackAddress || addr.isLinkLocalAddress || addr.isSiteLocalAddress ||
                    ((addr.address.size == 16) && ((addr.address[0].toInt() and 0xFE) == 0xFC))
            }
            false
        } catch (_: Throwable) {
            false
        }
    }

    private fun openOllamaConfigDialog(activity: Activity?, account: Int, dialogId: Long) {
        if (!isActivityAlive(activity)) return
        val act = activity!!
        val layout = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            val p = AndroidUtilities.dp(20f)
            setPadding(p, AndroidUtilities.dp(8f), p, AndroidUtilities.dp(4f))
        }
        val epF = EditTextBoldCursor(act).apply {
            hint = "LAN URL (напр. http://192.168.1.10:11434)"
            setText(prefs().getString(KEY_OLLAMA_ENDPOINT, "http://127.0.0.1:11434").orEmpty())
            isSingleLine = true
            setTextColor(Theme.getColor(Theme.key_dialogTextBlack))
        }
        val modelF = EditTextBoldCursor(act).apply {
            hint = "Модель (напр. llama3.2)"
            setText(prefs().getString(KEY_OLLAMA_MODEL, "llama3.2").orEmpty())
            isSingleLine = true
            setTextColor(Theme.getColor(Theme.key_dialogTextBlack))
        }
        val promptF = EditTextBoldCursor(act).apply {
            hint = "Запрос к локальной модели (необязательно)"
            isSingleLine = true
            setTextColor(Theme.getColor(Theme.key_dialogTextBlack))
        }
        layout.addView(epF)
        layout.addView(modelF)
        layout.addView(promptF)

        AlertDialog.Builder(act)
            .setTitle("Локальный ИИ Ollama (.ollama)")
            .setView(layout)
            .setNeutralButton("Проверить модели") { _, _ ->
                val ep = epF.text?.toString()?.trim()?.trimEnd('/').orEmpty()
                if (!isPrivateLocalAiHostAllowed(ep)) {
                    toast("Разрешены только локальные адреса (localhost / 192.168.x.x / 10.x.x.x / 172.16-31.x.x)")
                    return@setNeutralButton
                }
                prefs().edit().putString(KEY_OLLAMA_ENDPOINT, ep).apply()
                Thread {
                    var conn: HttpURLConnection? = null
                    try {
                        conn = (URL("$ep/api/tags").openConnection() as HttpURLConnection).apply {
                            instanceFollowRedirects = false
                            connectTimeout = 6000
                            readTimeout = 6000
                        }
                        if (conn.responseCode in 200..299) {
                            val obj = JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
                            val models = obj.optJSONArray("models") ?: JSONArray()
                            val names = (0 until models.length()).mapNotNull { models.optJSONObject(it)?.optString("name") }
                            toast(if (names.isEmpty()) "Сервер доступен, моделей: 0" else "Найдено моделей: ${names.joinToString(", ").take(90)}")
                        } else {
                            toast("Ollama вернул HTTP ${conn.responseCode}")
                        }
                    } catch (e: Throwable) {
                        toast("Не удалось подключиться к Ollama: ${e.message ?: "offline"}")
                    } finally {
                        conn?.disconnect()
                    }
                }.start()
            }
            .setPositiveButton("Выполнить") { _, _ ->
                val ep = epF.text?.toString()?.trim()?.trimEnd('/').orEmpty()
                val mod = modelF.text?.toString()?.trim().orEmpty().ifEmpty { "llama3.2" }
                if (!isPrivateLocalAiHostAllowed(ep)) {
                    toast("Разрешены только приватные LAN-адреса")
                    return@setPositiveButton
                }
                prefs().edit().putString(KEY_OLLAMA_ENDPOINT, ep).putString(KEY_OLLAMA_MODEL, mod).apply()
                val q = promptF.text?.toString()?.trim().orEmpty()
                if (q.isNotEmpty()) {
                    runOllamaGenerate(act, account, dialogId, q)
                } else {
                    toast("Настройки Ollama сохранены")
                }
            }
            .setNegativeButton(LocaleController.getString(R.string.Cancel), null)
            .show()
    }

    private fun runOllamaGenerate(activity: Activity?, account: Int, dialogId: Long, prompt: String) {
        val ep = prefs().getString(KEY_OLLAMA_ENDPOINT, "http://127.0.0.1:11434").orEmpty().trim().trimEnd('/')
        val mod = prefs().getString(KEY_OLLAMA_MODEL, "llama3.2").orEmpty().trim().ifEmpty { "llama3.2" }
        if (!isPrivateLocalAiHostAllowed(ep)) {
            toast("Ollama: небезопасный адрес заблокирован (разрешён только LAN/localhost)")
            return
        }
        val weakAct = WeakReference(activity)
        toast("Ollama ($mod): генерация ответа…")
        Thread {
            var conn: HttpURLConnection? = null
            try {
                val payload = JSONObject().apply {
                    put("model", mod)
                    put("prompt", prompt)
                    put("stream", false)
                }
                conn = (URL("$ep/api/generate").openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    doOutput = true
                    instanceFollowRedirects = false
                    connectTimeout = 10000
                    readTimeout = 45000
                    setRequestProperty("Content-Type", "application/json")
                }
                conn.outputStream.use { it.write(payload.toString().toByteArray(Charsets.UTF_8)) }
                if (conn.responseCode !in 200..299) {
                    toast("Ollama ошибка HTTP ${conn.responseCode}")
                    return@Thread
                }
                val ans = JSONObject(conn.inputStream.bufferedReader().use { it.readText() }).optString("response", "").trim()
                if (ans.isEmpty()) {
                    toast("Пустой ответ от Ollama")
                    return@Thread
                }
                AndroidUtilities.runOnUIThread {
                    val ui = weakAct.get()
                    if (!isActivityAlive(ui)) {
                        copyText(ans)
                        toast("Ответ Ollama скопирован")
                        return@runOnUIThread
                    }
                    AlertDialog.Builder(ui!!)
                        .setTitle("Ollama • $mod")
                        .setMessage(ans)
                        .setNeutralButton("В чат") { _, _ ->
                            if (dialogId != 0L) {
                                SendMessagesHelper.getInstance(account).sendMessage(SendMessagesHelper.SendMessageParams.of(ans, dialogId))
                            }
                        }
                        .setPositiveButton("Копировать") { _, _ ->
                            copyText(ans)
                            toast("Скопировано")
                        }
                        .setNegativeButton(LocaleController.getString(R.string.Close), null)
                        .show()
                }
            } catch (e: Throwable) {
                toast("Ошибка Ollama: ${e.message ?: "offline"}")
            } finally {
                conn?.disconnect()
            }
        }.start()
    }

    private fun extractReplyText(msg: MessageObject?): String =
        (msg?.messageText?.toString() ?: msg?.caption?.toString() ?: msg?.messageOwner?.message).orEmpty().trim()
}
