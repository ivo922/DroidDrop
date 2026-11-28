package dev.ivo.droiddrop

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.core.app.NotificationCompat
import dev.ivo.droiddrop.core.transfer.BatchSummary
import dev.ivo.droiddrop.core.transfer.Direction
import dev.ivo.droiddrop.core.transfer.TransferOutcome
import dev.ivo.droiddrop.core.transfer.TransferStatus
import java.util.concurrent.atomic.AtomicInteger

/** Progress and completion notifications for file transfers. The connection notification is [Notifications.ID]. */
object TransferNotifications {
    private const val CHANNEL = "transfers"
    private const val INCOMING_ID = 2
    private const val OUTGOING_ID = 3
    private const val RECEIVED_ID = 4 // replaced by the next success (R12)
    private const val SENT_ID = 5
    private const val SENT_SUMMARY_ID = 6 // R6
    private const val RECEIVED_SUMMARY_ID = 7
    private const val FIRST_FAILURE_ID = 100
    private const val EXTRA_RECEIVED_URI = "dev.ivo.droiddrop.extra.RECEIVED_URI"

    private val nextFailureId = AtomicInteger(FIRST_FAILURE_ID)
    @Volatile
    private var lastReceivedUri: String? = null

    fun createChannel(context: Context) {
        context.getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel(CHANNEL, "File transfers", NotificationManager.IMPORTANCE_DEFAULT))
    }

    /** Shows [status], or removes the incoming progress notification when it is null. */
    fun showIncoming(context: Context, status: TransferStatus?) = showProgress(context, INCOMING_ID, status)

    /** Shows [status]; else, when files are [pending] with nothing active (for example while offline), the waiting line. */
    fun showOutgoing(context: Context, status: TransferStatus?, pending: Int, macName: String) {
        if (status != null || pending <= 0) return showProgress(context, OUTGOING_ID, status)
        val notification = base(context, android.R.drawable.stat_sys_upload)
            .setContentTitle("DroidDrop")
            .setContentText(TransferText.waiting(pending, macName))
            .setOngoing(true)
            .setSilent(true)
            .addAction(0, "Cancel", cancelIntent(context))
            .build()
        manager(context).notify(OUTGOING_ID, notification)
    }

    fun cancelProgress(context: Context) {
        manager(context).cancel(INCOMING_ID)
        manager(context).cancel(OUTGOING_ID)
    }

    fun showOutcome(context: Context, outcome: TransferOutcome, macName: String) {
        val (title, body) = TransferText.outcome(outcome, macName)
        val builder = base(context, android.R.drawable.stat_sys_download_done)
            .setContentTitle(title)
            .setContentText(body)
            .setAutoCancel(true)
        val id = when (outcome) {
            is TransferOutcome.Received -> {
                lastReceivedUri = outcome.location
                builder.addExtras(Bundle().apply { putString(EXTRA_RECEIVED_URI, outcome.location) })
                openIntent(context, Uri.parse(outcome.location))?.let(builder::setContentIntent)
                RECEIVED_ID
            }
            is TransferOutcome.Sent -> SENT_ID
            is TransferOutcome.Failed -> nextFailureId.getAndIncrement()
        }
        manager(context).notify(id, builder.build())
    }

    /** One alert for a whole batch, in its own slot (R6). */
    fun showSummary(context: Context, summary: BatchSummary, peerName: String, withRetry: Boolean = summary.retry.isNotEmpty()) {
        val (title, body) = TransferText.summary(summary, peerName)
        val outgoing = summary.direction == Direction.OUTGOING
        val builder = base(context, if (outgoing) android.R.drawable.stat_sys_upload_done else android.R.drawable.stat_sys_download_done)
            .setContentTitle(title)
            .setContentText(body.lineSequence().first())
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setAutoCancel(true)
            .setSilent(summary.silent) // R8
        if (outgoing) {
            if (withRetry) {
                // Only the action retries; a tap or a swipe releases the files.
                val dismiss = retryIntent(context, RetryReceiver.DISMISS, summary.batch)
                builder.setContentIntent(dismiss)
                    .addAction(0, "Retry", retryIntent(context, RetryReceiver.RETRY, summary.batch))
                    .setDeleteIntent(dismiss)
            }
        } else {
            val open = Intent(context, MainActivity::class.java)
                .putExtra(MainActivity.EXTRA_SHOW_RECEIVED, true)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            builder.setContentIntent(PendingIntent.getActivity(context, RECEIVED_SUMMARY_ID, open, PendingIntent.FLAG_IMMUTABLE))
        }
        manager(context).notify(if (outgoing) SENT_SUMMARY_ID else RECEIVED_SUMMARY_ID, builder.build())
    }

    /** False when the user blocked the transfers channel: nothing posted there is seen. */
    fun channelEnabled(context: Context): Boolean =
        manager(context).getNotificationChannel(CHANNEL)?.importance != NotificationManager.IMPORTANCE_NONE

    /** Removes the sender summary, for example a stale Retry after a process start. */
    fun cancelSentSummary(context: Context) = manager(context).cancel(SENT_SUMMARY_ID)

    /** Cancels the single-file received notification if it still points at [uri]. */
    fun cancelReceivedIfMatching(context: Context, uri: Uri) {
        val target = uri.toString()
        val matches = lastReceivedUri == target || runCatching {
            manager(context).activeNotifications.any {
                it.id == RECEIVED_ID && it.notification.extras.getString(EXTRA_RECEIVED_URI) == target
            }
        }.getOrDefault(false)
        if (matches) {
            if (lastReceivedUri == target) lastReceivedUri = null
            manager(context).cancel(RECEIVED_ID)
        }
    }

    /**
     * Explicit broadcast to [RetryReceiver]; the action tells the three entry points apart and [batch] says whose files.
     * The request code is per batch, so an older summary's PendingIntent never carries a newer batch id.
     */
    private fun retryIntent(context: Context, action: String, batch: String): PendingIntent =
        PendingIntent.getBroadcast(
            context,
            batch.hashCode(),
            Intent(context, RetryReceiver::class.java).setAction(action).putExtra(RetryReceiver.EXTRA_BATCH, batch),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

    private fun showProgress(context: Context, id: Int, status: TransferStatus?) {
        if (status == null) return manager(context).cancel(id)
        val icon = if (status.direction == Direction.INCOMING) android.R.drawable.stat_sys_download else android.R.drawable.stat_sys_upload
        val builder = base(context, icon)
            .setContentTitle("DroidDrop")
            .setContentText(TransferText.progress(status))
            .setProgress(TransferText.PROGRESS_MAX, TransferText.progressPermille(status), false)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .setSilent(true)
        if (id == OUTGOING_ID) builder.addAction(0, "Cancel", cancelIntent(context))
        manager(context).notify(id, builder.build())
    }

    /** Explicit broadcast to [CancelSendingReceiver] (R10). */
    private fun cancelIntent(context: Context): PendingIntent =
        PendingIntent.getBroadcast(
            context,
            0,
            Intent(context, CancelSendingReceiver::class.java),
            PendingIntent.FLAG_IMMUTABLE,
        )

    private fun base(context: Context, icon: Int): NotificationCompat.Builder =
        NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(icon)
            .setContentIntent(
                PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE),
            )

    /** Opens the saved file in a viewer. Null when not a content URI or when direct open is blocked (e.g. APK). */
    private fun openIntent(context: Context, uri: Uri): PendingIntent? {
        if (uri.scheme != "content") return null
        val viewIntent = FileViewer.intent(context, uri)
        if (ReceivedFileActions.isBlockedFromDirectOpen("", viewIntent.type)) return null
        return PendingIntent.getActivity(context, uri.hashCode(), viewIntent, PendingIntent.FLAG_IMMUTABLE)
    }

    private fun manager(context: Context) = context.getSystemService(NotificationManager::class.java)
}
