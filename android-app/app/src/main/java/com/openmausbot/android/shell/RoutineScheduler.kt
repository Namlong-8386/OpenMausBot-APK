package com.openmausbot.android.shell

import android.Manifest
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.openmausbot.android.OpenMausApp
import com.openmausbot.android.R
import com.openmausbot.android.ai.AgentRunner
import com.openmausbot.android.data.MausDatabase
import com.openmausbot.android.data.OpenMausFeaturesStore
import com.openmausbot.android.data.RoutineItem
import com.openmausbot.android.ui.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.Collections

/**
 * Background scheduler hosted inside ShellService.
 * Periodically inspects enabled RoutineItems in SQLite, runs due routines via AgentRunner,
 * and posts Android notifications with the resulting AI summary.
 */
class RoutineScheduler(
    private val context: Context
) {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val inFlight = Collections.synchronizedSet(HashSet<String>())

    private val db by lazy { MausDatabase(appContext) }
    private val features by lazy { OpenMausFeaturesStore(db) }
    private val shellExecutor by lazy { NativeShellExecutor(appContext) }
    private val agentRunner by lazy {
        AgentRunner(db = db, shell = shellExecutor, features = features)
    }

    private var loopJob: Job? = null

    private val _isRunning = MutableStateFlow(false)
    val isRunning: StateFlow<Boolean> = _isRunning.asStateFlow()

    private val _lastTickAt = MutableStateFlow(0L)
    val lastTickAt: StateFlow<Long> = _lastTickAt.asStateFlow()

    fun start() {
        if (loopJob?.isActive == true) return
        _isRunning.value = true
        loopJob = scope.launch {
            // Brief initial delay so MainActivity & DB finish cold startup first
            delay(INITIAL_DELAY_MS)
            while (isActive) {
                try {
                    checkAndRunDueRoutines()
                } catch (t: Throwable) {
                    Log.e(TAG, "Routine scheduler tick failed", t)
                }
                _lastTickAt.value = System.currentTimeMillis()
                delay(POLL_INTERVAL_MS)
            }
        }
    }

    fun triggerCheckNow() {
        scope.launch {
            try {
                checkAndRunDueRoutines()
            } catch (t: Throwable) {
                Log.e(TAG, "Manual routine check failed", t)
            }
            _lastTickAt.value = System.currentTimeMillis()
        }
    }

    fun stop() {
        _isRunning.value = false
        loopJob?.cancel()
        loopJob = null
        try {
            shellExecutor.closeAll()
        } catch (_: Throwable) {
        }
        scope.cancel()
    }

    private fun checkAndRunDueRoutines() {
        val now = System.currentTimeMillis()
        val dueRoutines = features.getRoutines().filter { routine ->
            routine.enabled &&
                routine.intervalMinutes > 0 &&
                (now - routine.lastRunAt) >= routine.intervalMinutes * 60_000L
        }

        for (routine in dueRoutines) {
            if (!inFlight.add(routine.id)) continue
            scope.launch {
                try {
                    executeRoutine(routine)
                } finally {
                    inFlight.remove(routine.id)
                }
            }
        }
    }

    private suspend fun executeRoutine(routine: RoutineItem) {
        try {
            // Background runs cannot show interactive approval cards: non-AUTO/non-AlwaysAllow
            // shell calls are safely declined instead of blocking indefinitely.
            val replies = agentRunner.runRoutineNow(
                routineId = routine.id,
                requestApproval = { false }
            )
            val summary = replies.lastOrNull { !it.isUser }?.content?.trim()
                ?.takeIf { it.isNotEmpty() }
                ?: "Routine đã chạy xong."
            postRoutineNotification(routine, summary)
        } catch (t: Throwable) {
            Log.e(TAG, "Routine ${routine.id} (${routine.name}) failed", t)
            postRoutineNotification(routine, "Lỗi chạy routine: ${t.message ?: t.javaClass.simpleName}")
        }
    }

    private fun postRoutineNotification(routine: RoutineItem, body: String) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                appContext,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) return
        }

        val openIntent = Intent(appContext, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(OpenMausApp.EXTRA_THREAD_ID, routine.threadId)
        }
        val pi = PendingIntent.getActivity(
            appContext,
            routine.id.hashCode(),
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val preview = if (body.length > 220) body.take(217) + "..." else body
        val notification = NotificationCompat.Builder(appContext, OpenMausApp.CHANNEL_ROUTINES)
            .setSmallIcon(R.drawable.ic_terminal)
            .setContentTitle("Routine: ${routine.name}")
            .setContentText(preview)
            .setStyle(NotificationCompat.BigTextStyle().bigText(preview))
            .setAutoCancel(true)
            .setContentIntent(pi)
            .build()

        val manager = appContext.getSystemService(NotificationManager::class.java)
        manager?.notify(NOTIFICATION_ID_BASE + (routine.id.hashCode() and 0x0FFF), notification)
    }

    companion object {
        private const val TAG = "RoutineScheduler"
        private const val INITIAL_DELAY_MS = 10_000L
        private const val POLL_INTERVAL_MS = 30_000L
        private const val NOTIFICATION_ID_BASE = 5000
    }
}
