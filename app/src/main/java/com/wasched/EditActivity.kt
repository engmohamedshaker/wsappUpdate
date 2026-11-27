package com.wasched

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.widget.doAfterTextChanged
import com.google.android.material.button.MaterialButton
import com.google.android.material.switchmaterial.SwitchMaterial
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

class EditActivity : AppCompatActivity() {

    private lateinit var s: Schedule
    private var isNew = false

    private lateinit var etTitle: EditText
    private lateinit var targetsBox: LinearLayout
    private val targets = ArrayList<Target>()
    private lateinit var etMsg: EditText
    private lateinit var etJitter: EditText
    private lateinit var tvAtt: TextView
    private lateinit var lblStart: TextView
    private lateinit var btnTime: MaterialButton
    private lateinit var btnDays: MaterialButton
    private lateinit var btnStart: MaterialButton
    private lateinit var btnEnd: MaterialButton
    private lateinit var swRepeat: SwitchMaterial
    private lateinit var endBox: LinearLayout
    private lateinit var jitterBox: LinearLayout

    private var hour = 9
    private var minute = 0
    private var daysMask = 127
    private var startDate = 0L
    private var endDate = 0L
    private var attachPath = ""
    private var attachName = ""
    private var oldAttachPath = ""
    private var newAttachPath = ""
    private var saved = false

    private val df = SimpleDateFormat("yyyy/MM/dd", Locale.ENGLISH)

