package com.pt2vhf.meshanalyzer

import androidx.annotation.DrawableRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp

/**
 * What each model that nodes tell looks like, by its kind. The drawings of the products belong to Meshtastic and are not free to use, so these
 * are the app's own. A model whose kind is not known for sure gets the neutral one.
 */
private val pictures = mapOf(
    R.drawable.radio_board to """RAK4631 RAK11200 RAK11310 RAK3312 RAK3401 RAK11722 RAK3172 WIO_WM1110 WIO_E5 RPI_PICO RPI_PICO2 RP2040_LORA RP2040_FEATHER_RFM95 NRF52840_PCA10059
        NRF52_PROMICRO_DIY XIAO_NRF52_KIT SEEED_XIAO_S3 HELTEC_HT62 EBYTE_ESP32_S3 ESP32_S3_PICO TLORA_C6 DIY_V1""",
    R.drawable.radio_board_screen to """HELTEC_V1 HELTEC_V2_0 HELTEC_V2_1 HELTEC_V3 HELTEC_V4 HELTEC_V4_R8 HELTEC_WIRELESS_TRACKER HELTEC_WIRELESS_TRACKER_V1_0 HELTEC_WIRELESS_TRACKER_V2
        HELTEC_WIRELESS_PAPER HELTEC_WIRELESS_PAPER_V1_0 HELTEC_MESH_NODE_T114 HELTEC_VISION_MASTER_T190 HELTEC_VISION_MASTER_E213 HELTEC_VISION_MASTER_E290 TLORA_V1 TLORA_V1_1P3
        TLORA_V2 TLORA_V2_1_1P6 TLORA_V2_1_1P8 TLORA_T3_S3 TBEAM TBEAM_V0P7 TBEAM_1_WATT LILYGO_TBEAM_S3_CORE""",
    R.drawable.radio_handheld to "T_ECHO T_ECHO_PLUS T_ECHO_LITE NANO_G1 NANO_G1_EXPLORER NANO_G2_ULTRA CANARYONE THINKNODE_M1 SEEED_WIO_TRACKER_L1 SEEED_WIO_TRACKER_L1_EINK HELTEC_MESH_POCKET HELTEC_MESH_POCKET_V2",
    R.drawable.radio_keyboard to "T_DECK T_DECK_PRO T_LORA_PAGER PICOMPUTER_S3 CHATTER_2 WIPHONE M5STACK_CARDPUTER_ADV",
    R.drawable.radio_touch to "SENSECAP_INDICATOR UNPHONE WISMESH_TAP WISMESH_TAP_V2 CROWPANEL CROWPANEL_P4 MESH_TAB M5STACK_CORE2 M5STACK_CORES3",
    R.drawable.radio_card to "TRACKER_T1000_E WISMESH_TAG T_ECHO_CARD",
    R.drawable.radio_watch to "T_WATCH_S3 T_WATCH_ULTRA",
    R.drawable.radio_station to "STATION_G1 STATION_G2 STATION_G3",
    R.drawable.radio_solar to "SEEED_SOLAR_NODE HELTEC_MESH_SOLAR M5STACK_SOLAR_NODE",
    R.drawable.radio_computer to "PORTDUINO RAK6421",
).flatMap { (picture, models) -> models.split(Regex("\\s+")).map { it to picture } }.toMap()

@DrawableRes
internal fun radioPicture(hardware: String?) = pictures[hardware] ?: R.drawable.radio_unknown

/** Goes beside the name of the model, which says it all to who cannot see it. */
@Composable
fun RadioPicture(hardware: String?, size: Dp, modifier: Modifier = Modifier) = Image(painterResource(radioPicture(hardware)), null, modifier.size(size))
