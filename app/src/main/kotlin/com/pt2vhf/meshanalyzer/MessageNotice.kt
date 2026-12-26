package com.pt2vhf.meshanalyzer

import android.Manifest.permission.POST_NOTIFICATIONS
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager.PERMISSION_GRANTED
import android.os.Build
import androidx.compose.runtime.saveable.Saver
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.pt2vhf.meshanalyzer.core.nodeId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext

private const val CHANNEL = "messages"

// Android does not let an app change the sound of a kind of notice, so the silent ones are another kind.
private const val QUIET_CHANNEL = "messages_quiet"
private const val EXTRA_CHANNEL = "talk_channel"
private const val EXTRA_NODE = "talk_node"

/** The conversation on screen, whose messages need no notice. */
val openTalk = MutableStateFlow<Talk?>(null)

private val Talk.tag get() = when (this) {
    is Talk.Channel -> "channel $index"
    is Talk.Private -> "node $node"
}

/** Tells of [message], which came to the radio [own]. The later one in a conversation takes the place of the one before. */
suspend fun Context.notifyMessage(message: Message, own: Int) {
    if (openTalk.value == message.talk) return
    if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(this, POST_NOTIFICATIONS) != PERMISSION_GRANTED) return
    val app = applicationContext as AnalyzerApp
    val store = app.mesh
    val (sender, channel) = withContext(Dispatchers.IO) {
        val node = store.nodes().find { it.num == message.from }
        (node?.longName ?: nodeId(message.from)) to (message.talk as? Talk.Channel)?.let { store.channels(own)[it.index] ?: it.index.toString() }
    }
    val manager = getSystemService(NotificationManager::class.java)
    val hasSound = (if (message.talk is Talk.Private) app.settings.soundPrivate else app.settings.soundChannel).on.value
    val kind = if (hasSound) NotificationChannel(CHANNEL, getString(R.string.messages), NotificationManager.IMPORTANCE_DEFAULT)
    else NotificationChannel(QUIET_CHANNEL, getString(R.string.messages_quiet), NotificationManager.IMPORTANCE_DEFAULT).apply { setSound(null, null) }
    manager.createNotificationChannel(kind)
    val open = Intent(this, MainActivity::class.java).setAction(message.talk.tag).apply {
        when (val talk = message.talk) {
            is Talk.Channel -> putExtra(EXTRA_CHANNEL, talk.index)
            is Talk.Private -> putExtra(EXTRA_NODE, talk.node)
        }
    }
    manager.notify(
        message.talk.tag,
        2,
        NotificationCompat.Builder(this, kind.id)
            .setSmallIcon(R.drawable.ic_message)
            .setContentTitle(if (channel == null) sender else getString(R.string.sender_in_channel, sender, channel))
            .setContentText(message.text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(message.text))
            .setAutoCancel(true)
            // Who wrote what stays off a locked screen.
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setContentIntent(PendingIntent.getActivity(this, 0, open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
            .build(),
    )
}

/** The conversation that a tapped notice is about. */
fun Intent.talk(): Talk? = when {
    hasExtra(EXTRA_CHANNEL) -> Talk.Channel(getIntExtra(EXTRA_CHANNEL, 0))
    hasExtra(EXTRA_NODE) -> Talk.Private(getIntExtra(EXTRA_NODE, 0))
    else -> null
}

/** Keeps the open conversation when Android closes and opens the screen again. */
val TalkSaver = Saver<Talk?, List<Int>>(
    save = { talk ->
        when (talk) {
            is Talk.Channel -> listOf(0, talk.index)
            is Talk.Private -> listOf(1, talk.node)
            null -> null
        }
    },
    restore = { (kind, num) -> if (kind == 0) Talk.Channel(num) else Talk.Private(num) },
)

fun Context.dismissNotice(talk: Talk) = getSystemService(NotificationManager::class.java).cancel(talk.tag, 2)
