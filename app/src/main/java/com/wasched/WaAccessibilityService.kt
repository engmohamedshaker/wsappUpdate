package com.wasched

import android.accessibilityservice.AccessibilityService
import android.content.ClipData
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Toast
import androidx.core.content.FileProvider
import java.io.File

/**
 * الخدمة التي تنفّذ الإرسال فعلياً:
 * 1) تفتح شاشة المشاركة في واتساب (ACTION_SEND) بالنص/الملف.
 * 2) تختار الجروب/الشخص بالاسم (مباشرة أو عن طريق البحث).
 * 3) تضغط زر الإرسال.
 *
 * ملاحظة: معرّفات العناصر (view ids) داخل واتساب قد تتغير بين الإصدارات،
 * لذلك يوجد بحث احتياطي بالنص/الوصف (Send / إرسال / بحث ...).
 */
class WaAccessibilityService : AccessibilityService() {

    companion object {
        @Volatile
        var instance: WaAccessibilityService? = null
        private const val TICK = 900L
        private const val JOB_TIMEOUT = 75_000L
        private val SEND_LABELS = listOf("send", "إرسال", "ارسال", "next", "التالي")
        private val SEARCH_LABELS = listOf("search", "بحث")
    }

    private val handler = Handler(Looper.getMainLooper())
    private var busy = false

    // حالة مهمة الإرسال
    private var job: SendJob? = null
    private var curPkg = "" // الحساب (باكيدج واتساب) المستخدم في المهمة الحالية
    private var phase = 0 // 0 = اختيار الجهة ، 1 = الضغط على إرسال
    private var startedAt = 0L
    private var searchOpened = false
    private var typed = false
    private var typedTicks = 0
    private var sendClicks = 0
    private var lastClickAt = 0L
    private var noSendTicks = 0

