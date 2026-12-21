package com.p4c.arguewithai.app

import android.Manifest
import android.app.AlertDialog
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.core.content.edit
import com.google.firebase.FirebaseApp
import com.google.firebase.appcheck.FirebaseAppCheck
import com.google.firebase.auth.FirebaseAuth
import com.p4c.arguewithai.R
import com.p4c.arguewithai.repository.profiles.FirestoreAccessibilityRepository
import com.p4c.arguewithai.repository.profiles.FirestoreInterventionRepository
import com.p4c.arguewithai.repository.profiles.FirestoreUserRepository
import com.p4c.arguewithai.repository.profiles.RemoteStageController
import com.p4c.arguewithai.utils.Logger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeoutOrNull

class MainActivity : ComponentActivity() {
    private lateinit var interventionText: TextView
    private val appCheckText: TextView by lazy { findViewById(R.id.tvAppCheckStatus) }

    private val prefs by lazy { getSharedPreferences("app_prefs", MODE_PRIVATE) }
    private val accKey = "last_accessibility_enabled"

    private val accessRepo by lazy { FirestoreAccessibilityRepository() }
    private val userRepo by lazy { FirestoreUserRepository() }
    private val interventionRepo by lazy { FirestoreInterventionRepository() }

    private val uiScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    /** 화면이 보이는 동안 단계 변경(원격 포함)을 바로 반영하기 위한 리스너 */
    private var stageListener: SharedPreferences.OnSharedPreferenceChangeListener? = null

    /**
     * 화면이 열려 있는 동안 관리자 페이지의 단계 변경 명령을 받는다.
     * 접근성 서비스가 꺼져 있을 때(배터리 최적화·강제 종료 등)도 앱을 열면 대기 중인 명령이 적용된다.
     * 서비스와 동시에 받더라도 같은 명령 id 는 한 번만 적용된다.
     */
    private val remoteStage by lazy { RemoteStageController(this) }
    private val SETTINGS_PASSWORD: String = "qwe123"
    /** 모드 전환 비밀번호 (진행자만 알 것). 방향마다 다르다. */
    /** 사전 실험 → 실험 시작 */
    private val PASSWORD_TO_EXPERIMENT: String = "start0712"
    /** 실험 → 사전 실험 (현장 실험 도중 실수로 되돌리지 않도록 따로 둠) */
    private val PASSWORD_TO_PRETEST: String = "pilot4396"

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        setContentView(R.layout.activity_main)
        requestNotificationPermissionIfNeeded()

        Logger.setLoggerEnabled(true)
        val ctx = applicationContext
        Logger.d("pkg = ${ctx.packageName}")

        try {
            val opts = FirebaseApp.getInstance().options
            Logger.d("projectId = ${opts.projectId}")
            Logger.d("appId     = ${opts.applicationId}")
            Logger.d("apiKey    = ${opts.apiKey}")
        } catch (e: Exception) {
            Logger.e("FirebaseApp.getInstance() FAILED", e)
        }

