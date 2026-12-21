package com.p4c.arguewithai.app

import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import com.google.firebase.auth.FirebaseAuth
import com.p4c.arguewithai.R
import com.p4c.arguewithai.repository.ParticipantId
import com.p4c.arguewithai.repository.profiles.FirestoreUserRepository
import com.p4c.arguewithai.repository.profiles.ParticipantIdCheck
import com.p4c.arguewithai.utils.Logger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import android.os.Handler
import android.os.Looper

class OnboardingActivity : ComponentActivity() {

    private val userRepo by lazy { FirestoreUserRepository() }
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private lateinit var stepName: LinearLayout
    private lateinit var stepOverlay: LinearLayout
    private lateinit var stepAccessibility: LinearLayout
    private lateinit var stepPip: LinearLayout
    private lateinit var tvStepProgress: TextView
    private lateinit var tvAccessibilityStatus: TextView
    private lateinit var tvOverlayStatus: TextView

    private val steps by lazy { listOf(stepName, stepOverlay, stepAccessibility, stepPip) }

    private var firebaseReady = false
    private val handler = Handler(Looper.getMainLooper())
    /** 로그인 시도 번호. 응답이 늦게 온 예전 시도의 결과는 무시한다. */
    private var loginAttempt = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContentView(R.layout.activity_onboarding)

        stepName = findViewById(R.id.stepName)
        stepOverlay = findViewById(R.id.stepOverlay)
        stepAccessibility = findViewById(R.id.stepAccessibility)
        stepPip = findViewById(R.id.stepPip)
        tvStepProgress = findViewById(R.id.tvStepProgress)
        tvAccessibilityStatus = findViewById(R.id.tvAccessibilityStatus)
        tvOverlayStatus = findViewById(R.id.tvOverlayStatus)

        setupNameStep()
        setupOverlayStep()
        setupAccessibilityStep()
        setupPipStep()

