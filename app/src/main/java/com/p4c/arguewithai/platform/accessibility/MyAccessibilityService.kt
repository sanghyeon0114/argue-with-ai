package com.p4c.arguewithai.platform.accessibility

import android.accessibilityservice.AccessibilityService
import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityWindowInfo
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.FirebaseAuth
import com.p4c.arguewithai.app.DebugOverlayPrefs
import com.p4c.arguewithai.app.ExperimentMode
import com.p4c.arguewithai.app.ExperimentModePrefs
import com.p4c.arguewithai.app.FeatureFlags
import com.p4c.arguewithai.app.Stage
import com.p4c.arguewithai.app.InterventionPrefs
import com.p4c.arguewithai.intervention.listener.PassiveDetectionResult
import com.p4c.arguewithai.intervention.listener.SMListener
import com.p4c.arguewithai.intervention.prompt.Prompt
import com.p4c.arguewithai.repository.FirestoreSessionRepository
import com.p4c.arguewithai.repository.KeyboardUsageSummary
import com.p4c.arguewithai.repository.ScreenUsageSummary
import com.p4c.arguewithai.repository.SessionId
import com.p4c.arguewithai.repository.profiles.RemoteStageController
import com.p4c.arguewithai.utils.Logger
import com.p4c.arguewithai.utils.SystemTimeProvider
import com.p4c.arguewithai.utils.TimeProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.util.UUID