        val auth = FirebaseAuth.getInstance()
        if (auth.currentUser != null) {
            onFirebaseReady()
        } else {
            auth.signInAnonymously()
                .addOnSuccessListener { onFirebaseReady() }
                .addOnFailureListener {
                    Logger.e("❌[Firebase] Login failed", it)
                    setupViews()
                    if (::interventionText.isInitialized) {
                        interventionText.text = getInterventionText()
                    }
                }
        }
    }

    private fun onFirebaseReady() {
        Logger.d("✅[Firebase] Logged in: ${FirebaseAuth.getInstance().currentUser?.uid}")

        setupViews()

        uiScope.launch(Dispatchers.IO) {
            runCatching {
                interventionRepo.syncLocalFromRemoteIfExists(this@MainActivity)
                // 원격(관리자 페이지/기기 보고) 단계가 있으면 그 값을 따른다.
                val remoteStage = interventionRepo.getStageOrNull()
                val finalStage = remoteStage ?: InterventionPrefs.getStage(this@MainActivity)

                if (remoteStage == null) {
                    interventionRepo.setStage(finalStage, "init")
                }

                InterventionPrefs.setStage(this@MainActivity, finalStage)
            }.onSuccess {
                launch(Dispatchers.Main) {
                    if (::interventionText.isInitialized) {
                        interventionText.text = getInterventionText()
                    }
                }
            }.onFailure { e ->
                Logger.e("Intervention remote sync failed", e)
                launch(Dispatchers.Main) {
                    if (::interventionText.isInitialized) {
                        interventionText.text = getInterventionText()
                    }
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        remoteStage.start()
        stageListener = InterventionPrefs.addStageListener(this) {
            runOnUiThread {
                if (::interventionText.isInitialized) interventionText.text = getInterventionText()
            }
        }
    }

    override fun onStop() {
        remoteStage.stop()
        stageListener?.let { InterventionPrefs.removeStageListener(this, it) }
        stageListener = null
        super.onStop()
    }

    /** 단계 변경 알림(StageNotifier)을 받으려면 Android 13+ 에서 알림 권한이 필요하다. */
    private fun requestNotificationPermissionIfNeeded() {
        if (!FeatureFlags.INTERVENTIONS_ENABLED) return
        if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQ_NOTIFICATION)
        }
    }

    override fun onResume() {
        super.onResume()

        if (!OnboardingPrefs.isOnboardingComplete(this)) {
            startActivity(Intent(this, OnboardingActivity::class.java))
            finish()
            return
        }

        refreshAffirmationSection()
        // 관리자 페이지에서 원격으로 주차가 바뀌었을 수 있으므로 화면 표시를 갱신
        if (::interventionText.isInitialized) interventionText.text = getInterventionText()

        val enabled = OnboardingPrefs.isAccessibilityGranted(this)
        val last = prefs.getBoolean(accKey, false)

        if (last != enabled && FirebaseAuth.getInstance().currentUser != null) {
            accessRepo.setAccessibilityEnabled(enabled) { ok ->
                if (ok) prefs.edit {
                    putBoolean(accKey, enabled)
                }
            }
        }
    }

    private fun setupViews() {
        // [0. 세팅 버튼 설정]
        findViewById<ImageButton>(R.id.btnSettings).setOnClickListener { showSettingsMenu() }

        // [App Check 토큰 확인 버튼]
        findViewById<Button>(R.id.btnCheckAppCheck).setOnClickListener { button ->
            checkAppCheckToken(button as Button)
        }

        // [1. 참여자 이름 표시]
        // 참여자 ID(P#)와 이름을 함께 표시. ID 는 기기에 저장된 값만 쓴다
        // (예전에는 서버의 userInfo.name 으로 ID 를 덮어썼는데, 이제 name 은 실명이라 그러면 안 됨)
        val nameText = findViewById<TextView>(R.id.tvNameDisplay)
        nameText.text = listOfNotNull(OnboardingPrefs.getCachedName(this), OnboardingPrefs.getRealName(this))
            .joinToString(" · ")

        // [3. Self-Affirmation 가치 선택]
        findViewById<Button>(R.id.btnAffirmationValuesMain).setOnClickListener {
            AffirmationValuePicker.showDialog(this) { refreshAffirmationSection() }
        }
        refreshAffirmationSection()

        // [2. 개입 상태 변경]
        interventionText = findViewById(R.id.tvInterventionStatus)
        interventionText.text = getInterventionText()

        val etInterventionCode = findViewById<EditText>(R.id.etInterventionCode)
        // 개입 기능이 꺼져 있으면 참여자 정보만 보이게 한다
        if (!FeatureFlags.INTERVENTIONS_ENABLED) {
            findViewById<View>(R.id.tvAffirmationValuesMain).visibility = View.GONE
            findViewById<View>(R.id.btnAffirmationValuesMain).visibility = View.GONE
            findViewById<View>(R.id.llControlPanel).visibility = View.GONE
        }

        // [사전 실험 / 실험 시작 토글]
        refreshModeSection()
        findViewById<Button>(R.id.btnToggleMode).setOnClickListener { showModeToggleDialog() }
        pretestTaskButtons.forEachIndexed { i, id ->
            findViewById<Button>(id).setOnClickListener {
                val task = ExperimentModePrefs.PRETEST_TASKS[i]
                ExperimentModePrefs.setPretestTask(this, task)
                refreshModeSection()
                Toast.makeText(this, "사전 실험 과제: ${i + 1}. ${task.label}", Toast.LENGTH_SHORT).show()
            }
        }

        findViewById<Button>(R.id.btnToggleIntervention).setOnClickListener {
            val code = etInterventionCode.text.toString().trim()
            val targetStage = Stage.fromCode(code)
            val currentStage = InterventionPrefs.getStage(this@MainActivity)

            if (targetStage == null) {
                Toast.makeText(this@MainActivity, "코드가 올바르지 않습니다.", Toast.LENGTH_SHORT).show()
            } else if (targetStage == currentStage) {
                Toast.makeText(this@MainActivity, "이미 ${currentStage.number}단계(${currentStage.label})입니다.", Toast.LENGTH_SHORT).show()
            } else {
                InterventionPrefs.setStage(this@MainActivity, targetStage)
                updateInterventionState(targetStage)
                etInterventionCode.text.clear()
            }
        }
    }

    /** 사전 실험 과제 버튼 (1 Number Input · 2 Self-Affirmation · 3 Self-Justification) */
    private val pretestTaskButtons = listOf(R.id.btnPretestTask1, R.id.btnPretestTask2, R.id.btnPretestTask3)

    /**
     * 모드에 따라 보이는 영역을 바꾼다.
     *  - 사전 실험: 과제 선택 버튼(1·2·3)만 보임
     *  - 실험: 주차(단계) 변경 영역만 보임
     */
    private fun refreshModeSection() {
        val mode = ExperimentModePrefs.get(this)
        val isPretest = mode == ExperimentMode.PRETEST
        findViewById<View>(R.id.llPretestSection).visibility = if (isPretest) View.VISIBLE else View.GONE
        findViewById<View>(R.id.llStageSection).visibility = if (isPretest) View.GONE else View.VISIBLE

        val task = ExperimentModePrefs.getPretestTask(this)
        val taskNo = ExperimentModePrefs.PRETEST_TASKS.indexOf(task) + 1
        findViewById<TextView>(R.id.tvPretestTask).text = "사전 실험 과제: $taskNo. ${task.label}"
        pretestTaskButtons.forEachIndexed { i, id ->
            val selected = ExperimentModePrefs.PRETEST_TASKS[i] == task
            findViewById<Button>(id).apply {
                alpha = if (selected) 1f else 0.45f
                text = "${if (selected) "✓ " else ""}${i + 1}\n${ExperimentModePrefs.PRETEST_TASKS[i].label}"
            }
        }

        findViewById<TextView>(R.id.tvModeStatus).text =
            "${if (mode == ExperimentMode.PRETEST) "🧪" else "▶️"} ${mode.label} 모드 - 시청 ${mode.thresholdLabel} 후 개입"
        val next = if (mode == ExperimentMode.PRETEST) ExperimentMode.EXPERIMENT else ExperimentMode.PRETEST
        findViewById<Button>(R.id.btnToggleMode).text =
            if (next == ExperimentMode.EXPERIMENT) "실험 시작으로 전환" else "사전 실험으로 전환"
    }

    /** 비밀번호를 확인한 뒤 사전 실험(5초) ↔ 실험(10분) 모드를 바꾼다. */
    private fun showModeToggleDialog() {
        val current = ExperimentModePrefs.get(this)
        val next = if (current == ExperimentMode.PRETEST) ExperimentMode.EXPERIMENT else ExperimentMode.PRETEST

        val input = EditText(this).apply {
            hint = "비밀번호 입력"
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        val container = FrameLayout(this).apply {
            val padding = (16 * resources.displayMetrics.density).toInt()
            setPadding(padding, padding, padding, padding)
            addView(input)
        }

        AlertDialog.Builder(this)
            .setTitle("${next.label} 모드로 전환")
            .setMessage("개입이 시청 ${next.thresholdLabel} 후에 뜨도록 바뀝니다.")
            .setView(container)
            .setPositiveButton("전환") { _, _ ->
                val password = if (next == ExperimentMode.EXPERIMENT) PASSWORD_TO_EXPERIMENT else PASSWORD_TO_PRETEST
                if (input.text.toString().trim() != password) {
                    Toast.makeText(this, "비밀번호가 올바르지 않습니다.", Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                ExperimentModePrefs.set(this, next)
                refreshModeSection()
                uiScope.launch(Dispatchers.IO) {
                    runCatching { interventionRepo.setExperimentMode(next) }
                        .onFailure { e -> Logger.e("Failed to save experiment mode to Firestore", e) }
                }
                Toast.makeText(this, "${next.label} 모드로 전환했습니다. (시청 ${next.thresholdLabel} 후 개입)", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("취소", null)
            .show()
    }

    /** 메인 화면에 현재 고른 가치를 표시한다. */
    private fun refreshAffirmationSection() {
        findViewById<TextView>(R.id.tvAffirmationValuesMain).text = AffirmationValuePicker.statusText(this)
    }

    private fun updateInterventionState(stage: Stage) {
        uiScope.launch(Dispatchers.IO) {
            runCatching {
                interventionRepo.setStage(stage, "code")
            }.onFailure { e ->
                Logger.e("Failed to save intervention stage to Firestore", e)
            }
        }
        interventionText.text = getInterventionText()
        val msg = if (stage.hasIntervention) {
            "${stage.number}단계(${stage.label})로 설정되었습니다. 개입이 켜졌습니다."
        } else {
            "${stage.number}단계(${stage.label})로 설정되었습니다. 개입이 꺼졌습니다."
        }
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
    }

    private fun showSettingsMenu() {
        val input = EditText(this).apply {
            hint = "비밀번호 입력"
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
        }

        val container = FrameLayout(this).apply {
            val padding = (16 * resources.displayMetrics.density).toInt()
            setPadding(padding, padding, padding, padding)
            addView(input)
        }

        AlertDialog.Builder(this)
            .setTitle("관리자 페이지")
            .setView(container)
            .setPositiveButton("확인") { _, _ ->
                val entered = input.text.toString().trim()
                if (entered == SETTINGS_PASSWORD) {
                    startActivity(Intent(this, SettingsActivity::class.java))
                    Toast.makeText(this, "인증되었습니다.", Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(this, "비밀번호가 올바르지 않습니다.", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("취소", null)
            .show()
    }

    private fun checkAppCheckToken(button: Button) {
        button.isEnabled = false
        appCheckText.text = "확인 중..."
        uiScope.launch {
            val start = SystemClock.elapsedRealtime()
            val result = runCatching {
                withTimeoutOrNull(APP_CHECK_TIMEOUT_MS) {
                    FirebaseAppCheck.getInstance().getAppCheckToken(false).await()
                }
            }
            val elapsed = SystemClock.elapsedRealtime() - start

            result.onSuccess { token ->
                if (token == null) {
                    Logger.e("⏱️[AppCheck] No response in ${APP_CHECK_TIMEOUT_MS}ms")
                    appCheckText.text = "⏱️ 응답 없음 (${APP_CHECK_TIMEOUT_MS / 1000}초 초과)"
                } else {
                    val expiresInSec = (token.expireTimeMillis - System.currentTimeMillis()) / 1000
                    Logger.d("✅[AppCheck] Token OK (${elapsed}ms, expires in ${expiresInSec}s)")
                    appCheckText.text = "✅ 받음 (${elapsed}ms, 만료까지 ${expiresInSec / 60}분)"
                }
            }.onFailure { e ->
                Logger.e("❌[AppCheck] Token failed (${elapsed}ms)", e)
                appCheckText.text = "❌ 발급 실패\n${e.javaClass.simpleName}: ${e.message}"
            }
            button.isEnabled = true
        }
    }

    private fun getInterventionText(): String {
        val stage = InterventionPrefs.getStage(this)
        return if (stage.hasIntervention) {
            "✅ ${stage.number}단계 (${stage.label}) - 개입 기능이 활성화되어 있습니다."
        } else {
            "❌ ${stage.number}단계 (${stage.label}) - 개입 기능이 비활성화되어 있습니다."
        }
    }

    companion object {
        private const val APP_CHECK_TIMEOUT_MS = 8_000L
        private const val REQ_NOTIFICATION = 1001
    }
}
