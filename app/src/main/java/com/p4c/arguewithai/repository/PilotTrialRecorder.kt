package com.p4c.arguewithai.repository

import android.content.Context
import android.os.SystemClock
import android.widget.Toast
import com.google.firebase.Timestamp
import com.google.firebase.firestore.FirebaseFirestore
import com.p4c.arguewithai.app.ExperimentMode
import com.p4c.arguewithai.app.ExperimentModePrefs
import com.p4c.arguewithai.app.InterventionPrefs
import com.p4c.arguewithai.repository.intervention.Sender
import com.p4c.arguewithai.utils.Logger
import java.util.Date
import java.util.Locale

/**
 * 사전 실험 모드에서 개입 1회(시행)의 과제 수행 시간과 글자 수를 기록한다.
 *
 * Firestore: users/{참여자 ID}/Pilot/{과제}/trials/{자동 ID}
 *   {과제}      : Number-Input / Self-Affirmation / Self-Justification
 *   (Firestore 경로는 컬렉션/문서가 번갈아 와야 해서 과제 문서 아래에 trials 컬렉션을 둔다)
 *   task        : number_input / affirmation / justification
 *   stage       : 기록 당시 실험 단계 번호 (Stage.number)
 *   startedAt   : 개입 화면이 뜬 시각
 *   endedAt     : 개입 화면이 닫힌 시각
 *   durationMs  : 과제 수행 시간 (개입 화면이 뜬 시점 ~ 닫힌 시점)
 *   characters  : 참가자가 보낸 메시지 전체의 글자 수 (공백 포함)
 *   exitReason  : 종료 사유 (final_ack = 정상 완료)
 *   messages    : 화면에 표시된 채팅 기록 전체 (순서대로)
 *                 [{ order, sender(CHATBOT/USER), text, atMs, questionIdx, isLlm? }]
 *                 isLlm 은 Self-Justification 챗봇 메시지만 (true: LLM 생성 / false: 대체 질문·고정 문장)
 *
 * 개입 Activity 의 onCreate 에서 만들고, 화면을 닫을 때 [finish] 를 한 번 부른다.
 * 실험 모드에서는 아무것도 저장하지 않는다 (현장 실험 기록은 Field 아래에 따로 저장됨).
 */
class PilotTrialRecorder(private val task: String) {
    private val startedAt = System.currentTimeMillis()
    private val startElapsed = SystemClock.elapsedRealtime()
    private var finished = false
    private val messages = mutableListOf<Map<String, Any>>()

    /** 채팅 화면에 메시지가 표시될 때마다 부른다 (챗봇·참가자 모두). */
    fun onMessage(sender: Sender, text: String, questionIdx: Int? = null, isLlm: Boolean? = null) {
        if (finished) return
        val m = mutableMapOf<String, Any>(
            "order" to messages.size,
            "sender" to sender.name,
            "text" to text,
            "atMs" to System.currentTimeMillis()
        )
        questionIdx?.let { m["questionIdx"] = it }
        isLlm?.let { m["isLlm"] = it }
        messages.add(m)
    }

    fun finish(context: Context, characters: Int, reason: String) {
        if (finished) return
        finished = true

        val app = context.applicationContext
        if (ExperimentModePrefs.get(app) != ExperimentMode.PRETEST) return
        val pid = ParticipantId.currentOrNull() ?: return

        val durationMs = SystemClock.elapsedRealtime() - startElapsed
        val data = hashMapOf<String, Any>(
            "task" to task,
            "stage" to InterventionPrefs.getStage(app).number,
            "startedAt" to Timestamp(Date(startedAt)),
            "endedAt" to Timestamp(Date(startedAt + durationMs)),
            "durationMs" to durationMs,
            "characters" to characters,
            "exitReason" to reason,
            "messages" to messages.toList()
        )

        FirebaseFirestore.getInstance()
            .collection(FirebaseConfig.ROOT_COLLECTION).document(pid)
            .collection(FirebaseConfig.PILOT)
            .document(taskFolder(task))
            .collection(TRIALS)
            .add(data)
            .addOnFailureListener { Logger.e("🧪 Pilot trial save failed", it) }

        // 진행자가 시행마다 바로 확인할 수 있도록 표시
        val msg = String.format(Locale.KOREA, "[사전 실험] %s · %.1f초 · %d자", task, durationMs / 1000.0, characters)
        Toast.makeText(app, msg, Toast.LENGTH_SHORT).show()
    }

    companion object {
        private const val TRIALS = "trials"

        /** Pilot 아래 과제별 폴더(문서) 이름 */
        fun taskFolder(task: String): String = when (task) {
            "number_input" -> "Number-Input"
            "affirmation" -> "Self-Affirmation"
            "justification" -> "Self-Justification"
            else -> task
        }
    }
}
