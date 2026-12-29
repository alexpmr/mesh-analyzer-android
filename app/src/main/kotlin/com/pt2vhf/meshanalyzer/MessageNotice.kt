package com.pt2vhf.meshanalyzer

import android.Manifest.permission.POST_NOTIFICATIONS
import android.annotation.SuppressLint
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
import com.pt2vhf.meshanalyzer.core.NodeFacts
import com.pt2vhf.meshanalyzer.core.Problem
import com.pt2vhf.meshanalyzer.core.Trouble
import com.pt2vhf.meshanalyzer.core.isCalled
import com.pt2vhf.meshanalyzer.core.nodeId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext

private const val CHANNEL = "messages"

// Android does not let an app change the sound of a kind of notice, so the silent ones are another kind.
private const val QUIET_CHANNEL = "messages_quiet"
private const val MENTION_CHANNEL = "mentions"
private const val TROUBLE_CHANNEL = "network"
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
    val (names, channel) = withContext(Dispatchers.IO) {
        val nodes = store.nodes().associateBy { it.num }
        nodes to when (val talk = message.talk) {
            is Talk.Channel -> store.channels(own)[talk.index]?.name?.ifEmpty { null } ?: talk.index.toString()
            // In a room it is someone else who writes.
            is Talk.Private -> talk.node.takeIf { it != message.from }?.let(nodes::titleOf)
        }
    }
    val text = if (message.isReaction) getString(R.string.reacted, message.text) else message.text
    val sender = names[message.from]?.longName ?: nodeId(message.from)
    val isMention = channel != null && app.settings.alertMention.on.value && isCalled(message.text, listOf(names[own]?.longName, names[own]?.shortName))
    val manager = getSystemService(NotificationManager::class.java)
    val hasSound = (if (message.talk is Talk.Private) app.settings.soundPrivate else app.settings.soundChannel).on.value
    val kind = if (isMention) NotificationChannel(MENTION_CHANNEL, getString(R.string.notice_mentions), NotificationManager.IMPORTANCE_DEFAULT)
    else if (hasSound) NotificationChannel(CHANNEL, getString(R.string.messages), NotificationManager.IMPORTANCE_DEFAULT)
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
            .setContentTitle(if (channel == null) sender else getString(if (isMention) R.string.sender_called_you else R.string.sender_in_channel, sender, channel))
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setAutoCancel(true)
            // Who wrote what stays off a locked screen.
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setContentIntent(PendingIntent.getActivity(this, 0, open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
            .build(),
    )
}

/** Tells of something that went wrong in the network. */
@SuppressLint("MissingPermission") // Asked for right here, in a way that lint does not follow.
fun Context.notifyProblem(problem: Problem, names: Map<Int, NodeFacts>, channelUse: Float?) {
    if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(this, POST_NOTIFICATIONS) != PERMISSION_GRANTED) return
    val node = names[problem.node]
    val name = names.titleOf(problem.node)
    val (title, text) = when (problem.trouble) {
        Trouble.SILENT -> getString(R.string.alert_silent, name) to node?.heardAt?.let { getString(R.string.alert_silent_text, ago(it)) }
        Trouble.BATTERY -> getString(R.string.alert_battery, name) to node?.battery?.let { getString(R.string.alert_battery_text, it) }
        Trouble.BUSY -> getString(R.string.alert_busy) to channelUse?.let { getString(R.string.alert_busy_text, it) }
    }
    val manager = getSystemService(NotificationManager::class.java)
    manager.createNotificationChannel(NotificationChannel(TROUBLE_CHANNEL, getString(R.string.notice_network), NotificationManager.IMPORTANCE_DEFAULT))
    manager.notify(
        problem.toString(),
        3,
        NotificationCompat.Builder(this, TROUBLE_CHANNEL)
            .setSmallIcon(R.drawable.ic_nodes)
            .setContentTitle(title)
            .setContentText(text)
            .setAutoCancel(true)
            .setContentIntent(PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE))
            .build(),
    )
}

/** Takes off the notice of a problem that is over. */
fun Context.dismissProblem(problem: Problem) = getSystemService(NotificationManager::class.java).cancel(problem.toString(), 3)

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
