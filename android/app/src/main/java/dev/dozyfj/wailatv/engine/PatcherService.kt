package dev.dozyfj.wailatv.engine

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.os.PowerManager
import android.os.Process
import android.os.RemoteException
import dev.dozyfj.wailatv.App
import dev.dozyfj.wailatv.MainActivity
import dev.dozyfj.wailatv.Protocol
import dev.dozyfj.wailatv.R
import java.io.File
import java.util.ArrayDeque
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors

/**
 * Сервис патчинга. Работает в отдельном процессе «:patcher» (android:largeHeap="true").
 * Интерфейс общается с ним через Messenger; задача патчинга запускается как foreground-сервис,
 * поэтому переживает сворачивание приложения. Когда задач нет и клиентов нет — процесс завершается,
 * и вся память Apktool/smali/dexlib2 сразу возвращается системе.
 */
class PatcherService : Service() {
    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor { Thread(null, it, "patcher", 64L * 1024 * 1024) }
    private val clients = CopyOnWriteArrayList<Messenger>()
    private val lines = ArrayDeque<String>()
    private var bound = 0

    @Volatile private var runningJob: String? = null
    @Volatile private var pending = 0
    @Volatile private var step = 0
    @Volatile private var percent = 0
    @Volatile private var detail = ""
    private var lastNotify = 0L
    private var wakeLock: PowerManager.WakeLock? = null

    private val incoming = Messenger(Handler(Looper.getMainLooper()) { message ->
        when (message.what) {
            Protocol.MSG_REGISTER -> message.replyTo?.let { client ->
                clients += client
                send(client, Protocol.MSG_SNAPSHOT, snapshot())
            }
            Protocol.MSG_UNREGISTER -> message.replyTo?.let { clients -= it }
            Protocol.MSG_SCAN -> {
                val reply = message.replyTo
                val dir = message.data.getString(Protocol.KEY_BUNDLE_DIR)
                pending++
                worker.execute { scan(dir, reply) }
            }
        }
        true
    })

    override fun onBind(intent: Intent?): IBinder {
        bound++
        return incoming.binder
    }

    override fun onUnbind(intent: Intent?): Boolean {
        bound = 0
        clients.clear()
        main.post(::stopIfIdle)
        return true
    }

