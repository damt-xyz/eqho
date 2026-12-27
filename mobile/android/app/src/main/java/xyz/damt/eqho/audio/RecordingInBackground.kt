package xyz.damt.eqho.audio

import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import xyz.damt.eqho.MainActivity
import xyz.damt.eqho.R
import xyz.damt.eqho.data.EqhoPreferencesStore
import xyz.damt.eqho.i18n.tr
import java.util.UUID

/** Colour of the Eqho logo in notifications. */
internal const val EQHO_BLUE = 0xFF0078D4.toInt()

/** The recordings of this process, so that a job knows what it waits for. */
internal object RunningRecordings {
    private val running = MutableStateFlow<String?>(null)

    /** Everything this process ever began. Anything else belongs to a process that is gone. */
    private val begun = mutableSetOf<String>()

    fun begin(id: String) {
        synchronized(begun) { begun += id }
        running.value = id
    }

    fun end(id: String) {
        running.compareAndSet(id, null)
    }

    /** Waits until the recording is done. False when it stopped with the process it ran in. */
    suspend fun awaitEnd(id: String): Boolean {
        if (synchronized(begun) { id !in begun }) return false
        running.first { it != id }
        return true
    }
}

/**
 * Lets a recording go on when Eqho is no longer on the screen, and says when its text is ready.
 *
 * Android pauses an app about ten seconds after it left the screen, unless it has a job to do.
 * [RecordingWorker] is that job: it does nothing but wait for the recording. Android may end a
 * job after ten minutes and starts it again a little later; the recording goes on from where it was.
 */
class RecordingInBackground(private val app: Context) {

    companion object {
        private const val WORK_NAME = "recording"
        private const val CHANNEL_ID = "eqho_transcripts"
        private const val NOTIFICATION_ID = 4201

        /** True while Eqho's own screen can be seen: a notification would say nothing new then. */
        @Volatile
        var appOnScreen = false
    }

    fun begin(fileName: String): String {
        val id = UUID.randomUUID().toString()
        RunningRecordings.begin(id)
        // Without the job the recording still works, as long as Eqho stays open.
        runCatching {
            WorkManager.getInstance(app).enqueueUniqueWork(
                WORK_NAME,
                ExistingWorkPolicy.REPLACE,
                OneTimeWorkRequestBuilder<RecordingWorker>()
                    .setInputData(workDataOf(RecordingWorker.KEY_ID to id, RecordingWorker.KEY_FILE to fileName))
                    .build()
            )
        }
        return id
    }

    fun end(id: String) = RunningRecordings.end(id)

    /** Says [title] about the file, unless Eqho is open anyway. */
    fun tell(title: String, fileName: String) {
        if (!appOnScreen) show(title, fileName)
    }

    @SuppressLint("MissingPermission") // Checked by areNotificationsEnabled.
    internal fun show(title: String, fileName: String) {
        val manager = NotificationManagerCompat.from(app)
        if (!manager.areNotificationsEnabled()) return
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, tr("Transcripts"), NotificationManager.IMPORTANCE_DEFAULT)
        )
        val open = Intent(app, MainActivity::class.java)
            .putExtra(MainActivity.EXTRA_INITIAL_TAB, "audio")
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        manager.notify(
            NOTIFICATION_ID,
            NotificationCompat.Builder(app, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_eqho_mark)
                .setColor(EQHO_BLUE)
                .setContentTitle(title)
                .setContentText(fileName)
                .setAutoCancel(true)
                .setContentIntent(
                    PendingIntent.getActivity(
                        app,
                        NOTIFICATION_ID,
                        open,
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                    )
                )
                .build()
        )
    }

    fun clear() = NotificationManagerCompat.from(app).cancel(NOTIFICATION_ID)
}

/** Keeps Android from pausing Eqho while a recording runs. */
class RecordingWorker(appContext: Context, params: WorkerParameters) : CoroutineWorker(appContext, params) {

    companion object {
        const val KEY_ID = "id"
        const val KEY_FILE = "file"
    }

    override suspend fun doWork(): Result {
        val id = inputData.getString(KEY_ID) ?: return Result.success()
        if (!RunningRecordings.awaitEnd(id)) {
            // Android closed Eqho in the middle, so nobody else can say it. Reading the settings sets the language.
            EqhoPreferencesStore(applicationContext).close()
            RecordingInBackground(applicationContext)
                .show(tr("Could not transcribe this audio file."), inputData.getString(KEY_FILE).orEmpty())
        }
        return Result.success()
    }
}
