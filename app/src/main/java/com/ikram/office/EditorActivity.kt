package com.ikram.office

import android.content.Intent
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
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class EditorActivity : AppCompatActivity() {

    private lateinit var recycler: RecyclerView
    private lateinit var titleView: TextView
    private var docx: Docx? = null
    private var adapter: EditorAdapter? = null
    private var focused: EditText? = null
    private var focusedBlock: Block.Paragraph? = null
    private var pageMode = false
    private var cursorBlock = -1
    private var cursorOffset = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_editor)
        recycler = findViewById(R.id.recyclerPage)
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
        val pageView = findViewById<PageView>(R.id.pageView)
        pageView.onCursor = { blockIndex, offset ->
            cursorBlock = blockIndex
            cursorOffset = offset
        }
        pageView.onCommitText = { text -> pageInsertText(text) }
        pageView.onDeleteBefore = { pageDeleteBefore() }
        pageView.onEnter = { pageEnter() }
        pageView.onPageChanged = { pageIndex ->
            val uriText = intent.getStringExtra(EXTRA_URI)
            if (uriText != null) {
                getSharedPreferences("posisi_baca", MODE_PRIVATE).edit()
                    .putInt(uriText, pageIndex).apply()
            }
        }
        pageView.onZoomChanged = { percent ->
            findViewById<android.widget.TextView>(R.id.txtZoom).text = "$percent%"
        }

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
        val editorAdapter = EditorAdapter(
            doc,
            onFocus = { block, edit ->
                focusedBlock = block
                focused = edit
            },
            onEdited = { block, edit -> syncParagraph(block, edit) }
        )
        adapter = editorAdapter
        recycler.layoutManager = LinearLayoutManager(this)
        recycler.adapter = editorAdapter
        recycler.setHasFixedSize(false)
        setPageMode(true)
    }

    private fun selection(edit: EditText): IntRange {
        val start = edit.selectionStart.coerceAtLeast(0)
        val end = edit.selectionEnd.coerceAtLeast(0)
        return if (start == end) 0 until edit.text.length else minOf(start, end) until maxOf(start, end)
    }

    private fun toggleStyle(style: Int) {
        cursorParagraph()?.let { paragraph ->
            val active = paragraph.runs.any {
                if (style == Typeface.BOLD) it.bold else it.italic
            }
            paragraph.runs.forEach {
                if (style == Typeface.BOLD) it.bold = !active else it.italic = !active
            }
            relayoutPage()
            return
        }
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
        cursorParagraph()?.let { paragraph ->
            val active = paragraph.runs.any { it.underline }
            paragraph.runs.forEach { it.underline = !active }
            relayoutPage()
            return
        }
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
        cursorParagraph()?.let { paragraph ->
            val current = paragraph.runs.firstOrNull()?.sizePt ?: 12f
            val newSize = (current + delta).coerceIn(6f, 72f)
            paragraph.runs.forEach { it.sizePt = newSize }
            relayoutPage()
            return
        }
        val edit = focused ?: return toastFocus()
        val block = focusedBlock ?: return
        val current = block.runs.firstOrNull()?.sizePt ?: 12f
        val newSize = (current + delta).coerceIn(6f, 72f)
        block.runs.forEach { it.sizePt = newSize }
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
        cursorParagraph()?.let { paragraph ->
            paragraph.align = when (paragraph.align) {
                null, "left", "both" -> "center"
                "center" -> "right"
                else -> "left"
            }
            relayoutPage()
            return
        }
        val edit = focused ?: return toastFocus()
        val block = focusedBlock ?: return
        val next = when (block.align) {
            null, "left", "both" -> "center"
            "center" -> "right"
            else -> "left"
        }
        block.align = next
        edit.gravity = when (next) {
            "center" -> Gravity.CENTER
            "right" -> Gravity.END
            else -> Gravity.START
        }
    }

    private fun addParagraph() {
        val doc = docx ?: return
        val newBlock = Block.Paragraph(runs = mutableListOf(Run("")))
        val index = if (cursorBlock in doc.blocks.indices) cursorBlock + 1 else doc.blocks.size
        doc.blocks.add(index, newBlock)
        cursorBlock = index
        cursorOffset = 0
        adapter?.notifyDataSetChanged()
        relayoutPage()
        findViewById<PageView>(R.id.pageView).showKeyboard()
    }

    private fun toastFocus() {
        Toast.makeText(this, "Ketuk paragraf dulu", Toast.LENGTH_SHORT).show()
    }

    private fun syncFocused() {
        val block = focusedBlock ?: return
        val edit = focused ?: return
        syncParagraph(block, edit)
    }

    /** Baca kembali isi EditText menjadi runs, mengikuti span formatnya. */
    private fun syncParagraph(paragraph: Block.Paragraph, edit: EditText) {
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
                    val spans = text.getSpans(j, j + 1, StyleSpan::class.java)
                    val b = spans.any { it.style == Typeface.BOLD || it.style == Typeface.BOLD_ITALIC }
                    val it2 = spans.any { it.style == Typeface.ITALIC || it.style == Typeface.BOLD_ITALIC }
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
        syncFocused()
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
        cursorParagraph()?.let { block ->
            val next = when (block.style) {
                null, "Normal" -> "Heading1"
                "Heading1" -> "Heading2"
                else -> "Normal"
            }
            block.style = next
            val size = when (next) {
                "Heading1" -> 25f
                "Heading2" -> 18f
                else -> 12f
            }
            if (block.runs.isEmpty()) block.runs.add(Run(""))
            block.runs.forEach { it.sizePt = size; it.bold = next != "Normal" }
            relayoutPage()
            Toast.makeText(this, "Style: $next", Toast.LENGTH_SHORT).show()
            return
        }
        val edit = focused ?: return toastFocus()
        val block = focusedBlock ?: return
        val next = when (block.style) {
            null, "Normal" -> "Heading1"
            "Heading1" -> "Heading2"
            else -> "Normal"
        }
        block.style = next
        val size = when (next) {
            "Heading1" -> 25f
            "Heading2" -> 18f
            else -> 12f
        }
        if (block.runs.isEmpty()) block.runs.add(Run(""))
        block.runs.forEach { it.sizePt = size; it.bold = next != "Normal" }
        edit.textSize = (size * 0.8f).coerceIn(10f, 28f)
        edit.setTypeface(edit.typeface, if (next == "Normal") Typeface.NORMAL else Typeface.BOLD)
        Toast.makeText(this, "Style: $next", Toast.LENGTH_SHORT).show()
    }

    private fun showToc() {
        val doc = docx ?: return
        val editorAdapter = adapter ?: return
        syncFocused()
        val headings = doc.blocks.filterIsInstance<Block.Paragraph>().filter { p ->
            (p.style?.contains("Heading", ignoreCase = true) == true ||
                p.style?.contains("Title", ignoreCase = true) == true) &&
                p.runs.joinToString("") { it.text }.isNotBlank()
        }
        if (headings.isEmpty()) {
            Toast.makeText(this, "Tidak ada judul bab (Heading) di dokumen ini", Toast.LENGTH_SHORT).show()
            return
        }
        AlertDialog.Builder(this)
            .setTitle("Daftar Isi")
            .setItems(headings.map { it.runs.joinToString("") { run -> run.text }.trim() }.toTypedArray()) { _, which ->
                val blockIndex = doc.blocks.indexOf(headings[which])
                if (blockIndex >= 0) {
                    cursorBlock = blockIndex
                    cursorOffset = 0
                    findViewById<PageView>(R.id.pageView).scrollToBlock(blockIndex)
                }
            }
            .show()
    }

    private fun togglePrefix(prefix: String) {
        cursorParagraph()?.let { paragraph ->
            if (paragraph.runs.isEmpty()) paragraph.runs.add(Run(""))
            val first = paragraph.runs.first()
            if (first.text.startsWith(prefix)) {
                first.text = first.text.removePrefix(prefix)
            } else {
                for (other in listOf("\u2022 ", "1. ")) {
                    if (first.text.startsWith(other)) first.text = first.text.removePrefix(other)
                }
                first.text = prefix + first.text
            }
            relayoutPage()
            return
        }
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
                val index = if (cursorBlock in doc.blocks.indices) cursorBlock + 1 else doc.blocks.size
                doc.blocks.add(index, block)
                adapter?.notifyDataSetChanged()
                relayoutPage()
                Toast.makeText(this@EditorActivity, "Gambar disisipkan", Toast.LENGTH_SHORT).show()
            } catch (e: Exception) {
                Toast.makeText(this@EditorActivity, "Gagal menyisipkan gambar: ${e.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun insertPageBreak() {
        val doc = docx ?: return
        val index = if (cursorBlock in doc.blocks.indices) cursorBlock + 1 else doc.blocks.size
        doc.blocks.add(index, Block.PageBreak)
        adapter?.notifyDataSetChanged()
        relayoutPage()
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
        syncFocused()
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

    /** Mode halaman adalah tampilan utama dan satu-satunya. */
    private fun setPageMode(on: Boolean) {
        val doc = docx ?: return
        pageMode = true
        recycler.visibility = android.view.View.GONE
        val pageView = findViewById<PageView>(R.id.pageView)
        pageView.visibility = android.view.View.VISIBLE
        findViewById<android.widget.TextView>(R.id.txtZoom).visibility = android.view.View.VISIBLE
        pageView.headerText = doc.headerText
        pageView.footerText = doc.footerText
        val uriText = intent.getStringExtra(EXTRA_URI)
        val savedPage = if (uriText == null) 0 else
            getSharedPreferences("posisi_baca", MODE_PRIVATE).getInt(uriText, 0)
        findViewById<android.view.View>(R.id.progressLayout).visibility =
            android.view.View.VISIBLE
        lifecycleScope.launch {
            var shown = false
            val result = withContext(Dispatchers.Default) {
                val layout = LayoutEngine.layout(doc) { partial ->
                    runOnUiThread {
                        pageView.result = partial
                        if (!shown && partial.pages.size > savedPage) {
                            shown = true
                            pageView.scrollToPage(savedPage)
                            findViewById<android.view.View>(R.id.loadingOverlay).visibility =
                                android.view.View.GONE
                        }
                    }
                }
                pageView.preloadBitmaps(doc.blocks)
                layout
            }
            pageView.result = result
            if (!shown) pageView.scrollToPage(savedPage)
            pageView.prewarmPageBitmaps()
            findViewById<android.view.View>(R.id.loadingOverlay).visibility =
                android.view.View.GONE
            findViewById<android.view.View>(R.id.progressLayout).visibility =
                android.view.View.GONE
            Toast.makeText(
                this@EditorActivity,
                "${result.pages.size} halaman, ketuk teks untuk menulis, cubit untuk zoom",
                Toast.LENGTH_SHORT
            ).show()
        }
    }

    // --- Edit langsung di mode halaman ---

    private fun relayoutPage() {
        val doc = docx ?: return
        val pageView = findViewById<PageView>(R.id.pageView)
        pageView.cursorBlockIndex = cursorBlock
        pageView.cursorOffset = cursorOffset
        lifecycleScope.launch {
            val result = withContext(Dispatchers.Default) {
                val layout = LayoutEngine.layout(doc)
                pageView.preloadBitmaps(doc.blocks)
                layout
            }
            pageView.result = result
            pageView.prewarmPageBitmaps()
            findViewById<android.view.View>(R.id.loadingOverlay).visibility =
                android.view.View.GONE
        }
    }

    private fun cursorParagraph(): Block.Paragraph? {
        val doc = docx ?: return null
        if (cursorBlock !in doc.blocks.indices) return null
        return doc.blocks[cursorBlock] as? Block.Paragraph
    }

    /** Sisip teks di posisi kursor, mengikuti format karakter sebelumnya. */
    private fun pageInsertText(text: String) {
        val paragraph = cursorParagraph() ?: return
        if (paragraph.runs.isEmpty()) paragraph.runs.add(Run(""))
        var remaining = cursorOffset
        for (run in paragraph.runs) {
            if (remaining <= run.text.length) {
                run.text = run.text.substring(0, remaining) + text + run.text.substring(remaining)
                cursorOffset += text.length
                relayoutPage()
                return
            }
            remaining -= run.text.length
        }
        val last = paragraph.runs.last()
        last.text += text
        cursorOffset += text.length
        relayoutPage()
    }

    private fun pageDeleteBefore() {
        val doc = docx ?: return
        val paragraph = cursorParagraph() ?: return
        if (cursorOffset == 0) {
            // Di awal paragraf: gabung dengan paragraf sebelumnya.
            if (cursorBlock > 0) {
                val previous = doc.blocks[cursorBlock - 1] as? Block.Paragraph ?: return
                cursorOffset = previous.runs.sumOf { it.text.length }
                previous.runs.addAll(paragraph.runs)
                doc.blocks.removeAt(cursorBlock)
                cursorBlock--
                adapter?.notifyDataSetChanged()
                relayoutPage()
            }
            return
        }
        var remaining = cursorOffset
        for (run in paragraph.runs) {
            if (remaining <= run.text.length) {
                if (remaining > 0) {
                    run.text = run.text.removeRange(remaining - 1, remaining)
                    cursorOffset--
                }
                relayoutPage()
                return
            }
            remaining -= run.text.length
        }
    }

    /** Enter di mode halaman: belah paragraf jadi dua. */
    private fun pageEnter() {
        val doc = docx ?: return
        val paragraph = cursorParagraph() ?: return
        val newRuns = mutableListOf<Run>()
        var remaining = cursorOffset
        val iterator = paragraph.runs.listIterator()
        while (iterator.hasNext()) {
            val run = iterator.next()
            when {
                remaining >= run.text.length -> remaining -= run.text.length
                remaining > 0 -> {
                    newRuns.add(run.copy(text = run.text.substring(remaining)))
                    run.text = run.text.substring(0, remaining)
                    remaining = 0
                }
                else -> {
                    newRuns.add(run)
                    iterator.remove()
                }
            }
        }
        if (newRuns.isEmpty()) newRuns.add(Run(""))
        val newBlock = Block.Paragraph(
            style = if (paragraph.style?.contains("Heading", ignoreCase = true) == true) "Normal" else paragraph.style,
            align = paragraph.align,
            runs = newRuns
        )
        doc.blocks.add(cursorBlock + 1, newBlock)
        cursorBlock++
        cursorOffset = 0
        adapter?.notifyDataSetChanged()
        relayoutPage()
    }

    companion object {
        const val EXTRA_URI = "uri"
        const val EXTRA_NAME = "name"
        private const val REQUEST_SAVE = 2
        private const val REQUEST_IMAGE = 3
        private const val REQUEST_PDF = 4
    }
}
