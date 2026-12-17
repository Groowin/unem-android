package kz.unem.app

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** Ұсталған хабарламалар қосымша жабық болса да жоғалмайтындай SharedPreferences-те тұрады. */
object Store {
    private const val P = "unem"
    private const val K = "pending"
    private const val MAX = 500
    private const val SK = "seen"
    private const val SEEN_MAX = 1000

    @Synchronized
    fun add(ctx: Context, id: String, pkg: String, title: String, text: String, ts: Long): Boolean {
        val sp = ctx.getSharedPreferences(P, Context.MODE_PRIVATE)
        val arr = JSONArray(sp.getString(K, "[]"))
        for (i in 0 until arr.length()) if (arr.getJSONObject(i).optString("id") == id) return false
        // Бұрын қабылданған (қосымша алып, ack жасаған) хабарлама қайта келсе де қосылмайды:
        // тыңдаушы қайта қосылғанда шторкадағы хабарламаларды қайта оқиды, өшірілген жазба қайта шықпауы керек.
        val seen = JSONArray(sp.getString(SK, "[]"))
        for (i in 0 until seen.length()) if (seen.optString(i) == id) return false
        arr.put(JSONObject().put("id", id).put("pkg", pkg).put("title", title).put("text", text).put("ts", ts))
        val out = JSONArray()
        val from = maxOf(0, arr.length() - MAX)
        for (i in from until arr.length()) out.put(arr.get(i))
        val seenOut = JSONArray()
        for (i in maxOf(0, seen.length() + 1 - SEEN_MAX) until seen.length()) seenOut.put(seen.get(i))
        seenOut.put(id)
        sp.edit().putString(K, out.toString()).putString(SK, seenOut.toString()).apply()
        return true
    }

    @Synchronized
    fun pending(ctx: Context): String =
        ctx.getSharedPreferences(P, Context.MODE_PRIVATE).getString(K, "[]") ?: "[]"

    @Synchronized
    fun ack(ctx: Context, idsJson: String) {
        val done = HashSet<String>()
        val d = JSONArray(idsJson)
        for (i in 0 until d.length()) done.add(d.getString(i))
        val sp = ctx.getSharedPreferences(P, Context.MODE_PRIVATE)
        val arr = JSONArray(sp.getString(K, "[]"))
        val out = JSONArray()
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            if (!done.contains(o.optString("id"))) out.put(o)
        }
        sp.edit().putString(K, out.toString()).apply()
    }

    private const val LK = "log"

    /** Соңғы 40 ұсталған/өткізілген хабарлама (диагностика үшін, тек осы телефонда). */
    @Synchronized
    fun log(ctx: Context, pkg: String, title: String, text: String, ts: Long, ok: Boolean, late: Boolean = false) {
        val sp = ctx.getSharedPreferences(P, Context.MODE_PRIVATE)
        val arr = JSONArray(sp.getString(LK, "[]"))
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            if (o.optString("pkg") == pkg && o.optLong("ts") == ts && o.optString("text") == text) return
        }
        arr.put(JSONObject().put("pkg", pkg).put("title", title).put("text", text).put("ts", ts).put("ok", ok).put("rt", System.currentTimeMillis()).put("late", late))
        val out = JSONArray()
        val from = maxOf(0, arr.length() - 40)
        for (i in from until arr.length()) out.put(arr.get(i))
        sp.edit().putString(LK, out.toString()).apply()
    }

    @Synchronized
    fun log(ctx: Context): String =
        ctx.getSharedPreferences(P, Context.MODE_PRIVATE).getString(LK, "[]") ?: "[]"

    /** Диагностика: тыңдаушы тірі ме? Хабарлама мазмұны сақталмайды, тек уақыт пен қосымша атауы. */
    fun beat(ctx: Context, pkg: String, conn: Boolean) {
        val e = ctx.getSharedPreferences(P, Context.MODE_PRIVATE).edit()
        val now = System.currentTimeMillis()
        if (conn) e.putLong("lc", now) else e.putLong("lp", now).putString("lpp", pkg)
        e.apply()
    }
    fun diag(ctx: Context, listener: Boolean, notif: Boolean): String {
        val sp = ctx.getSharedPreferences(P, Context.MODE_PRIVATE)
        return JSONObject().put("listener", listener).put("notif", notif)
            .put("lc", sp.getLong("lc", 0)).put("lp", sp.getLong("lp", 0)).put("lpp", sp.getString("lpp", ""))
            .put("keep", keepOn(ctx)).toString()
    }
    fun keepOn(ctx: Context): Boolean = ctx.getSharedPreferences(P, Context.MODE_PRIVATE).getBoolean("keep", true)
    fun setKeep(ctx: Context, on: Boolean) { ctx.getSharedPreferences(P, Context.MODE_PRIVATE).edit().putBoolean("keep", on).apply() }

    private const val RK = "rules"
    private const val CK = "corr"

    @Synchronized fun setRules(ctx: Context, json: String) {
        try { JSONObject(json); ctx.getSharedPreferences(P, Context.MODE_PRIVATE).edit().putString(RK, json).apply() } catch (e: Exception) {}
    }
    @Synchronized fun rules(ctx: Context): String = ctx.getSharedPreferences(P, Context.MODE_PRIVATE).getString(RK, "{}") ?: "{}"

    @Synchronized fun addCorr(ctx: Context, nid: String, cat: String, text: String = "") {
        val sp = ctx.getSharedPreferences(P, Context.MODE_PRIVATE)
        val arr = JSONArray(sp.getString(CK, "[]"))
        arr.put(JSONObject().put("nid", nid).put("cat", cat).put("text", text).put("ts", System.currentTimeMillis()))
        sp.edit().putString(CK, arr.toString()).apply()
    }
    @Synchronized fun corr(ctx: Context): String {
        // 24 сағаттан асқан, сәйкес жазбасы табылмаған түзетулер өшіріледі (кезек тұрып қалмасын)
        val sp = ctx.getSharedPreferences(P, Context.MODE_PRIVATE)
        val arr = JSONArray(sp.getString(CK, "[]") ?: "[]")
        val now = System.currentTimeMillis(); val out = JSONArray()
        for (i in 0 until arr.length()) { val o = arr.getJSONObject(i); if (now - o.optLong("ts", now) < 24 * 3600_000L) out.put(o) }
        if (out.length() != arr.length()) sp.edit().putString(CK, out.toString()).apply()
        return out.toString()
    }
    @Synchronized fun ackCorr(ctx: Context, n: Int) {
        val sp = ctx.getSharedPreferences(P, Context.MODE_PRIVATE)
        val arr = JSONArray(sp.getString(CK, "[]")); val out = JSONArray()
        for (i in n until arr.length()) out.put(arr.get(i))
        sp.edit().putString(CK, out.toString()).apply()
    }

    /** «Үнем» хабарламасын (санат батырмалары бар) көрсету/көрсетпеу. Жазбаларды оқу әрқашан жұмыс істейді. */
    fun notifyOn(ctx: Context): Boolean = ctx.getSharedPreferences(P, Context.MODE_PRIVATE).getBoolean("notify", true)
    fun setNotify(ctx: Context, on: Boolean) { ctx.getSharedPreferences(P, Context.MODE_PRIVATE).edit().putBoolean("notify", on).apply() }
}
