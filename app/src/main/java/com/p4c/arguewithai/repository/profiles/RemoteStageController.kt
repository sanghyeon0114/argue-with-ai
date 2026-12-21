package com.p4c.arguewithai.repository.profiles

import android.content.Context
import androidx.core.content.edit
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.SetOptions
import com.p4c.arguewithai.app.InterventionPrefs
import com.p4c.arguewithai.app.Stage
import com.p4c.arguewithai.repository.FirebaseConfig
import com.p4c.arguewithai.repository.ParticipantId
import com.p4c.arguewithai.utils.Logger

/**
 * 진행자가 관리자 페이지(대시보드)에서 보낸 단계 변경 명령을 실시간으로 받아 강제로 적용한다.
 *
 * Firestore: users/{참여자 ID}.remoteCommand
 *   - 대시보드가 씀: stage (1~4), id (명령마다 새 UUID), issuedAt
 *   - 앱이 씀(확인용): appliedId, appliedStage, appliedAt, status ("applied" / "invalid_stage")
 *
 * 같은 id 의 명령은 한 번만 적용한다. 적용하면 users/{ID}.intervention 도 함께 갱신해서
 * 대시보드에 기기의 현재 단계가 보이게 하고, MainActivity 시작 시 동기화와도 어긋나지 않게 한다.
 * MyAccessibilityService 에서 start/stop 한다(서비스가 살아 있는 동안 리스너 유지).
 */
class RemoteStageController(context: Context) {
    private val app = context.applicationContext
    private val db = FirebaseFirestore.getInstance()
    private var registration: ListenerRegistration? = null

    private val authListener = FirebaseAuth.AuthStateListener { auth ->
        if (auth.currentUser != null) ensureAttached()
    }

    fun start() {
        // 등록 즉시 현재 로그인 상태로 한 번 호출된다.
        FirebaseAuth.getInstance().addAuthStateListener(authListener)
    }

    fun stop() {
        FirebaseAuth.getInstance().removeAuthStateListener(authListener)
        registration?.remove()
        registration = null
    }

    /** 리스너가 아직 없으면 붙인다. 온보딩 후 참여자 ID 가 생긴 경우를 위해 화면 잠금 해제 때도 부른다. */
    fun ensureAttached() {
        if (registration != null) return
        if (FirebaseAuth.getInstance().currentUser == null) return
        val pid = ParticipantId.currentOrNull() ?: run {
            Logger.d("📡 RemoteStage: participant ID not set yet, skip")
            return
        }
        registration = db.collection(FirebaseConfig.ROOT_COLLECTION).document(pid)
            .addSnapshotListener { snap, err ->
                if (err != null) {
                    Logger.e("📡 RemoteStage listener error", err)
                    // 권한 오류 등으로 끊긴 경우 다음 ensureAttached() 에서 다시 붙도록 비운다.
                    registration?.remove()
                    registration = null
                    return@addSnapshotListener
                }
                if (snap != null) handle(snap)
            }
        Logger.d("📡 RemoteStage: listening users/$pid")
    }

    private fun handle(snap: DocumentSnapshot) {
        // 방금 앱이 쓴 ack 가 로컬에 먼저 반영된 스냅샷은 무시
        if (snap.metadata.hasPendingWrites()) return

        @Suppress("UNCHECKED_CAST")
        val cmd = snap.get(FIELD) as? Map<String, Any> ?: return
        val id = cmd["id"] as? String ?: return
        if (id == lastAppliedId()) return

        val stage = Stage.fromNumber((cmd["stage"] as? Number)?.toInt())
        setLastAppliedId(id)
        if (stage == null) {
            Logger.e("📡 RemoteStage: invalid stage '${cmd["stage"]}' (id=$id)")
            ack(snap, id, null)
            return
        }

        InterventionPrefs.setStage(app, stage)
        Logger.d("📡 RemoteStage: applied stage=${stage.number} ${stage.label} (id=$id)")
        ack(snap, id, stage)
    }

    private fun ack(snap: DocumentSnapshot, id: String, stage: Stage?) {
        val data = mutableMapOf<String, Any>(
            FIELD to mapOf(
                "appliedId" to id,
                "appliedStage" to (stage?.number ?: -1),
                "appliedAt" to FieldValue.serverTimestamp(),
                "status" to if (stage != null) "applied" else "invalid_stage"
            )
        )
        if (stage != null) data.putAll(FirestoreInterventionRepository.stageData(stage, "remote"))
        snap.reference.set(data, SetOptions.merge())
            .addOnFailureListener { Logger.e("📡 RemoteStage ack failed", it) }
    }

    private fun prefs() = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private fun lastAppliedId(): String? = prefs().getString(KEY_APPLIED_ID, null)
    private fun setLastAppliedId(id: String) = prefs().edit { putString(KEY_APPLIED_ID, id) }

    companion object {
        private const val FIELD = "remoteCommand"
        private const val PREFS = "argue_prefs"
        private const val KEY_APPLIED_ID = "remote_command_applied_id"
    }
}
