package com.ikram.office

import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import java.io.OutputStream

/** Ekspor PDF sederhana: halaman A4, teks dibungkus per baris, gambar diskalakan. */
object PdfExport {

    private const val PAGE_W = 595 // A4 pt
    private const val PAGE_H = 842
    private const val MARGIN = 42f

    fun write(doc: Docx, out: OutputStream) {
        val pdf = PdfDocument()
        var pageNumber = 1
        var page = pdf.startPage(
            PdfDocument.PageInfo.Builder(PAGE_W, PAGE_H, pageNumber).create()
        )
        var canvas = page.canvas
        canvas.drawColor(Color.WHITE)
        var y = MARGIN + 12f
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK }

        fun newPage() {
            pdf.finishPage(page)
            pageNumber++
            page = pdf.startPage(
                PdfDocument.PageInfo.Builder(PAGE_W, PAGE_H, pageNumber).create()
            )
            canvas = page.canvas
            canvas.drawColor(Color.WHITE)
            y = MARGIN + 12f
        }

        if (doc.headerText.isNotEmpty()) {
            paint.textSize = 9f
            paint.typeface = Typeface.DEFAULT
            paint.textAlign = Paint.Align.CENTER
            canvas.drawText(doc.headerText, PAGE_W / 2f, MARGIN - 12f, paint)
            paint.textAlign = Paint.Align.LEFT
        }

        for (block in doc.blocks) {
            when (block) {
                is Block.PageBreak -> newPage()
                is Block.Image -> {
                    val bitmap = BitmapFactory.decodeByteArray(block.bytes, 0, block.bytes.size)
                    if (bitmap != null) {
                        val maxW = PAGE_W - MARGIN * 2
                        val scale = minOf(maxW / bitmap.width, 1f)
                        val w = bitmap.width * scale
                        val h = bitmap.height * scale
                        if (y + h > PAGE_H - MARGIN) newPage()
                        val left = (PAGE_W - w) / 2f
                        canvas.drawBitmap(bitmap, null, RectF(left, y, left + w, y + h), paint)
                        y += h + 12f
                    }
                }
                is Block.Paragraph -> {
                    val text = block.runs.joinToString("") { it.text }
                    val sizePt = block.runs.maxOfOrNull { it.sizePt } ?: 12f
                    paint.textSize = sizePt
                    val bold = block.runs.any { it.bold }
                    val italic = block.runs.any { it.italic }
                    paint.typeface = when {
                        bold && italic -> Typeface.create(Typeface.DEFAULT, Typeface.BOLD_ITALIC)
                        bold -> Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                        italic -> Typeface.create(Typeface.DEFAULT, Typeface.ITALIC)
                        else -> Typeface.DEFAULT
                    }
                    val lineHeight = sizePt * 1.35f
                    if (text.isBlank()) {
                        y += lineHeight
                        continue
                    }
                    val maxW = PAGE_W - MARGIN * 2
                    for (line in wrap(text, paint, maxW)) {
                        if (y > PAGE_H - MARGIN) newPage()
                        val x = when (block.align) {
                            "center" -> (PAGE_W - paint.measureText(line)) / 2f
                            "right" -> PAGE_W - MARGIN - paint.measureText(line)
                            else -> MARGIN
                        }
                        canvas.drawText(line, x, y, paint)
                        y += lineHeight
                    }
                    y += lineHeight * 0.4f
                }
            }
        }
        pdf.finishPage(page)
        pdf.writeTo(out)
        pdf.close()
    }

    private fun wrap(text: String, paint: Paint, maxWidth: Float): List<String> {
        val lines = mutableListOf<String>()
        for (segment in text.split("\n")) {
            if (segment.isEmpty()) {
                lines.add("")
                continue
            }
            var current = ""
            for (word in segment.split(" ")) {
                val candidate = if (current.isEmpty()) word else "$current $word"
                if (paint.measureText(candidate) <= maxWidth || current.isEmpty()) {
                    current = candidate
                } else {
                    lines.add(current)
                    current = word
                }
            }
            if (current.isNotEmpty()) lines.add(current)
        }
        return lines
    }
}
