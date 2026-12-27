package com.pt2vhf.meshanalyzer

import com.pt2vhf.meshanalyzer.core.Link as NodeLink
import com.pt2vhf.meshanalyzer.core.LinkKind
import com.pt2vhf.meshanalyzer.core.NodeFacts
import org.junit.Assert.assertEquals
import org.junit.Test

class RadioFinderTest {
    @Test
    fun `radios at hand come before the ones only remembered`() {
        fun radio(address: String, name: String?, link: Link) = FoundRadio(Radio(address, name), link)
        val paired = (1..6).map { radio("00:00:00:00:00:0$it", "Velho${it}_0000", Link.PAIRED) }
        val inUse = radio("99:00:00:00:00:00", "Uso_0000", Link.IN_USE)
        val nearby = radio("FF:00:00:00:00:00", "VHF2_ab12", Link.NEARBY)
        val nameless = radio("AA:00:00:00:00:00", null, Link.NEARBY)
        val cable = radio("usb:10c4:ea60", "CP2102", Link.CABLE)
        assertEquals(listOf(cable, nearby, nameless, inUse) + paired, (paired + inUse + nameless + nearby + cable).inOrder())
    }

    @Test
    fun `a MeshCore radio is known by its name, but not on the cable`() {
        assertEquals(true, Radio("AA:00:00:00:00:00", "MeshCore-PT2VHF").isMeshCore)
        assertEquals(listOf(false, false, false), listOf(Radio("AA:00:00:00:00:00", "VHF2_ab12"), Radio("AA:00:00:00:00:00", null), Radio("usb:10c4:ea60", "MeshCore-X")).map { it.isMeshCore })
    }

    @Test
    fun `the map can show one kind of network only`() {
        val nodes = listOf(NodeFacts(1, null), NodeFacts(2, null, hardware = "HELTEC_V3"), NodeFacts(3, null, hardware = "MeshCore Repetidor"), NodeFacts(4, null, hardware = "MeshCore Companion"))
        val links = listOf(1 to 2, 3 to 4).map { (a, b) -> SeenLink(NodeLink.of(a, b, LinkKind.DIRECT, null)!!, 0, 1) }
        val all = Network(nodes, links, emptyList(), listOf(SeenRoute(0, 1, 2, emptyList())))
        fun of(wanted: MapNetwork) = all.only(wanted).let { shown -> Triple(shown.nodes.map { it.num }, shown.links.size, shown.routes.size) }
        assertEquals(Triple(listOf(1, 2), 1, 1), of(MapNetwork.MESHTASTIC))
        assertEquals(Triple(listOf(3, 4), 1, 0), of(MapNetwork.MESHCORE))
        assertEquals(Triple(listOf(1, 2, 3, 4), 2, 1), of(MapNetwork.ALL))
    }
}