    private val picker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) importAttachment(uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val existing = Store.get(this, intent.getStringExtra("id"))
        isNew = existing == null
        s = existing ?: Schedule()
        title = if (isNew) "جدولة جديدة" else "تعديل الجدولة"
        supportActionBar?.setDisplayHomeAsUpEnabled(true)

        hour = s.hour
        minute = s.minute
        daysMask = s.daysMask
        startDate = s.startDate
        endDate = s.endDate
        attachPath = s.attachmentPath
        attachName = s.attachmentName
        oldAttachPath = s.attachmentPath
        // جهات قديمة بدون حساب تاخد الحساب الافتراضي
        val defPkg = Store.defaultPkg(this)
        s.targets.forEach { targets.add(if (it.pkg.isEmpty()) it.copy(pkg = defPkg) else it) }

        val col = LinearLayout(this)
        col.orientation = LinearLayout.VERTICAL
        col.setPadding(dp(16), dp(8), dp(16), dp(32))

        fun label(t: String): TextView {
            val v = TextView(this)
            v.text = t
            v.textSize = 13f
            v.setTextColor(0xFF777777.toInt())
            v.setPadding(0, dp(16), 0, dp(4))
            return v
        }

        // ---- الاسم ----
        etTitle = EditText(this)
        etTitle.hint = "مثال: تقرير الصباح"
        etTitle.setText(s.title)
        etTitle.inputType = InputType.TYPE_CLASS_TEXT
        col.addView(label("اسم الجدولة (اختياري)"))
        col.addView(etTitle)

        // ---- الوجهات ----
        col.addView(label("إرسال إلى — اضغط على زرار الحساب بجانب كل جهة لتغيير الرقم اللي هيتبعت منه"))
        targetsBox = LinearLayout(this)
        targetsBox.orientation = LinearLayout.VERTICAL
        col.addView(targetsBox)
        val addRow = LinearLayout(this)
        addRow.orientation = LinearLayout.HORIZONTAL
        addRow.addView(
            btn("＋ اختيار من قائمة الأسماء") { showPicker() },
            LinearLayout.LayoutParams(0, WRAP, 1f)
        )
        addRow.addView(btn("＋ كتابة اسم", true) { showManual() })
        col.addView(addRow)

        // ---- الرسالة ----
        etMsg = EditText(this)
        etMsg.hint = "نص الرسالة — يدعم الروابط والإيموجي"
        etMsg.setText(s.message)
        etMsg.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
        etMsg.minLines = 4
        etMsg.gravity = Gravity.TOP or Gravity.START
        col.addView(label("الرسالة — متغيرات متاحة: {التاريخ} {اليوم} {الوقت}"))
        col.addView(etMsg)

        // ---- المرفق ----
        tvAtt = TextView(this)
        tvAtt.setPadding(0, dp(4), 0, dp(4))
        col.addView(label("مرفق (صورة / فيديو / ملف PDF أو غيره) — اختياري، والنص يصبح تعليقاً عليه"))
        col.addView(tvAtt)
        val attRow = LinearLayout(this)
        attRow.orientation = LinearLayout.HORIZONTAL
        attRow.addView(btn("📎 إرفاق", true) { picker.launch(arrayOf("*/*")) })
        attRow.addView(btn("إزالة", true) {
            attachPath = ""
            attachName = ""
            updateUi()
        })
        col.addView(attRow)

        // ---- الوقت والتكرار ----
        col.addView(label("الوقت"))
        btnTime = btn("", true) { pickTime() }
        col.addView(btnTime)

        swRepeat = SwitchMaterial(this)
        swRepeat.text = "تكرار (بدونه يُرسل مرة واحدة فقط)"
        swRepeat.isChecked = s.repeat
        swRepeat.setOnCheckedChangeListener { _, _ -> updateUi() }
        val swLp = LinearLayout.LayoutParams(MATCH, WRAP)
        swLp.topMargin = dp(12)
        col.addView(swRepeat, swLp)

        btnDays = btn("", true) { pickDays() }
        col.addView(btnDays)

        // ---- فترة البدء والنهاية ----
        lblStart = label("")
        col.addView(lblStart)
        btnStart = btn("", true) {
            pickDate(startDate, false) { startDate = it; updateUi() }
        }
        val startRow = LinearLayout(this)
        startRow.orientation = LinearLayout.HORIZONTAL
        startRow.addView(btnStart, LinearLayout.LayoutParams(0, WRAP, 1f))
        startRow.addView(btn("اليوم", true) { startDate = 0L; updateUi() })
        col.addView(startRow)

        endBox = LinearLayout(this)
        endBox.orientation = LinearLayout.VERTICAL
        endBox.addView(label("ينتهي في (اختياري)"))
        btnEnd = btn("", true) {
            pickDate(endDate, true) { endDate = it; updateUi() }
        }
        val endRow = LinearLayout(this)
        endRow.orientation = LinearLayout.HORIZONTAL
        endRow.addView(btnEnd, LinearLayout.LayoutParams(0, WRAP, 1f))
        endRow.addView(btn("بدون نهاية", true) { endDate = 0L; updateUi() })
        endBox.addView(endRow)
        col.addView(endBox)

        // ---- العشوائية ----
        jitterBox = LinearLayout(this)
        jitterBox.orientation = LinearLayout.VERTICAL
        jitterBox.addView(label("تأخير عشوائي بعد الميعاد (بالدقائق، 0 = بالضبط) — يقلل شكل الإرسال الآلي"))
        etJitter = EditText(this)
        etJitter.inputType = InputType.TYPE_CLASS_NUMBER
        etJitter.setText(s.jitterMin.toString())
        jitterBox.addView(etJitter)
        col.addView(jitterBox)

        // ---- حفظ ----
        val saveLp = LinearLayout.LayoutParams(MATCH, WRAP)
        saveLp.topMargin = dp(24)
        col.addView(btn("حفظ وتفعيل") { save() }, saveLp)

        val sv = ScrollView(this)
        sv.addView(col, LinearLayout.LayoutParams(MATCH, WRAP))
        setContentView(sv)

        updateUi()
    }

    override fun onSupportNavigateUp(): Boolean {
        finish()
        return true
    }

    override fun onDestroy() {
        if (!saved && newAttachPath.isNotEmpty()) File(newAttachPath).delete()
        super.onDestroy()
    }

    // ------------------------------------------------------------------

    // ---- الجهات والحسابات ----

    /** الحسابات المتاحة للاختيار (المثبتة فقط، وإلا الاثنين) */
    private fun accounts(): List<String> = Wa.installedList(this).ifEmpty { Wa.packages }

    private fun renderTargets() {
        targetsBox.removeAllViews()
        if (targets.isEmpty()) {
            val tv = TextView(this)
            tv.text = "لم تضف أي جهة بعد"
            tv.setTextColor(0xFF999999.toInt())
            tv.setPadding(0, dp(8), 0, dp(8))
            targetsBox.addView(tv)
            return
        }
        targets.forEachIndexed { i, t ->
            val row = LinearLayout(this)
            row.orientation = LinearLayout.HORIZONTAL
            row.gravity = Gravity.CENTER_VERTICAL

            val name = TextView(this)
            name.text = t.name
            name.textSize = 15f
            row.addView(name, LinearLayout.LayoutParams(0, WRAP, 1f))

            row.addView(btn(Wa.badge(t.pkg), true) {
                val list = accounts()
                val next = list[(list.indexOf(t.pkg) + 1) % list.size]
                targets[i] = t.copy(pkg = next)
                Store.setDefaultPkg(this, next)
                renderTargets()
            })
            row.addView(btn("✕", true) {
                targets.removeAt(i)
                renderTargets()
            })
            targetsBox.addView(row)
        }
    }

    private fun addTarget(name: String, pkg: String) {
        val t = Target(name.trim(), pkg)
        if (t.name.isNotEmpty() && targets.none { it.name == t.name && it.pkg == t.pkg }) targets.add(t)
    }

    /** قائمة الأسماء المفحوصة من واتساب: بحث + اختيار متعدد + تبديل الحساب */
    private fun showPicker() {
        val accts = accounts()
        var cur = Store.defaultPkg(this).let { if (accts.contains(it)) it else accts[0] }
        val selected = HashMap<String, LinkedHashSet<String>>()
        accts.forEach { selected[it] = LinkedHashSet() }

        val box = LinearLayout(this)
        box.orientation = LinearLayout.VERTICAL
        box.setPadding(dp(20), dp(8), dp(20), 0)

        val search = EditText(this)
        search.hint = "🔍 بحث بالاسم"
        search.inputType = InputType.TYPE_CLASS_TEXT
        val listBox = LinearLayout(this)
        listBox.orientation = LinearLayout.VERTICAL

        fun rebuild() {
            listBox.removeAllViews()
            val q = search.text.toString().trim().lowercase()
            val names = Store.chats(this, cur).filter { q.isEmpty() || it.lowercase().contains(q) }
            if (names.isEmpty()) {
                val tv = TextView(this)
                tv.text = if (Store.chats(this, cur).isEmpty())
                    "لا توجد أسماء محفوظة لـ ${Wa.label(cur)} بعد.\nاضغط «فحص الآن» ليقرأها من واتساب."
                else "لا نتائج"
                tv.setPadding(0, dp(16), 0, dp(16))
                listBox.addView(tv)
                return
            }
            val sel = selected.getValue(cur)
            names.forEach { n ->
                val cb = CheckBox(this)
                cb.text = n
                cb.isChecked = sel.contains(n)
                cb.setOnCheckedChangeListener { _, on -> if (on) sel.add(n) else sel.remove(n) }
                listBox.addView(cb)
            }
        }

        if (accts.size > 1) {
            val rg = RadioGroup(this)
            rg.orientation = RadioGroup.HORIZONTAL
            accts.forEachIndexed { i, p ->
                val rb = RadioButton(this)
                rb.id = 1000 + i
                rb.text = Wa.badge(p)
                rg.addView(rb)
            }
            rg.check(1000 + accts.indexOf(cur))
            rg.setOnCheckedChangeListener { _, id ->
                cur = accts[id - 1000]
                rebuild()
            }
            box.addView(rg)
        }
        box.addView(search)
        val sv = ScrollView(this)
        sv.addView(listBox)
        box.addView(sv, LinearLayout.LayoutParams(MATCH, dp(320)))
        search.doAfterTextChanged { rebuild() }
        rebuild()

        AlertDialog.Builder(this)
            .setTitle("اختر الأشخاص والجروبات")
            .setView(box)
            .setPositiveButton("إضافة") { _, _ ->
                var n = 0
                selected.forEach { (p, names) -> names.forEach { addTarget(it, p); n++ } }
                Store.setDefaultPkg(this, cur)
                renderTargets()
                if (n == 0) toast("لم تختر أي اسم")
            }
            .setNeutralButton("فحص الآن") { _, _ ->
                val svc = WaAccessibilityService.instance
                if (svc == null) toast("فعّل خدمة إمكانية الوصول أولاً") else svc.startScan(listOf(cur))
            }
            .setNegativeButton("إلغاء", null)
            .show()
    }

    private fun showManual() {
        val et = EditText(this)
        et.hint = "اسم الجروب أو الشخص — افصل بفاصلة لو أكثر من اسم"
        et.inputType = InputType.TYPE_CLASS_TEXT
        val p = Store.defaultPkg(this)
        val wrap = LinearLayout(this)
        wrap.setPadding(dp(20), dp(8), dp(20), 0)
        wrap.addView(et, LinearLayout.LayoutParams(MATCH, WRAP))
        AlertDialog.Builder(this)
            .setTitle("كتابة اسم (الحساب: ${Wa.label(p)})")
            .setView(wrap)
            .setPositiveButton("إضافة") { _, _ ->
                et.text.toString().split(',', '،', '\n').forEach { addTarget(it, p) }
                renderTargets()
            }
            .setNegativeButton("إلغاء", null)
            .show()
    }

    private fun updateUi() {
        renderTargets()
        val rep = swRepeat.isChecked
        btnTime.text = "الوقت: " + String.format(Locale.ENGLISH, "%02d:%02d", hour, minute)
        btnDays.visibility = if (rep) View.VISIBLE else View.GONE
        btnDays.text = "الأيام: " + daysText(daysMask)
        endBox.visibility = if (rep) View.VISIBLE else View.GONE
        jitterBox.visibility = if (rep) View.VISIBLE else View.GONE
        lblStart.text = if (rep) "يبدأ من (اختياري)" else "تاريخ الإرسال"
        btnStart.text = if (startDate == 0L) "اليوم" else df.format(Date(startDate))
        btnEnd.text = if (endDate == 0L) "بدون نهاية — يستمر حتى أوقفه أنا" else "حتى " + df.format(Date(endDate))
        tvAtt.text = if (attachPath.isEmpty()) "لا يوجد مرفق" else "📎 $attachName"
    }

    private fun pickTime() {
        TimePickerDialog(this, { _, h, m ->
            hour = h
            minute = m
            updateUi()
        }, hour, minute, true).show()
    }

    private fun pickDate(current: Long, endOfDay: Boolean, onPick: (Long) -> Unit) {
        val c = Calendar.getInstance()
        if (current > 0) c.timeInMillis = current
        DatePickerDialog(this, { _, y, m, d ->
            val cc = Calendar.getInstance()
            cc.clear()
            if (endOfDay) {
                cc.set(y, m, d, 23, 59, 59)
                cc.set(Calendar.MILLISECOND, 999)
            } else {
                cc.set(y, m, d, 0, 0, 0)
            }
            onPick(cc.timeInMillis)
        }, c.get(Calendar.YEAR), c.get(Calendar.MONTH), c.get(Calendar.DAY_OF_MONTH)).show()
    }

    private fun pickDays() {
        val checked = BooleanArray(7) { ((daysMask shr it) and 1) == 1 }
        AlertDialog.Builder(this)
            .setTitle("أيام الإرسال")
            .setMultiChoiceItems(DAY_NAMES.toTypedArray(), checked) { _, i, b -> checked[i] = b }
            .setPositiveButton("تم") { _, _ ->
                var m = 0
                checked.forEachIndexed { i, b -> if (b) m = m or (1 shl i) }
                if (m == 0) {
                    toast("اختر يوماً واحداً على الأقل")
                } else {
                    daysMask = m
                    updateUi()
                }
            }
            .setNeutralButton("كل الأيام") { _, _ ->
                daysMask = 127
                updateUi()
            }
            .setNegativeButton("إلغاء", null)
            .show()
    }

    private fun importAttachment(uri: Uri) {
        toast("جاري نسخ الملف…")
        Thread {
            try {
                var name = "file"
                contentResolver.query(uri, null, null, null, null)?.use { c ->
                    val i = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (i >= 0 && c.moveToFirst()) name = c.getString(i) ?: name
                }
                val dir = File(filesDir, "attachments")
                dir.mkdirs()
                val safe = name.replace(Regex("[^\\p{L}\\p{N}._-]"), "_")
                val out = File(dir, "${System.currentTimeMillis()}_$safe")
                contentResolver.openInputStream(uri)?.use { inp ->
                    out.outputStream().use { o -> inp.copyTo(o) }
                }
                runOnUiThread {
                    if (newAttachPath.isNotEmpty()) File(newAttachPath).delete()
                    newAttachPath = out.absolutePath
                    attachPath = out.absolutePath
                    attachName = name
                    updateUi()
                }
            } catch (e: Exception) {
                runOnUiThread { toast("تعذر نسخ الملف: ${e.message}") }
            }
        }.start()
    }

    private fun save() {
        if (targets.isEmpty()) {
            toast("أضف جروب أو شخص واحد على الأقل")
            return
        }
        val missing = targets.map { it.pkg }.distinct().firstOrNull { !Wa.isInstalled(this, it) }
        if (missing != null) {
            toast("حساب ${Wa.label(missing)} غير مثبت على هذا الموبايل — غيّر الحساب للجهات المرتبطة به")
            return
        }
        val msg = etMsg.text.toString()
        if (msg.isBlank() && attachPath.isEmpty()) {
            toast("اكتب رسالة أو أرفق ملفاً")
            return
        }

        s.title = etTitle.text.toString().trim().ifEmpty { targets.first().name }
        s.targets = ArrayList(targets)
        s.message = msg
        s.attachmentPath = attachPath
        s.attachmentName = attachName
        s.hour = hour
        s.minute = minute
        s.repeat = swRepeat.isChecked
        s.daysMask = daysMask
        s.startDate = startDate
        s.endDate = if (s.repeat) endDate else 0L
        s.jitterMin = etJitter.text.toString().toIntOrNull()?.coerceIn(0, 180) ?: 0
        s.enabled = true

        if (Scheduler.computeNext(s, System.currentTimeMillis()) < 0) {
            toast("لا يوجد ميعاد قادم صالح — اختر وقتاً أو تاريخاً في المستقبل")
            return
        }
        Scheduler.apply(this, s)

        if (oldAttachPath.isNotEmpty() && oldAttachPath != attachPath) File(oldAttachPath).delete()
        saved = true

        if (!Perms.critical(this)) {
            toast("تم الحفظ — لكن أذونات ناقصة: افتح «الأذونات والإعداد» من القائمة الرئيسية")
        } else {
            toast("تم الحفظ")
        }
        finish()
    }
}
