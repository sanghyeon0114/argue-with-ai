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

data class AffirmationMessage(
    val sessionId: String = "",
    val sender: Sender = Sender.NONE,
    val text: String = "",
    val createdAtMs: Long = System.currentTimeMillis(),
    val createdAt: Timestamp? = null
)

class FirestoreAffirmationRepository(
    private val time: TimeProvider = SystemTimeProvider()
) : RuleBasedChatRepository {
    private val db = FirebaseFirestore.getInstance()
    private val auth get() = FirebaseAuth.getInstance()

    /** 문서 ID = 참여자 ID (P1~PN) */
    private fun uid(): String = ParticipantId.current()
    private fun userRoot() = db.collection(FirebaseConfig.ROOT_COLLECTION).document(uid())

    private fun chatSessionDoc(sessionId: String) =
        // users/{참여자 ID}/Field/affirmation/chats/{sessionId}
        userRoot().collection(FirebaseConfig.FIELD).document(FirebaseConfig.User.AFFIRMATION)
            .collection(FirebaseConfig.CHATS).document(sessionId)

    private fun chatMessagesCol(sessionId: String) =
        chatSessionDoc(sessionId).collection(FirebaseConfig.User.Affirmation.MESSAGES)

    suspend fun updateMessage(msg: AffirmationMessage, order: Int) {
        if (!ExperimentModePrefs.isRecording()) return // 사전 실험 중에는 저장하지 않음
        val docId = order.toString()
        val ms = time.nowMs()

        val payload = hashMapOf<String, Any>(
            "updatedAt" to ms,
            "updatedAtMs" to time.dayUTC(ms)
        )

        when (msg.sender) {
            Sender.CHATBOT -> payload["question"] = msg.text
            Sender.USER -> payload["answer"] = msg.text
            else -> Unit
        }

        chatMessagesCol(msg.sessionId)
            .document(docId)
            .set(payload, SetOptions.merge())
            .await()
    }
    override suspend fun updateMessage(sessionId: String, sender: Sender, text: String, order: Int) =
        updateMessage(AffirmationMessage(sessionId = sessionId, sender = sender, text = text), order)

    override suspend fun logStart(sessionId: String) {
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
    override suspend fun logExit(
        sessionId: String,
        finished: Boolean,
        method: ExitMethod,
        note: String?,
        totalChars: Int?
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