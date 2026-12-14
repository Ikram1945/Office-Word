package com.ikram.office

import android.content.Intent
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.text.Editable
import android.text.Spannable
import android.text.SpannableStringBuilder
import android.text.style.AbsoluteSizeSpan
import android.text.style.StyleSpan
import android.text.style.UnderlineSpan
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.ScrollView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class EditorActivity : AppCompatActivity() {

    private lateinit var page: LinearLayout
    private lateinit var titleView: TextView
    private var docx: Docx? = null
    private var focused: EditText? = null
    private val paragraphViews = mutableListOf<Pair<Block.Paragraph, EditText>>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_editor)
        page = findViewById(R.id.page)
        titleView = findViewById(R.id.txtTitle)

        val name = intent.getStringExtra(EXTRA_NAME) ?: "Dokumen"
        titleView.text = name

        findViewById<Button>(R.id.btnSave).setOnClickListener { saveAs() }
        findViewById<Button>(R.id.btnBold).setOnClickListener { toggleStyle(Typeface.BOLD) }
        findViewById<Button>(R.id.btnItalic).setOnClickListener { toggleStyle(Typeface.ITALIC) }
        findViewById<Button>(R.id.btnUnderline).setOnClickListener { toggleUnderline() }
        findViewById<Button>(R.id.btnSmaller).setOnClickListener { changeSize(-1f) }
        findViewById<Button>(R.id.btnBigger).setOnClickListener { changeSize(1f) }
        findViewById<Button>(R.id.btnAlign).setOnClickListener { cycleAlign() }
        findViewById<Button>(R.id.btnAddParagraph).setOnClickListener { addParagraph() }
        findViewById<Button>(R.id.btnHeading).setOnClickListener { cycleHeading() }
        findViewById<Button>(R.id.btnToc).setOnClickListener { showToc() }
        findViewById<Button>(R.id.btnBullet).setOnClickListener { togglePrefix("\u2022 ") }
        findViewById<Button>(R.id.btnNumber).setOnClickListener { togglePrefix("1. ") }
        findViewById<Button>(R.id.btnImage).setOnClickListener { pickImage() }
        findViewById<Button>(R.id.btnPageBreak).setOnClickListener { insertPageBreak() }
        findViewById<Button>(R.id.btnPdf).setOnClickListener { exportPdf() }

        val uriText = intent.getStringExtra(EXTRA_URI)
        lifecycleScope.launch {
            try {
                val doc = withContext(Dispatchers.IO) {
                    if (uriText == null) {
                        Docx.createBlank()
                    } else {
                        contentResolver.openInputStream(Uri.parse(uriText))?.use { Docx.open(it) }
                            ?: throw IllegalStateException("File tidak bisa dibuka")
                    }
                }
                docx = doc
                showDocument(doc)
            } catch (e: Exception) {
                Toast.makeText(this@EditorActivity, "Gagal membuka: ${e.message}", Toast.LENGTH_LONG).show()
                finish()
            }
        }
    }

    private fun showDocument(doc: Docx) {
        page.removeAllViews()
        paragraphViews.clear()
        if (doc.headerText.isNotEmpty()) page.addView(headerFooterView(doc.headerText))
        for (block in doc.blocks) {
            when (block) {
                is Block.Paragraph -> page.addView(paragraphView(block))
                is Block.Image -> page.addView(imageView(block))
                is Block.PageBreak -> page.addView(pageBreakView())
            }
        }
        if (doc.footerText.isNotEmpty()) page.addView(headerFooterView(doc.footerText))
    }

    private fun headerFooterView(text: String): TextView {
        val view = TextView(this)
        view.text = text
        view.setTextColor(Color.GRAY)
        view.textSize = 11f
        view.gravity = Gravity.CENTER
        view.setPadding(0, 12, 0, 12)
        return view
    }

    private fun pageBreakView(): TextView {
        val view = TextView(this)
        view.text = "- - -  Page Break  - - -"
        view.setTextColor(Color.GRAY)
        view.textSize = 11f
        view.gravity = Gravity.CENTER
        view.setPadding(0, 16, 0, 16)
        return view
    }

    private fun paragraphView(p: Block.Paragraph): EditText {
        val edit = EditText(this)
        edit.background = null
        edit.setTextColor(Color.BLACK)
        edit.setPadding(0, 4, 0, 4)
        edit.gravity = when (p.align) {
            "center" -> Gravity.CENTER
            "right" -> Gravity.END
            else -> Gravity.START
        }
        val isHeading = p.style?.contains("Heading", ignoreCase = true) == true ||
            p.style?.contains("Title", ignoreCase = true) == true
        val baseSize = p.runs.maxOfOrNull { it.sizePt } ?: if (isHeading) 25f else 12f
        edit.textSize = (baseSize * 0.8f).coerceIn(10f, 28f)

        val sb = SpannableStringBuilder()
        for (run in p.runs) {
            val start = sb.length
            sb.append(run.text)
            val end = sb.length
            if (end > start) {
                if (run.bold && run.italic) {
                    sb.setSpan(StyleSpan(Typeface.BOLD_ITALIC), start, end, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                } else if (run.bold) {
                    sb.setSpan(StyleSpan(Typeface.BOLD), start, end, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                } else if (run.italic) {
                    sb.setSpan(StyleSpan(Typeface.ITALIC), start, end, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
                if (run.underline) {
                    sb.setSpan(UnderlineSpan(), start, end, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
                sb.setSpan(
                    AbsoluteSizeSpan((run.sizePt * 0.8f).toInt().coerceAtLeast(8), true),
                    start, end, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE
                )
            }
        }
        if (isHeading && p.runs.none { it.bold }) {
            edit.setTypeface(edit.typeface, Typeface.BOLD)
        }
        edit.setText(sb, TextView.BufferType.SPANNABLE)
        edit.setOnFocusChangeListener { _, hasFocus -> if (hasFocus) focused = edit }
        paragraphViews.add(p to edit)
        return edit
    }

    private fun imageView(img: Block.Image): ImageView {
        val view = ImageView(this)
        val bitmap = BitmapFactory.decodeByteArray(img.bytes, 0, img.bytes.size)
        view.setImageBitmap(bitmap)
        view.adjustViewBounds = true
        view.scaleType = ImageView.ScaleType.FIT_CENTER
        val lp = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        )
        lp.topMargin = 8
        lp.bottomMargin = 8
        view.layoutParams = lp
        return view
    }

    private fun selection(edit: EditText): IntRange {
        val start = edit.selectionStart.coerceAtLeast(0)
        val end = edit.selectionEnd.coerceAtLeast(0)
        return if (start == end) 0 until edit.text.length else minOf(start, end) until maxOf(start, end)
    }

    private fun toggleStyle(style: Int) {
        val edit = focused ?: return toastFocus()
        val range = selection(edit)
        if (range.isEmpty()) return
        val text = edit.text
        val existing = text.getSpans(range.first, range.last + 1, StyleSpan::class.java)
            .filter { it.style == style || it.style == Typeface.BOLD_ITALIC }
        if (existing.isNotEmpty()) {
            existing.forEach { text.removeSpan(it) }
        } else {
            text.setSpan(StyleSpan(style), range.first, range.last + 1, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
    }

    private fun toggleUnderline() {
        val edit = focused ?: return toastFocus()
        val range = selection(edit)
        if (range.isEmpty()) return
        val text = edit.text
        val existing = text.getSpans(range.first, range.last + 1, UnderlineSpan::class.java)
        if (existing.isNotEmpty()) {
            existing.forEach { text.removeSpan(it) }
        } else {
            text.setSpan(UnderlineSpan(), range.first, range.last + 1, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
    }

    private fun changeSize(delta: Float) {
        val edit = focused ?: return toastFocus()
        val pair = paragraphViews.firstOrNull { it.second == edit } ?: return
        val current = pair.first.runs.firstOrNull()?.sizePt ?: 12f
        val newSize = (current + delta).coerceIn(6f, 72f)
        pair.first.runs.forEach { it.sizePt = newSize }
        edit.textSize = (newSize * 0.8f).coerceIn(10f, 28f)
        val text = edit.text
        text.getSpans(0, text.length, AbsoluteSizeSpan::class.java).forEach { text.removeSpan(it) }
        if (text.isNotEmpty()) {
            text.setSpan(
                AbsoluteSizeSpan((newSize * 0.8f).toInt().coerceAtLeast(8), true),
                0, text.length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE
            )
        }
    }

    private fun cycleAlign() {
        val edit = focused ?: return toastFocus()
        val pair = paragraphViews.firstOrNull { it.second == edit } ?: return
        val next = when (pair.first.align) {
            null, "left", "both" -> "center"
            "center" -> "right"
            else -> "left"
        }
        pair.first.align = next
        edit.gravity = when (next) {
            "center" -> Gravity.CENTER
            "right" -> Gravity.END
            else -> Gravity.START
        }
    }

    private fun addParagraph() {
        val doc = docx ?: return
        val newBlock = Block.Paragraph(runs = mutableListOf(Run("")))
        val focusedPair = paragraphViews.firstOrNull { it.second == focused }
        if (focusedPair == null) {
            doc.blocks.add(newBlock)
            page.addView(paragraphView(newBlock))
        } else {
            val blockIndex = doc.blocks.indexOf(focusedPair.first)
            doc.blocks.add(blockIndex + 1, newBlock)
            val viewIndex = page.indexOfChild(focusedPair.second)
            page.addView(paragraphView(newBlock), viewIndex + 1)
        }
        paragraphViews.lastOrNull { it.first == newBlock }?.second?.requestFocus()
    }

    private fun toastFocus() {
        Toast.makeText(this, "Ketuk paragraf dulu", Toast.LENGTH_SHORT).show()
    }

    /** Baca kembali isi EditText menjadi runs, mengikuti span formatnya. */
    private fun collectEdits() {
        for ((paragraph, edit) in paragraphViews) {
            val text: Editable = edit.text
            val runs = mutableListOf<Run>()
            if (text.isEmpty()) {
                runs.add(Run(""))
            } else {
                var i = 0
                while (i < text.length) {
                    val styleSpans = text.getSpans(i, i + 1, StyleSpan::class.java)
                    val bold = styleSpans.any { it.style == Typeface.BOLD || it.style == Typeface.BOLD_ITALIC }
                    val italic = styleSpans.any { it.style == Typeface.ITALIC || it.style == Typeface.BOLD_ITALIC }
                    val underline = text.getSpans(i, i + 1, UnderlineSpan::class.java).isNotEmpty()
                    val sizeSpan = text.getSpans(i, i + 1, AbsoluteSizeSpan::class.java).firstOrNull()
                    val sizePt = if (sizeSpan != null) sizeSpan.size / 0.8f else 12f
                    var j = i + 1
                    while (j < text.length) {
                        val s = text.getSpans(j, j + 1, StyleSpan::class.java)
                        val b = s.any { it.style == Typeface.BOLD || it.style == Typeface.BOLD_ITALIC }
                        val it2 = s.any { it.style == Typeface.ITALIC || it.style == Typeface.BOLD_ITALIC }
                        val u = text.getSpans(j, j + 1, UnderlineSpan::class.java).isNotEmpty()
                        val sz = text.getSpans(j, j + 1, AbsoluteSizeSpan::class.java).firstOrNull()
                        val szPt = if (sz != null) sz.size / 0.8f else 12f
                        if (b != bold || it2 != italic || u != underline || szPt != sizePt) break
                        j++
                    }
                    runs.add(Run(text.substring(i, j), bold, italic, underline, sizePt))
                    i = j
                }
            }
            paragraph.runs.clear()
            paragraph.runs.addAll(runs)
        }
    }

    private fun saveAs() {
        if (docx == null) return
        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
            putExtra(Intent.EXTRA_TITLE, titleView.text.toString().removeSuffix(".docx") + "-edit.docx")
        }
        startActivityForResult(intent, REQUEST_SAVE)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK) return
        val uri = data?.data ?: return
        if (requestCode == REQUEST_IMAGE) {
            insertImage(uri)
            return
        }
        if (requestCode == REQUEST_PDF) {
            writePdf(uri)
            return
        }
        if (requestCode != REQUEST_SAVE) return
        val doc = docx ?: return
        collectEdits()
        lifecycleScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    contentResolver.openOutputStream(uri)?.use { doc.save(it) }
                        ?: throw IllegalStateException("Tidak bisa menulis file")
                }
                Toast.makeText(this@EditorActivity, "Tersimpan", Toast.LENGTH_SHORT).show()
            } catch (e: Exception) {
                Toast.makeText(this@EditorActivity, "Gagal menyimpan: ${e.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun cycleHeading() {
        val edit = focused ?: return toastFocus()
        val pair = paragraphViews.firstOrNull { it.second == edit } ?: return
        val next = when (pair.first.style) {
            null, "Normal" -> "Heading1"
            "Heading1" -> "Heading2"
            else -> "Normal"
        }
        pair.first.style = next
        val size = when (next) {
            "Heading1" -> 25f
            "Heading2" -> 18f
            else -> 12f
        }
        if (pair.first.runs.isEmpty()) pair.first.runs.add(Run(""))
        pair.first.runs.forEach { it.sizePt = size; it.bold = next != "Normal" }
        edit.textSize = (size * 0.8f).coerceIn(10f, 28f)
        edit.setTypeface(edit.typeface, if (next == "Normal") Typeface.NORMAL else Typeface.BOLD)
        Toast.makeText(this, "Style: $next", Toast.LENGTH_SHORT).show()
    }

    private fun showToc() {
        val headings = paragraphViews.filter { (p, edit) ->
            (p.style?.contains("Heading", ignoreCase = true) == true ||
                p.style?.contains("Title", ignoreCase = true) == true) &&
                edit.text.isNotBlank()
        }
        if (headings.isEmpty()) {
            Toast.makeText(this, "Tidak ada judul bab (Heading) di dokumen ini", Toast.LENGTH_SHORT).show()
            return
        }
        AlertDialog.Builder(this)
            .setTitle("Daftar Isi")
            .setItems(headings.map { it.second.text.toString().trim() }.toTypedArray()) { _, which ->
                val target = headings[which].second
                findViewById<ScrollView>(R.id.scrollPage).smoothScrollTo(0, target.top)
                target.requestFocus()
            }
            .show()
    }

    private fun togglePrefix(prefix: String) {
        val edit = focused ?: return toastFocus()
        val text = edit.text
        if (text.startsWith(prefix)) {
            text.delete(0, prefix.length)
        } else {
            // Hapus prefix daftar lain bila ada.
            for (other in listOf("\u2022 ", "1. ")) {
                if (text.startsWith(other)) text.delete(0, other.length)
            }
            text.insert(0, prefix)
        }
    }

    private fun pickImage() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "image/*"
        }
        startActivityForResult(intent, REQUEST_IMAGE)
    }

    private fun insertImage(uri: Uri) {
        val doc = docx ?: return
        lifecycleScope.launch {
            try {
                val bytes = withContext(Dispatchers.IO) {
                    contentResolver.openInputStream(uri)?.use { it.readBytes() }
                        ?: throw IllegalStateException("Gambar tidak bisa dibuka")
                }
                val mime = contentResolver.getType(uri) ?: "image/png"
                val ext = when {
                    mime.contains("jpeg") || mime.contains("jpg") -> "jpg"
                    mime.contains("gif") -> "gif"
                    else -> "png"
                }
                val block = doc.addImage(bytes, ext)
                val focusedPair = paragraphViews.firstOrNull { it.second == focused }
                if (focusedPair == null) {
                    doc.blocks.add(block)
                    page.addView(imageView(block))
                } else {
                    val blockIndex = doc.blocks.indexOf(focusedPair.first)
                    doc.blocks.add(blockIndex + 1, block)
                    val viewIndex = page.indexOfChild(focusedPair.second)
                    page.addView(imageView(block), viewIndex + 1)
                }
                Toast.makeText(this@EditorActivity, "Gambar disisipkan", Toast.LENGTH_SHORT).show()
            } catch (e: Exception) {
                Toast.makeText(this@EditorActivity, "Gagal menyisipkan gambar: ${e.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun insertPageBreak() {
        val doc = docx ?: return
        val focusedPair = paragraphViews.firstOrNull { it.second == focused }
        if (focusedPair == null) {
            doc.blocks.add(Block.PageBreak)
            page.addView(pageBreakView())
        } else {
            val blockIndex = doc.blocks.indexOf(focusedPair.first)
            doc.blocks.add(blockIndex + 1, Block.PageBreak)
            val viewIndex = page.indexOfChild(focusedPair.second)
            page.addView(pageBreakView(), viewIndex + 1)
        }
    }

    private fun exportPdf() {
        if (docx == null) return
        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "application/pdf"
            putExtra(Intent.EXTRA_TITLE, titleView.text.toString().removeSuffix(".docx") + ".pdf")
        }
        startActivityForResult(intent, REQUEST_PDF)
    }

    private fun writePdf(uri: Uri) {
        val doc = docx ?: return
        collectEdits()
        lifecycleScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    contentResolver.openOutputStream(uri)?.use { PdfExport.write(doc, it) }
                        ?: throw IllegalStateException("Tidak bisa menulis PDF")
                }
                Toast.makeText(this@EditorActivity, "PDF tersimpan", Toast.LENGTH_SHORT).show()
            } catch (e: Exception) {
                Toast.makeText(this@EditorActivity, "Gagal ekspor PDF: ${e.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    companion object {
        const val EXTRA_URI = "uri"
        const val EXTRA_NAME = "name"
        private const val REQUEST_SAVE = 2
        private const val REQUEST_IMAGE = 3
        private const val REQUEST_PDF = 4
    }
}
