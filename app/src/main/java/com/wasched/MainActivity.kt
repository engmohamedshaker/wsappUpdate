package com.wasched

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.card.MaterialCardView
import com.google.android.material.switchmaterial.SwitchMaterial
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

class MainActivity : AppCompatActivity() {

    private lateinit var list: LinearLayout
    private lateinit var banner: TextView
    private val fmt = SimpleDateFormat("yyyy/MM/dd HH:mm", Locale.ENGLISH)
    private val dfmt = SimpleDateFormat("yyyy/MM/dd", Locale.ENGLISH)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = "جدولة واتساب"

        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL

        banner = TextView(this)
        banner.setPadding(dp(16), dp(12), dp(16), dp(12))
        banner.textSize = 14f
        banner.setTextColor(0xFF222222.toInt())
        banner.setOnClickListener { showPerms() }
        root.addView(banner, LinearLayout.LayoutParams(MATCH, WRAP))

        val add = btn("＋ إضافة جدولة جديدة") {
            startActivity(Intent(this, EditActivity::class.java))
        }
        val addLp = LinearLayout.LayoutParams(MATCH, WRAP)
        addLp.setMargins(dp(12), dp(8), dp(12), 0)
        root.addView(add, addLp)

        list = LinearLayout(this)
        list.orientation = LinearLayout.VERTICAL
        list.setPadding(dp(12), dp(8), dp(12), dp(24))
        val sv = ScrollView(this)
        sv.addView(list, LinearLayout.LayoutParams(MATCH, WRAP))
        root.addView(sv, LinearLayout.LayoutParams(MATCH, 0, 1f))

        setContentView(root)

