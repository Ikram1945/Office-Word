package com.ikram.office

import android.content.Context
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputMethodManager
import android.view.ScaleGestureDetector
import android.view.VelocityTracker
import android.widget.OverScroller
import android.view.View
import kotlin.math.max

/**
 * Menggambar hasil LayoutEngine: halaman-halaman putih di latar abu-abu,
 * bisa di-zoom cubit, ketuk halaman untuk kembali ke mode edit di blok itu.
 */
class PageView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    var result: LayoutEngine.Result? = null
        set(value) {
            field = value
            pageBitmaps.clear()
            requestLayout()
            invalidate()
        }

    // Cache gambar halaman untuk zoom jauh: scroll tinggal menempel bitmap.
    private val pageBitmaps = HashMap<Int, android.graphics.Bitmap>()
    private var pageBitmapZoom = -1f
    private var frozenCols: Int? = null
    private var pinchStartZoom = 1f
    private var pinchZoom = 1f
    private var scaling = false
    var headerText: String = ""
    var footerText: String = ""
    var onBlockTap: ((Int) -> Unit)? = null
    /** Ketuk di halaman: blok dan offset karakter tempat kursor ditaruh. */
    var onCursor: ((Int, Int) -> Unit)? = null
    /** Teks diketik dari keyboard. */
    var onCommitText: ((String) -> Unit)? = null
    var onDeleteBefore: (() -> Unit)? = null
    var onEnter: (() -> Unit)? = null

    var cursorBlockIndex: Int = -1
    var cursorOffset: Int = 0
    private var cursorVisible = true

    init {
        isFocusable = true
        isFocusableInTouchMode = true
    }

    fun scrollToBlock(blockIndex: Int) {
        val res = result ?: return
        val s = scale()
        val pageW = res.pageWidthPt * s
        val pageH = res.pageHeightPt * s
        val cols = columns(pageW)
        var top = 4f
        var column = 0
        for (page in res.pages) {
            val line = page.lines.firstOrNull { it.blockIndex == blockIndex }
            val image = page.images.firstOrNull { it.blockIndex == blockIndex }
            if (line != null || image != null) {
                val yPt = line?.y ?: image!!.y
                scrollOffsetY = (top + yPt * s - 120f).coerceIn(
                    0f, max(0f, contentHeight() - height)
                )
                cursorBlockIndex = blockIndex
                cursorOffset = 0
                invalidate()
                return
            }
            column++
            if (column >= cols) {
                column = 0
                top += pageH + 4f
            }
        }
    }

    fun showKeyboard() {
        requestFocus()
        val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        imm.showSoftInput(this, InputMethodManager.SHOW_IMPLICIT)
    }

    override fun onCheckIsTextEditor(): Boolean = true

    override fun onCreateInputConnection(outAttrs: EditorInfo): InputConnection {
        outAttrs.inputType = android.text.InputType.TYPE_CLASS_TEXT or
            android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE or
            android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        outAttrs.imeOptions = EditorInfo.IME_FLAG_NO_EXTRACT_UI
        return object : BaseInputConnection(this, true) {
            override fun commitText(text: CharSequence?, newCursorPosition: Int): Boolean {
                if (!text.isNullOrEmpty()) onCommitText?.invoke(text.toString())
                return true
            }

            override fun deleteSurroundingText(beforeLength: Int, afterLength: Int): Boolean {
                repeat(beforeLength.coerceAtLeast(1)) { onDeleteBefore?.invoke() }
                return true
            }

            override fun sendKeyEvent(event: KeyEvent): Boolean {
                if (event.action == KeyEvent.ACTION_DOWN) {
                    when (event.keyCode) {
                        KeyEvent.KEYCODE_DEL -> {
                            onDeleteBefore?.invoke()
                            return true
                        }
                        KeyEvent.KEYCODE_ENTER -> {
                            onEnter?.invoke()
                            return true
                        }
                    }
                }
                return super.sendKeyEvent(event)
            }
        }
    }

    /** 1f = halaman selebar layar. Batas zoom out 22% (4 halaman sejajar). */
    private var zoom = 1f
    private var panX = 0f
    private var scrollOffsetY = 0f
    private var lastTouchX = 0f
    private var lastTouchY = 0f
    private var downX = 0f
    private var downY = 0f
    private var downTime = 0L
    private val scroller = OverScroller(context)
    private var velocityTracker: VelocityTracker? = null
    var onZoomChanged: ((Int) -> Unit)? = null
    var onPageChanged: ((Int) -> Unit)? = null
    private var lastReportedPage = -1

    fun scrollToPage(pageIndex: Int) {
        val res = result ?: return
        if (pageIndex !in res.pages.indices) return
        val s = scale()
        val pageW = res.pageWidthPt * s
        val pageH = res.pageHeightPt * s
        val cols = columns(pageW)
        val row = pageIndex / cols
        scrollOffsetY = (4f + row * (pageH + 4f)).coerceIn(
            0f, max(0f, contentHeight() - height)
        )
        invalidate()
    }
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.LINEAR_TEXT_FLAG).apply {
        hinting = Paint.HINTING_OFF
    }
    private val bitmapCache = HashMap<Int, android.graphics.Bitmap>()
    private val decoding = HashSet<Int>()

    /** Decode semua ilustrasi di background sebelum halaman ditampilkan. */
    fun preloadBitmaps(blocks: List<Block>) {
        // Hanya beberapa ilustrasi pertama yang ditunggu; sisanya menyusul
        // di background supaya dokumen panjang cepat terbuka.
        val images = blocks.filterIsInstance<Block.Image>()
        Thread { images.forEach { decodeBitmap(it) } }.start()
    }

    private fun decodeBitmap(block: Block.Image): android.graphics.Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(block.bytes, 0, block.bytes.size, bounds)
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= 720) sample *= 2
        val options = BitmapFactory.Options().apply { inSampleSize = sample }
        val bitmap = BitmapFactory.decodeByteArray(block.bytes, 0, block.bytes.size, options)
        if (bitmap != null) {
            synchronized(bitmapCache) {
                if (bitmapCache.size > 24) bitmapCache.clear()
                bitmapCache[System.identityHashCode(block)] = bitmap
            }
        }
        return bitmap
    }

    private fun requestBitmap(block: Block.Image) {
        val key = System.identityHashCode(block)
        synchronized(decoding) {
            if (!decoding.add(key)) return
        }
        Thread {
            decodeBitmap(block)
            synchronized(decoding) { decoding.remove(key) }
            post { invalidate() }
        }.start()
    }
    private val pagePaint = Paint().apply { color = Color.WHITE }
    private val shadowPaint = Paint().apply { color = Color.rgb(0, 0, 0) }
    private val borderPaint = Paint().apply {
        color = Color.rgb(120, 120, 120)
        style = Paint.Style.STROKE
        strokeWidth = 1f
    }

    private val scaleDetector = ScaleGestureDetector(
        context,
        object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScaleBegin(detector: ScaleGestureDetector): Boolean {
                val res = result
                if (res != null) {
                    frozenCols = targetColumns(res.pageWidthPt * scale())
                }
                pinchStartZoom = zoom
                pinchZoom = zoom
                scaling = true
                return true
            }

            override fun onScaleEnd(detector: ScaleGestureDetector) {
                scaling = false
                // Kolom dibekukan selama cubit; saat dilepas susunan berubah
                // (mis. 1 -> 3 kolom). Tanpa koreksi, scrollOffsetY lama bisa
                // jauh melewati akhir dokumen dan layar jadi kosong, atau
                // posisi bacaan melompat ke halaman lain. Jangkar ke halaman
                // di bawah jari, lalu hitung ulang scroll untuk susunan baru.
                val res = result
                val frozen = frozenCols
                if (res != null && frozen != null && res.pages.isNotEmpty()) {
                    val s = scale()
                    val pageW = res.pageWidthPt * s
                    val pageH = res.pageHeightPt * s
                    val focusY = detector.focusY
                    val contentY = scrollOffsetY + focusY - 4f
                    val row = (contentY / (pageH + 4f)).toInt().coerceAtLeast(0)
                    val frac = ((contentY - row * (pageH + 4f)) / pageH)
                        .coerceIn(0f, 1f)
                    val gridW = frozen * pageW + (frozen - 1) * 4f
                    val startLeft = if (frozen > 1) (width - gridW) / 2f
                    else (width - pageW) / 2f + panX
                    val col = ((detector.focusX - startLeft) / (pageW + 4f))
                        .toInt().coerceIn(0, frozen - 1)
                    val anchorPage = (row * frozen + col)
                        .coerceIn(0, res.pages.lastIndex)
                    frozenCols = null
                    val newRow = anchorPage / targetColumns(pageW)
                    scrollOffsetY = (4f + newRow * (pageH + 4f) +
                        frac * pageH - focusY)
                        .coerceIn(0f, max(0f, contentHeight() - height))
                } else {
                    frozenCols = null
                }
                invalidate()
            }

            override fun onScale(detector: ScaleGestureDetector): Boolean {
                val res = result ?: return true
                // Jangkar ke halaman di bawah jari sebelum zoom berubah,
                // lalu tempatkan halaman yang sama di titik jari sesudahnya.
                // Ini mencegah halaman bergerak sendiri saat kolom berubah.
                val oldS = scale()
                val oldPageW = res.pageWidthPt * oldS
                val oldPageH = res.pageHeightPt * oldS
                val oldCols = targetColumns(oldPageW)
                val contentY = scrollOffsetY + detector.focusY - 4f
                val row = (contentY / (oldPageH + 4f)).toInt().coerceAtLeast(0)
                val frac = ((contentY - row * (oldPageH + 4f)) / oldPageH)
                    .coerceIn(0f, 1f)
                val oldGridW = oldCols * oldPageW + (oldCols - 1) * 4f
                val oldStartLeft = if (oldCols > 1) (width - oldGridW) / 2f
                else (width - oldPageW) / 2f + panX
                val col = ((detector.focusX - oldStartLeft) / (oldPageW + 4f))
                    .toInt().coerceIn(0, oldCols - 1)
                val anchorPage = (row * oldCols + col)
                    .coerceIn(0, res.pages.lastIndex)

                zoom = (zoom * detector.scaleFactor).coerceIn(0.22f, 3f)
                pinchZoom = zoom
                if (zoom <= 1f) panX = 0f
                frozenCols = null

                val newS = scale()
                val newPageW = res.pageWidthPt * newS
                val newPageH = res.pageHeightPt * newS
                val newCols = targetColumns(newPageW)
                val newRow = anchorPage / newCols
                scrollOffsetY = (4f + newRow * (newPageH + 4f) +
                    frac * newPageH - detector.focusY)
                    .coerceIn(0f, max(0f, contentHeight() - height))
                onZoomChanged?.invoke((zoom * 100).toInt())
                invalidate()
                return true
            }
        }
    )

    private fun scale(): Float {
        val res = result ?: return 1f
        if (width == 0) return 1f
        val fit = (width - 24f) / res.pageWidthPt
        return fit * zoom
    }

    private fun columns(pageW: Float): Int {
        frozenCols?.let { return it }
        return targetColumns(pageW)
    }

    private fun targetColumns(pageW: Float): Int {
        if (zoom >= 0.55f) return 1
        return max(1, ((width - 16f) / (pageW + 4f)).toInt())
    }

    /** Siapkan bitmap halaman zoom jauh di background agar cubit pertama tidak delay. */
    fun prewarmPageBitmaps() {
        post {
            val res = result ?: return@post
            if (width == 0) return@post
            Thread {
                val fit = (width - 24f) / res.pageWidthPt
                val s = fit * 0.3f
                for ((index, page) in res.pages.withIndex()) {
                    if (index >= 15) break
                    synchronized(pageBitmaps) {
                        if (!pageBitmaps.containsKey(index)) {
                            pageBitmaps[index] = renderPageBitmap(page, res, s)
                        }
                    }
                }
                pageBitmapZoom = 0.3f
            }.start()
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(
            MeasureSpec.getSize(widthMeasureSpec),
            MeasureSpec.getSize(heightMeasureSpec)
        )
    }

    private fun contentHeight(): Float {
        val res = result ?: return 0f
        val s = scale()
        val pageW = res.pageWidthPt * s
        val pageH = res.pageHeightPt * s
        val cols = columns(pageW)
        val rows = (res.pages.size + cols - 1) / cols
        return (pageH + 4f) * rows + 4f
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        canvas.drawColor(Color.rgb(38, 38, 38))
        val res = result ?: return
        val s = scale()
        val pageW = res.pageWidthPt * s
        val pageH = res.pageHeightPt * s
        val cols = columns(pageW)
        val gridW = cols * pageW + (cols - 1) * 4f
        val startLeft = if (cols > 1) (width - gridW) / 2f else (width - pageW) / 2f + panX
        var left = startLeft
        var top = 4f - scrollOffsetY
        var column = 0

        for ((pageIndex, page) in res.pages.withIndex()) {
            // Halaman yang disimpan adalah yang paling banyak terlihat,
            // bukan sisa halaman sebelumnya di atas layar.
            val visibleTop = max(top, 0f)
            val visibleBottom = kotlin.math.min(top + pageH, height.toFloat())
            val visibleHeight = visibleBottom - visibleTop
            if (visibleHeight > pageH * 0.5f && pageIndex != lastReportedPage) {
                lastReportedPage = pageIndex
                onPageChanged?.invoke(pageIndex)
            }
            if (top + pageH < 0 || top > height) {
                column++
                if (column >= cols) {
                    column = 0
                    left = startLeft
                    top += pageH + 4f
                } else {
                    left += pageW + 4f
                }
                continue
            }
            if (zoom < 0.55f || scaling) {
                var bitmap = pageBitmaps[pageIndex]
                if (bitmap == null) {
                    bitmap = renderPageBitmap(page, res, s)
                    if (pageBitmaps.size > 40) pageBitmaps.clear()
                    pageBitmaps[pageIndex] = bitmap
                }
                canvas.drawBitmap(
                    bitmap, null,
                    RectF(left, top, left + pageW, top + pageH), paint
                )
                column++
                if (column >= cols) {
                    column = 0
                    left = startLeft
                    top += pageH + 4f
                } else {
                    left += pageW + 4f
                }
                continue
            }
            canvas.drawRect(left + 2f, top + 4f, left + pageW + 2f, top + pageH + 4f, shadowPaint)
            canvas.drawRect(left, top, left + pageW, top + pageH, pagePaint)
            canvas.drawRect(left, top, left + pageW, top + pageH, borderPaint)
            // Gambar isi halaman dalam satuan pt asli lalu skala kanvasnya.
            // Cara ini posisi huruf stabil saat zoom, tidak bergeser-geser.
            canvas.save()
            canvas.translate(left, top)
            canvas.scale(s, s)

            if (headerText.isNotEmpty()) {
                paint.color = Color.GRAY
                paint.textSize = 9f
                paint.typeface = android.graphics.Typeface.create(android.graphics.Typeface.SERIF, android.graphics.Typeface.ITALIC)
                paint.textAlign = Paint.Align.CENTER
                canvas.drawText(headerText, res.pageWidthPt / 2f, 30f, paint)
                paint.textAlign = Paint.Align.LEFT
            }
            if (footerText.isNotEmpty()) {
                paint.color = Color.GRAY
                paint.textSize = 9f
                paint.typeface = android.graphics.Typeface.create(android.graphics.Typeface.SERIF, android.graphics.Typeface.ITALIC)
                paint.textAlign = Paint.Align.CENTER
                canvas.drawText(footerText, res.pageWidthPt / 2f, res.pageHeightPt - 24f, paint)
                paint.textAlign = Paint.Align.LEFT
            }

            for (image in page.images) {
                if (top + (image.y + image.height) * s < 0 || top + image.y * s > height) continue
                val cacheKey = System.identityHashCode(image.block)
                val bitmap = synchronized(bitmapCache) { bitmapCache[cacheKey] }
                if (bitmap == null) {
                    // Belum siap: kotak abu-abu dulu, decode di background.
                    requestBitmap(image.block)
                    paint.color = Color.rgb(240, 240, 240)
                    canvas.drawRect(
                        image.x, image.y,
                        image.x + image.width, image.y + image.height, paint
                    )
                    paint.color = Color.BLACK
                    continue
                }
                val rect = RectF(
                    image.x, image.y,
                    image.x + image.width, image.y + image.height
                )
                canvas.drawBitmap(bitmap, null, rect, paint)
            }

            paint.color = Color.BLACK
            for (line in page.lines) {
                val lineTop = top + (line.y - line.height) * s
                if (lineTop > height || top + line.y * s < 0) continue
                for (segment in line.segments) {
                    paint.textSize = segment.sizePt
                    paint.typeface = LayoutEngine.typefaceFor(
                        Run(segment.text, segment.bold, segment.italic, segment.underline, segment.sizePt, segment.font)
                    )
                    paint.isUnderlineText = segment.underline
                    canvas.drawText(segment.text, segment.x, line.y, paint)
                }
            }
            paint.isUnderlineText = false

            // Kursor teks berkedip di posisi edit.
            if (cursorBlockIndex >= 0 && cursorVisible) {
                for (line in page.lines) {
                    if (line.blockIndex != cursorBlockIndex) continue
                    for (segment in line.segments) {
                        val segStart = segment.offsetInBlock
                        val segEnd = segStart + segment.text.length
                        if (cursorOffset in segStart..segEnd) {
                            paint.textSize = segment.sizePt
                            paint.typeface = LayoutEngine.typefaceFor(
                                Run(segment.text, segment.bold, segment.italic, segment.underline, segment.sizePt, segment.font)
                            )
                            val before = segment.text.substring(0, cursorOffset - segStart)
                            val cx = segment.x + paint.measureText(before)
                            val cy = line.y
                            paint.color = Color.rgb(43, 87, 154)
                            paint.strokeWidth = 2f / s
                            canvas.drawLine(cx, cy - segment.sizePt, cx, cy + 3f, paint)
                            paint.color = Color.BLACK
                        }
                    }
                }
            }
            canvas.restore()
            column++
            if (column >= cols) {
                column = 0
                left = startLeft
                top += pageH + 4f
            } else {
                left += pageW + 4f
            }
        }
    }

    /** Gambar satu halaman jadi bitmap kecil untuk zoom jauh. */
    private fun renderPageBitmap(
        page: LayoutEngine.Page,
        res: LayoutEngine.Result,
        s: Float
    ): android.graphics.Bitmap {
        val w = max(1, (res.pageWidthPt * s).toInt())
        val h = max(1, (res.pageHeightPt * s).toInt())
        val bitmap = android.graphics.Bitmap.createBitmap(
            w, h, android.graphics.Bitmap.Config.ARGB_8888
        )
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.WHITE)
        canvas.scale(s, s)
        if (headerText.isNotEmpty()) {
            paint.color = Color.GRAY
            paint.textSize = 9f
            paint.typeface = android.graphics.Typeface.create(
                android.graphics.Typeface.SERIF, android.graphics.Typeface.ITALIC
            )
            paint.textAlign = Paint.Align.CENTER
            canvas.drawText(headerText, res.pageWidthPt / 2f, 30f, paint)
            paint.textAlign = Paint.Align.LEFT
        }
        for (image in page.images) {
            val cacheKey = System.identityHashCode(image.block)
            val imageBitmap = synchronized(bitmapCache) { bitmapCache[cacheKey] }
            if (imageBitmap == null) {
                requestBitmap(image.block)
            } else {
                canvas.drawBitmap(
                    imageBitmap, null,
                    RectF(image.x, image.y, image.x + image.width, image.y + image.height),
                    paint
                )
            }
        }
        paint.color = Color.BLACK
        for (line in page.lines) {
            for (segment in line.segments) {
                paint.textSize = segment.sizePt
                paint.typeface = LayoutEngine.typefaceFor(
                    Run(segment.text, segment.bold, segment.italic, segment.underline, segment.sizePt, segment.font)
                )
                paint.isUnderlineText = segment.underline
                canvas.drawText(segment.text, segment.x, line.y, paint)
            }
        }
        paint.isUnderlineText = false
        return bitmap
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        parent?.requestDisallowInterceptTouchEvent(true)
        scaleDetector.onTouchEvent(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                scroller.forceFinished(true)
                velocityTracker?.recycle()
                velocityTracker = VelocityTracker.obtain()
                velocityTracker?.addMovement(event)
                lastTouchX = event.x
                lastTouchY = event.y
                downX = event.x
                downY = event.y
                downTime = event.eventTime
            }
            MotionEvent.ACTION_MOVE -> {
                velocityTracker?.addMovement(event)
                if (event.pointerCount == 1 && !scaleDetector.isInProgress) {
                    val dx = event.x - lastTouchX
                    val dy = event.y - lastTouchY
                    scrollOffsetY = (scrollOffsetY - dy).coerceIn(
                        0f, max(0f, contentHeight() - height)
                    )
                    if (zoom > 1f) {
                        panX += dx
                        val res0 = result
                        if (res0 != null) {
                            val pageW0 = res0.pageWidthPt * scale()
                            val limit = max(0f, (pageW0 - width) / 2f + 24f)
                            panX = panX.coerceIn(-limit, limit)
                        }
                    }
                    invalidate()
                }
                lastTouchX = event.x
                lastTouchY = event.y
            }
            MotionEvent.ACTION_UP -> {
                val moved = kotlin.math.hypot(event.x - downX, event.y - downY)
                val duration = event.eventTime - downTime
                if (moved < 24f && duration < 400 && !scaleDetector.isInProgress) {
                    handleTap(event.x, event.y)
                } else if (!scaleDetector.isInProgress) {
                    // Lemparan jari: halaman meluncur lalu melambat sendiri.
                    velocityTracker?.addMovement(event)
                    velocityTracker?.computeCurrentVelocity(1000)
                    val velocityY = velocityTracker?.yVelocity ?: 0f
                    val velocityX = velocityTracker?.xVelocity ?: 0f
                    val maxScroll = max(0f, contentHeight() - height)
                    val limitX = if (zoom > 1f) {
                        val res0 = result
                        if (res0 != null) max(0f, (res0.pageWidthPt * scale() - width) / 2f + 24f) else 0f
                    } else 0f
                    scroller.fling(
                        panX.toInt(), scrollOffsetY.toInt(),
                        velocityX.toInt(), (-velocityY).toInt(),
                        (-limitX).toInt(), limitX.toInt(),
                        0, maxScroll.toInt()
                    )
                    invalidate()
                }
                velocityTracker?.recycle()
                velocityTracker = null
                performClick()
            }
            MotionEvent.ACTION_CANCEL -> {
                velocityTracker?.recycle()
                velocityTracker = null
            }
        }
        return true
    }

    private fun handleTap(tapX: Float, tapY: Float) {
        val res = result ?: return
        val s = scale()
        val pageW = res.pageWidthPt * s
        val pageH = res.pageHeightPt * s
        val cols = columns(pageW)
        val gridW = cols * pageW + (cols - 1) * 4f
        val startLeft = if (cols > 1) (width - gridW) / 2f else (width - pageW) / 2f + panX
        var left = startLeft
        var top = 4f - scrollOffsetY
        var column = 0
        for ((pageIndex, page) in res.pages.withIndex()) {
            if (tapY in top..(top + pageH) && tapX in left..(left + pageW)) {
                if (zoom < 0.55f) {
                    // Zoom masuk ke halaman yang diketuk: scroll harus
                    // dihitung ulang dalam skala baru, kalau tidak posisi
                    // lama (skala kecil) mendarat di halaman yang jauh
                    // lebih awal.
                    val frac = ((tapY - top) / pageH).coerceIn(0f, 1f)
                    zoom = 1f
                    panX = 0f
                    val newPageH = res.pageHeightPt * scale()
                    scrollOffsetY = (4f + pageIndex * (newPageH + 16f) +
                        frac * newPageH - tapY)
                        .coerceIn(0f, max(0f, contentHeight() - height))
                    onZoomChanged?.invoke(100)
                    invalidate()
                    return
                }
                val yPt = (tapY - top) / s
                val line = page.lines.minByOrNull { kotlin.math.abs(it.y - yPt) } ?: return
                val xPt = (tapX - left) / s
                var bestOffset = line.segments.firstOrNull()?.offsetInBlock ?: 0
                var bestDistance = Float.MAX_VALUE
                for (segment in line.segments) {
                    paint.textSize = segment.sizePt
                    paint.typeface = LayoutEngine.typefaceFor(
                        Run(segment.text, segment.bold, segment.italic, segment.underline, segment.sizePt, segment.font)
                    )
                    for (i in 0..segment.text.length) {
                        val cx = segment.x + paint.measureText(segment.text.substring(0, i))
                        val distance = kotlin.math.abs(cx - xPt)
                        if (distance < bestDistance) {
                            bestDistance = distance
                            bestOffset = segment.offsetInBlock + i
                        }
                    }
                }
                cursorBlockIndex = line.blockIndex
                cursorOffset = bestOffset
                cursorVisible = true
                invalidate()
                showKeyboard()
                onCursor?.invoke(line.blockIndex, bestOffset)
                return
            }
            column++
            if (column >= cols) {
                column = 0
                left = startLeft
                top += pageH + 4f
            } else {
                left += pageW + 4f
            }
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        postDelayed(object : Runnable {
            override fun run() {
                cursorVisible = !cursorVisible
                if (visibility == VISIBLE && cursorBlockIndex >= 0) invalidate()
                postDelayed(this, 530)
            }
        }, 530)
    }

    override fun computeScroll() {
        if (scroller.computeScrollOffset()) {
            panX = scroller.currX.toFloat()
            scrollOffsetY = scroller.currY.toFloat()
            invalidate()
        }
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }
}