        connectFirebaseThenStart()
    }

    override fun onResume() {
        super.onResume()
        if (firebaseReady) {
            showCurrentStep()
        }
    }

    private fun connectFirebaseThenStart() {
        steps.forEach { it.visibility = View.GONE }
        tvStepProgress.text = "Firebase 연결 중..."

        val auth = FirebaseAuth.getInstance()
        if (auth.currentUser != null) {
            onFirebaseReady()
            return
        }

        val attempt = ++loginAttempt
        // 응답이 아예 없는 경우(App Check 토큰 발급 대기 등)를 화면에 드러내기 위한 타임아웃
        handler.postDelayed({
            if (attempt == loginAttempt && !firebaseReady && !isFinishing) {
                showLoginError("응답 없음 (${LOGIN_TIMEOUT_MS / 1000}초 초과)", null)
            }
        }, LOGIN_TIMEOUT_MS)

        auth.signInAnonymously()
            .addOnSuccessListener { if (attempt == loginAttempt) onFirebaseReady() }
            .addOnFailureListener { e ->
                Logger.e("❌[Firebase] Login failed (onboarding)", e)
                if (attempt != loginAttempt || isFinishing) return@addOnFailureListener
                showLoginError("${e.javaClass.simpleName}: ${e.message}", e)
            }
    }

    /** 로그인 실패 원인을 화면에 그대로 보여주고, 잠시 후 다시 시도한다. */
    private fun showLoginError(reason: String, e: Exception?) {
        Logger.e("❌[Firebase] onboarding login: $reason", e)
        // 상단 진행 표시는 공간이 좁으므로 짧게, 원인은 Toast 로 보여준다
        tvStepProgress.text = "연결 실패 · 재시도 중"
        Toast.makeText(this, "Firebase 연결 실패\n$reason", Toast.LENGTH_LONG).show()
        loginAttempt++ // 늦게 도착하는 이번 시도의 결과는 무시
        handler.postDelayed({ if (!isFinishing) connectFirebaseThenStart() }, RETRY_DELAY_MS)
    }

    private fun onFirebaseReady() {
        Logger.d("✅[Firebase] Logged in: ${FirebaseAuth.getInstance().currentUser?.uid}")
        firebaseReady = true
        if (!isFinishing) showCurrentStep()
    }

    private fun setupNameStep() {
        val etRealNameInput = findViewById<EditText>(R.id.etRealNameInput)
        val etNameInput = findViewById<EditText>(R.id.etNameInput)
        OnboardingPrefs.getRealName(this)?.let { etRealNameInput.setText(it) }
        ParticipantId.toNumber(OnboardingPrefs.getCachedName(this))?.let { etNameInput.setText(it.toString()) }

        val btnSaveName = findViewById<Button>(R.id.btnSaveName)
        btnSaveName.setOnClickListener {
            val realName = etRealNameInput.text.toString().trim()
            if (realName.isEmpty()) {
                Toast.makeText(this, "이름을 입력해주세요.", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            val pid = etNameInput.text.toString().trim().toIntOrNull()?.let { ParticipantId.fromNumber(it) }
            if (pid == null) {
                Toast.makeText(this, "참여자 번호는 1 이상의 자연수를 입력해주세요.", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }

            // 다른 기기가 이미 쓰는 번호면 막는다 (서버 확인이 끝날 때까지 버튼 비활성화)
            btnSaveName.isEnabled = false
            btnSaveName.text = "번호 확인 중..."
            userRepo.checkParticipantId(pid) { result ->
                runOnUiThread {
                    btnSaveName.isEnabled = true
                    btnSaveName.text = "다음"
                    when (result) {
                        ParticipantIdCheck.TAKEN -> {
                            etNameInput.error = "이미 존재하는 번호입니다"
                            Toast.makeText(this, "❌ $pid 은(는) 이미 존재하는 번호입니다. 다른 번호를 입력해주세요.", Toast.LENGTH_LONG).show()
                        }
                        ParticipantIdCheck.ERROR -> {
                            Toast.makeText(this, "❌ 번호를 확인하지 못했습니다. 네트워크 연결을 확인하고 다시 시도해주세요.", Toast.LENGTH_LONG).show()
                        }
                        ParticipantIdCheck.AVAILABLE, ParticipantIdCheck.OWN -> saveParticipant(pid, realName)
                    }
                }
            }
        }
    }

    /** 번호 확인을 통과한 뒤 참가자 정보를 저장하고 다음 단계로 넘어간다. */
    private fun saveParticipant(pid: String, realName: String) {
        OnboardingPrefs.setRealName(this, realName)
        OnboardingPrefs.setCachedName(this, pid)
        OnboardingPrefs.completeOnboardingStep(this, 1)

        userRepo.setUserInfo(pid, realName) { ok ->
            if (!ok) {
                runOnUiThread {
                    Toast.makeText(this, "❌ 서버 저장 실패 (네트워크 확인). 번호는 우선 저장하고 계속 진행합니다.", Toast.LENGTH_LONG).show()
                }
            }
        }
        showCurrentStep()
    }

    private fun setupOverlayStep() {
        findViewById<Button>(R.id.btnOverlay).setOnClickListener {
            OnboardingPrefs.requestOverlayPermission(this)
        }
        findViewById<Button>(R.id.btnOverlayNext).setOnClickListener {
            if (!OnboardingPrefs.isOverlayGranted(this)) {
                Toast.makeText(this, "먼저 오버레이 권한을 허용해주세요.", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            OnboardingPrefs.completeOnboardingStep(this, 2)
            showCurrentStep()
        }
    }

    private fun setupAccessibilityStep() {
        findViewById<Button>(R.id.btnAccessibility).setOnClickListener {
            OnboardingPrefs.openAccessibilitySettings(this)
        }
        findViewById<Button>(R.id.btnAccessibilityNext).setOnClickListener {
            if (!OnboardingPrefs.isAccessibilityGranted(this)) {
                Toast.makeText(this, "먼저 접근성 서비스를 활성화해주세요.", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            OnboardingPrefs.completeOnboardingStep(this, 3)
            showCurrentStep()
        }
    }

    private fun setupPipStep() {
        findViewById<Button>(R.id.btnPipYoutube).setOnClickListener {
            OnboardingPrefs.openPipSettingsForApp(this, "com.google.android.youtube")
        }
        findViewById<Button>(R.id.btnPipInstagram).setOnClickListener {
            OnboardingPrefs.openPipSettingsForApp(this, "com.instagram.android")
        }
        findViewById<Button>(R.id.btnPipDone).setOnClickListener {
            OnboardingPrefs.setPipConfirmed(this, true)
            OnboardingPrefs.completeOnboardingStep(this, 4)
            showCurrentStep()
        }
    }

    private fun showCurrentStep() {
        tvAccessibilityStatus.text =
            if (OnboardingPrefs.isAccessibilityGranted(this)) "상태: 활성화됨 ✅" else "상태: 비활성화됨 ❌"
        tvOverlayStatus.text =
            if (OnboardingPrefs.isOverlayGranted(this)) "상태: 허용됨 ✅" else "상태: 허용 안 됨 ❌"

        // 권한이 이미 허용돼 있어도 각 단계를 '다음'으로 직접 넘겨야 한다 (progress).
        // 다 마친 뒤 권한이 꺼지면 그 단계로 다시 돌아온다.
        val progress = OnboardingPrefs.getOnboardingProgress(this)
        val stepIndex = when {
            progress < 1 || !ParticipantId.isValid(OnboardingPrefs.getCachedName(this)) ||
                OnboardingPrefs.getRealName(this) == null -> 0
            progress < 2 || !OnboardingPrefs.isOverlayGranted(this) -> 1
            progress < 3 || !OnboardingPrefs.isAccessibilityGranted(this) -> 2
            progress < 4 || !OnboardingPrefs.isPipConfirmed(this) -> 3
            else -> -1
        }

        if (stepIndex == -1) {
            goToMain()
            return
        }

        steps.forEachIndexed { index, view ->
            view.visibility = if (index == stepIndex) View.VISIBLE else View.GONE
        }
        tvStepProgress.text = "${stepIndex + 1} / ${steps.size}"
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    private fun goToMain() {
        startActivity(Intent(this, MainActivity::class.java))
        finish()
    }

    companion object {
        private const val RETRY_DELAY_MS = 5_000L
        private const val LOGIN_TIMEOUT_MS = 15_000L
    }
}
