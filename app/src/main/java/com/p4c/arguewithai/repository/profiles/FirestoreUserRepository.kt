package com.p4c.arguewithai.repository.profiles

import com.p4c.arguewithai.repository.ParticipantId
import com.google.firebase.Timestamp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.SetOptions
import com.google.firebase.firestore.Source
import com.p4c.arguewithai.repository.FirebaseConfig
import java.util.Date

/** 참여자 번호 사용 가능 여부 ([FirestoreUserRepository.checkParticipantId]) */
enum class ParticipantIdCheck {
    /** 아무도 쓰지 않는 번호 */
    AVAILABLE,
    /** 이 기기(같은 Firebase 로그인)가 이미 쓰던 번호 — 재설치·온보딩 재진행 시 이어서 사용 가능 */
    OWN,
    /** 다른 기기가 이미 쓰고 있는 번호 */
    TAKEN,
    /** 서버 확인 실패 (네트워크 등) */
    ERROR
}

class FirestoreUserRepository {
    private val db = FirebaseFirestore.getInstance()
    private val auth = FirebaseAuth.getInstance()

    /** 문서 ID = 참여자 ID (P1~PN) */
    private fun uid(): String = ParticipantId.current()

    private fun userDoc() =
        db.collection(FirebaseConfig.ROOT_COLLECTION).document(uid())

    /**
     * 참가자 정보 저장. Firestore: users/{참여자 ID}.userInfo = { participantId, name(이름), updatedAt }
     * 대시보드는 name 을 참가자 이름으로 보여준다.
     */
    fun setUserInfo(participantId: String, name: String, onResult: (Boolean) -> Unit = {}) {
        val data = mapOf(
            "userInfo" to mapOf(
                "participantId" to participantId,
                "name" to name,
                // 이 번호를 쓰는 기기 식별용 (checkParticipantId 에서 같은 기기인지 판단)
                "authUid" to (auth.currentUser?.uid ?: ""),
                "updatedAt" to Timestamp(Date())
            )
        )

        db.collection(FirebaseConfig.ROOT_COLLECTION).document(participantId)
            .set(data, SetOptions.merge())
            .addOnSuccessListener { onResult(true) }
            .addOnFailureListener { onResult(false) }
    }

    /**
     * 참여자 번호가 이미 쓰이고 있는지 서버에서 확인한다 (캐시가 아니라 서버 값 기준).
     * users/{참여자 ID} 문서가 있으면 사용 중. 다만 그 문서의 userInfo.authUid 가 지금 로그인과 같으면
     * 이 기기가 쓰던 번호이므로 [ParticipantIdCheck.OWN] 으로 이어서 쓰게 한다.
     */
    fun checkParticipantId(participantId: String, onResult: (ParticipantIdCheck) -> Unit) {
        db.collection(FirebaseConfig.ROOT_COLLECTION).document(participantId)
            .get(Source.SERVER)
            .addOnSuccessListener { snap ->
                if (!snap.exists()) {
                    onResult(ParticipantIdCheck.AVAILABLE)
                    return@addOnSuccessListener
                }
                @Suppress("UNCHECKED_CAST")
                val ownerUid = (snap.get("userInfo") as? Map<String, Any>)?.get("authUid") as? String
                val myUid = auth.currentUser?.uid
                onResult(if (myUid != null && ownerUid == myUid) ParticipantIdCheck.OWN else ParticipantIdCheck.TAKEN)
            }
            .addOnFailureListener { onResult(ParticipantIdCheck.ERROR) }
    }

    /** 사전에 고른 Self-Affirmation 가치 저장 */
    fun setAffirmationValues(values: List<String>, onResult: (Boolean) -> Unit = {}) {
        val data = mapOf(
            "affirmationValues" to mapOf(
                "values" to values,
                "updatedAt" to Timestamp(Date())
            )
        )

        userDoc().set(data, SetOptions.merge())
            .addOnSuccessListener { onResult(true) }
            .addOnFailureListener { onResult(false) }
    }

    fun getUserName(onResult: (String?) -> Unit) {
        userDoc().get()
            .addOnSuccessListener { snapshot ->
                @Suppress("UNCHECKED_CAST")
                val userInfo = snapshot.get("userInfo") as? Map<String, Any>
                onResult(userInfo?.get("name") as? String)
            }
            .addOnFailureListener { onResult(null) }
    }
}
