package com.expenseflow.tracker.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.os.Build
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.core.app.NotificationCompat
import com.expenseflow.tracker.data.UntrackedTransaction
import com.expenseflow.tracker.data.UntrackedTransactionsDb
import com.expenseflow.tracker.parser.TransactionNotificationParser
import com.expenseflow.tracker.util.ChromeLauncher
import java.util.Locale

class TransactionNotificationListener : NotificationListenerService() {

    private lateinit var db: UntrackedTransactionsDb

    override fun onCreate() {
        super.onCreate()
        db = UntrackedTransactionsDb(applicationContext)
        ensureChannel()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn == null) return
        if (sbn.packageName == packageName) return

        val extras = sbn.notification.extras
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()
        val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()
            ?: extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()

        val parsed = TransactionNotificationParser.parse(title, text) ?: return

        val txId = db.insert(
            UntrackedTransaction(
                sourcePackage = sbn.packageName,
                title = parsed.title,
                amount = parsed.amount,
                rawText = parsed.rawText,
                detectedAt = sbn.postTime
            )
        )

        val notes = "Detected from ${sbn.packageName}"
        if (ChromeLauncher.isAutoChromeEnabled(applicationContext)) {
            runCatching {
                ChromeLauncher.openInChrome(applicationContext, parsed.title, parsed.amount, notes)
            }
        }

        postTapToLogNotification(txId.toInt(), parsed.title, parsed.amount, notes)
    }

    private fun postTapToLogNotification(
        notifId: Int,
        title: String,
        amount: Double,
        notes: String
    ) {
        val uri = ChromeLauncher.buildExpenseUri(applicationContext, title, amount, notes)
        val chromeIntent = ChromeLauncher.buildChromeIntent(uri)
        val pendingIntent = PendingIntent.getActivity(
            applicationContext,
            notifId,
            chromeIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val formattedAmt = String.format(Locale.US, "$%.2f", amount)
        val notif = NotificationCompat.Builder(applicationContext, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("Untracked Expense: $formattedAmt")
            .setContentText("$title — Tap to open ExpenseFlow in Chrome")
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setContentIntent(pendingIntent)
            .build()

        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(notifId, notif)
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Untracked Transactions",
                NotificationManager.IMPORTANCE_HIGH
            )
            nm.createNotificationChannel(channel)
        }
    }

    companion object {
        private const val CHANNEL_ID = "expenseflow_untracked"
    }
}
