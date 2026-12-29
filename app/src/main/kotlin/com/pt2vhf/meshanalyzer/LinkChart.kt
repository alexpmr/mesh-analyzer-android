package com.pt2vhf.meshanalyzer

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.pdf.PdfDocument
import android.net.Uri
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.util.Log
import com.pt2vhf.meshanalyzer.core.PathResult
import java.io.IOException
import java.text.DateFormat
import java.util.Date

private const val GROUND = 0xFF8B7355.toInt()
private const val ZONE = 0xFF38BDF8.toInt()
private const val TIGHT = 0xFFEF4444.toInt()

// An A4 page, in points.
internal const val PAGE_WIDTH = 595
internal const val PAGE_HEIGHT = 842
private const val PAGE_MARGIN = 40f
private const val CHART_HEIGHT = 190f

/** The ground, the straight line between the antennas and the zone around it that should be free, for the screen and for paper. */
internal class LinkChart(private val result: PathResult) {
    private val points = result.profile
    val low = points.minOf { minOf(it.groundM, it.lineM) }
    val high = points.maxOf { maxOf(it.groundM, it.lineM + it.fresnelM) }.coerceAtLeast(low + 10)

    fun draw(canvas: Canvas, width: Float, height: Float, unit: Float, isOnPaper: Boolean) {
        fun x(distance: Double) = (distance / result.distanceM * width).toFloat()
        fun y(metres: Double) = (height * (1 - (metres - low) / (high - low))).toFloat()
        fun Path.along(places: List<Pair<Double, Double>>) = places.forEachIndexed { i, (distance, metres) -> if (isEmpty && i == 0) moveTo(x(distance), y(metres)) else lineTo(x(distance), y(metres)) }
        fun zone(share: Double) = Path().apply {
            along(points.map { it.distanceM to it.lineM + share * it.fresnelM })
            along(points.reversed().map { it.distanceM to it.lineM - share * it.fresnelM })
            close()
        }
        val ground = Path().apply {
            along(points.map { it.distanceM to it.groundM })
            lineTo(width, height)
            lineTo(0f, height)
            close()
        }
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        fun fill(path: Path, color: Int, alpha: Int) = canvas.drawPath(path, paint.apply { style = Paint.Style.FILL; this.color = color; this.alpha = alpha })
        fun line(path: Path, color: Int, alpha: Int, thick: Float) = canvas.drawPath(path, paint.apply { style = Paint.Style.STROKE; strokeWidth = thick; this.color = color; this.alpha = alpha })
        canvas.save()
        canvas.clipRect(0f, 0f, width, height)
        fill(zone(1.0), ZONE, 50)
        fill(ground, GROUND, 255)
        line(zone(1.0), ZONE, 150, unit)
        // Six tenths of it are what has to be free.
        line(zone(0.6), ZONE, 255, 1.5f * unit)
        line(Path().apply { along(listOf(points.first(), points.last()).map { it.distanceM to it.lineM }) }, if (isOnPaper) Color.BLACK else Color.WHITE, 255, 2 * unit)
        paint.style = Paint.Style.FILL
        paint.color = TIGHT
        canvas.drawCircle(x(result.worst.distanceM), y(result.worst.groundM), 4 * unit, paint)
        canvas.restore()
    }
}

/** Writes the link to [file] as a page to print; false when it could not. */
internal fun Context.saveLink(file: Uri, work: LinkWork, report: LinkReport): Boolean {
    val document = PdfDocument()
    return try {
        val page = document.startPage(PdfDocument.PageInfo.Builder(PAGE_WIDTH, PAGE_HEIGHT, 1).create())
        drawLink(page.canvas, work, report)
        document.finishPage(page)
        contentResolver.openOutputStream(file, "wt")?.use(document::writeTo) != null
    } catch (e: IOException) {
        Log.w("LinkAnalysis", "Not saved", e)
        false
    } finally {
        document.close()
    }
}

internal fun Context.drawLink(canvas: Canvas, work: LinkWork, report: LinkReport) {
    val width = PAGE_WIDTH - 2 * PAGE_MARGIN
    var top = PAGE_MARGIN
    fun write(text: String, size: Float, isBold: Boolean = false, left: Float = 0f, space: Float = 4f): Float {
        val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            textSize = size
            isFakeBoldText = isBold
        }
        val layout = StaticLayout.Builder.obtain(text, 0, text.length, paint, (width - left).toInt()).setAlignment(Layout.Alignment.ALIGN_NORMAL).build()
        canvas.save()
        canvas.translate(PAGE_MARGIN + left, top)
        layout.draw(canvas)
        canvas.restore()
        return layout.height + space
    }
    top += write(getString(R.string.link_analysis), 18f, isBold = true)
    top += write("${getString(R.string.app_name)} · ${DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date())}", 9f, space = 10f)
    for ((i, end) in work.ends.withIndex()) if (end != null) {
        val place = getString(R.string.place_at, end.spot.lat, end.spot.lon)
        top += write(getString(R.string.link_end_at, "AB"[i].toString(), listOfNotNull(end.name, place).joinToString(" · ")), 11f)
    }
    top += write(report.lines.first(), 14f, isBold = true)
    for (line in report.lines.drop(1)) top += write(line, 11f, space = 10f)
    val chart = LinkChart(work.result!!)
    canvas.save()
    canvas.translate(PAGE_MARGIN, top)
    chart.draw(canvas, width, CHART_HEIGHT, 0.7f, isOnPaper = true)
    canvas.restore()
    top += CHART_HEIGHT + 6
    top += write(getString(R.string.link_chart, chart.low, chart.high) + ". " + getString(R.string.link_legend_paper), 8f, space = 10f)
    for ((name, value) in report.facts) {
        write(name, 10f, isBold = true)
        top += write(value, 10f, left = 170f, space = 5f)
    }
    top += 6
    for (note in report.notes) top += write(note, 9f)
}
