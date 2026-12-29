package com.pt2vhf.meshanalyzer

/** A device with the most power it transmits, in dBm, and the gain of the antenna it comes with, in dBi. The list is that of the version for computers. */
class RadioDevice(val maker: String, val name: String, val powerDbm: Double, val gainDbi: Double)

private fun by(maker: String, vararg devices: Triple<String, Int, Int>) = devices.map { (name, power, gain) -> RadioDevice(maker, name, power.toDouble(), gain.toDouble()) }

val radioDevices: List<RadioDevice> = by(
    "Heltec",
    Triple("WiFi LoRa 32 V3", 22, 2), Triple("WiFi LoRa 32 V4", 28, 2), Triple("Wireless Tracker", 22, 1), Triple("Wireless Stick Lite V3", 22, 2),
    Triple("Wireless Paper", 22, 1), Triple("Mesh Node T114", 22, 1), Triple("Vision Master (T190, E213, E290)", 22, 1), Triple("Capsule Sensor V3", 22, 1),
) + by(
    "LilyGO",
    Triple("T-Beam", 22, 2), Triple("T-Beam Supreme", 22, 2), Triple("T-Echo", 22, 1), Triple("T-Deck, T-Deck Plus", 22, 2), Triple("T3-S3", 22, 2),
    Triple("LoRa32 V2.1 (SX1276)", 20, 2), Triple("T-Watch S3", 22, 0),
) + by(
    "RAKwireless",
    Triple("WisBlock RAK4631", 22, 2), Triple("WisMesh Pocket", 22, 1), Triple("WisMesh Tap", 22, 1), Triple("WisBlock RAK11310", 22, 2), Triple("WisBlock + RAK13302 (1 W)", 30, 3),
) + by(
    "Seeed Studio",
    Triple("SenseCAP T1000-E", 22, 0), Triple("Wio Tracker WM1110", 22, 1), Triple("Wio Tracker L1", 22, 2), Triple("XIAO ESP32S3 + Wio-SX1262", 22, 2), Triple("SenseCAP Indicator", 22, 2),
) + by("B&Q Consulting", Triple("Station G2", 30, 3), Triple("Station G1", 30, 3), Triple("Nano G2 Ultra", 22, 2)) +
    by("Elecrow", Triple("ThinkNode M1", 22, 1), Triple("ThinkNode M2", 22, 2), Triple("CrowPanel Advance", 22, 2)) +
    by("Nordic, Adafruit", Triple("nRF52 Pro-micro (DIY)", 22, 2), Triple("Feather nRF52840 + RFM95", 20, 2)) +
    by("Muzi Works", Triple("R1 Neo", 22, 1)) + by("Ebyte", Triple("E22-900M30S (1 W, DIY)", 30, 3))

/** The usual ways of transmitting: name, spread factor and bandwidth in kHz. */
val radioPresets = listOf(
    Triple("ShortTurbo", 7, 500.0), Triple("ShortFast", 7, 250.0), Triple("ShortSlow", 8, 250.0), Triple("MediumFast", 9, 250.0), Triple("MediumSlow", 10, 250.0),
    Triple("LongFast", 11, 250.0), Triple("LongModerate", 11, 125.0), Triple("LongSlow", 12, 125.0),
    Triple("MeshCore SF8, 62,5 kHz", 8, 62.5), Triple("MeshCore SF10, 250 kHz", 10, 250.0), Triple("MeshCore SF11, 250 kHz", 11, 250.0),
)
