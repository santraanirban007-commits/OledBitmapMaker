package com.oledbitmap.maker

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.CheckBox
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.google.android.material.button.MaterialButton
import java.io.File

class FontEntry(val name: String, val typeface: Typeface)

class MainActivity : AppCompatActivity() {

    private val s = RenderSettings()
    private val fonts = ArrayList<FontEntry>()
    private var fontName = "System default"
    private var colorMode = 0
    private var showGrid = true
    private var formatIdx = 0
    private var varName = "myBitmap"
    private var includeSketch = false

    private var building = true
    private var overlay: ByteArray? = null
    private var current: MonoBitmap? = null
    private var lastBytes: ByteArray? = null

    private lateinit var preview: OledPreviewView
    private lateinit var infoText: TextView
    private lateinit var outText: TextView
    private lateinit var textInput: EditText
    private lateinit var fontSpinner: Spinner
    private lateinit var fontAdapter: ArrayAdapter<String>

    private val prefs by lazy { getSharedPreferences("oled_bitmap_maker", MODE_PRIVATE) }

    private val format: Exporter.Format
        get() = Exporter.Format.values()[formatIdx]

    // ------------------------------------------------------ activity results

    private val pickFont = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) importFont(uri)
    }
    private val pickImage = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) loadImage(uri)
    }
    private val saveText = registerForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        if (uri != null) writeUri(uri, outText.text.toString().toByteArray(Charsets.UTF_8))
    }
    private val saveBin = registerForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        val b = lastBytes
        if (uri != null && b != null) writeUri(uri, b)
    }
    private val savePng = registerForActivityResult(ActivityResultContracts.CreateDocument("image/png")) { uri ->
        val bmp = preview.snapshot(4)
        if (uri != null && bmp != null) {
            try {
                contentResolver.openOutputStream(uri)?.use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
                toast("Saved")
            } catch (e: Exception) {
                toast("Save failed: ${e.message}")
            }
        }
    }

    // ------------------------------------------------------------- lifecycle

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        loadFonts()
        loadPrefs()
        buildUi()
        building = false
        refresh()
    }

    override fun onPause() {
        super.onPause()
        savePrefs()
    }

    // ------------------------------------------------------------------ fonts

    private fun loadFonts() {
        fonts.clear()
        fonts.add(FontEntry("System default", Typeface.DEFAULT))
        val sys = listOf(
            "sans-serif-light", "sans-serif-thin", "sans-serif-medium", "sans-serif-black",
            "sans-serif-condensed", "serif", "monospace", "serif-monospace", "cursive", "casual"
        )
        for (f in sys) fonts.add(FontEntry("System: $f", Typeface.create(f, Typeface.NORMAL)))
        try {
            assets.list("fonts")?.sorted()?.forEach { n ->
                if (n.endsWith(".ttf", true) || n.endsWith(".otf", true)) {
                    try {
                        fonts.add(FontEntry(n.substringBeforeLast('.'), Typeface.createFromAsset(assets, "fonts/$n")))
                    } catch (e: Exception) {
                    }
                }
            }
        } catch (e: Exception) {
        }
        File(filesDir, "fonts").listFiles()?.sortedBy { it.name }?.forEach { f ->
            try {
                fonts.add(FontEntry("★ " + f.nameWithoutExtension, Typeface.createFromFile(f)))
            } catch (e: Exception) {
            }
        }
    }

    private fun importFont(uri: Uri) {
        try {
            val dir = File(filesDir, "fonts").apply { mkdirs() }
            var name = queryName(uri) ?: "font_${System.currentTimeMillis()}.ttf"
            name = name.replace(Regex("[^A-Za-z0-9._-]"), "_")
            val f = File(dir, name)
            contentResolver.openInputStream(uri)?.use { i -> f.outputStream().use { o -> i.copyTo(o) } }
            val entry = FontEntry("★ " + f.nameWithoutExtension, Typeface.createFromFile(f))
            fonts.add(entry)
            fontAdapter.add(entry.name)
            fontSpinner.setSelection(fonts.size - 1)
            toast("Font added: ${entry.name}")
        } catch (e: Exception) {
            toast("Font load failed: ${e.message}")
        }
    }

    private fun queryName(uri: Uri): String? =
        contentResolver.query(uri, null, null, null, null)?.use { c ->
            val i = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (i >= 0 && c.moveToFirst()) c.getString(i) else null
        }

    // ------------------------------------------------------------------ image

    private fun loadImage(uri: Uri) {
        try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            var sample = 1
            while (bounds.outWidth / sample > 1024 || bounds.outHeight / sample > 1024) sample *= 2
            val opts = BitmapFactory.Options().apply { inSampleSize = sample }
            val bmp = contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
            if (bmp == null) {
                toast("Could not read image")
            } else {
                s.image = bmp
                refresh()
            }
        } catch (e: Exception) {
            toast("Image load failed: ${e.message}")
        }
    }

    // ------------------------------------------------------------ preferences

    private fun loadPrefs() {
        val p = prefs
        s.text = p.getString("text", SAMPLES[0].second) ?: ""
        s.width = p.getInt("w", 128)
        s.height = p.getInt("h", 64)
        s.textSize = p.getFloat("size", 16f)
        s.bold = p.getBoolean("bold", false)
        s.italic = p.getBoolean("italic", false)
        s.align = p.getInt("align", 1)
        s.vAlign = p.getInt("valign", 1)
        s.lineSpacing = p.getFloat("linesp", 1.0f)
        s.letterSpacing = p.getFloat("lettersp", 0f)
        s.threshold = p.getInt("thr", 128)
        s.invert = p.getBoolean("invert", false)
        s.antiAlias = p.getBoolean("aa", true)
        s.autoFit = p.getBoolean("autofit", false)
        s.offsetX = p.getInt("offx", 0)
        s.offsetY = p.getInt("offy", 0)
        s.flipH = p.getBoolean("fliph", false)
        s.flipV = p.getBoolean("flipv", false)
        s.rotation = p.getInt("rot", 0)
        s.dither = p.getBoolean("dither", false)
        s.border = p.getBoolean("border", false)
        fontName = p.getString("font", fontName) ?: fontName
        s.base = fonts.firstOrNull { it.name == fontName }?.typeface ?: Typeface.DEFAULT
        colorMode = p.getInt("color", 0)
        showGrid = p.getBoolean("grid", true)
        formatIdx = p.getInt("format", 0).coerceIn(0, Exporter.Format.values().size - 1)
        varName = p.getString("var", "myBitmap") ?: "myBitmap"
        includeSketch = p.getBoolean("sketch", false)
    }

    private fun savePrefs() {
        prefs.edit()
            .putString("text", s.text)
            .putInt("w", s.width).putInt("h", s.height)
            .putFloat("size", s.textSize)
            .putBoolean("bold", s.bold).putBoolean("italic", s.italic)
            .putInt("align", s.align).putInt("valign", s.vAlign)
            .putFloat("linesp", s.lineSpacing).putFloat("lettersp", s.letterSpacing)
            .putInt("thr", s.threshold)
            .putBoolean("invert", s.invert).putBoolean("aa", s.antiAlias)
            .putBoolean("autofit", s.autoFit)
            .putInt("offx", s.offsetX).putInt("offy", s.offsetY)
            .putBoolean("fliph", s.flipH).putBoolean("flipv", s.flipV)
            .putInt("rot", s.rotation)
            .putBoolean("dither", s.dither).putBoolean("border", s.border)
            .putString("font", fontName)
            .putInt("color", colorMode).putBoolean("grid", showGrid)
            .putInt("format", formatIdx).putString("var", varName)
            .putBoolean("sketch", includeSketch)
            .apply()
    }

    // ------------------------------------------------------------------- core

    private fun refresh() {
        if (building) return
        var ov = overlay
        if (ov == null || ov.size != s.width * s.height) {
            ov = ByteArray(s.width * s.height)
            overlay = ov
        }
        val m = Renderer.render(s, ov)
        current = m
        preview.mono = m
        val size = Exporter.bytes(m, format).size
        infoText.text = "${m.w} × ${m.h} px  •  $size bytes"
    }

    private fun generate() {
        val m = current ?: return
        lastBytes = Exporter.bytes(m, format)
        outText.text = Exporter.code(m, format, Exporter.sanitize(varName), includeSketch)
    }

    private fun copyCode() {
        generate()
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("bitmap", outText.text))
        toast("Copied")
    }

    private fun shareCode() {
        generate()
        val i = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, outText.text.toString())
        }
        startActivity(Intent.createChooser(i, "Share code"))
    }

    private fun writeUri(uri: Uri, data: ByteArray) {
        try {
            contentResolver.openOutputStream(uri)?.use { it.write(data) }
            toast("Saved")
        } catch (e: Exception) {
            toast("Save failed: ${e.message}")
        }
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()

    // --------------------------------------------------------------------- UI

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun buildUi() {
        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val b = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime())
            v.setPadding(b.left, b.top, b.right, b.bottom)
            insets
        }

        // --- live preview (stays on top while the controls scroll)
        preview = OledPreviewView(this)
        preview.colorMode = colorMode
        preview.showGrid = showGrid
        preview.onPen = { x, y, on ->
            val m = current
            val ov = overlay
            if (m != null && ov != null && x in 0 until m.w && y in 0 until m.h && ov.size == m.w * m.h) {
                ov[y * m.w + x] = if (on) 1 else 2
                preview.poke(x, y, on)
            }
        }
        val pvLp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        pvLp.setMargins(dp(8), dp(8), dp(8), 0)
        root.addView(preview, pvLp)

        infoText = TextView(this)
        infoText.gravity = Gravity.CENTER
        infoText.textSize = 12f
        root.addView(infoText)

        val scroll = ScrollView(this)
        val content = LinearLayout(this)
        content.orientation = LinearLayout.VERTICAL
        content.setPadding(dp(12), 0, dp(12), dp(24))
        scroll.addView(content)
        root.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        // ---------------------------------------------------------- TEXT
        content.addView(head("1 · Text (any language)"))
        textInput = EditText(this)
        textInput.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
        textInput.minLines = 3
        textInput.gravity = Gravity.TOP or Gravity.START
        textInput.hint = "বাংলা / हिंदी / English / العربية / 日本語 ..."
        textInput.setText(s.text)
        textInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(t: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(t: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(e: Editable?) {
                s.text = e?.toString() ?: ""
                refresh()
            }
        })
        content.addView(textInput)

        val sampleNames = listOf("— Insert sample text —") + SAMPLES.map { it.first }
        lateinit var sampleSpinner: Spinner
        sampleSpinner = spin(sampleNames, 0) { pos ->
            if (pos > 0) {
                textInput.setText(SAMPLES[pos - 1].second)
                sampleSpinner.setSelection(0)
            }
        }
        content.addView(sampleSpinner)

        // ------------------------------------------------------- DISPLAY
        content.addView(head("2 · Display size"))
        val wEt = numberField("Width", s.width)
        val hEt = numberField("Height", s.height)
        val presetIdx = PRESETS.indexOfFirst { it.w == s.width && it.h == s.height }
            .let { if (it < 0) PRESETS.size - 1 else it }
        lateinit var presetSpinner: Spinner
        presetSpinner = spin(PRESETS.map { it.label }, presetIdx) { pos ->
            val p = PRESETS[pos]
            if (p.w > 0) {
                s.width = p.w
                s.height = p.h
                wEt.setText(p.w.toString())
                hEt.setText(p.h.toString())
                refresh()
            }
        }
        content.addView(presetSpinner)
        content.addView(row(wEt, hEt, btn("Apply") {
            val w = wEt.text.toString().toIntOrNull() ?: 0
            val h = hEt.text.toString().toIntOrNull() ?: 0
            if (w in 8..512 && h in 8..512) {
                s.width = w
                s.height = h
                presetSpinner.setSelection(PRESETS.size - 1)
                refresh()
            } else {
                toast("Use 8 – 512")
            }
        }))

        // ----------------------------------------------------------- FONT
        content.addView(head("3 · Font"))
        fontAdapter = ArrayAdapter(this, android.R.layout.simple_spinner_item, ArrayList(fonts.map { it.name }))
        fontAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        fontSpinner = Spinner(this)
        fontSpinner.adapter = fontAdapter
        fontSpinner.setSelection(fonts.indexOfFirst { it.name == fontName }.coerceAtLeast(0))
        fontSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                if (position in fonts.indices) {
                    fontName = fonts[position].name
                    s.base = fonts[position].typeface
                    refresh()
                }
            }

            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }
        content.addView(fontSpinner)
        content.addView(row(
            btn("Import font (.ttf/.otf)") { pickFont.launch(arrayOf("*/*")) },
            btn("Clear text") { textInput.setText("") }
        ))
        content.addView(slider("Size", 4, 80, s.textSize.toInt(), { "$it px" }) {
            s.textSize = it.toFloat(); refresh()
        })
        content.addView(check("Auto-fit text to screen", s.autoFit) { s.autoFit = it; refresh() })
        content.addView(row(
            check("Bold", s.bold) { s.bold = it; refresh() },
            check("Italic", s.italic) { s.italic = it; refresh() }
        ))
        content.addView(slider("Letter spacing", -10, 50, (s.letterSpacing * 100).toInt(), { "${it / 100f} em" }) {
            s.letterSpacing = it / 100f; refresh()
        })
        content.addView(slider("Line spacing", 60, 200, (s.lineSpacing * 100).toInt(), { "×${it / 100f}" }) {
            s.lineSpacing = it / 100f; refresh()
        })

        // --------------------------------------------------------- LAYOUT
        content.addView(head("4 · Position"))
        content.addView(row(
            spin(listOf("Align: Left", "Align: Center", "Align: Right"), s.align) { s.align = it; refresh() },
            spin(listOf("Top", "Middle", "Bottom"), s.vAlign) { s.vAlign = it; refresh() }
        ))
        content.addView(slider("Offset X", -128, 128, s.offsetX, { "$it px" }) { s.offsetX = it; refresh() })
        content.addView(slider("Offset Y", -128, 128, s.offsetY, { "$it px" }) { s.offsetY = it; refresh() })

        // ---------------------------------------------------------- IMAGE
        content.addView(head("5 · Image / logo (optional)"))
        content.addView(row(
            btn("Pick image") { pickImage.launch(arrayOf("image/*")) },
            btn("Remove image") { s.image = null; refresh() }
        ))
        content.addView(check("Dither (best for photos)", s.dither) { s.dither = it; refresh() })

        // ----------------------------------------------------------- LOOK
        content.addView(head("6 · Look & transform"))
        content.addView(slider("Threshold (lower = bolder)", 1, 254, s.threshold, { "$it" }) {
            s.threshold = it; refresh()
        })
        content.addView(row(
            check("Anti-alias", s.antiAlias) { s.antiAlias = it; refresh() },
            check("Invert", s.invert) { s.invert = it; refresh() }
        ))
        content.addView(row(
            check("Border", s.border) { s.border = it; refresh() },
            spin(listOf("Rotate 0°", "Rotate 90°", "Rotate 180°", "Rotate 270°"), s.rotation / 90) {
                s.rotation = it * 90; refresh()
            }
        ))
        content.addView(row(
            check("Flip horizontal", s.flipH) { s.flipH = it; refresh() },
            check("Flip vertical", s.flipV) { s.flipV = it; refresh() }
        ))

        // -------------------------------------------------- PREVIEW STYLE
        content.addView(head("7 · Preview & pixel editor"))
        content.addView(row(
            spin(listOf("White OLED", "Blue OLED", "Yellow OLED", "Green OLED", "Yellow + Blue (0.96\")"), colorMode) {
                colorMode = it; preview.colorMode = it
            },
            check("Pixel grid", showGrid) { showGrid = it; preview.showGrid = it }
        ))
        content.addView(row(
            spin(listOf("Pen: off", "Pen: draw pixels", "Pen: erase pixels"), 0) { preview.penMode = it },
            btn("Clear manual edits") { overlay = null; refresh() }
        ))

        // --------------------------------------------------------- EXPORT
        content.addView(head("8 · Export code"))
        content.addView(spin(Exporter.Format.values().map { it.label }, formatIdx) {
            formatIdx = it
            refresh()
        })
        val nameEt = EditText(this)
        nameEt.hint = "Variable name"
        nameEt.setText(varName)
        nameEt.inputType = InputType.TYPE_CLASS_TEXT
        nameEt.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(t: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(t: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(e: Editable?) {
                varName = e?.toString() ?: ""
            }
        })
        content.addView(nameEt)
        content.addView(check("Include full example sketch", includeSketch) { includeSketch = it })
        content.addView(btn("Generate code") { generate() })
        content.addView(row(btn("Copy") { copyCode() }, btn("Share") { shareCode() }))
        content.addView(row(
            btn("Save code file") {
                generate()
                saveText.launch(Exporter.sanitize(varName) + "." + format.ext)
            },
            btn("Save .bin") {
                generate()
                saveBin.launch(Exporter.sanitize(varName) + ".bin")
            }
        ))
        content.addView(btn("Save PNG preview") { savePng.launch(Exporter.sanitize(varName) + ".png") })

        outText = TextView(this)
        outText.typeface = Typeface.MONOSPACE
        outText.textSize = 11f
        outText.setTextIsSelectable(true)
        outText.setPadding(dp(4), dp(8), dp(4), dp(8))
        val hs = HorizontalScrollView(this)
        hs.addView(outText)
        content.addView(hs)

        setContentView(root)
    }

    // ---------------------------------------------------------- UI helpers

    private fun head(t: String): TextView {
        val tv = TextView(this)
        tv.text = t
        tv.textSize = 16f
        tv.setTypeface(null, Typeface.BOLD)
        tv.setTextColor(0xFF4A90E2.toInt())
        tv.setPadding(0, dp(18), 0, dp(4))
        return tv
    }

    private fun btn(t: String, on: () -> Unit): MaterialButton {
        val b = MaterialButton(this)
        b.text = t
        b.setOnClickListener { on() }
        return b
    }

    private fun check(t: String, init: Boolean, on: (Boolean) -> Unit): CheckBox {
        val c = CheckBox(this)
        c.text = t
        c.isChecked = init
        c.setOnCheckedChangeListener { _, v -> on(v) }
        return c
    }

    private fun numberField(hintText: String, init: Int): EditText {
        val e = EditText(this)
        e.inputType = InputType.TYPE_CLASS_NUMBER
        e.hint = hintText
        e.setText(init.toString())
        return e
    }

    private fun spin(items: List<String>, sel: Int, on: (Int) -> Unit): Spinner {
        val sp = Spinner(this)
        val ad = ArrayAdapter(this, android.R.layout.simple_spinner_item, items)
        ad.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        sp.adapter = ad
        sp.setSelection(sel)
        sp.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                on(position)
            }

            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }
        return sp
    }

    private fun slider(title: String, min: Int, max: Int, init: Int, fmt: (Int) -> String, on: (Int) -> Unit): View {
        val box = LinearLayout(this)
        box.orientation = LinearLayout.VERTICAL
        box.setPadding(0, dp(4), 0, dp(4))
        val tv = TextView(this)
        tv.text = "$title: ${fmt(init)}"
        val sb = SeekBar(this)
        sb.max = max - min
        sb.progress = (init - min).coerceIn(0, max - min)
        sb.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                val v = progress + min
                tv.text = "$title: ${fmt(v)}"
                if (fromUser) on(v)
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {}
        })
        box.addView(tv)
        box.addView(sb)
        return box
    }

    private fun row(vararg views: View): LinearLayout {
        val r = LinearLayout(this)
        r.orientation = LinearLayout.HORIZONTAL
        r.gravity = Gravity.CENTER_VERTICAL
        for (v in views) {
            val lp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            lp.setMargins(dp(2), 0, dp(2), 0)
            r.addView(v, lp)
        }
        return r
    }

    // ------------------------------------------------------------------ data

    class Preset(val label: String, val w: Int, val h: Int)

    companion object {
        val PRESETS = listOf(
            Preset("128 × 64   (0.96\" SSD1306)", 128, 64),
            Preset("128 × 32   (0.91\" SSD1306)", 128, 32),
            Preset("64 × 48    (0.66\" SSD1306)", 64, 48),
            Preset("72 × 40    (0.42\" SSD1306)", 72, 40),
            Preset("96 × 16", 96, 16),
            Preset("128 × 128  (1.5\" SH1107 / SSD1327)", 128, 128),
            Preset("256 × 64   (3.12\" SSD1322)", 256, 64),
            Preset("Custom size…", 0, 0)
        )

        val SAMPLES = listOf(
            "বাংলা (Bangla)" to "বাংলা ভাষা\nস্বাগতম! তাপমাত্রা ২৫°C",
            "हिन्दी (Hindi)" to "नमस्ते दुनिया\nहिन्दी भाषा",
            "English" to "Hello World\nOLED 128x64",
            "தமிழ் (Tamil)" to "வணக்கம் உலகம்",
            "తెలుగు (Telugu)" to "హలో ప్రపంచం",
            "മലയാളം (Malayalam)" to "ഹലോ വേൾഡ്",
            "ಕನ್ನಡ (Kannada)" to "ಹಲೋ ವರ್ಲ್ಡ್",
            "ગુજરાતી (Gujarati)" to "નમસ્તે દુનિયા",
            "ਪੰਜਾਬੀ (Punjabi)" to "ਸਤ ਸ੍ਰੀ ਅਕਾਲ",
            "ଓଡ଼ିଆ (Odia)" to "ନମସ୍କାର ଦୁନିଆ",
            "नेपाली (Nepali)" to "नमस्ते संसार",
            "اردو (Urdu)" to "ہیلو دنیا",
            "العربية (Arabic)" to "مرحبا بالعالم",
            "日本語 (Japanese)" to "こんにちは世界",
            "中文 (Chinese)" to "你好，世界",
            "한국어 (Korean)" to "안녕하세요 세계",
            "ไทย (Thai)" to "สวัสดีชาวโลก",
            "Русский (Russian)" to "Привет, мир!",
            "Ελληνικά (Greek)" to "Γειά σου Κόσμε"
        )
    }
}