    // حالة فحص المحادثات
    private var scan = false
    private val scanNames = linkedSetOf<String>()
    private var scanStable = 0
    private var scanTicks = 0
    private var scanPkg = ""
    private val scanQueue = ArrayDeque<String>()

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}
    override fun onInterrupt() {}

    override fun onUnbind(intent: Intent?): Boolean {
        instance = null
        handler.removeCallbacksAndMessages(null)
        busy = false
        Runner.release()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        instance = null
        super.onDestroy()
    }

    // ------------------------------------------------------------------
    //  الطابور
    // ------------------------------------------------------------------

    fun kick() {
        handler.post { if (!busy) next() }
    }

    private fun next() {
        val j = Runner.poll()
        if (j == null) {
            busy = false
            Runner.release()
            return
        }
        busy = true
        begin(j)
    }

    private fun begin(j: SendJob) {
        job = j
        phase = 0
        startedAt = System.currentTimeMillis()
        searchOpened = false
        typed = false
        typedTicks = 0
        sendClicks = 0
        lastClickAt = 0L
        noSendTicks = 0

        // الحساب المحدد للجهة هو الذي يُستخدم دائماً؛ لو غير مثبت نفشل بدل ما نرسل من الحساب الخطأ
        val pkg = when {
            j.pkg.isEmpty() -> Wa.installed(this)
            Wa.isInstalled(this, j.pkg) -> j.pkg
            else -> null
        }
        if (pkg == null) {
            done(
                false,
                if (j.pkg.isEmpty()) "واتساب غير مثبت على الجهاز"
                else "حساب ${Wa.label(j.pkg)} غير مثبت — لم يُرسل إلى '${j.target}'"
            )
            return
        }
        curPkg = pkg
        if (j.attachmentPath.isNotEmpty() && !File(j.attachmentPath).exists()) {
            done(false, "الملف المرفق غير موجود (تم حذفه؟) — '${j.target}'")
            return
        }
        try {
            startActivity(buildIntent(pkg, j))
        } catch (e: Exception) {
            done(false, "تعذر فتح واتساب: ${e.message}. تأكد من تفعيل «الظهور فوق التطبيقات»")
            return
        }
        handler.postDelayed({ tick() }, 2200)
    }

    private fun buildIntent(pkg: String, j: SendJob): Intent {
        val i = Intent(Intent.ACTION_SEND)
        i.setPackage(pkg)
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        if (j.attachmentPath.isNotEmpty()) {
            val f = File(j.attachmentPath)
            val uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", f)
            i.type = Wa.mime(f.name)
            i.putExtra(Intent.EXTRA_STREAM, uri)
            if (j.text.isNotBlank()) i.putExtra(Intent.EXTRA_TEXT, j.text)
            i.clipData = ClipData.newRawUri("attachment", uri)
        } else {
            i.type = "text/plain"
            i.putExtra(Intent.EXTRA_TEXT, j.text)
        }
        return i
    }

    private fun done(ok: Boolean, msg: String) {
        val j = job
        if (j != null) Runner.report(this, j, ok, msg)
        job = null
        performGlobalAction(GLOBAL_ACTION_HOME)
        handler.postDelayed({ next() }, 2500)
    }

    // ------------------------------------------------------------------
    //  خطوات الإرسال
    // ------------------------------------------------------------------

    private fun tick() {
        val j = job ?: return
        if (System.currentTimeMillis() - startedAt > JOB_TIMEOUT) {
            done(false, "انتهت المهلة أثناء الإرسال إلى '${j.target}'")
            return
        }
        val root = rootInActiveWindow
        val pkg = root?.packageName?.toString()
        // نتحرك فقط داخل الحساب المطلوب بالضبط (مش أي واتساب)
        if (root == null || pkg == null || pkg != curPkg) {
            handler.postDelayed({ tick() }, TICK)
            return
        }
        when (phase) {
            0 -> stepSelect(root, pkg, j)
            else -> stepSend(root, pkg, j)
        }
    }

    private fun stepSelect(root: AccessibilityNodeInfo, pkg: String, j: SendJob) {
        // 1) الاسم ظاهر مباشرة في القائمة
        val hit = findExactText(root, j.target)
        if (hit != null && clickNode(hit)) {
            phase = 1
            noSendTicks = 0
            handler.postDelayed({ tick() }, 1800)
            return
        }
        // 2) افتح البحث
        if (!searchOpened) {
            val s = findSearch(root, pkg)
            if (s != null && clickNode(s)) searchOpened = true
            handler.postDelayed({ tick() }, 1200)
            return
        }
        // 3) اكتب الاسم في خانة البحث
        if (!typed) {
            val edit = walk(root) { it.className?.toString()?.contains("EditText") == true }
            if (edit != null) {
                val args = Bundle()
                args.putCharSequence(
                    AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, j.target
                )
                edit.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
                typed = true
                typedTicks = 0
            }
            handler.postDelayed({ tick() }, 1300)
            return
        }
        // 4) انتظر ظهور نتيجة البحث
        typedTicks++
        if (typedTicks > 6) {
            done(
                false,
                "لم أجد '${j.target}' في ${Wa.label(curPkg)}. اختر الاسم من القائمة أو اكتبه تماماً كما يظهر عندك."
            )
            return
        }
        handler.postDelayed({ tick() }, TICK)
    }

    private fun stepSend(root: AccessibilityNodeInfo, pkg: String, j: SendJob) {
        val now = System.currentTimeMillis()
        val btn = findSend(root, pkg)
        if (btn != null) {
            noSendTicks = 0
            if (now - lastClickAt > 1500) {
                if (sendClicks >= 4) {
                    done(false, "زر الإرسال لم يستجب — '${j.target}'")
                    return
                }
                if (clickNode(btn)) {
                    sendClicks++
                    lastClickAt = now
                }
            }
            handler.postDelayed({ tick() }, 1200)
            return
        }
        if (sendClicks > 0) {
            noSendTicks++
            if (noSendTicks >= 2 && now - lastClickAt > 2500) {
                done(true, "تم الإرسال إلى '${j.target}' عبر ${Wa.label(curPkg)}")
                return
            }
        }
        handler.postDelayed({ tick() }, 1000)
    }

    // ------------------------------------------------------------------
    //  فحص أسماء المحادثات
    // ------------------------------------------------------------------

    /** يفحص أسماء المحادثات لكل حساب في القائمة بالترتيب (واحد بعد الآخر) */
    fun startScan(pkgs: List<String>) {
        handler.post {
            if (busy) {
                Toast.makeText(this, "الخدمة مشغولة بمهمة أخرى، حاول بعد قليل", Toast.LENGTH_LONG).show()
                return@post
            }
            busy = true
            scanQueue.clear()
            scanQueue.addAll(pkgs)
            Runner.wake(this)
            scanNext()
        }
    }

    private fun scanNext() {
        val pkg = scanQueue.removeFirstOrNull()
        if (pkg == null) {
            finishScan()
            return
        }
        val li = packageManager.getLaunchIntentForPackage(pkg)
        if (li == null) {
            Toast.makeText(this, "${Wa.label(pkg)} غير مثبت", Toast.LENGTH_LONG).show()
            scanNext()
            return
        }
        scanPkg = pkg
        scan = true
        scanNames.clear()
        scanStable = 0
        scanTicks = 0
        li.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            startActivity(li)
        } catch (e: Exception) {
            scan = false
            Toast.makeText(this, "تعذر فتح ${Wa.label(pkg)}: ${e.message}", Toast.LENGTH_LONG).show()
            scanNext()
            return
        }
        handler.postDelayed({ scanTick() }, 3000)
    }

    private fun scanTick() {
        if (!scan) return
        scanTicks++
        val root = rootInActiveWindow
        val pkg = root?.packageName?.toString()
        if (root == null || pkg == null || pkg != scanPkg) {
            if (scanTicks > 40) endScan() else handler.postDelayed({ scanTick() }, TICK)
            return
        }
        val before = scanNames.size
        walk(root) { n ->
            val id = n.viewIdResourceName ?: ""
            if (id.endsWith("/conversations_row_contact_name") || id.endsWith("/contact_name")) {
                val t = n.text?.toString()?.trim()
                if (!t.isNullOrEmpty()) scanNames.add(t)
            }
            false
        }
        if (scanNames.size == before) scanStable++ else scanStable = 0
        if (scanStable >= 3 || scanTicks > 90) {
            endScan()
            return
        }
        walk(root) { it.isScrollable }?.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)
        handler.postDelayed({ scanTick() }, 1000)
    }

    private fun endScan() {
        scan = false
        val names = scanNames.toList()
        val who = Wa.label(scanPkg)
        if (names.isNotEmpty()) {
            Store.saveChats(this, scanPkg, names)
            Store.log(this, "تم فحص $who وحفظ ${names.size} اسم")
            Toast.makeText(this, "تم حفظ ${names.size} اسم من $who", Toast.LENGTH_LONG).show()
        } else {
            Store.log(this, "فحص $who لم يجد أسماء — افتحه على قائمة المحادثات ثم أعد المحاولة")
            Toast.makeText(
                this, "لم أجد أسماء في $who. افتحه على قائمة المحادثات وأعد المحاولة", Toast.LENGTH_LONG
            ).show()
        }
        if (scanQueue.isNotEmpty()) {
            performGlobalAction(GLOBAL_ACTION_HOME)
            handler.postDelayed({ scanNext() }, 1500)
        } else {
            finishScan()
        }
    }

    private fun finishScan() {
        val me = packageManager.getLaunchIntentForPackage(packageName)
        if (me != null) {
            me.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            try {
                startActivity(me)
            } catch (_: Exception) {
            }
        }
        handler.postDelayed({ next() }, 1500)
    }

    // ------------------------------------------------------------------
    //  أدوات مساعدة للبحث في شجرة الشاشة
    // ------------------------------------------------------------------

    private fun walk(
        n: AccessibilityNodeInfo?,
        depth: Int = 0,
        f: (AccessibilityNodeInfo) -> Boolean
    ): AccessibilityNodeInfo? {
        if (n == null || depth > 40) return null
        if (f(n)) return n
        for (i in 0 until n.childCount) {
            val r = walk(n.getChild(i), depth + 1, f)
            if (r != null) return r
        }
        return null
    }

    private fun clickNode(n: AccessibilityNodeInfo): Boolean {
        var cur: AccessibilityNodeInfo? = n
        var depth = 0
        while (cur != null && depth < 8) {
            if (cur.isClickable && cur.isEnabled) {
                return cur.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            }
            cur = cur.parent
            depth++
        }
        return false
    }

    private fun findExactText(root: AccessibilityNodeInfo, target: String): AccessibilityNodeInfo? {
        val list = root.findAccessibilityNodeInfosByText(target) ?: return null
        return list.firstOrNull {
            it.isVisibleToUser &&
                it.className?.toString()?.contains("EditText") != true &&
                it.text?.toString()?.trim().equals(target.trim(), ignoreCase = true)
        }
    }

    private fun findSearch(root: AccessibilityNodeInfo, pkg: String): AccessibilityNodeInfo? {
        for (id in listOf("menuitem_search", "search_icon", "search_button")) {
            val l = root.findAccessibilityNodeInfosByViewId("$pkg:id/$id")
            val v = l?.firstOrNull { it.isVisibleToUser }
            if (v != null) return v
        }
        return walk(root) { n ->
            val d = n.contentDescription?.toString()?.trim()?.lowercase()
            d != null && SEARCH_LABELS.contains(d)
        }
    }

    private fun findSend(root: AccessibilityNodeInfo, pkg: String): AccessibilityNodeInfo? {
        for (id in listOf("send", "send_btn", "send_fab", "next_btn")) {
            val l = root.findAccessibilityNodeInfosByViewId("$pkg:id/$id")
            val v = l?.firstOrNull { it.isVisibleToUser }
            if (v != null) return v
        }
        return walk(root) { n ->
            if (!n.isVisibleToUser) return@walk false
            val d = n.contentDescription?.toString()?.trim()?.lowercase()
            val t = n.text?.toString()?.trim()?.lowercase()
            (d != null && SEND_LABELS.contains(d)) ||
                (t != null && SEND_LABELS.contains(t) && n.className?.toString()?.contains("EditText") != true)
        }
    }
}
