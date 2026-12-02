package com.anand.pbstorage

import android.app.Application
import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.anand.pbstorage.drive.Drive
import com.anand.pbstorage.drive.TransferService
import com.anand.pbstorage.tg.Tg
import java.util.concurrent.TimeUnit

class PbApp : Application() {
    lateinit var prefs: Prefs
    lateinit var tg: Tg
    lateinit var drive: Drive

    override fun onCreate() {
        super.onCreate()
        prefs = Prefs(this)
        tg = Tg(this, prefs)
        drive = Drive(this, prefs, tg)
        TransferService.createChannels(this)
        tg.start()
        drive.start()
        Workers.schedule(this)
    }
}

/** Background jobs: auto-sync of chats, PC changes, and camera backup (every 15 minutes). */
object Workers {
    fun schedule(ctx: Context) {
        val app = ctx.applicationContext as PbApp
        val net = Constraints.Builder()
            .setRequiredNetworkType(if (app.prefs.wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED)
            .build()
        val wm = WorkManager.getInstance(ctx)
        wm.enqueueUniquePeriodicWork("pb-sync", ExistingPeriodicWorkPolicy.UPDATE,
            PeriodicWorkRequestBuilder<SyncWorker>(15, TimeUnit.MINUTES).setConstraints(net).build())
        if (app.prefs.cameraBackup)
            wm.enqueueUniquePeriodicWork("pb-camera", ExistingPeriodicWorkPolicy.UPDATE,
                PeriodicWorkRequestBuilder<CameraWorker>(15, TimeUnit.MINUTES).setConstraints(net).build())
        else wm.cancelUniqueWork("pb-camera")
    }
}

class SyncWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext as PbApp
        if (app.prefs.mainChatId == 0L) return Result.success()
        return try {
            app.drive.awaitReady()
            app.drive.refreshRemote()
            if (app.prefs.autoSync && app.drive.selectedChats() > 0) app.drive.syncChats()
            Result.success()
        } catch (e: Exception) { Result.retry() }
    }
}

class CameraWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext as PbApp
        if (!app.prefs.cameraBackup || app.prefs.mainChatId == 0L) return Result.success()
        return try { app.drive.awaitReady(); app.drive.backupCamera(); Result.success() } catch (e: Exception) { Result.retry() }
    }
}