    override fun onRebind(intent: Intent?) {
        bound++
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == Protocol.ACTION_PATCH) {
            val dir = intent.getStringExtra(Protocol.EXTRA_JOB_DIR)
            goForeground(notification("Подготовка…", 0, true))
            if (dir != null && runningJob == null) {
                runningJob = File(dir).name
                pending++
                synchronized(lines) { lines.clear() }
                worker.execute { patch(File(dir)) }
            }
        }
        return START_NOT_STICKY
    }

    private fun patch(dir: File) {
        val lock = (getSystemService(POWER_SERVICE) as PowerManager)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "WailaTV:patching").apply { acquire(60 * 60 * 1000L) }
        wakeLock = lock
        var ok = false
        try {
            ok = PatchJob(this, dir, object : PatchJob.Events {
                override fun step(step: Int, detail: String, percent: Int) {
                    this@PatcherService.step = step
                    this@PatcherService.detail = detail
                    this@PatcherService.percent = percent
                    broadcast(Protocol.MSG_PROGRESS, progressBundle())
                    val now = System.currentTimeMillis()
                    if (now - lastNotify > 700 || step == Protocol.STEP_DONE) {
                        lastNotify = now
                        notifyProgress()
                    }
                }

                override fun log(level: String, line: String) {
                    synchronized(lines) {
                        lines.addLast("$level $line")
                        while (lines.size > 300) lines.removeFirst()
                    }
                    broadcast(Protocol.MSG_LOG, Bundle().apply {
                        putString(Protocol.KEY_LEVEL, level)
                        putString(Protocol.KEY_LINE, line)
                    })
                }
            }).run()
        } catch (t: Throwable) {
            App.recordCrash(this, "patcher", t)
        } finally {
            if (lock.isHeld) lock.release()
            wakeLock = null
        }
        val job = dir.name
        main.post {
            runningJob = null
            pending--
            broadcast(Protocol.MSG_DONE, Bundle().apply {
                putString(Protocol.KEY_JOB, job)
                putBoolean(Protocol.KEY_OK, ok)
            })
            finishNotification(ok)
            stopForegroundCompat()
            stopIfIdle()
        }
    }

    private fun scan(dir: String?, reply: Messenger?) {
        val data = Bundle()
        try {
            requireNotNull(dir)
            val count = CatalogWriter.scan(File(dir, "patches.rvp"), File(dir, "catalog.json"))
            data.putBoolean(Protocol.KEY_OK, true)
            data.putString(Protocol.KEY_DETAIL, count.toString())
        } catch (t: Throwable) {
            App.recordCrash(this, "scan", t)
            data.putBoolean(Protocol.KEY_OK, false)
            data.putString(Protocol.KEY_ERROR, t.message ?: t.toString())
        }
        data.putString(Protocol.KEY_BUNDLE_DIR, dir)
        main.post {
            pending--
            reply?.let { send(it, Protocol.MSG_SCAN_DONE, data) }
            stopIfIdle()
        }
    }

    private fun progressBundle() = Bundle().apply {
        putString(Protocol.KEY_JOB, runningJob)
        putInt(Protocol.KEY_STEP, step)
        putString(Protocol.KEY_DETAIL, detail)
        putInt(Protocol.KEY_PERCENT, percent)
    }

    private fun snapshot() = progressBundle().apply {
        putBoolean(Protocol.KEY_RUNNING, runningJob != null)
        putStringArrayList(Protocol.KEY_LINES, synchronized(lines) { ArrayList(lines) })
    }

    private fun broadcast(what: Int, data: Bundle) {
        for (client in clients) send(client, what, data)
    }

    private fun send(client: Messenger, what: Int, data: Bundle) {
        try {
            client.send(Message.obtain(null, what).apply { this.data = data })
        } catch (_: RemoteException) {
            clients -= client
        }
    }

    private fun stopIfIdle() {
        if (runningJob == null && pending <= 0 && bound == 0) stopSelf()
    }

    override fun onDestroy() {
        worker.shutdownNow()
        super.onDestroy()
        // Процесс патчера больше не нужен — отдаём его память системе немедленно.
        if (runningJob == null) main.postDelayed({ Process.killProcess(Process.myPid()) }, 300)
    }

    private fun goForeground(notification: Notification) {
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTIFY_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIFY_ID, notification)
        }
    }

    @Suppress("DEPRECATION")
    private fun stopForegroundCompat() {
        if (Build.VERSION.SDK_INT >= 24) stopForeground(STOP_FOREGROUND_DETACH) else stopForeground(false)
    }

    private fun notifyProgress() {
        val text = Protocol.STEPS[step] + if (detail.isEmpty()) "" else " · $detail"
        main.post {
            if (runningJob != null) {
                getSystemService(NotificationManager::class.java).notify(NOTIFY_ID, notification(text, percent, true))
            }
        }
    }

    private fun finishNotification(ok: Boolean) {
        getSystemService(NotificationManager::class.java).notify(
            NOTIFY_ID,
            notification(if (ok) "APK готов — можно устанавливать" else "Ошибка патчинга — см. журнал", -1, false),
        )
    }

    private fun notification(text: String, progress: Int, ongoing: Boolean): Notification {
        val open = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val builder = Notification.Builder(this, App.CHANNEL_PATCHING)
            .setSmallIcon(R.drawable.ic_stat_patch)
            .setContentTitle("WailaTV")
            .setContentText(text)
            .setContentIntent(open)
            .setOngoing(ongoing)
            .setAutoCancel(!ongoing)
            .setOnlyAlertOnce(true)
        if (progress >= 0) builder.setProgress(100, progress, progress == 0)
        return builder.build()
    }

    companion object {
        const val NOTIFY_ID = 7
    }
}
