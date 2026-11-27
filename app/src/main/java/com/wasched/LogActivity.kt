package com.wasched

import android.os.Bundle
import android.view.Menu
import android.view.MenuItem
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity

class LogActivity : AppCompatActivity() {

    private lateinit var tv: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = "السجل"
        supportActionBar?.setDisplayHomeAsUpEnabled(true)

        tv = TextView(this)
        tv.setPadding(dp(16), dp(12), dp(16), dp(24))
        tv.textSize = 13f
        tv.setTextIsSelectable(true)

        val sv = ScrollView(this)
        sv.addView(tv, LinearLayout.LayoutParams(MATCH, WRAP))
        setContentView(sv)
    }

    override fun onResume() {
        super.onResume()
        load()
    }

    private fun load() {
        val l = Store.logs(this)
        tv.text = if (l.isEmpty()) "السجل فارغ" else l.asReversed().joinToString("\n\n")
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        menu.add(0, 1, 0, "مسح السجل")
        return true
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        when (item.itemId) {
            1 -> {
                Store.clearLogs(this)
                load()
            }
            android.R.id.home -> finish()
        }
        return true
    }
}
