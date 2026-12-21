package com.p4c.arguewithai.app

import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import com.google.firebase.auth.FirebaseAuth
import com.p4c.arguewithai.R
import com.p4c.arguewithai.repository.profiles.FirestoreInterventionRepository
import com.p4c.arguewithai.utils.Logger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class SettingsActivity : ComponentActivity() {

    private val interventionRepo by lazy { FirestoreInterventionRepository() }
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContentView(R.layout.activity_settings)

        findViewById<ImageButton>(R.id.btnBack).setOnClickListener {
            finish()
        }

        val switchDebugOverlay = findViewById<Switch>(R.id.switchDebugOverlay)
        switchDebugOverlay.isChecked = DebugOverlayPrefs.isEnabled(this)
        switchDebugOverlay.setOnCheckedChangeListener { _, isChecked ->
            DebugOverlayPrefs.setEnabled(this, isChecked)
        }

        setupTlx()

        // 실험 단계 직접 변경 (평소엔 관리자 페이지에서 원격으로 바꾸고, 오프라인 등 예외 상황용)
        if (!FeatureFlags.INTERVENTIONS_ENABLED) {
            findViewById<View>(R.id.llStageSettings).visibility = View.GONE
        }
        val etStageInput = findViewById<EditText>(R.id.etStageInput)
        etStageInput.setText(InterventionPrefs.getStage(this).number.toString())

        findViewById<Button>(R.id.btnSaveStage).setOnClickListener {
            val stage = Stage.fromNumber(etStageInput.text.toString().trim().toIntOrNull())
            if (stage != null) {
                InterventionPrefs.setStage(this, stage)

                if (FirebaseAuth.getInstance().currentUser != null) {
                    ioScope.launch {
                        runCatching { interventionRepo.setStage(stage, "settings") }
                            .onFailure { e -> Logger.e("Firestore setStage failed", e) }
                    }
                }

                Toast.makeText(this, "✅ ${stage.number}단계(${stage.label})로 저장되었습니다.", Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(this, "❌ 1, 2, 3, 4 중 하나만 입력해주세요.", Toast.LENGTH_SHORT).show()
            }
        }

        findViewById<Button>(R.id.btnRestorePipYoutube).setOnClickListener {
            OnboardingPrefs.openPipSettingsForApp(this, "com.google.android.youtube")
        }
        findViewById<Button>(R.id.btnRestorePipInstagram).setOnClickListener {
            OnboardingPrefs.openPipSettingsForApp(this, "com.instagram.android")
        }
    }

    override fun onResume() {
        super.onResume()
        refreshTlxRecords()
    }

    private val listTimeFmt = SimpleDateFormat("MM/dd HH:mm:ss", Locale.KOREA)

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    // ---------------------------
    // NASA-TLX 설문
    // ---------------------------
    private val tlxItemShort = listOf("정신", "신체", "시간", "수행", "노력", "좌절")
    /** 목록에서 체크한 TLX 응답 id */
    private val selectedTlxIds = mutableSetOf<String>()

    private fun setupTlx() {
        findViewById<Button>(R.id.btnStartTlx).setOnClickListener {
            startActivity(Intent(this, NasaTlxActivity::class.java))
        }

        findViewById<Button>(R.id.btnCopyTlxRecords).setOnClickListener {
            val records = TlxPrefs.getAll(this)
            if (records.isEmpty()) {
                Toast.makeText(this, "복사할 응답이 없습니다.", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            val clipboard = getSystemService(ClipboardManager::class.java)
            clipboard.setPrimaryClip(ClipData.newPlainText("tlx_records", tlxRecordsTsv(records)))
            Toast.makeText(this, "${records.size}건을 복사했습니다. (TSV, 스프레드시트에 붙여넣기)", Toast.LENGTH_SHORT).show()
        }

        findViewById<Button>(R.id.btnDeleteSelectedTlxRecords).setOnClickListener {
            val ids = selectedTlxIds.toSet()
            if (ids.isEmpty()) return@setOnClickListener
            AlertDialog.Builder(this)
                .setTitle("선택한 응답 삭제")
                .setMessage("선택한 ${ids.size}건의 NASA-TLX 응답을 삭제할까요?")
                .setPositiveButton("삭제") { _, _ ->
                    val n = TlxPrefs.deleteAll(this, ids)
                    selectedTlxIds.clear()
                    Toast.makeText(this, "${n}건을 삭제했습니다.", Toast.LENGTH_SHORT).show()
                    refreshTlxRecords()
                }
                .setNegativeButton("취소", null)
                .show()
        }
    }

    private fun refreshTlxRecords() {
        val tvSummary = findViewById<TextView>(R.id.tvTlxSummary)
        val container = findViewById<LinearLayout>(R.id.llTlxRecords)
        container.removeAllViews()

        val records = TlxPrefs.getAll(this)
        selectedTlxIds.retainAll(records.map { it.id }.toSet())
        updateDeleteSelectedTlxButton()
        if (records.isEmpty()) {
            tvSummary.text = "응답 없음"
            return
        }

        // 대상자 × 조건별 평균 (Raw TLX = 6개 항목 평균)
        tvSummary.text = records
            .groupBy { it.participant to it.condition }
            .entries
            .sortedWith(compareBy({ it.key.first }, { it.key.second }))
            .joinToString("\n") { (key, list) ->
                val itemMeans = tlxItemShort.indices.joinToString(", ") { i ->
                    String.format(Locale.KOREA, "%s %.1f", tlxItemShort[i], list.map { it.scores[i] }.average())
                }
                String.format(
                    Locale.KOREA, "%s / %s: %d회 · Raw TLX %.2f\n  (%s)",
                    key.first, key.second, list.size, list.map { it.rawTlx }.average(), itemMeans
                )
            }

        val pad = dp(10)
        records.forEachIndexed { i, r ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = android.view.Gravity.CENTER_VERTICAL
                setPadding(0, pad / 2, 0, pad / 2)
            }
            val check = CheckBox(this).apply {
                isChecked = r.id in selectedTlxIds
                setOnCheckedChangeListener { _, checked ->
                    if (checked) selectedTlxIds.add(r.id) else selectedTlxIds.remove(r.id)
                    updateDeleteSelectedTlxButton()
                }
            }
            val scores = tlxItemShort.indices.joinToString(" ") { idx -> "${tlxItemShort[idx]}${r.scores[idx]}" }
            val label = TextView(this).apply {
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                text = String.format(
                    Locale.KOREA, "%d. %s  %s / %s · Raw TLX %.2f\n%s",
                    i + 1, listTimeFmt.format(Date(r.submittedAt)), r.participant, r.condition, r.rawTlx, scores
                )
                textSize = 12f
                setTextColor(0xFF0A192F.toInt())
                setPadding(pad / 2, pad / 2, pad, pad / 2)
            }
            row.addView(check)
            row.addView(label)
            container.addView(row)
            if (i < records.lastIndex) {
                container.addView(View(this).apply {
                    layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1)
                    setBackgroundColor(0xFFDDDDDD.toInt())
                })
            }
        }
    }

    private fun updateDeleteSelectedTlxButton() {
        val btn = findViewById<Button>(R.id.btnDeleteSelectedTlxRecords)
        btn.text = if (selectedTlxIds.isEmpty()) "선택한 응답 삭제" else "선택한 응답 삭제 (${selectedTlxIds.size}건)"
        btn.isEnabled = selectedTlxIds.isNotEmpty()
        btn.alpha = if (btn.isEnabled) 1f else 0.4f
    }

    private fun tlxRecordsTsv(records: List<TlxPrefs.Record>): String {
        val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.KOREA)
        val header = (listOf("no", "participant", "condition", "submitted_at") + TlxPrefs.ITEM_KEYS + "raw_tlx")
            .joinToString("\t")
        val rows = records.mapIndexed { i, r ->
            (listOf(i + 1, r.participant, r.condition, fmt.format(Date(r.submittedAt))) +
                r.scores + String.format(Locale.US, "%.3f", r.rawTlx)).joinToString("\t")
        }
        return (listOf(header) + rows).joinToString("\n")
    }
}
