package com.pt2vhf.meshanalyzer.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** Where the tiles of the latest picture of the rain are, from what RainViewer says it has; null when there is none. */
fun radarTiles(news: String): String? = runCatching {
    val data = Json.parseToJsonElement(news).jsonObject
    val host = data.getValue("host").jsonPrimitive.content.takeIf { it.startsWith("https://") } ?: return null
    val path = data.getValue("radar").jsonObject.getValue("past").jsonArray.last().jsonObject.getValue("path").jsonPrimitive.content
    "$host$path/256/{z}/{x}/{y}/2/1_1.png"
}.getOrNull()
