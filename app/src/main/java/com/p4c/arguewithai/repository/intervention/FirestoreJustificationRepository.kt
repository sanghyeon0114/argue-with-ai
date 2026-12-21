package com.p4c.arguewithai.repository.intervention

import com.p4c.arguewithai.app.ExperimentModePrefs
import com.p4c.arguewithai.repository.ParticipantId
import com.p4c.arguewithai.utils.SystemTimeProvider
import com.p4c.arguewithai.utils.TimeProvider
import com.google.firebase.Timestamp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.SetOptions
import com.p4c.arguewithai.repository.FirebaseConfig
import kotlinx.coroutines.tasks.await

data class JustificationMessage(
    val sessionId: String = "",
    val sender: Sender = Sender.NONE,
    val text: String = "",
    val score: Boolean? = null,
    /** 챗봇 메시지를 LLM 이 생성했는지. 사용자 메시지는 null. */
    val isLlm: Boolean? = null,
    val createdAtMs: Long = System.currentTimeMillis(),
    val createdAt: Timestamp? = null
)

class FirestoreJustificationRepository(
    private val time: TimeProvider = SystemTimeProvider()
) {
    private val db = FirebaseFirestore.getInstance()
    private val auth get() = FirebaseAuth.getInstance()

    /** 문서 ID = 참여자 ID (P1~PN) */
    private fun uid(): String = ParticipantId.current()
    private fun userRoot() = db.collection(FirebaseConfig.ROOT_COLLECTION).document(uid())

    private fun chatSessionDoc(sessionId: String) =
        // users/{참여자 ID}/Field/justification/chats/{sessionId}
        userRoot().collection(FirebaseConfig.FIELD).document(FirebaseConfig.User.JUSTIFICATION)
            .collection(FirebaseConfig.CHATS).document(sessionId)

    private fun chatMessagesCol(sessionId: String) =
        chatSessionDoc(sessionId).collection(FirebaseConfig.User.Justification.MESSAGES)

    suspend fun updateMessage(msg: JustificationMessage, order: Int, questionIdx: Int) {
        if (!ExperimentModePrefs.isRecording()) return // 사전 실험 중에는 저장하지 않음
        val docId = order.toString()
        val ms = time.nowMs()

        val payload = hashMapOf<String, Any>(
            "updatedAt" to ms,
            "updatedAtMs" to time.dayUTC(ms)
        )

        when (msg.sender) {
            Sender.CHATBOT -> {
                payload["question"] = msg.text
                payload["order"] = order
                payload["questionIdx"] = questionIdx
                msg.isLlm?.let { payload[FirebaseConfig.User.Justification.IS_LLM] = it }
            }
            Sender.USER -> payload["answer"] = msg.text
            else -> Unit
        }

        chatMessagesCol(msg.sessionId)
            .document(docId)
            .set(payload, SetOptions.merge())
            .await()
    }

    suspend fun updateScore(sessionId: String, order: Int, score: Boolean) {
        if (!ExperimentModePrefs.isRecording()) return // 사전 실험 중에는 저장하지 않음
        val payload = hashMapOf<String, Any>(
            FirebaseConfig.User.Justification.SCORE to score
        )

        chatMessagesCol(sessionId)
            .document(order.toString())
            .set(payload, SetOptions.merge())
            .await()
    }
    suspend fun logStart(sessionId: String) {
        if (!ExperimentModePrefs.isRecording()) return // 사전 실험 중에는 저장하지 않음
        val ms = time.nowMs()
        val data = mapOf(
            "start" to mapOf(
                "atMs" to ms,
                "at" to Timestamp(ms / 1000, ((ms % 1000) * 1_000_000).toInt())
            )
        )
        chatSessionDoc(sessionId).set(data, SetOptions.merge()).await()
    }
    suspend fun logExit(
        sessionId: String,
        finished: Boolean,
        method: ExitMethod,
        note: String? = null,
        /** 사용자가 보낸 메시지 전체의 글자 수(공백 포함) */
        totalChars: Int? = null
    ) {
        if (!ExperimentModePrefs.isRecording()) return // 사전 실험 중에는 저장하지 않음
        val ms = time.nowMs()
        val data = mapOf(
            "exit" to mapOf(
                "finished" to finished,
                "method" to method.name,
                "note" to note,
                "totalChars" to totalChars,
                "atMs" to ms,
                "at" to Timestamp(ms / 1000, ((ms % 1000) * 1_000_000).toInt())
            )
        )

        chatSessionDoc(sessionId).set(data, SetOptions.merge()).await()
    }
}