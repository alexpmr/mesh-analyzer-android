package com.pt2vhf.meshanalyzer

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.core.graphics.PathParser
import androidx.core.graphics.createBitmap
import com.pt2vhf.meshanalyzer.core.NodeFacts
import com.pt2vhf.meshanalyzer.core.ONLINE_MS
import com.pt2vhf.meshanalyzer.core.isMeshCore

// The marker is drawn on a square of 34, like in the version for computers, with room around it for the ring of the own radio.
private const val SIDE = 34f
private const val SPARE = 4f
const val MARKER_DP = SIDE + 2 * SPARE

private const val BACK = 0xFF142533.toInt()
private const val CORE_BACK = 0xFF4C1D77.toInt()
private const val LINES = 0xFFF0F5F8.toInt()
private const val ONLINE = 0xFF2ECC71.toInt()
private const val AWAY = 0xFFE9A94D.toInt()
private const val OWN = 0xFF38BDF8.toInt()
private const val INTERNET = 0xFFA855F7.toInt()

private fun circle(x: Double, y: Double, r: Double) = "M${x - r} ${y}a$r $r 0 1 0 ${2 * r} 0a$r $r 0 1 0 ${-2 * r} 0Z"

private fun box(x: Int, y: Int, w: Int, h: Int, r: Int) =
    "M${x + r} ${y}h${w - 2 * r}a$r $r 0 0 1 $r ${r}v${h - 2 * r}a$r $r 0 0 1 ${-r} ${r}h${2 * r - w}a$r $r 0 0 1 ${-r} ${-r}v${2 * r - h}a$r $r 0 0 1 $r ${-r}Z"

private const val PIN = "M19 9c0 5-7 12-7 12S5 14 5 9a7 7 0 1 1 14 0Z"

/** The drawings of the version for computers, for what each node is for. They fit a square of 24. */
private val drawings = mapOf(
    "CLIENT" to box(8, 6, 9, 15, 2) + "M10 6V2m1 8h3m-3 4h3m-3 4h1",
    "CLIENT_MUTE" to box(4, 6, 9, 15, 2) + "M6 6V2m1 8h3m6 2 5 6m0-6-5 6",
    "ROUTER" to "m6 21 6-15 6 15M8 17h8M10 12h4M12 3v3M7 3c-3 2-3 5 0 7m10-7c3 2 3 5 0 7",
    "ROUTER_CLIENT" to "m3 20 5-13 5 13M5 16h6M8 4v3M4 4c-2 1-2 4 0 5m8-5c2 1 2 4 0 5" + box(15, 10, 6, 11, 1) + "M17 10V6m0 8h2",
    "REPEATER" to "M3 8h17l-4-4m4 12H3l4 4M4 8l4-4m12 12-4 4M7 12h10",
    "TRACKER" to PIN + circle(12.0, 9.0, 2.5),
    "SENSOR" to "M9 14V5a3 3 0 0 1 6 0v9a5 5 0 1 1-6 0Zm3-8v11m6-11h3m-3 4h2" + circle(12.0, 18.0, 1.0),
    "TAK" to "m12 3 3 6 6 3-6 3-3 6-3-6-6-3 6-3ZM12 8v8m-4-4h8",
    "CLIENT_HIDDEN" to "M2 12s4-6 10-6 10 6 10 6-4 6-10 6-10-6-10-6Zm2 9L20 3" + circle(12.0, 12.0, 3.0),
    "LOST_AND_FOUND" to circle(10.0, 10.0, 6.0) + "M15 15l6 6M10 6v5m0 2v1",
    "TAK_TRACKER" to PIN + "M12 5l1 3 3 1-3 1-1 3-1-3-3-1 3-1Z",
    "ROUTER_LATE" to "m3 20 5-13 5 13M5 16h6M8 3v4M4 4c-2 1-2 4 0 5m8-5c2 1 2 4 0 5" + circle(18.0, 16.0, 5.0) + "M18 13v3l2 1",
    "CLIENT_BASE" to "m2 12 10-8 10 8M5 10v11h14V10M12 4V1M9 14h6m-3-2v7",
)
private const val UNKNOWN = "M12 2l10 10-10 10L2 12ZM9 8a3 3 0 0 1 6 0c0 2-3 2-3 5m0 3v1"

val knownRoles: Set<String> get() = drawings.keys

/** How a node looks on the map, apart from its name. */
data class Marker(val role: String?, val isOnline: Boolean, val isOwn: Boolean, val viaMqtt: Boolean, val isMeshCore: Boolean = false) {
    /** What the map calls the picture. */
    val image get() = "node $role $isOnline $isOwn $viaMqtt $isMeshCore"
}

fun NodeFacts.isOnline(nowMillis: Long) = heardAt?.let { nowMillis - it < ONLINE_MS } == true

fun NodeFacts.marker(own: Int?, nowMillis: Long) =
    // The radio in use is there, even though it does not hear itself.
    Marker(role.takeIf { it in drawings }, isOnline(nowMillis) || num == own, num == own, viaMqtt, isMeshCore)

/** A ring tells whether the node was heard lately; one more, in blue, is the own radio, and a purple dot came over the internet. A MeshCore node has a purple background. */
fun Context.draw(marker: Marker): Bitmap {
    val scale = resources.displayMetrics.density
    val bitmap = createBitmap((MARKER_DP * scale).toInt(), (MARKER_DP * scale).toInt())
    val canvas = Canvas(bitmap)
    canvas.scale(scale, scale)
    canvas.translate(SPARE, SPARE)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    val middle = SIDE / 2
    canvas.drawCircle(middle, middle, 15f, paint.apply { color = if (marker.isMeshCore) CORE_BACK else BACK })
    paint.style = Paint.Style.STROKE
    canvas.drawCircle(middle, middle, 15f, paint.apply { color = if (marker.isOnline) ONLINE else AWAY; strokeWidth = 2.5f })
    if (marker.isOwn) canvas.drawCircle(middle, middle, 18.5f, paint.apply { color = OWN; strokeWidth = 3f })
    canvas.save()
    canvas.translate(5f, 5f)
    paint.apply {
        color = LINES
        strokeWidth = 1.6f
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    canvas.drawPath(PathParser.createPathFromPathData(drawings[marker.role] ?: UNKNOWN), paint)
    canvas.restore()
    if (marker.viaMqtt) {
        canvas.drawCircle(28f, 6f, 5f, paint.apply { style = Paint.Style.FILL; color = INTERNET })
        canvas.drawCircle(28f, 6f, 5f, paint.apply { style = Paint.Style.STROKE; color = Color.WHITE; strokeWidth = 1.2f })
    }
    return bitmap
}
