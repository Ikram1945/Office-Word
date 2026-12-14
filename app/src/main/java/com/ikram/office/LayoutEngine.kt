package com.ikram.office

import android.graphics.Paint
import android.graphics.Typeface

/**
 * Mesin layout lite: mengukur teks, memotong baris, dan membagi dokumen
 * jadi halaman sungguhan. Satuan semua dalam pt (1/72 inci), sama seperti
 * ukuran halaman dan font di docx.
 */
object LayoutEngine {

    data class Segment(
        val text: String,
        val x: Float,
        val sizePt: Float,
        val bold: Boolean,
        val italic: Boolean,
        val underline: Boolean,
        val font: String?,
        val offsetInBlock: Int = 0,
        val width: Float = 0f
    )

    data class Line(
        val segments: List<Segment>,
        val y: Float, // baseline
        val height: Float,
        val blockIndex: Int
    )

    data class PlacedImage(
        val block: Block.Image,
        val x: Float,
        val y: Float,
        val width: Float,
        val height: Float,
        val blockIndex: Int
    )

    data class Page(
        val lines: MutableList<Line> = mutableListOf(),
        val images: MutableList<PlacedImage> = mutableListOf()
    )

    data class Result(
        val pages: List<Page>,
        val pageWidthPt: Float,
        val pageHeightPt: Float
    )

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    private val measureCache = HashMap<String, Float>()

    private fun measure(text: String, run: Run): Float {
        val key = "${run.sizePt}|${run.bold}|${run.italic}|${run.font}|$text"
        measureCache[key]?.let { return it }
        paint.textSize = run.sizePt
        paint.typeface = typefaceFor(run)
        val width = paint.measureText(text)
        if (measureCache.size > 20000) measureCache.clear()
        measureCache[key] = width
        return width
    }

    private val typefaceCache = HashMap<String, Typeface>()

    fun typefaceFor(run: Run): Typeface {
        val key = "${run.font}|${run.bold}|${run.italic}"
        typefaceCache[key]?.let { return it }
        val created = createTypeface(run)
        typefaceCache[key] = created
        return created
    }

    private fun createTypeface(run: Run): Typeface {
        val family = when {
            run.font == null -> Typeface.DEFAULT
            run.font!!.contains("Mono", ignoreCase = true) -> Typeface.MONOSPACE
            run.font!!.contains("Sans", ignoreCase = true) ||
                run.font!!.contains("Calibri", ignoreCase = true) ||
                run.font!!.contains("Arial", ignoreCase = true) -> Typeface.SANS_SERIF
            else -> Typeface.SERIF
        }
        val style = when {
            run.bold && run.italic -> Typeface.BOLD_ITALIC
            run.bold -> Typeface.BOLD
            run.italic -> Typeface.ITALIC
            else -> Typeface.NORMAL
        }
        return Typeface.create(family, style)
    }

    fun layout(
        doc: Docx,
        onPartial: ((Result) -> Unit)? = null
    ): Result {
        val pageW = doc.pageWidthPt
        val pageH = doc.pageHeightPt
        val margins = doc.marginsPt
        val top = margins[0]
        val right = margins[1]
        val bottom = margins[2]
        val left = margins[3]
        val contentW = (pageW - left - right).coerceAtLeast(50f)
        val contentBottom = pageH - bottom

        val pages = mutableListOf(Page())
        var page = pages.first()
        var y = top

        fun newPage() {
            // Laporkan halaman awal lebih dulu supaya dokumen cepat tampil,
            // sisanya menyusul di background seperti OfficeSuite.
            if (onPartial != null && (pages.size == 5 || pages.size % 20 == 0)) {
                onPartial(Result(ArrayList(pages), pageW, pageH))
            }
            page = Page()
            pages.add(page)
            y = top
        }

        doc.blocks.forEachIndexed { blockIndex, block ->
            when (block) {
                is Block.PageBreak -> newPage()
                is Block.Image -> {
                    var w = block.widthPt.coerceAtMost(contentW)
                    var h = block.heightPt * (w / block.widthPt.coerceAtLeast(1f))
                    val maxH = contentBottom - top
                    if (h > maxH) {
                        val scale = maxH / h
                        h *= scale
                        w *= scale
                    }
                    if (y + h > contentBottom && y > top) newPage()
                    page.images.add(
                        PlacedImage(block, (pageW - w) / 2f, y, w, h, blockIndex)
                    )
                    y += h + 8f
                }
                is Block.Paragraph -> {
                    val lines = wrapParagraph(block, contentW)
                    for ((segments, lineHeight) in lines) {
                        if (y + lineHeight > contentBottom && y > top) newPage()
                        val lineWidth = segments.sumOf { it.width.toDouble() }.toFloat()
                        val startX = when (block.align) {
                            "center" -> (pageW - lineWidth) / 2f
                            "right" -> pageW - right - lineWidth
                            else -> left
                        }
                        var x = startX
                        val placed = segments.map { segment ->
                            val placedSegment = segment.copy(x = x)
                            x += segment.width
                            placedSegment
                        }
                        page.lines.add(Line(placed, y + lineHeight * 0.8f, lineHeight, blockIndex))
                        y += lineHeight
                    }
                    // Jarak antarparagraf.
                    val size = block.runs.maxOfOrNull { it.sizePt } ?: 12f
                    y += size * 0.45f
                }
            }
        }
        return Result(pages, pageW, pageH)
    }

    private fun segmentRun(segment: Segment): Run =
        Run(segment.text, segment.bold, segment.italic, segment.underline, segment.sizePt, segment.font)

    /** Potong paragraf jadi baris-baris yang muat selebar konten. */
    private fun wrapParagraph(
        paragraph: Block.Paragraph,
        contentW: Float
    ): List<Pair<List<Segment>, Float>> {
        // Pecah jadi kata-kata, tiap kata membawa format run-nya.
        data class Word(val text: String, val run: Run, val offset: Int)
        val words = mutableListOf<Word>()
        var offset = 0
        for (run in paragraph.runs) {
            val parts = run.text.split(Regex("(?<=\\s)|(?=\\s)"))
            for (part in parts) {
                if (part.isNotEmpty()) words.add(Word(part, run, offset))
                offset += part.length
            }
        }
        val defaultSize = paragraph.runs.maxOfOrNull { it.sizePt } ?: 12f
        if (words.isEmpty() || words.all { it.text.isBlank() }) {
            return listOf(emptyList<Segment>() to defaultSize * 1.27f)
        }

        val lines = mutableListOf<Pair<List<Segment>, Float>>()
        var current = mutableListOf<Segment>()
        var currentWidth = 0f
        var currentSize = defaultSize

        fun flush() {
            if (current.isNotEmpty()) {
                lines.add(current to currentSize * 1.27f)
                current = mutableListOf()
                currentWidth = 0f
                currentSize = defaultSize
            }
        }

        for (word in words) {
            if (word.text == "\n") {
                flush()
                continue
            }
            val wordWidth = measure(word.text, word.run)
            if (currentWidth + wordWidth > contentW && current.isNotEmpty() && word.text.isNotBlank()) {
                flush()
            }
            if (word.text.isBlank() && current.isEmpty()) continue
            current.add(
                Segment(
                    word.text, 0f, word.run.sizePt,
                    word.run.bold, word.run.italic, word.run.underline, word.run.font,
                    word.offset, wordWidth
                )
            )
            currentWidth += wordWidth
            currentSize = maxOf(currentSize, word.run.sizePt)
        }
        flush()
        if (lines.isEmpty()) lines.add(emptyList<Segment>() to defaultSize * 1.27f)
        return lines
    }
}
