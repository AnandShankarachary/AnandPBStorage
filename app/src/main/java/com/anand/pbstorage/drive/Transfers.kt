package com.anand.pbstorage.drive

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import com.anand.pbstorage.PbApp
import com.anand.pbstorage.R
import com.anand.pbstorage.ui.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicLong

data class Transfer(
    val id: Long, val kind: Kind, val name: String, val total: Long, val done: Long = 0,
    val files: Int = 1, val filesDone: Int = 0, val state: State = State.RUNNING, val error: String? = null,
) {
    enum class Kind { UP, DOWN }
    enum class State { RUNNING, DONE, FAILED }
}

/** Uploads and downloads in progress (shown on Home and in a notification). */
class Transfers(private val ctx: Context) {
    private val seq = AtomicLong(1)
    private val _list = MutableStateFlow<List<Transfer>>(emptyList())
    val list: StateFlow<List<Transfer>> = _list

    @Synchronized
    fun add(kind: Transfer.Kind, name: String, total: Long, files: Int = 1): Transfer {
        val t = Transfer(seq.getAndIncrement(), kind, name, total, files = files)
        val cur = _list.value
        _list.value = cur.filter { it.state != Transfer.State.RUNNING }.takeLast(5) + cur.filter { it.state == Transfer.State.RUNNING } + t
        TransferService.ensureRunning(ctx)
        return t
    }

    @Synchronized
    fun update(id: Long, done: Long? = null, total: Long? = null, filesDone: Int? = null) {
        _list.value = _list.value.map { if (it.id == id) it.copy(done = done ?: it.done, total = total ?: it.total, filesDone = filesDone ?: it.filesDone) else it }
    }

    @Synchronized
    fun finish(id: Long) {
        val t = _list.value.firstOrNull { it.id == id }
        _list.value = _list.value.map { if (it.id == id) it.copy(state = Transfer.State.DONE, done = it.total, filesDone = it.files) else it }
        if (t != null) TransferService.notifyDone(ctx, t)
    }

    @Synchronized
    fun fail(id: Long, msg: String?) {
        _list.value = _list.value.map { if (it.id == id) it.copy(state = Transfer.State.FAILED, error = msg) else it }
    }

    fun active(): List<Transfer> = _list.value.filter { it.state == Transfer.State.RUNNING }
    fun clearFinished() { _list.value = _list.value.filter { it.state == Transfer.State.RUNNING } }
}

/** Keeps the app alive while files move, with a progress notification. */
class TransferService : Service() {
    companion object {
        const val CHANNEL = "transfers"
        const val CHANNEL_DONE = "transfers_done"
        private const val ID = 7

        fun createChannels(ctx: Context) {
            val nm = ctx.getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(NotificationChannel(CHANNEL, ctx.getString(R.string.notif_channel_transfers), NotificationManager.IMPORTANCE_LOW))
            nm.createNotificationChannel(NotificationChannel(CHANNEL_DONE, ctx.getString(R.string.notif_channel_done), NotificationManager.IMPORTANCE_DEFAULT))
        }

        fun ensureRunning(ctx: Context) {
            try { ctx.startForegroundService(Intent(ctx, TransferService::class.java)) } catch (_: Exception) { /* app in background without permission: work continues while the process lives */ }
        }

        fun notifyDone(ctx: Context, t: Transfer) {
            val app = ctx.applicationContext as PbApp
            if (t.kind != Transfer.Kind.DOWN || !app.prefs.notifyDone) return
            val n = Notification.Builder(ctx, CHANNEL_DONE)
                .setSmallIcon(R.drawable.ic_stat)
                .setContentTitle(ctx.getString(R.string.notif_download_done))
                .setContentText(t.name)
                .setAutoCancel(true)
                .setContentIntent(openApp(ctx))
                .build()
            try { ctx.getSystemService(NotificationManager::class.java).notify(t.id.toInt() + 100, n) } catch (_: SecurityException) {}
        }

        private fun openApp(ctx: Context) = PendingIntent.getActivity(ctx, 0, Intent(ctx, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var job: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startAsForeground(build(emptyList()))
        if (job == null) {
            val transfers = (application as PbApp).drive.transfers
            job = scope.launch {
                transfers.list.collect { all ->
                    val active = all.filter { it.state == Transfer.State.RUNNING }
                    if (active.isEmpty()) { stopForeground(STOP_FOREGROUND_REMOVE); stopSelf() }
                    else getSystemService(NotificationManager::class.java).notify(ID, build(active))
                }
            }
        }
        return START_NOT_STICKY
    }

    private fun startAsForeground(n: Notification) {
        if (Build.VERSION.SDK_INT >= 34) startForeground(ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        else startForeground(ID, n)
    }

    private fun build(active: List<Transfer>): Notification {
        val total = active.sumOf { it.total }.coerceAtLeast(1)
        val done = active.sumOf { it.done }
        val title = when {
            active.isEmpty() -> getString(R.string.notif_preparing)
            active.size == 1 -> active[0].name
            else -> getString(R.string.notif_n_transfers, active.size)
        }
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle(title)
            .setContentText("${Format.bytes(done)} / ${Format.bytes(total)}")
            .setProgress(1000, ((done * 1000) / total).toInt(), active.isEmpty())
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE))
            .build()
    }

    override fun onDestroy() { job?.cancel(); scope.coroutineContext[Job]?.cancel(); super.onDestroy() }
}

object Format {
    fun bytes(b: Long): String {
        if (b <= 0) return "0 B"
        val u = arrayOf("B", "KB", "MB", "GB", "TB")
        var i = 0; var v = b.toDouble()
        while (v >= 1024 && i < u.size - 1) { v /= 1024; i++ }
        return if (i == 0) "$b B" else String.format(java.util.Locale.US, if (v >= 100) "%.0f %s" else "%.1f %s", v, u[i])
    }
}
