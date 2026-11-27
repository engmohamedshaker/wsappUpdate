package com.wasched

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

/** جهة الإرسال (جروب أو شخص) + الحساب الذي يُرسل منه (اسم باكيدج واتساب، فارغ = أول حساب مثبت) */
data class Target(val name: String, val pkg: String = "")

data class Schedule(
    var id: String = UUID.randomUUID().toString(),
    var title: String = "",
    var targets: List<Target> = emptyList(),
    var message: String = "",
    var attachmentPath: String = "",
    var attachmentName: String = "",
    var hour: Int = 9,
    var minute: Int = 0,
    /** true = متكرر ، false = مرة واحدة في تاريخ startDate */
    var repeat: Boolean = true,
    /** بت 0 = الأحد ... بت 6 = السبت ، 127 = كل الأيام */
    var daysMask: Int = 127,
    /** بداية اليوم بالميلي ثانية ، 0 = من اليوم */
    var startDate: Long = 0L,
    /** نهاية اليوم بالميلي ثانية ، 0 = بدون نهاية */
    var endDate: Long = 0L,
    /** تأخير عشوائي بعد الميعاد بالدقائق (0 = بالضبط) */
    var jitterMin: Int = 0,
    var enabled: Boolean = true,
    var nextTrigger: Long = 0L,
    var lastRun: Long = 0L,
    var lastStatus: String = ""
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("title", title)
        put("targets", JSONArray().also { a ->
            targets.forEach { a.put(JSONObject().put("name", it.name).put("pkg", it.pkg)) }
        })
        put("message", message)
        put("attachmentPath", attachmentPath)
        put("attachmentName", attachmentName)
        put("hour", hour)
        put("minute", minute)
        put("repeat", repeat)
        put("daysMask", daysMask)
        put("startDate", startDate)
        put("endDate", endDate)
        put("jitterMin", jitterMin)
        put("enabled", enabled)
        put("nextTrigger", nextTrigger)
        put("lastRun", lastRun)
        put("lastStatus", lastStatus)
    }

    companion object {
        fun fromJson(o: JSONObject): Schedule {
            val t = ArrayList<Target>()
            val arr = o.optJSONArray("targets")
            if (arr != null) for (i in 0 until arr.length()) {
                val item = arr.get(i)
                // الإصدار القديم كان يخزّن الأسماء كنصوص فقط
                if (item is JSONObject) t.add(Target(item.optString("name"), item.optString("pkg")))
                else t.add(Target(item.toString(), ""))
            }
            return Schedule(
                id = o.getString("id"),
                title = o.optString("title"),
                targets = t,
                message = o.optString("message"),
                attachmentPath = o.optString("attachmentPath"),
                attachmentName = o.optString("attachmentName"),
                hour = o.optInt("hour", 9),
                minute = o.optInt("minute", 0),
                repeat = o.optBoolean("repeat", true),
                daysMask = o.optInt("daysMask", 127),
                startDate = o.optLong("startDate", 0L),
                endDate = o.optLong("endDate", 0L),
                jitterMin = o.optInt("jitterMin", 0),
                enabled = o.optBoolean("enabled", true),
                nextTrigger = o.optLong("nextTrigger", 0L),
                lastRun = o.optLong("lastRun", 0L),
                lastStatus = o.optString("lastStatus")
            )
        }
    }
}

data class SendJob(
    val scheduleId: String,
    val target: String,
    val pkg: String,
    val text: String,
    val attachmentPath: String
)

/** تخزين بسيط داخل SharedPreferences */
object Store {
    private fun p(ctx: Context) =
        ctx.applicationContext.getSharedPreferences("wasched", Context.MODE_PRIVATE)

    @Synchronized
    fun all(ctx: Context): MutableList<Schedule> {
        val raw = p(ctx).getString("schedules", "[]") ?: "[]"
        val out = ArrayList<Schedule>()
        try {
            val a = JSONArray(raw)
            for (i in 0 until a.length()) out.add(Schedule.fromJson(a.getJSONObject(i)))
        } catch (_: Exception) {
        }
        return out
    }

    @Synchronized
    private fun saveAll(ctx: Context, list: List<Schedule>) {
        val a = JSONArray()
        list.forEach { a.put(it.toJson()) }
        p(ctx).edit().putString("schedules", a.toString()).apply()
    }

    fun get(ctx: Context, id: String?): Schedule? = all(ctx).firstOrNull { it.id == id }

    @Synchronized
    fun upsert(ctx: Context, s: Schedule) {
        val l = all(ctx)
        val i = l.indexOfFirst { it.id == s.id }
        if (i >= 0) l[i] = s else l.add(s)
        saveAll(ctx, l)
    }

    @Synchronized
    fun delete(ctx: Context, id: String) {
        saveAll(ctx, all(ctx).filter { it.id != id })
    }

    // ---- أسماء المحادثات التي تم فحصها من واتساب (قائمة لكل حساب) ----
    private fun readList(ctx: Context, key: String): List<String> {
        val raw = p(ctx).getString(key, "[]") ?: "[]"
        val out = ArrayList<String>()
        try {
            val a = JSONArray(raw)
            for (i in 0 until a.length()) out.add(a.getString(i))
        } catch (_: Exception) {
        }
        return out
    }

    @Synchronized
    fun chats(ctx: Context, pkg: String): List<String> {
        var l = readList(ctx, "chats_$pkg")
        // قائمة الإصدار القديم (بدون حساب) تُنسب للواتساب العادي
        if (pkg == "com.whatsapp") l = l + readList(ctx, "chats")
        return l.distinct().sorted()
    }

    @Synchronized
    fun saveChats(ctx: Context, pkg: String, names: Collection<String>) {
        val merged = (readList(ctx, "chats_$pkg") + names).distinct().sorted()
        p(ctx).edit().putString("chats_$pkg", JSONArray(merged).toString()).apply()
    }

    /** الحساب الافتراضي المقترح عند إضافة جهة جديدة (آخر حساب استُخدم) */
    fun defaultPkg(ctx: Context): String {
        val saved = p(ctx).getString("default_pkg", "") ?: ""
        val inst = Wa.installedList(ctx)
        return if (saved.isNotEmpty() && inst.contains(saved)) saved else inst.firstOrNull() ?: Wa.packages[0]
    }

    fun setDefaultPkg(ctx: Context, pkg: String) {
        p(ctx).edit().putString("default_pkg", pkg).apply()
    }

    // ---- السجل ----
    @Synchronized
    fun log(ctx: Context, msg: String) {
        val line = SimpleDateFormat("MM/dd HH:mm:ss", Locale.ENGLISH).format(Date()) + "  " + msg
        val l = ArrayList(logs(ctx))
        l.add(line)
        val keep = if (l.size > 200) l.subList(l.size - 200, l.size) else l
        p(ctx).edit().putString("logs", JSONArray(ArrayList(keep)).toString()).apply()
    }

    @Synchronized
    fun logs(ctx: Context): List<String> {
        val raw = p(ctx).getString("logs", "[]") ?: "[]"
        val out = ArrayList<String>()
        try {
            val a = JSONArray(raw)
            for (i in 0 until a.length()) out.add(a.getString(i))
        } catch (_: Exception) {
        }
        return out
    }

    @Synchronized
    fun clearLogs(ctx: Context) {
        p(ctx).edit().putString("logs", "[]").apply()
    }
}