        if (Build.VERSION.SDK_INT >= 33 && !Perms.notif(this)) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 7)
        }
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        menu.add(0, 1, 0, "الأذونات والإعداد")
        menu.add(0, 2, 1, "فحص الجروبات والأسماء من واتساب")
        menu.add(0, 3, 2, "السجل")
        return true
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        when (item.itemId) {
            1 -> showPerms()
            2 -> scanChats()
            3 -> startActivity(Intent(this, LogActivity::class.java))
        }
        return true
    }

    // ------------------------------------------------------------------

    private fun refresh() {
        val ok = Perms.critical(this)
        banner.text = if (ok) "✅ الأذونات الأساسية مفعّلة" else "⚠️ أذونات ناقصة — اضغط هنا لإكمال الإعداد"
        banner.setBackgroundColor(if (ok) 0xFFD7F5E1.toInt() else 0xFFFFE2C2.toInt())

        list.removeAllViews()
        val items = Store.all(this)
        if (items.isEmpty()) {
            val tv = TextView(this)
            tv.text = "لا توجد جدولات بعد.\nاضغط «إضافة جدولة جديدة» للبدء."
            tv.gravity = Gravity.CENTER
            tv.setPadding(dp(16), dp(48), dp(16), dp(16))
            list.addView(tv)
            return
        }
        items.forEach { list.addView(card(it)) }
    }

    private fun describe(s: Schedule): String {
        val time = String.format(Locale.ENGLISH, "%02d:%02d", s.hour, s.minute)
        if (!s.repeat) {
            val d = if (s.startDate > 0) dfmt.format(Date(s.startDate)) else "اليوم"
            return "⏰ $time · مرة واحدة ($d)"
        }
        var t = "⏰ $time · ${daysText(s.daysMask)}"
        if (s.startDate > 0) t += " · من ${dfmt.format(Date(s.startDate))}"
        t += if (s.endDate > 0) " · حتى ${dfmt.format(Date(s.endDate))}" else " · بدون نهاية"
        if (s.jitterMin > 0) t += " · عشوائي حتى ${s.jitterMin} د"
        return t
    }

    private fun targetsText(s: Schedule): String =
        s.targets.joinToString("، ") { "${it.name} (${Wa.label(it.pkg)})" }

    private fun card(s: Schedule): View {
        val card = MaterialCardView(this)
        val lp = LinearLayout.LayoutParams(MATCH, WRAP)
        lp.setMargins(0, dp(6), 0, dp(6))
        card.layoutParams = lp
        card.radius = dp(14).toFloat()
        card.cardElevation = dp(2).toFloat()
        card.setOnClickListener { edit(s) }

        val col = LinearLayout(this)
        col.orientation = LinearLayout.VERTICAL
        col.setPadding(dp(16), dp(14), dp(16), dp(10))

        fun line(t: String, size: Float, bold: Boolean, gray: Boolean) {
            val v = TextView(this)
            v.text = t
            v.textSize = size
            if (bold) v.setTypeface(v.typeface, android.graphics.Typeface.BOLD)
            if (gray) v.setTextColor(0xFF888888.toInt())
            v.setPadding(0, dp(2), 0, dp(2))
            col.addView(v)
        }

        line(s.title.ifBlank { "(بدون عنوان)" }, 17f, true, false)
        line("إلى: " + targetsText(s), 14f, false, false)
        line(describe(s), 13f, false, true)

        var preview = s.message.replace("\n", " ")
        if (preview.length > 60) preview = preview.substring(0, 60) + "…"
        if (s.attachmentName.isNotEmpty()) preview = "📎 ${s.attachmentName}  $preview"
        if (preview.isNotBlank()) line(preview, 13f, false, true)

        if (s.enabled && s.nextTrigger > 0) {
            line("التالي: " + fmt.format(Date(s.nextTrigger)), 13f, true, false)
        } else {
            line("⏸ متوقفة", 13f, true, false)
        }
        if (s.lastStatus.isNotBlank()) line(s.lastStatus, 12f, false, true)

        val sw = SwitchMaterial(this)
        sw.text = "مفعّلة"
        sw.isChecked = s.enabled
        sw.setOnCheckedChangeListener { _, on ->
            s.enabled = on
            if (!Scheduler.apply(this, s)) {
                toast("لا يوجد ميعاد قادم صالح — عدّل التاريخ أو الوقت")
            }
            refresh()
        }
        col.addView(sw)

        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL
        fun add(label: String, f: () -> Unit) {
            val b = btn(label, true, f)
            b.textSize = 12f
            val p = LinearLayout.LayoutParams(0, WRAP, 1f)
            p.setMargins(dp(2), 0, dp(2), 0)
            row.addView(b, p)
        }
        add("تعديل") { edit(s) }
        add("إرسال الآن") { sendNow(s) }
        add("نسخ") { duplicate(s) }
        add("حذف") { confirmDelete(s) }
        col.addView(row)

        card.addView(col)
        return card
    }

    private fun edit(s: Schedule) {
        val i = Intent(this, EditActivity::class.java)
        i.putExtra("id", s.id)
        startActivity(i)
    }

    private fun sendNow(s: Schedule) {
        if (WaAccessibilityService.instance == null) {
            toast("فعّل خدمة إمكانية الوصول أولاً")
            showPerms()
            return
        }
        if (!Perms.overlay(this)) {
            toast("فعّل «الظهور فوق التطبيقات» أولاً")
            showPerms()
            return
        }
        AlertDialog.Builder(this)
            .setTitle("إرسال الآن؟")
            .setMessage("هيتبعت فعلياً إلى: ${targetsText(s)}\nلا تلمس الشاشة أثناء الإرسال.")
            .setPositiveButton("أرسل") { _, _ ->
                Runner.enqueue(this, s)
                toast("بدأ الإرسال… شوف السجل للنتيجة")
            }
            .setNegativeButton("إلغاء", null)
            .show()
    }

    private fun duplicate(s: Schedule) {
        val c = s.copy(
            id = UUID.randomUUID().toString(),
            title = s.title + " (نسخة)",
            enabled = false,
            nextTrigger = 0,
            lastRun = 0,
            lastStatus = ""
        )
        if (s.attachmentPath.isNotEmpty()) {
            try {
                val src = File(s.attachmentPath)
                val dst = File(src.parentFile, "${System.currentTimeMillis()}_copy_${src.name}")
                src.copyTo(dst, overwrite = true)
                c.attachmentPath = dst.absolutePath
            } catch (e: Exception) {
                c.attachmentPath = ""
                c.attachmentName = ""
            }
        }
        Store.upsert(this, c)
        toast("تم النسخ — النسخة متوقفة، فعّلها بعد التعديل")
        refresh()
    }

    private fun confirmDelete(s: Schedule) {
        AlertDialog.Builder(this)
            .setTitle("حذف الجدولة؟")
            .setMessage(s.title.ifBlank { targetsText(s) })
            .setPositiveButton("حذف") { _, _ ->
                Scheduler.cancel(this, s.id)
                if (s.attachmentPath.isNotEmpty()) File(s.attachmentPath).delete()
                Store.delete(this, s.id)
                refresh()
            }
            .setNegativeButton("إلغاء", null)
            .show()
    }

    private fun scanChats() {
        val svc = WaAccessibilityService.instance
        if (svc == null) {
            toast("فعّل خدمة إمكانية الوصول أولاً")
            showPerms()
            return
        }
        val inst = Wa.installedList(this)
        if (inst.isEmpty()) {
            toast("واتساب غير مثبت على الجهاز")
            return
        }
        val msg = "هيفتح واتساب ويقلّب قائمة المحادثات تلقائياً ويحفظ أسماء الجروبات والأشخاص " +
            "لتختار منها عند إضافة جدولة.\n\nلا تلمس الشاشة أثناء الفحص (حوالي دقيقة لكل حساب)."
        if (inst.size == 1) {
            AlertDialog.Builder(this)
                .setTitle("فحص أسماء ${Wa.label(inst[0])}")
                .setMessage(msg)
                .setPositiveButton("ابدأ") { _, _ -> svc.startScan(inst) }
                .setNegativeButton("إلغاء", null)
                .show()
            return
        }
        // حسابان: اختر أيهما تفحص، أو الاثنين معاً
        val labels = inst.map { Wa.badge(it) } + "الاثنين معاً"
        AlertDialog.Builder(this)
            .setTitle("فحص أسماء أي حساب؟")
            .setMessage(msg)
            .setItems(labels.toTypedArray()) { _, i ->
                svc.startScan(if (i < inst.size) listOf(inst[i]) else inst)
            }
            .setNegativeButton("إلغاء", null)
            .show()
    }

    private fun showPerms() {
        val labels = ArrayList<String>()
        val acts = ArrayList<() -> Unit>()
        fun add(name: String, ok: Boolean, act: () -> Unit) {
            labels.add((if (ok) "✅ " else "❌ ") + name)
            acts.add(act)
        }
        val pkgUri = Uri.parse("package:$packageName")

        add("خدمة إمكانية الوصول (أساسي)", Perms.accessibility(this)) {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }
        add("الظهور فوق التطبيقات (أساسي)", Perms.overlay(this)) {
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, pkgUri))
        }
        add("المنبّهات الدقيقة (أساسي)", Perms.exact(this)) {
            if (Build.VERSION.SDK_INT >= 31) {
                startActivity(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, pkgUri))
            }
        }
        add("تجاهل توفير البطارية (موصى به)", Perms.battery(this)) {
            startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, pkgUri))
        }
        add("الإشعارات (لتنبيهك بالفشل)", Perms.notif(this)) {
            if (Build.VERSION.SDK_INT >= 33) {
                requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 7)
            }
        }
        labels.add("ℹ️ لو خيار إمكانية الوصول رمادي: افتح معلومات التطبيق ← ⋮ ← «السماح بالإعدادات المقيّدة»")
        acts.add { startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkgUri)) }

        AlertDialog.Builder(this)
            .setTitle("الأذونات والإعداد")
            .setItems(labels.toTypedArray()) { _, i -> acts[i]() }
            .setNegativeButton("إغلاق", null)
            .show()
    }
}