class MyAccessibilityService (
    private val time: TimeProvider = SystemTimeProvider()
) : AccessibilityService() {
    private var interventionEnabled: Boolean = true
    private lateinit var prefs: SharedPreferences
    private val prompt by lazy { Prompt(applicationContext) }

    companion object {
        private const val NON_PASSIVE_RESET_STREAK = 20
    }

    private var hasIntervened: Boolean = false
    /** 개입까지 필요한 수동적 시청 시간. 실험 모드(사전 실험 5초 / 실험 10분)에서 정해진다. */
    private var passiveThresholdMs: Long = 10 * 60_000L
    private var sessionId: SessionId? = null
    private var wasPassive: Boolean = false
    private var nonPassiveHitStreak: Int = 0
    private var isScreenOn: Boolean = true
    private var screenReceiverRegistered: Boolean = false
    private var debugOverlayEnabled: Boolean = true

    private var firebaseSessionId: SessionId? = null

    // ── 세션 중 passive 시청 시간 누적 ──
    // Tracker 가 판정한 isPassive(DM·Search 등 active 화면은 false)가 true 인 구간만 더한다.
    private var passiveAccumMs: Long = 0L
    private var lastUsageEventMs: Long = 0L
    private var lastUsagePassive: Boolean = false
    private var firebaseSessionStarting: Boolean = false

    private var trackedScreenName: String? = null
    private var trackedScreenStartMs: Long = 0L
    private var trackedScreenLastMs: Long = 0L
    private var trackedScreenDurationMs: Long = 0L
    private val screenVisits = mutableListOf<ScreenUsageSummary>()

    private var trackedKeyboardVisible: Boolean = false
    private var trackedKeyboardStartMs: Long = 0L
    private var trackedKeyboardLastMs: Long = 0L
    private val keyboardVisits = mutableListOf<KeyboardUsageSummary>()

    private val debugOverlay by lazy { ResultDebugOverlay(this) }
    private val sessionRepository by lazy { FirestoreSessionRepository() }
    private val remoteStage by lazy { RemoteStageController(this) }
    private val keyguardManager by lazy { getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager }
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))

    private fun isDeviceLocked(): Boolean {
        return try {
            keyguardManager.isKeyguardLocked
        } catch (e: SecurityException) {
            false
        }
    }

    private val screenStateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                Intent.ACTION_SCREEN_OFF -> {
                    isScreenOn = false
                    closePassiveSpan(time.nowMs()) // 화면이 꺼진 시간은 passive 로 세지 않는다
                    smListener.resetPassive(time.nowMs())
                    Logger.d("screen off")
                }
                Intent.ACTION_SCREEN_ON -> {
                    isScreenOn = true
                    Logger.d("screen on (locked=${isDeviceLocked()})")
                }
                Intent.ACTION_USER_PRESENT -> {
                    closePassiveSpan(time.nowMs())
                    smListener.resetPassive(time.nowMs())
                    remoteStage.ensureAttached()
                    Logger.d("user present (unlocked)")
                }
            }
        }
    }
    private val prefListener =
        SharedPreferences.OnSharedPreferenceChangeListener { sp, key ->
            when (key) {
                "intervention_enabled" -> {
                    interventionEnabled = InterventionPrefs.isEnabled(this)
                    Logger.d("🟢 Intervention enabled = $interventionEnabled")
                }
                ExperimentModePrefs.KEY -> {
                    passiveThresholdMs = ExperimentModePrefs.get(this).passiveThresholdMs
                    Logger.d("🟢 Experiment mode = ${ExperimentModePrefs.get(this).key} (threshold ${passiveThresholdMs}ms)")
                }
                DebugOverlayPrefs.KEY -> {
                    debugOverlayEnabled = DebugOverlayPrefs.isEnabled(this)
                    if (!debugOverlayEnabled) debugOverlay.hide()
                    Logger.d("🟢 Debug overlay enabled = $debugOverlayEnabled")
                }
            }
        }
    private val smListener = SMListener()

    override fun onServiceConnected() {
        super.onServiceConnected()
        prefs = getSharedPreferences("argue_prefs", MODE_PRIVATE).also {
            interventionEnabled = it.getBoolean("intervention_enabled", true)
            it.registerOnSharedPreferenceChangeListener(prefListener)
        }
        debugOverlayEnabled = DebugOverlayPrefs.isEnabled(this)
        passiveThresholdMs = ExperimentModePrefs.get(this).passiveThresholdMs

        FirebaseApp.initializeApp(this)
        if (FirebaseAuth.getInstance().currentUser == null) {
            FirebaseAuth.getInstance().signInAnonymously()
                .addOnSuccessListener { Logger.d("Firebase login ok") }
                .addOnFailureListener { Logger.e("Firebase login fail", it) }
        }
        // 관리자 페이지의 단계 변경 명령 실시간 수신
        remoteStage.start()

        if (!screenReceiverRegistered) {
            val filter = IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_OFF)
                addAction(Intent.ACTION_SCREEN_ON)
                addAction(Intent.ACTION_USER_PRESENT)
            }
            registerReceiver(screenStateReceiver, filter)
            screenReceiverRegistered = true
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        val root = rootInActiveWindow
        if (root == null) {
            return
        }

        val nowMs: Long = time.nowMs()
        val isKeyboardVisible = isImeWindowVisible()
        val result: PassiveDetectionResult? = smListener.onEvent(event, root, nowMs, isKeyboardVisible)
            .takeIf { isScreenOn && !isDeviceLocked() }

        //Logger.d("$result")
        checkUsage(result, nowMs, isKeyboardVisible)
        intervention(result)
        if (debugOverlayEnabled) {
            debugOverlay.show(result, hasIntervened)
        } else {
            debugOverlay.hide()
        }
    }

    private fun isImeWindowVisible(): Boolean {
        return try {
            windows.any { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD }
        } catch (e: SecurityException) {
            false
        }
    }

    private fun checkUsage(result: PassiveDetectionResult?, nowMs: Long, isKeyboardVisible: Boolean) {
        if (result == null) {
            endFirebaseSession(nowMs)
            return
        }

        accumulatePassive(result, nowMs)
        trackScreen(result, nowMs)
        trackKeyboard(isKeyboardVisible, nowMs)

        // 사전 실험 모드에서는 세션 로그를 Firebase 에 남기지 않는다 (실험 모드에서 시작된 세션만 기록)
        if (firebaseSessionId == null && !firebaseSessionStarting && ExperimentModePrefs.isRecording()) {
            firebaseSessionStarting = true
            val app = result.app.label
            // 개입 기능이 꺼진 버전은 모든 세션을 Baseline(1단계)으로 기록한다
            val stage = if (FeatureFlags.INTERVENTIONS_ENABLED) InterventionPrefs.getStage(this).number else Stage.BASELINE.number
            val mode = if (FeatureFlags.INTERVENTIONS_ENABLED) ExperimentModePrefs.get(this).key else ExperimentMode.EXPERIMENT.key
            serviceScope.launch {
                runCatching { sessionRepository.startSession(app, stage, mode) }
                    .onSuccess {
                        firebaseSessionId = it
                        Logger.d("🔥 Firebase session started: ${it.value}")
                    }
                    .onFailure { Logger.e("🔥 Firebase startSession failed", it) }
                firebaseSessionStarting = false
            }
        }
    }

    /** 직전 이벤트가 passive 였으면 그때부터 지금까지를 더하고, 이번 이벤트의 passive 여부를 기억한다. */
    private fun accumulatePassive(result: PassiveDetectionResult, nowMs: Long) {
        closePassiveSpan(nowMs)
        lastUsageEventMs = nowMs
        lastUsagePassive = result.isPassive
    }

    /** 진행 중인 passive 구간을 지금 시점에서 닫는다 (다음 이벤트 전까지는 passive 아님). */
    private fun closePassiveSpan(nowMs: Long) {
        if (lastUsageEventMs > 0 && lastUsagePassive) {
            passiveAccumMs += (nowMs - lastUsageEventMs).coerceAtLeast(0)
        }
        lastUsageEventMs = nowMs
        lastUsagePassive = false
    }

    /** 세션이 끝날 때 누적 passive 시간을 꺼내고 초기화한다. */
    private fun takePassiveMs(nowMs: Long): Long {
        closePassiveSpan(nowMs)
        val total = passiveAccumMs
        passiveAccumMs = 0L
        lastUsageEventMs = 0L
        return total
    }

    private fun endFirebaseSession(nowMs: Long = time.nowMs()) {
        // 기록 중인 세션이 없어도 누적값은 비운다 (다음 세션에 섞이지 않도록)
        val passiveMs = takePassiveMs(nowMs)
        val endingSessionId = firebaseSessionId ?: return
        firebaseSessionId = null
        flushTrackedScreen()
        flushTrackedKeyboard()
        val screensSnapshot = buildScreenUsageSummaries()
        val keyboardSnapshot = buildKeyboardUsageSummaries()

        serviceScope.launch {
            runCatching { sessionRepository.endSession(endingSessionId, passiveMs) }
                .onSuccess { ended ->
                    Logger.d("🔥 Firebase session ended: ${endingSessionId.value} (${ended.durationSec}s, passive ${ended.passiveSec}s)")
                    if (screensSnapshot.isNotEmpty()) {
                        runCatching { sessionRepository.saveScreenUsage(endingSessionId, screensSnapshot) }
                            .onFailure { Logger.e("🔥 Firebase saveScreenUsage failed", it) }
                    }
                    if (keyboardSnapshot.isNotEmpty()) {
                        runCatching { sessionRepository.saveKeyboardUsage(endingSessionId, keyboardSnapshot) }
                            .onFailure { Logger.e("🔥 Firebase saveKeyboardUsage failed", it) }
                    }
                }
                .onFailure { Logger.e("🔥 Firebase endSession failed", it) }
        }
    }

    private fun trackScreen(result: PassiveDetectionResult, nowMs: Long) {
        val screenName = result.screen?.toString() ?: return
        if (screenName != trackedScreenName) {
            flushTrackedScreen()
            trackedScreenName = screenName
            trackedScreenStartMs = nowMs - result.screenMs
        }
        trackedScreenDurationMs = result.screenMs
        trackedScreenLastMs = nowMs
    }

    private fun flushTrackedScreen() {
        val screen = trackedScreenName ?: return
        if (screen != "NONE" && trackedScreenDurationMs > 0) {
            screenVisits.add(
                ScreenUsageSummary(
                    screen = screen,
                    durationMs = trackedScreenDurationMs,
                    startEpochMs = trackedScreenStartMs,
                    endEpochMs = trackedScreenLastMs
                )
            )
        }
        trackedScreenName = null
        trackedScreenStartMs = 0L
        trackedScreenDurationMs = 0L
        trackedScreenLastMs = 0L
    }

    private fun buildScreenUsageSummaries(): List<ScreenUsageSummary> {
        val summaries = screenVisits.toList()
        screenVisits.clear()
        return summaries
    }

    private fun trackKeyboard(isKeyboardVisible: Boolean, nowMs: Long) {
        if (isKeyboardVisible) {
            if (!trackedKeyboardVisible) {
                trackedKeyboardVisible = true
                trackedKeyboardStartMs = nowMs
            }
            trackedKeyboardLastMs = nowMs
        } else {
            flushTrackedKeyboard()
        }
    }

    private fun flushTrackedKeyboard() {
        if (trackedKeyboardVisible) {
            val durationMs = trackedKeyboardLastMs - trackedKeyboardStartMs
            if (durationMs > 0) {
                keyboardVisits.add(
                    KeyboardUsageSummary(
                        durationMs = durationMs,
                        startEpochMs = trackedKeyboardStartMs,
                        endEpochMs = trackedKeyboardLastMs
                    )
                )
            }
        }
        trackedKeyboardVisible = false
        trackedKeyboardStartMs = 0L
        trackedKeyboardLastMs = 0L
    }

    private fun buildKeyboardUsageSummaries(): List<KeyboardUsageSummary> {
        val summaries = keyboardVisits.toList()
        keyboardVisits.clear()
        return summaries
    }

    private fun intervention(result: PassiveDetectionResult?) {
        val isIntervention = result != null && (result.isInvervention)

        if (!isIntervention) {
            wasPassive = false
            nonPassiveHitStreak++
            if (nonPassiveHitStreak >= NON_PASSIVE_RESET_STREAK) {
                setHasIntervened(false)
                sessionId = null
            }
            return
        }

        nonPassiveHitStreak = 0

        if (!wasPassive) {
            wasPassive = true
            sessionId = SessionId(UUID.randomUUID().toString())
        }

        if (!hasIntervened && result!!.passiveMs >= passiveThresholdMs) {
            val intervened = prompt.show(sessionId)
            setHasIntervened(intervened)
        }
    }

    private fun setHasIntervened(value: Boolean) {
        if (hasIntervened == value) return
        hasIntervened = value
        Logger.d("🔔 hasIntervened = $hasIntervened")
    }

    override fun onInterrupt() {
        // pass
    }

    override fun onDestroy() {
        super.onDestroy()
        debugOverlay.hide()
        if (::prefs.isInitialized) {
            prefs.unregisterOnSharedPreferenceChangeListener(prefListener)
        }
        if (screenReceiverRegistered) {
            unregisterReceiver(screenStateReceiver)
            screenReceiverRegistered = false
        }
        remoteStage.stop()
        endFirebaseSession()
        sessionId = null
        serviceScope.cancel()
    }
}
