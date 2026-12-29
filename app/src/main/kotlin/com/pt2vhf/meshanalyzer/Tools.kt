package com.pt2vhf.meshanalyzer

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.pt2vhf.meshanalyzer.core.Area
import com.pt2vhf.meshanalyzer.core.Ground
import com.pt2vhf.meshanalyzer.core.HighPlaces
import com.pt2vhf.meshanalyzer.core.MAX_AREA_KM2
import com.pt2vhf.meshanalyzer.core.MAX_CORNERS
import com.pt2vhf.meshanalyzer.core.MAX_PATH_M
import com.pt2vhf.meshanalyzer.core.MIN_AREA_KM2
import com.pt2vhf.meshanalyzer.core.MIN_CORNERS
import com.pt2vhf.meshanalyzer.core.MIN_PATH_M
import com.pt2vhf.meshanalyzer.core.PathRadio
import com.pt2vhf.meshanalyzer.core.Spot
import com.pt2vhf.meshanalyzer.core.analyzePath
import com.pt2vhf.meshanalyzer.core.highPlaces
import com.pt2vhf.meshanalyzer.core.pathBetween
import com.pt2vhf.meshanalyzer.core.pathM
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val USUAL_ANTENNA_M = 2.0
private const val USUAL_PLACES = 10

/** One end of a link: a node, or any place, which has no [name]. */
data class LinkEnd(val spot: Spot, val name: String? = null, val node: Int? = null)

/** What the two stations are like. [isAssumed] tells that there was no radio to take it from. */
data class LinkSetup(val radio: PathRadio = PathRadio(), val heightA: Double = USUAL_ANTENNA_M, val heightB: Double = USUAL_ANTENNA_M, val isAssumed: Boolean = true)

enum class Doing { NOTHING, ASKING, FAILED }

/** A link being looked at. [picking] is the end that the next tap on the map sets, 0 for A and 1 for B. */
data class LinkWork(
    val ends: List<LinkEnd?> = listOf(null, null),
    val setup: LinkSetup = LinkSetup(),
    val picking: Int? = null,
    val doing: Doing = Doing.NOTHING,
    val ground: List<Double>? = null,
) {
    val spots get() = ends.mapNotNull { it?.spot }
    val distanceM = spots.takeIf { it.size == 2 }?.let { (a, b) -> pathM(a, b) }
    val isTooClose get() = distanceM != null && distanceM < MIN_PATH_M
    val isTooFar get() = distanceM != null && distanceM > MAX_PATH_M
    val isReady get() = distanceM != null && !isTooClose && !isTooFar
    val result = if (isReady && ground != null) analyzePath(distanceM!!, ground, setup.heightA, setup.heightB, setup.radio) else null
}

/** An area where to look for the highest places. [isClosed] once the person has said that it is all drawn. */
data class AreaWork(
    val corners: List<Spot> = emptyList(),
    val isClosed: Boolean = false,
    val count: Int = USUAL_PLACES,
    val doing: Doing = Doing.NOTHING,
    val found: HighPlaces? = null,
) {
    val areaKm2 = if (corners.size < MIN_CORNERS) 0.0 else Ground(corners).areaKm2
    val isTooSmall get() = areaKm2 < MIN_AREA_KM2
    val isTooLarge get() = areaKm2 > MAX_AREA_KM2
    val isReady get() = corners.size >= MIN_CORNERS && !isTooSmall && !isTooLarge
}

/** The tools that work over the map, one at a time. [heights] tells those of the ground, and is only asked once [mayAsk]. */
class Tools(private val scope: CoroutineScope, private val mayAsk: () -> Boolean, private val heights: suspend (List<Spot>) -> List<Double>?) {
    var link by mutableStateOf<LinkWork?>(null)
        private set
    var area by mutableStateOf<AreaWork?>(null)
        private set
    private var job: Job? = null

    val isOpen get() = link != null || area != null

    /** What the next tap on the map is for; null when it is for the map itself. */
    val takesTaps get() = link?.picking != null || area?.isClosed == false

    fun close() {
        job?.cancel()
        link = null
        area = null
    }

    fun openLink(a: LinkEnd?, b: LinkEnd?, setup: LinkSetup) {
        close()
        set(LinkWork(listOf(a, b), setup, if (a == null) 0 else if (b == null) 1 else null))
    }

    fun openArea() {
        close()
        area = AreaWork()
    }

    private fun set(work: LinkWork) {
        job?.cancel()
        link = work.copy(doing = Doing.NOTHING)
        if (work.ground == null && work.isReady && mayAsk()) analyze()
    }

    fun setSetup(setup: LinkSetup) {
        link?.let { set(it.copy(setup = setup)) }
    }

    fun pick(end: Int) {
        link?.let { set(it.copy(picking = end)) }
    }

    fun setEnd(end: Int, to: LinkEnd) {
        val work = link ?: return
        val ends = work.ends.toMutableList().apply { this[end] = to }
        // The other one is next while it is still to be told.
        set(work.copy(ends = ends, ground = null, picking = (1 - end).takeIf { ends[it] == null }))
    }

    /** Asks for the ground between the two ends. */
    fun analyze() {
        val work = link?.takeIf { it.isReady } ?: return
        job?.cancel()
        link = work.copy(doing = Doing.ASKING)
        job = scope.launch {
            val (a, b) = work.spots
            val ground = heights(pathBetween(a, b))
            link = link?.copy(ground = ground, doing = if (ground == null) Doing.FAILED else Doing.NOTHING)
        }
    }

    /** A tap on the map at [spot], where [node] may be. */
    fun tap(spot: Spot, node: LinkEnd?) {
        link?.picking?.let { return setEnd(it, node ?: LinkEnd(spot)) }
        val work = area?.takeIf { !it.isClosed && it.corners.size < MAX_CORNERS } ?: return
        area = work.copy(corners = work.corners + (node?.spot ?: spot))
    }

    /** Moves an end of the link or a corner of the area; only [isDone] is it worth the asking. */
    fun drag(index: Int, spot: Spot, isDone: Boolean) {
        job?.cancel()
        link?.let { work ->
            val moved = work.copy(ends = work.ends.toMutableList().apply { this[index] = LinkEnd(spot) }, ground = null, doing = Doing.NOTHING)
            if (isDone) set(moved) else link = moved
        }
        area?.let { work ->
            area = work.copy(corners = work.corners.toMutableList().apply { this[index] = spot }, found = null, doing = Doing.NOTHING)
            if (isDone && work.isClosed && area!!.isReady && mayAsk()) search()
        }
    }

    fun undo() {
        val work = area ?: return
        job?.cancel()
        // The first one only opens the drawing again.
        area = if (work.isClosed) work.copy(isClosed = false, found = null, doing = Doing.NOTHING) else work.copy(corners = work.corners.dropLast(1))
    }

    /** Takes what is on screen for the area. */
    fun use(view: Area) {
        area = area?.copy(corners = listOf(Spot(view.south, view.west), Spot(view.south, view.east), Spot(view.north, view.east), Spot(view.north, view.west)), found = null)
    }

    fun setCount(count: Int) {
        area = area?.copy(count = count)
    }

    fun search() {
        val work = area?.takeIf { it.isReady } ?: return
        job?.cancel()
        area = work.copy(isClosed = true, doing = Doing.ASKING, found = null)
        job = scope.launch {
            val found = withContext(Dispatchers.Default) { highPlaces(Ground(work.corners), work.count, heights) }
            area = area?.copy(found = found, doing = if (found == null) Doing.FAILED else Doing.NOTHING)
        }
    }
}
