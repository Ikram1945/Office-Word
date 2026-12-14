package com.ikram.office

import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Typeface
import android.text.Editable
import android.text.Spannable
import android.text.SpannableStringBuilder
import android.text.TextWatcher
import android.text.style.AbsoluteSizeSpan
import android.text.style.StyleSpan
import android.text.style.UnderlineSpan
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView

/**
 * Daftar blok dokumen dengan RecyclerView: hanya paragraf yang terlihat
 * di layar yang dibuat tampilannya, jadi dokumen ribuan paragraf tetap ringan.
 */
class EditorAdapter(
    private val doc: Docx,
    private val onFocus: (Block.Paragraph, EditText) -> Unit,
    private val onEdited: (Block.Paragraph, EditText) -> Unit
) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {

    private sealed class Row {
        data class HeaderFooter(val text: String) : Row()
        data class Item(val block: Block) : Row()
    }

    private val rows: MutableList<Row> = mutableListOf()

    init {
        if (doc.headerText.isNotEmpty()) rows.add(Row.HeaderFooter(doc.headerText))
        doc.blocks.forEach { rows.add(Row.Item(it)) }
        if (doc.footerText.isNotEmpty()) rows.add(Row.HeaderFooter(doc.footerText))
    }

    fun rowIndexOf(block: Block): Int =
        rows.indexOfFirst { it is Row.Item && it.block === block }

    fun insertAfter(after: Block?, block: Block): Int {
        val docIndex = if (after == null) doc.blocks.size else doc.blocks.indexOf(after) + 1
        doc.blocks.add(docIndex, block)
        var rowIndex = if (after == null) rows.size else rowIndexOf(after) + 1
        if (after == null && doc.footerText.isNotEmpty() && rows.isNotEmpty()) rowIndex = rows.size - 1
        rows.add(rowIndex, Row.Item(block))
        notifyItemInserted(rowIndex)
        return rowIndex
    }

    fun refresh(block: Block) {
        val index = rowIndexOf(block)
        if (index >= 0) notifyItemChanged(index)
    }

    override fun getItemCount(): Int = rows.size

    override fun getItemViewType(position: Int): Int = when (val row = rows[position]) {
        is Row.HeaderFooter -> TYPE_HEADER_FOOTER
        is Row.Item -> when (row.block) {
            is Block.Paragraph -> TYPE_PARAGRAPH
            is Block.Image -> TYPE_IMAGE
            is Block.PageBreak -> TYPE_PAGE_BREAK
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val context = parent.context
        val density = context.resources.displayMetrics.density
        fun whiteParams(): RecyclerView.LayoutParams =
            RecyclerView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        return when (viewType) {
            TYPE_PARAGRAPH -> {
                val edit = EditText(context)
                edit.background = null
                edit.setBackgroundColor(Color.WHITE)
                edit.setTextColor(Color.BLACK)
                edit.setPadding((28 * density).toInt(), (4 * density).toInt(), (28 * density).toInt(), (4 * density).toInt())
                edit.layoutParams = whiteParams()
                ParagraphHolder(edit)
            }
            TYPE_IMAGE -> {
                val image = ImageView(context)
                image.setBackgroundColor(Color.WHITE)
                image.adjustViewBounds = true
                image.scaleType = ImageView.ScaleType.FIT_CENTER
                image.setPadding((28 * density).toInt(), (8 * density).toInt(), (28 * density).toInt(), (8 * density).toInt())
                image.layoutParams = whiteParams()
                SimpleHolder(image)
            }
            else -> {
                val text = TextView(context)
                text.setBackgroundColor(Color.WHITE)
                text.setTextColor(Color.GRAY)
                text.textSize = 11f
                text.gravity = Gravity.CENTER
                text.setPadding(0, (14 * density).toInt(), 0, (14 * density).toInt())
                text.layoutParams = whiteParams()
                SimpleHolder(text)
            }
        }
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        when (val row = rows[position]) {
            is Row.HeaderFooter -> (holder.itemView as TextView).text = row.text
            is Row.Item -> when (val block = row.block) {
                is Block.Paragraph -> bindParagraph(holder as ParagraphHolder, block)
                is Block.Image -> bindImage(holder.itemView as ImageView, block)
                is Block.PageBreak -> (holder.itemView as TextView).text = "- - -  Page Break  - - -"
            }
        }
    }

    private fun bindParagraph(holder: ParagraphHolder, p: Block.Paragraph) {
        val edit = holder.edit
        holder.watcher?.let { edit.removeTextChangedListener(it) }
        edit.gravity = when (p.align) {
            "center" -> Gravity.CENTER
            "right" -> Gravity.END
            else -> Gravity.START
        }
        val isHeading = p.style?.contains("Heading", ignoreCase = true) == true ||
            p.style?.contains("Title", ignoreCase = true) == true
        val baseSize = p.runs.maxOfOrNull { it.sizePt } ?: if (isHeading) 25f else 12f
        edit.textSize = (baseSize * 0.8f).coerceIn(10f, 28f)
        edit.setTypeface(
            Typeface.DEFAULT,
            if (isHeading && p.runs.none { it.bold }) Typeface.BOLD else Typeface.NORMAL
        )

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
        edit.setText(sb, TextView.BufferType.SPANNABLE)
        edit.setOnFocusChangeListener { _, hasFocus -> if (hasFocus) onFocus(p, edit) }

        val watcher = object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                onEdited(p, edit)
            }
        }
        holder.watcher = watcher
        edit.addTextChangedListener(watcher)
    }

    private fun bindImage(view: ImageView, img: Block.Image) {
        // Decode diperkecil supaya gambar ilustrasi besar tidak boros RAM.
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(img.bytes, 0, img.bytes.size, bounds)
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= 1080) sample *= 2
        val options = BitmapFactory.Options().apply { inSampleSize = sample }
        view.setImageBitmap(BitmapFactory.decodeByteArray(img.bytes, 0, img.bytes.size, options))
    }

    class ParagraphHolder(val edit: EditText) : RecyclerView.ViewHolder(edit) {
        var watcher: TextWatcher? = null
    }

    class SimpleHolder(view: View) : RecyclerView.ViewHolder(view)

    companion object {
        private const val TYPE_HEADER_FOOTER = 0
        private const val TYPE_PARAGRAPH = 1
        private const val TYPE_IMAGE = 2
        private const val TYPE_PAGE_BREAK = 3
    }
}
