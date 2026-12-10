package kz.unem.app

import android.app.Notification
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification

/**
 * Тек ақша белгісі бар (₸, тг, KZT, тенге) хабарламаларды сақтайды.
 * Басқа хабарламалар (чат, пошта) ешқайда сақталмайды.
 */
class BankListener : NotificationListenerService() {
    private val money = Regex("₸|тг\\b|тг\\.|kzt|тенге|тңг", RegexOption.IGNORE_CASE)
    private val bankPkg = Regex("kaspi|ffin|freedom|bcc|centercredit|halyk|homebank|walletnfcrel|google\\.android\\.apps\\.wallet|jusan|eurasian|forte|bereke|alatau|nurbank|tengri|bank", RegexOption.IGNORE_CASE)

    // Банк қосымшасы емес болса (мысалы SMS), тек маскаланған карта нөмірі (*1234) болса ғана қабылдаймыз.
    // «доступно/баланс» сөзінің өзі жеткіліксіз: басқа қосымшалар да осылай жазады.
    private val cardLike = Regex("(карт[аыуе]?|card)\\s*\\d?\\*+\\d{3,4}|\\*{1,}\\d{4}", RegexOption.IGNORE_CASE)
    // Банкке қатысы жоқ танымал қосымшалар: олардың ₸ бар хабарламалары (чат, жеткізу т.б.) ешқашан алынбайды
    private val notBank = Regex("telegram|whatsapp|instagram|facebook|vk\\.|tiktok|viber|youtube|yandex|glovo|wolt|olx|krisha|2gis|chrome|gmail|android\\.email", RegexOption.IGNORE_CASE)

    override fun onListenerConnected() {
        try { Store.beat(this, "", true) } catch (e: Exception) {}
        // Қосылғанда шторкада тұрған хабарламаларды да қарап шығу (өткізіп алғандарды қайтарады)
        try { activeNotifications?.forEach { handle(it, true) } } catch (e: Exception) {}
    }

    override fun onListenerDisconnected() {
        // Жүйе байланысты үзсе, қайта қосылуды сұрау
        try { requestRebind(android.content.ComponentName(this, BankListener::class.java)) } catch (e: Exception) {}
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) = handle(sbn, false)

    private fun handle(sbn: StatusBarNotification, late: Boolean) {
        val n = sbn.notification ?: return
        val selfTest = sbn.packageName == packageName && n.extras?.getBoolean("unem_test", false) == true
        if (sbn.packageName == packageName && !selfTest) return
        try { Store.beat(this, sbn.packageName, false) } catch (e: Exception) {}
        if (n.flags and Notification.FLAG_GROUP_SUMMARY != 0) return
        val ex = n.extras
        val title = ex.getCharSequence(Notification.EXTRA_TITLE)?.toString() ?: ""
        val big = ex.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()
        val lines = try { ex.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)?.joinToString("\n") { it.toString() } } catch (e: Exception) { null }
        val text = (if (!lines.isNullOrBlank() && (big == null || lines.length > big.length)) lines else big) ?: ex.getCharSequence(Notification.EXTRA_TEXT)?.toString() ?: ""
        val all = "$title $text"
        val isMoney = money.containsMatchIn(all)
        // Банк қосымшасынан келген кез келген хабарлама журналға жазылады (диагностика)
        if (isMoney || bankPkg.containsMatchIn(sbn.packageName)) Store.log(this, sbn.packageName, title, text, sbn.postTime, isMoney, late)
        // Тек банк / карта қосымшаларының хабарламалары жазылады; басқа қосымшалардағы ₸ ескерілмейді
        val byPkg = bankPkg.containsMatchIn(sbn.packageName)
        if (!isMoney || (!byPkg && (notBank.containsMatchIn(sbn.packageName) || !cardLike.containsMatchIn(all)))) return
        val id = sbn.packageName + ":" + sbn.postTime + ":" + all.hashCode()
        if (Store.add(this, id, sbn.packageName, title, text, sbn.postTime) && !selfTest) Notifier.notify(this, id, title, text, sbn.postTime)
    }
}
