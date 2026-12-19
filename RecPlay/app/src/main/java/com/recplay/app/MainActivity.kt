package com.recplay.app

import android.app.Activity
import android.app.AlertDialog
import android.content.ComponentName
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.view.View
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity() {

    private lateinit var statusTv: TextView
    private lateinit var listBox: LinearLayout
    private lateinit var etLoops: EditText
    private lateinit var etDelay: EditText
    private lateinit var etScroll: EditText
    private lateinit var etTimeout: EditText
    private lateinit var cbContinue: CheckBox
    private var dp = 1f

    private fun px(v: Int) = (v * dp).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        dp = resources.displayMetrics.density
        setContentView(buildUi())
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    override fun onPause() {
        saveSettings()
        super.onPause()
    }

    // ---------------------------------------------------------------- UI

    private fun text(s: String, size: Float = 14f, bold: Boolean = false): TextView {
        val t = TextView(this)
        t.text = s
        t.textSize = size
        t.setTextColor(Color.rgb(33, 33, 33))
        if (bold) t.typeface = Typeface.DEFAULT_BOLD
        t.setPadding(0, px(6), 0, px(6))
        return t
    }

    private fun button(label: String, onClick: () -> Unit): Button {
        val b = Button(this)
        b.text = label
        b.isAllCaps = false
        b.setOnClickListener { onClick() }
        return b
    }

    private fun field(box: LinearLayout, label: String, initial: String, decimal: Boolean): EditText {
        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL
        val tv = text(label)
        row.addView(tv, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        val et = EditText(this)
        et.setText(initial)
        et.inputType = if (decimal) {
            InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
        } else {
            InputType.TYPE_CLASS_NUMBER
        }
        et.minWidth = px(90)
        row.addView(et, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        box.addView(row)
        return et
    }

    private fun buildUi(): View {
        val scroll = ScrollView(this)
        val box = LinearLayout(this)
        box.orientation = LinearLayout.VERTICAL
        box.setPadding(px(16), px(32), px(16), px(24))
        scroll.addView(box)

        box.addView(text("Rec Play", 26f, true))
        box.addView(text("Record what you do in the browser, then play it again.", 14f))

        statusTv = text("", 15f, true)
        box.addView(statusTv)

        box.addView(button("Open accessibility settings") {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        })
        box.addView(button("Show floating panel") {
            val s = RecPlayService.instance
            if (s == null) {
                Toast.makeText(this, "Turn the service on first", Toast.LENGTH_SHORT).show()
            } else {
                s.showPanel()
            }
        })

        box.addView(
            text(
                "How to use\n" +
                    "1. Open accessibility settings, find Rec Play (maybe under Installed apps) and turn it on. " +
                    "If the switch is greyed out: Settings > Apps > Rec Play > three dots > Allow restricted settings, then try again.\n" +
                    "2. A small panel floats on screen. Drag it by the text. Open your browser.\n" +
                    "3. Tap REC, do the job normally, tap STOP. It is saved automatically.\n" +
                    "4. Tap PLAY to repeat it. STOP cancels a running playback.\n" +
                    "Tip: keep the panel away from buttons the macro has to press.",
                13f
            )
        )

        box.addView(text("Saved macros (tap to select)", 16f, true))
        listBox = LinearLayout(this)
        listBox.orientation = LinearLayout.VERTICAL
        box.addView(listBox)

        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL
        row.addView(button("Rename") { renameSelected() }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(button("Delete") { deleteSelected() }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        box.addView(row)

        box.addView(text("Playback settings", 16f, true))
        etLoops = field(box, "Repeat times", Prefs.loops(this).toString(), false)
        etDelay = field(box, "Wait multiplier (1 = same speed, 2 = twice as slow)", Prefs.delayMult(this).toString(), true)
        etScroll = field(box, "Scroll scale (more = scrolls further)", Prefs.scrollScale(this).toString(), true)
        etTimeout = field(box, "Wait for a button up to (seconds)", Prefs.timeoutSec(this).toString(), false)
        cbContinue = CheckBox(this)
        cbContinue.text = "Keep going if a step fails"
        cbContinue.isChecked = Prefs.continueOnFail(this)
        box.addView(cbContinue)

        return scroll
    }

    // ---------------------------------------------------------------- logic

    private fun serviceEnabled(): Boolean {
        val enabled = Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
            ?: return false
        val cn = ComponentName(this, RecPlayService::class.java)
        val full = cn.flattenToString()
        val short = cn.flattenToShortString()
        return enabled.split(':').any { it.equals(full, true) || it.equals(short, true) }
    }

    private fun refresh() {
        if (serviceEnabled()) {
            statusTv.text = "Service is ON"
            statusTv.setTextColor(Color.rgb(46, 125, 50))
        } else {
            statusTv.text = "Service is OFF - turn it on in accessibility settings"
            statusTv.setTextColor(Color.rgb(198, 40, 40))
        }

        listBox.removeAllViews()
        val names = MacroStore.list(this)
        var sel = Prefs.selected(this)
        if (sel == null || sel !in names) {
            sel = names.firstOrNull()
            Prefs.setSelected(this, sel)
        }
        if (names.isEmpty()) {
            listBox.addView(text("No macros yet. Tap REC on the floating panel."))
        }
        for (n in names) {
            val row = text((if (n == sel) "(selected)  " else "") + n, 15f, n == sel)
            row.setPadding(px(8), px(12), px(8), px(12))
            row.setOnClickListener {
                Prefs.setSelected(this, n)
                refresh()
            }
            listBox.addView(row)
        }
    }

    private fun saveSettings() {
        if (!::etLoops.isInitialized) return
        Prefs.save(
            this,
            etLoops.text.toString().toIntOrNull() ?: 1,
            etDelay.text.toString().toFloatOrNull() ?: 1f,
            etScroll.text.toString().toFloatOrNull() ?: 1f,
            etTimeout.text.toString().toIntOrNull() ?: 15,
            cbContinue.isChecked
        )
    }

    private fun renameSelected() {
        val sel = Prefs.selected(this) ?: return
        val input = EditText(this)
        input.setText(sel)
        AlertDialog.Builder(this)
            .setTitle("Rename macro")
            .setView(input)
            .setPositiveButton("OK") { _, _ ->
                val newName = MacroStore.cleanName(input.text.toString())
                if (MacroStore.rename(this, sel, newName)) {
                    Prefs.setSelected(this, newName)
                } else {
                    Toast.makeText(this, "Could not rename (name already used?)", Toast.LENGTH_SHORT).show()
                }
                refresh()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun deleteSelected() {
        val sel = Prefs.selected(this) ?: return
        AlertDialog.Builder(this)
            .setTitle("Delete \"$sel\"?")
            .setPositiveButton("Delete") { _, _ ->
                MacroStore.delete(this, sel)
                Prefs.setSelected(this, null)
                refresh()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }
}
