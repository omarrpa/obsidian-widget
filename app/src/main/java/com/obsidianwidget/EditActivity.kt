package com.obsidianwidget

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.Window
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.CheckBox
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

/**
 * Modo edición del widget: ventana sobre la pantalla de inicio con dos pestañas.
 * Tareas: marcar, editar texto, añadir, subir/bajar, indentar, borrar (con subtareas).
 * Markdown: el archivo completo editable.
 */
class EditActivity : Activity() {

    private lateinit var vm: VaultManager
    private lateinit var colors: VaultManager.ThemeColors
    private var noteUri: Uri? = null
    private var widgetId = -1
    private var original = ""
    private var lines = mutableListOf<String>()
    private var mdMode = false

    private lateinit var listBox: LinearLayout
    private lateinit var scroll: ScrollView
    private lateinit var mdEdit: EditText
    private lateinit var addRow: LinearLayout
    private lateinit var addInput: EditText
    private lateinit var tabTasks: TextView
    private lateinit var tabMd: TextView

    private val dp: Float get() = resources.displayMetrics.density
    private fun px(v: Int) = (v * dp).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requestWindowFeature(Window.FEATURE_NO_TITLE)
        widgetId = intent.getIntExtra(ObsidianWidgetProvider.EXTRA_WIDGET_ID, -1)
        vm = VaultManager(this, widgetId)
        colors = vm.getThemeColors()
        if (!vm.isVaultConfigured && vm.noteMode == VaultManager.NoteMode.DAILY) {
            Toast.makeText(this, R.string.vault_not_configured, Toast.LENGTH_SHORT).show()
            finish()
            return
        }
        noteUri = vm.ensureWidgetNote()
        val uri = noteUri
        if (uri == null) {
            Toast.makeText(this, "No se pudo abrir ni crear la nota", Toast.LENGTH_SHORT).show()
            finish()
            return
        }
        original = vm.readFileContent(uri) ?: ""
        lines = original.lines().toMutableList()
        setContentView(buildUi())
        val dm = resources.displayMetrics
        window.setLayout((dm.widthPixels * 0.96).toInt(), (dm.heightPixels * 0.86).toInt())
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        renderTasks()
        askTermuxPermissionOnce()
    }

    // ---------- UI ----------

    private fun roundBg(color: Int, radius: Int): GradientDrawable =
        GradientDrawable().apply { setColor(color); cornerRadius = px(radius).toFloat() }

    private fun label(text: String, size: Float, color: Int, bold: Boolean = false) = TextView(this).apply {
        this.text = text
        textSize = size
        setTextColor(color)
        if (bold) typeface = Typeface.DEFAULT_BOLD
    }

    private fun pill(text: String, filled: Boolean, onClick: () -> Unit) = label(text, 14f, if (filled) colors.buttonText else colors.text, true).apply {
        gravity = Gravity.CENTER
        setPadding(px(14), px(8), px(14), px(8))
        background = if (filled) roundBg(colors.accent, 18) else roundBg(0x22888888, 18)
        setOnClickListener { onClick() }
    }

    private fun buildUi(): View {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(px(16), px(14), px(16), px(12))
            background = roundBg(colors.bg, 22)
        }

        val header = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        header.addView(label(vm.getWidgetTitle(), 18f, colors.text, true), LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        header.addView(pill("Obsidian", false) { openInObsidian() })
        root.addView(header)

        val tabs = LinearLayout(this).apply { setPadding(0, px(10), 0, px(6)) }
        tabTasks = pill("Tareas", true) { switchMode(false) }
        tabMd = pill("Markdown", false) { switchMode(true) }
        tabs.addView(tabTasks)
        tabs.addView(View(this), LinearLayout.LayoutParams(px(8), 1))
        tabs.addView(tabMd)
        root.addView(tabs)

        val content = FrameLayout(this)
        scroll = ScrollView(this)
        listBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        scroll.addView(listBox)
        content.addView(scroll, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        mdEdit = EditText(this).apply {
            visibility = View.GONE
            gravity = Gravity.TOP or Gravity.START
            typeface = Typeface.MONOSPACE
            textSize = 13f
            setTextColor(colors.text)
            setHorizontallyScrolling(false)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            background = roundBg(0x14888888, 10)
            setPadding(px(10), px(10), px(10), px(10))
        }
        content.addView(mdEdit, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        root.addView(content, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))

        addRow = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(0, px(8), 0, 0) }
        addInput = EditText(this).apply {
            hint = "Nueva tarea  #fit  📅 2026-12-05"
            setHintTextColor(colors.textSecondary)
            setTextColor(colors.text)
            textSize = 15f
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            imeOptions = EditorInfo.IME_ACTION_DONE
            setOnEditorActionListener { _, action, _ ->
                if (action == EditorInfo.IME_ACTION_DONE) { addTask(); true } else false
            }
        }
        addRow.addView(addInput, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        addRow.addView(pill("+", true) { addTask() })
        root.addView(addRow)

        val bottom = LinearLayout(this).apply { gravity = Gravity.END or Gravity.CENTER_VERTICAL; setPadding(0, px(10), 0, 0) }
        bottom.addView(pill("Cancelar", false) { cancel() })
        bottom.addView(View(this), LinearLayout.LayoutParams(px(8), 1))
        bottom.addView(pill("Guardar", true) { save() })
        root.addView(bottom)
        return root
    }

    private fun renderTasks() {
        listBox.removeAllViews()
        val fm = MdOps.frontmatterEnd(lines)
        var nTasks = 0
        for (i in lines.indices) {
            if (i <= fm) continue
            val line = lines[i]
            val h = MdOps.HEADING.matchEntire(line)
            if (h != null && h.groupValues[1].length >= 2) {
                listBox.addView(label(h.groupValues[2].uppercase(), 11f, colors.textSecondary, true).apply {
                    setPadding(px(2), px(12), 0, px(2))
                })
            } else if (MdOps.isTask(line)) {
                listBox.addView(taskRow(i))
                nTasks++
            }
        }
        if (nTasks == 0) {
            listBox.addView(label("Sin tareas: escribe una abajo.", 14f, colors.textSecondary).apply { setPadding(px(4), px(16), 0, 0) })
        }
    }

    private fun taskRow(i: Int): View {
        val line = lines[i]
        val level = (MdOps.indentOf(line) + 3) / 4
        val row = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(px(4 + 22 * minOf(level, 4)), px(2), 0, px(2))
        }
        val text = EditText(this).apply {
            setText(MdOps.taskText(line))
            textSize = 15f
            background = null
            setTextColor(if (MdOps.isChecked(line)) colors.textSecondary else colors.text)
            paintFlags = if (MdOps.isChecked(line)) paintFlags or Paint.STRIKE_THRU_TEXT_FLAG else paintFlags and Paint.STRIKE_THRU_TEXT_FLAG.inv()
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            maxLines = 4
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun afterTextChanged(s: Editable?) {
                    lines[i] = MdOps.setTask(lines[i], text = s.toString().replace("\n", " "))
                }
            })
        }
        val box = CheckBox(this).apply {
            isChecked = MdOps.isChecked(line)
            setOnCheckedChangeListener { _, checked ->
                lines[i] = MdOps.setTask(lines[i], checked = checked)
                text.setTextColor(if (checked) colors.textSecondary else colors.text)
                text.paintFlags = if (checked) text.paintFlags or Paint.STRIKE_THRU_TEXT_FLAG else text.paintFlags and Paint.STRIKE_THRU_TEXT_FLAG.inv()
            }
        }
        val more = label("⋮", 22f, colors.textSecondary, true).apply {
            setPadding(px(10), 0, px(6), 0)
            setOnClickListener { v -> rowMenu(v, i) }
        }
        row.addView(box)
        row.addView(text, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        row.addView(more)
        return row
    }

    private fun rowMenu(anchor: View, i: Int) {
        val menu = PopupMenu(this, anchor)
        val items = listOf("Subir", "Bajar", "Indentar (subtarea)", "Desindentar", "Eliminar")
        items.forEachIndexed { k, t -> menu.menu.add(0, k, k, t) }
        menu.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                0 -> if (MdOps.moveBlock(lines, i, -1) < 0) toast("Ya es la primera")
                1 -> if (MdOps.moveBlock(lines, i, 1) < 0) toast("Ya es la última")
                2 -> if (!MdOps.shiftBlock(lines, i, 1)) toast("Necesita una tarea encima")
                3 -> MdOps.shiftBlock(lines, i, -1)
                4 -> MdOps.deleteBlock(lines, i)
            }
            renderTasks()
            true
        }
        menu.show()
    }

    private fun addTask() {
        val t = addInput.text.toString()
        if (t.isBlank()) return
        MdOps.insertTasks(lines, t.lines(), vm.periodHeading(), vm.addToTop)
        addInput.setText("")
        renderTasks()
        if (!vm.addToTop) scroll.post { scroll.fullScroll(View.FOCUS_DOWN); addInput.requestFocus() }
    }

    private fun switchMode(md: Boolean) {
        if (md == mdMode) return
        if (md) {
            mdEdit.setText(lines.joinToString("\n"))
            scroll.visibility = View.GONE
            addRow.visibility = View.GONE
            mdEdit.visibility = View.VISIBLE
        } else {
            lines = mdEdit.text.toString().lines().toMutableList()
            mdEdit.visibility = View.GONE
            scroll.visibility = View.VISIBLE
            addRow.visibility = View.VISIBLE
            renderTasks()
        }
        mdMode = md
        tabTasks.background = if (md) roundBg(0x22888888, 18) else roundBg(colors.accent, 18)
        tabTasks.setTextColor(if (md) colors.text else colors.buttonText)
        tabMd.background = if (md) roundBg(colors.accent, 18) else roundBg(0x22888888, 18)
        tabMd.setTextColor(if (md) colors.buttonText else colors.text)
    }

    // ---------- Guardado ----------

    private fun current(): String = if (mdMode) mdEdit.text.toString() else lines.joinToString("\n")

    private fun save(after: () -> Unit = { finish() }) {
        val uri = noteUri ?: return
        val content = current()
        val disk = vm.readFileContent(uri) ?: ""
        if (disk != original && disk != content) {
            AlertDialog.Builder(this)
                .setTitle("La nota cambió")
                .setMessage("Se modificó fuera del widget (sincronización u Obsidian) mientras editabas.")
                .setPositiveButton("Sobrescribir") { _, _ -> write(uri, content, after) }
                .setNeutralButton("Recargar") { _, _ ->
                    original = disk
                    lines = disk.lines().toMutableList()
                    if (mdMode) mdEdit.setText(disk) else renderTasks()
                }
                .setNegativeButton("Cancelar", null)
                .show()
            return
        }
        write(uri, content, after)
    }

    private fun write(uri: Uri, content: String, after: () -> Unit) {
        if (content == original) { after(); return }
        if (vm.writeFileContent(uri, content)) {
            original = content
            ObsidianWidgetProvider.updateAllWidgets(this)
            triggerSync()
            after()
        } else {
            toast(getString(R.string.error_saving))
        }
    }

    private fun cancel() {
        if (current() == original) { finish(); return }
        AlertDialog.Builder(this)
            .setTitle("¿Descartar cambios?")
            .setPositiveButton("Descartar") { _, _ -> finish() }
            .setNeutralButton("Guardar") { _, _ -> save() }
            .setNegativeButton("Seguir editando", null)
            .show()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() = cancel()

    private fun openInObsidian() {
        save {
            sendBroadcast(Intent(this, ObsidianWidgetProvider::class.java).apply {
                action = ObsidianWidgetProvider.ACTION_OPEN
                putExtra(ObsidianWidgetProvider.EXTRA_WIDGET_ID, widgetId)
            })
            finish()
        }
    }

    // ---------- Sync con Termux (vault-sync) ----------

    private val termuxPerm = "com.termux.permission.RUN_COMMAND"

    private fun termuxInstalled(): Boolean = try {
        packageManager.getPackageInfo("com.termux", 0); true
    } catch (_: Exception) { false }

    private fun askTermuxPermissionOnce() {
        val prefs = getSharedPreferences("edit_prefs", MODE_PRIVATE)
        if (prefs.getBoolean("asked_termux", false) || !termuxInstalled()) return
        if (checkSelfPermission(termuxPerm) != PackageManager.PERMISSION_GRANTED) requestPermissions(arrayOf(termuxPerm), 7)
        prefs.edit().putBoolean("asked_termux", true).apply()
    }

    private fun triggerSync() {
        if (checkSelfPermission(termuxPerm) != PackageManager.PERMISSION_GRANTED) return
        try {
            startService(Intent().apply {
                setClassName("com.termux", "com.termux.app.RunCommandService")
                action = "com.termux.RUN_COMMAND"
                putExtra("com.termux.RUN_COMMAND_PATH", "/data/data/com.termux/files/home/bin/vault-sync")
                putExtra("com.termux.RUN_COMMAND_BACKGROUND", true)
            })
        } catch (_: Exception) {
        }
    }

    private fun toast(t: String) = Toast.makeText(this, t, Toast.LENGTH_SHORT).show()
}
