package io.github.madooroy.gpssignal.extension

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import io.github.madooroy.gpssignal.Sat
import io.github.madooroy.gpssignal.SatSummary
import io.github.madooroy.gpssignal.SignalLevel
import io.hammerhead.karooext.models.ViewConfig
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * Draws the GPS fields into one bitmap each, the way Pinion's split fields are drawn (one ImageView, nothing set
 * through RemoteViews methods that Android 8 rejects). Karoo's own fonts by name: "relative" for values,
 * "ibm-plex-sans-condensed" for labels. The label sits top right like a native field's title. Background left
 * transparent: Karoo paints the cell. Colour is never the only cue: bars count, words name the level, the sky view
 * uses one shape per constellation and filled (used) vs hollow (tracked).
 */
class GpsFieldRenderer(
    widthPx: Int,
    heightPx: Int,
    private val density: Float,
    textSizeSp: Int,
    private val night: Boolean,
    private val alignment: ViewConfig.Alignment,
) {
    val width = widthPx.coerceAtLeast(1)
    val height = heightPx.coerceAtLeast(1)
    val bitmap: Bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).apply { density = Bitmap.DENSITY_NONE }
    private val canvas = Canvas(bitmap)

    private val fg = if (night) 0xFFFFFFFF.toInt() else 0xFF000000.toInt()
    private val muted = 0xFF888888.toInt()
    private val off = if (night) 0xFF3A3A3A.toInt() else 0xFFD6D6D6.toInt()
    private val faint = if (night) 0xFF2E2E2E.toInt() else 0xFFE2E2E2.toInt()
    private val pad = 4f * density
    private val nativeValuePx = textSizeSp * density

    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create("ibm-plex-sans-condensed", Typeface.NORMAL)
        textSize = (nativeValuePx * 0.35f).coerceIn(12f * density, 20f * density)
        color = fg
    }
    private val valuePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create("relative", Typeface.NORMAL)
        letterSpacing = -0.04f
        color = fg
    }
    private val headerHeight = labelPaint.textSize * 1.9f

    /** Space below the label */
    private val band = RectF(pad, headerHeight, width - pad, height - 3f * density)

    fun levelColor(level: SignalLevel): Int = when (level) {
        SignalLevel.SEARCHING -> muted
        SignalLevel.POOR, SignalLevel.WEAK -> 0xFFEF5B5B.toInt()
        SignalLevel.FAIR -> 0xFFF2B33D.toInt()
        SignalLevel.GOOD, SignalLevel.EXCELLENT -> if (night) 0xFF3ECF6E.toInt() else 0xFF1E9E50.toInt()
    }

    fun label(text: String, right: String? = null) {
        val caps = Rect()
        labelPaint.getTextBounds("GPS", 0, 3, caps)
        val baseline = (headerHeight + caps.height()) / 2f
        labelPaint.color = fg
        labelPaint.textAlign = Paint.Align.RIGHT
        fitted(labelPaint, text.uppercase(), width - pad, baseline, width * (if (right != null) 0.6f else 0.95f))
        if (right != null) {
            labelPaint.color = muted
            labelPaint.textAlign = Paint.Align.LEFT
            fitted(labelPaint, right, pad, baseline, width * 0.35f)
        }
    }

    // ---- GPS Signal: five bars, the level's word, and the signal (or the searching time) below it

    fun signal(level: SignalLevel, detail: String?) {
        label("GPS Signal")
        val barsH = band.height() * 0.8f
        val barsW = min(barsH * 1.15f, width * 0.42f)
        val gap = barsW * 0.08f
        val barW = (barsW - 4 * gap) / 5f
        val left = band.left
        val bottom = band.bottom - band.height() * 0.08f
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        for (i in 0 until 5) {
            val h = barsH * (i + 1) / 5f
            paint.color = if (i < level.bars) levelColor(level) else off
            val x = left + i * (barW + gap)
            canvas.drawRoundRect(x, bottom - h, x + barW, bottom, 2f * density, 2f * density, paint)
        }
        val textLeft = left + barsW + 2f * pad
        val word = word(level)
        val hasDetail = detail != null && band.height() > 40f * density
        val wordH = band.height() * (if (hasDetail) 0.42f else 0.55f)
        valuePaint.color = fg
        val wordBaseline = if (hasDetail) band.top + band.height() * 0.55f else band.centerY() + wordH / 2f
        fitValue(word, band.right - textLeft, wordH)
        drawAligned(valuePaint, word, textLeft, band.right, wordBaseline)
        if (hasDetail) {
            val p = Paint(labelPaint).apply { color = muted; textSize = labelPaint.textSize * 1.05f }
            drawAligned(p, detail!!, textLeft, band.right, band.bottom - band.height() * 0.1f, fit = true)
        }
    }

    fun word(level: SignalLevel) = when (level) {
        SignalLevel.SEARCHING -> "Searching"
        SignalLevel.POOR -> "Poor"
        SignalLevel.WEAK -> "Weak"
        SignalLevel.FAIR -> "Fair"
        SignalLevel.GOOD -> "Good"
        SignalLevel.EXCELLENT -> "Excellent"
    }

    // ---- Satellites: used / in view, constellations below

    fun satellites(used: Int?, inView: Int?, detail: String?) {
        label("Satellites")
        val hasDetail = detail != null && band.height() > 40f * density
        val numH = band.height() * (if (hasDetail) 0.5f else 0.62f)
        val baseline = if (hasDetail) band.top + band.height() * 0.62f else band.centerY() + numH / 2f
        if (used == null || inView == null) {
            placeholder(baseline, numH)
        } else {
            val main = used.toString()
            val rest = "/$inView"
            fitValue(main + rest, band.width(), numH)
            val small = Paint(valuePaint).apply { textSize = valuePaint.textSize * 0.5f; color = muted }
            val total = valuePaint.measureText(main) + small.measureText(rest)
            val x = startX(total)
            valuePaint.color = fg
            valuePaint.textAlign = Paint.Align.LEFT
            canvas.drawText(main, x, baseline, valuePaint)
            small.textAlign = Paint.Align.LEFT
            canvas.drawText(rest, x + valuePaint.measureText(main), baseline, small)
        }
        if (hasDetail) {
            val p = Paint(labelPaint).apply { color = muted }
            drawAligned(p, detail!!, band.left, band.right, band.bottom - band.height() * 0.08f, fit = true)
        }
    }

    // ---- GPS Accuracy: a coloured dot, ±value with its unit, the other unit below

    fun accuracy(main: String?, unit: String?, secondary: String?, dotColor: Int?) {
        label("GPS Accuracy")
        val hasDetail = secondary != null && band.height() > 40f * density
        val numH = band.height() * (if (hasDetail) 0.5f else 0.62f)
        val baseline = if (hasDetail) band.top + band.height() * 0.62f else band.centerY() + numH / 2f
        if (main == null) {
            placeholder(baseline, numH)
            return
        }
        val unitText = " $unit"
        val dotR = numH * 0.16f
        fitValue(main + unitText, band.width() - 4 * dotR, numH)
        val small = Paint(valuePaint).apply { textSize = valuePaint.textSize * 0.5f; color = muted }
        val textW = valuePaint.measureText(main) + small.measureText(unitText)
        val total = 3 * dotR + textW
        val x = startX(total)
        dotColor?.let {
            canvas.drawCircle(x + dotR, baseline - numH / 2f, dotR, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = it })
        }
        valuePaint.color = fg
        valuePaint.textAlign = Paint.Align.LEFT
        canvas.drawText(main, x + 3 * dotR, baseline, valuePaint)
        small.textAlign = Paint.Align.LEFT
        canvas.drawText(unitText, x + 3 * dotR + valuePaint.measureText(main), baseline, small)
        if (hasDetail) {
            val p = Paint(labelPaint).apply { color = muted }
            drawAligned(p, secondary!!, band.left, band.right, band.bottom - band.height() * 0.08f, fit = true)
        }
    }

    // ---- Sky view: horizon and 45 deg rings, north up; one shape per constellation, size = signal,
    //      filled = used in the fix, hollow = tracked; a key of the constellations seen (beside, below or in
    //      the title row, whichever the cell has room for)

    fun sky(sats: List<Sat>) {
        // Key: the constellations being tracked, symbol and name, in a fixed order (GPS first)
        val order = listOf(1, 3, 6, 5, 4, 2, 7)
        val present = sats.filter { it.cn0 > 0f }.map { it.constellation }.distinct()
            .sortedBy { order.indexOf(it).let { i -> if (i < 0) 99 else i } }
        val keyPaint = Paint(labelPaint).apply { color = fg; textAlign = Paint.Align.LEFT; textSize = labelPaint.textSize * 0.95f }
        val sym = keyPaint.textSize * 0.36f
        fun itemWidth(c: Int) = 3.2f * sym + keyPaint.measureText(SatSummary.constellationName(c))
        val itemGap = keyPaint.textSize * 0.9f
        val rowWidth = present.sumOf { itemWidth(it).toDouble() }.toFloat() + itemGap * (present.size - 1).coerceAtLeast(0)
        val rowH = keyPaint.textSize * 1.7f

        // Where the key goes: beside a wide cell's circle, under a tall cell's circle, else in the title row
        val sideRoom = band.width() - min(band.width(), band.height()) >= 70f * density
        val bottomRoom = !sideRoom && present.isNotEmpty() && band.height() - band.width() >= rowH && rowWidth <= band.width()
        val headerRoom = !sideRoom && !bottomRoom && present.isNotEmpty()

        // In the title row the key takes the left side, so the title shrinks to the right
        if (headerRoom) {
            val caps = Rect()
            labelPaint.getTextBounds("GPS", 0, 3, caps)
            val baseline = (headerHeight + caps.height()) / 2f
            val room = width * 0.5f
            if (rowWidth > room) keyPaint.textSize *= room / rowWidth
            drawKeyRow(present, pad, baseline, keyPaint)
            labelPaint.textAlign = Paint.Align.RIGHT
            labelPaint.color = fg
            fitted(labelPaint, "SKY VIEW", width - pad, baseline, width * 0.45f)
        } else {
            label("Sky view")
        }

        val circleArea = if (bottomRoom) RectF(band.left, band.top, band.right, band.bottom - rowH) else band
        val side = min(circleArea.width(), circleArea.height())
        val cx = if (sideRoom) band.right - side / 2f else circleArea.centerX()
        val cy = circleArea.centerY()
        val r = side / 2f - 7f * density
        val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1.5f * density; color = off }
        canvas.drawCircle(cx, cy, r, ring)
        ring.color = faint
        canvas.drawCircle(cx, cy, r / 2f, ring)
        canvas.drawLine(cx - r, cy, cx + r, cy, ring)
        canvas.drawLine(cx, cy - r, cx, cy + r, ring)
        val n = Paint(labelPaint).apply { color = muted; textAlign = Paint.Align.CENTER; textSize = labelPaint.textSize * 0.85f }
        canvas.drawText("N", cx, cy - r - 1.5f * density, n)

        // Strongest last, so they sit on top
        for (sat in sats.sortedBy { it.cn0 }) {
            // A position of exactly 0/0 means the receiver does not know where the satellite is (seen for BeiDou)
            if (sat.elevation <= 0f && sat.azimuth == 0f) continue
            if (sat.elevation < 0f) continue
            val dist = r * (90f - sat.elevation) / 90f
            val a = Math.toRadians(sat.azimuth.toDouble())
            val x = cx + (dist * sin(a)).toFloat()
            val y = cy - (dist * cos(a)).toFloat()
            val tracked = sat.cn0 > 0f
            val size = if (tracked) (2.2f + sat.cn0 / 14f).coerceIn(2.5f, 5.5f) * density * (side / (180f * density)).coerceIn(0.8f, 1.6f)
            else 2f * density
            val color = if (tracked) constellationColor(sat.constellation) else muted
            val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                this.color = color
                style = if (sat.usedInFix) Paint.Style.FILL else Paint.Style.STROKE
                strokeWidth = 1.5f * density
            }
            shape(sat.constellation, x, y, size, p)
        }

        if (bottomRoom) {
            drawKeyRow(present, band.centerX() - rowWidth / 2f, band.bottom - rowH * 0.3f, keyPaint)
        } else if (sideRoom) {
            // One line per constellation, with used / tracked counts, as many lines as the cell has room for
            val lineH = keyPaint.textSize * 1.45f
            var y = band.top + keyPaint.textSize
            for (c in present) {
                if (y > band.bottom) break
                val tracked = sats.filter { it.constellation == c && it.cn0 > 0f }
                shape(c, band.left + sym, y - keyPaint.textSize * 0.35f, sym, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = constellationColor(c) })
                canvas.drawText("${SatSummary.constellationName(c)} ${tracked.count { it.usedInFix }}/${tracked.size}", band.left + 3 * sym, y, keyPaint)
                y += lineH
            }
        }
    }

    /** Symbol and name per constellation on one line, starting at [x] */
    private fun drawKeyRow(constellations: List<Int>, x: Float, baseline: Float, p: Paint) {
        val sym = p.textSize * 0.36f
        val gap = p.textSize * 0.9f
        var cx = x
        for (c in constellations) {
            shape(c, cx + sym, baseline - p.textSize * 0.35f, sym, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = constellationColor(c) })
            val name = SatSummary.constellationName(c)
            canvas.drawText(name, cx + 3.2f * sym, baseline, p)
            cx += 3.2f * sym + p.measureText(name) + gap
        }
    }

    private fun constellationColor(c: Int): Int = when (c) {
        1 -> 0xFF4EA1FF.toInt() // GPS
        3 -> if (night) 0xFFE7E7E7.toInt() else 0xFF6B6B6B.toInt() // GLONASS
        6 -> 0xFFFFB547.toInt() // Galileo
        5 -> 0xFFFF6B8A.toInt() // BeiDou
        4 -> 0xFF3ECF6E.toInt() // QZSS
        else -> 0xFFB48CFF.toInt() // SBAS, NavIC, other
    }

    /**
     * One shape per constellation, so colour is never the only cue: GPS circle, GLONASS diamond, Galileo square,
     * BeiDou triangle, QZSS triangle pointing down, others (SBAS, NavIC) a hexagon
     */
    private fun shape(c: Int, x: Float, y: Float, s: Float, p: Paint) {
        when (c) {
            3 -> canvas.drawPath(Path().apply { moveTo(x, y - s * 1.25f); lineTo(x + s * 1.25f, y); lineTo(x, y + s * 1.25f); lineTo(x - s * 1.25f, y); close() }, p)
            6 -> canvas.drawRect(x - s, y - s, x + s, y + s, p)
            5 -> canvas.drawPath(Path().apply { moveTo(x, y - s * 1.2f); lineTo(x + s * 1.15f, y + s * 0.85f); lineTo(x - s * 1.15f, y + s * 0.85f); close() }, p)
            4 -> canvas.drawPath(Path().apply { moveTo(x, y + s * 1.2f); lineTo(x + s * 1.15f, y - s * 0.85f); lineTo(x - s * 1.15f, y - s * 0.85f); close() }, p)
            1 -> canvas.drawCircle(x, y, s, p)
            else -> canvas.drawPath(Path().apply {
                for (k in 0 until 6) {
                    val a = Math.toRadians(60.0 * k).toFloat()
                    val px = x + s * 1.1f * cos(a)
                    val py = y + s * 1.1f * sin(a)
                    if (k == 0) moveTo(px, py) else lineTo(px, py)
                }
                close()
            }, p)
        }
    }

    // ---- Signal on this ride: one bar per column, height = signal, colour = level; grey stub where there was no fix

    fun strip(title: String, right: String?, columns: List<Double?>, maxColumns: Int) {
        label(title, right)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        val colW = band.width() / maxColumns
        val barW = (colW * 0.75f).coerceAtLeast(1f)
        val bottom = band.bottom - band.height() * 0.05f
        val usable = band.height() * 0.9f
        if (columns.isEmpty()) {
            val t = Paint(labelPaint).apply { color = muted; textAlign = Paint.Align.CENTER }
            canvas.drawText("Waiting for the GPS", band.centerX(), band.centerY() + t.textSize / 3f, t)
            return
        }
        columns.forEachIndexed { i, v ->
            val x = band.left + i * colW
            if (v == null) {
                p.color = off
                canvas.drawRect(x, bottom - 2f * density, x + barW, bottom, p)
            } else {
                // 15 dB-Hz at the floor, 45 at the top
                val f = ((v - 15.0) / 30.0).coerceIn(0.08, 1.0).toFloat()
                p.color = levelColor(SignalLevel.of(v))
                canvas.drawRect(x, bottom - usable * f, x + barW, bottom, p)
            }
        }
    }

    // ---- helpers

    private fun placeholder(baseline: Float, h: Float) {
        valuePaint.color = muted
        fitValue("--", band.width(), h)
        drawAligned(valuePaint, "--", band.left, band.right, baseline)
    }

    /** Value font sized so a digit is [h] tall, smaller if [text] would be wider than [w]; never above Karoo's size */
    private fun fitValue(text: String, w: Float, h: Float) {
        val digit = Rect()
        valuePaint.textSize = 100f
        valuePaint.getTextBounds("0", 0, 1, digit)
        var size = if (digit.height() > 0) 100f * h / digit.height() else h
        size = size.coerceAtMost(nativeValuePx * 1.05f)
        valuePaint.textSize = size
        val tw = valuePaint.measureText(text)
        if (tw > w && tw > 0f) valuePaint.textSize = size * w / tw
    }

    private fun startX(total: Float): Float = when (alignment) {
        ViewConfig.Alignment.LEFT -> band.left
        ViewConfig.Alignment.CENTER -> band.centerX() - total / 2f
        else -> band.right - total
    }

    private fun drawAligned(p: Paint, text: String, left: Float, right: Float, baseline: Float, fit: Boolean = false) {
        val size = p.textSize
        if (fit) {
            val w = p.measureText(text)
            if (w > right - left && w > 0f) p.textSize = size * (right - left) / w
        }
        when (alignment) {
            ViewConfig.Alignment.LEFT -> { p.textAlign = Paint.Align.LEFT; canvas.drawText(text, left, baseline, p) }
            ViewConfig.Alignment.CENTER -> { p.textAlign = Paint.Align.CENTER; canvas.drawText(text, (left + right) / 2f, baseline, p) }
            else -> { p.textAlign = Paint.Align.RIGHT; canvas.drawText(text, right, baseline, p) }
        }
        p.textSize = size
    }

    private fun fitted(p: Paint, text: String, x: Float, baseline: Float, maxWidth: Float) {
        val size = p.textSize
        val w = p.measureText(text)
        if (w > maxWidth && w > 0f) p.textSize = size * maxWidth / w
        canvas.drawText(text, x, baseline, p)
        p.textSize = size
    }
}
