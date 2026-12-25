package com.pt2vhf.meshanalyzer

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private const val SITE = "https://www.pt2vhf.com"
private const val APP_PAGE = "https://www.pt2vhf.com/mesh"

// The colours of the opening box of PT2VHF Mesh Analyzer for Windows.
private val BACKDROP = Color(0xD6040A11)
private val BOX = Color(0xFF081323)
private val EDGE = Color(0xFF33506C)
private val LINK = Color(0xFF6CC7FF)
private val BUTTON = Color(0xFF183047)

/**
 * The opening screen, as in the Windows version: the PT2VHF banner, which opens the site, the app's name and version, and
 * a button to close it. It stays until closed, and covers what is under it, which can already be working.
 */
@Composable
fun Splash(onEnd: () -> Unit) {
    val links = LocalUriHandler.current
    BackHandler(onBack = onEnd)
    Box(
        Modifier.fillMaxSize().background(BACKDROP).pointerInput(Unit) {
            awaitPointerEventScope { while (true) awaitPointerEvent() }
        }.safeDrawingPadding().padding(12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            Modifier.widthIn(max = 1000.dp).clip(RoundedCornerShape(10.dp)).background(BOX)
                .border(BorderStroke(1.dp, EDGE), RoundedCornerShape(10.dp)).verticalScroll(rememberScrollState())
                .padding(start = 12.dp, top = 12.dp, end = 12.dp, bottom = 14.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Image(
                painterResource(R.drawable.welcome_banner),
                contentDescription = stringResource(R.string.splash_banner),
                Modifier.fillMaxWidth().aspectRatio(1200f / 675f).clip(RoundedCornerShape(8.dp))
                    .clickable { links.openUri(SITE) },
                contentScale = ContentScale.Fit,
            )
            FlowRow(
                Modifier.padding(top = 10.dp, bottom = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
            ) {
                Text(
                    stringResource(R.string.splash_site),
                    Modifier.alignByBaseline().clickable { links.openUri(APP_PAGE) },
                    color = LINK,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    textDecoration = TextDecoration.Underline,
                )
                Text(
                    "${stringResource(R.string.app_name)} v${BuildConfig.VERSION_NAME}",
                    Modifier.alignByBaseline(),
                    color = Color(0xFFB4C7E5),
                    fontSize = 13.sp,
                )
                Text("(${BuildConfig.BUILT_ON})", Modifier.alignByBaseline(), color = Color(0xFFB4C7E5), fontSize = 10.sp)
            }
            Button(
                onClick = onEnd,
                Modifier.widthIn(min = 120.dp),
                colors = ButtonDefaults.buttonColors(BUTTON, Color.White),
                border = BorderStroke(1.dp, EDGE),
            ) { Text(stringResource(R.string.close)) }
        }
    }
}
