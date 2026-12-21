package com.p4c.arguewithai.repository.profiles

import com.p4c.arguewithai.repository.ParticipantId
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.SetOptions
import com.google.firebase.firestore.Source
import com.p4c.arguewithai.app.ExperimentMode
import com.p4c.arguewithai.app.Stage
import com.p4c.arguewithai.repository.FirebaseConfig
import kotlinx.coroutines.tasks.await

class FirestoreInterventionRepository {
    private val db = FirebaseFirestore.getInstance()

    /** 문서 ID = 참여자 ID (P1~PN) */
    private fun uid(): String = ParticipantId.current()

    private fun userDoc() =
        db.collection(FirebaseConfig.ROOT_COLLECTION).document(uid())

    /**
     * 기기의 현재 단계를 기록한다.
     * Firestore: users/{참여자 ID}.intervention = { stage, stageLabel, enabled, updatedAt, source }
     * (예전 주차 모델의 week / type 필드는 지운다)
     */
    suspend fun setStage(stage: Stage, source: String) {
        userDoc().set(stageData(stage, source), SetOptions.merge()).await()
    }

    /** 실험 모드 기록. Firestore: users/{참여자 ID}.experiment = { mode, updatedAt } */
    suspend fun setExperimentMode(mode: ExperimentMode) {
        val data = mapOf(
            "experiment" to mapOf(
                "mode" to mode.key,
                "updatedAt" to FieldValue.serverTimestamp()
            )
        )
        userDoc().set(data, SetOptions.merge()).await()
    }

    /** 저장된 단계. 없거나 예전 주차 모델 문서면 null. */
    suspend fun getStageOrNull(): Stage? {
        val snap = userDoc().get().await()
        @Suppress("UNCHECKED_CAST")
        val intervention = snap.get("intervention") as? Map<String, Any> ?: return null
        return Stage.fromNumber((intervention["stage"] as? Long)?.toInt())
    }

    fun Context.isOnline(): Boolean {
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val net = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(net) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    suspend fun syncLocalFromRemoteIfExists(context: Context) {
        FirebaseAuth.getInstance().currentUser ?: return
        val docRef = db.collection(FirebaseConfig.ROOT_COLLECTION).document(ParticipantId.current())

        try {
            if (context.isOnline()) {
                runCatching { db.enableNetwork().await() }
                runCatching { docRef.get(Source.SERVER).await() }
            }
        } catch (_: Exception) {
        }
    }

    companion object {
        /** users/{ID} 에 merge 로 쓸 intervention 필드. RemoteStageController 도 같은 형태로 쓴다. */
        fun stageData(stage: Stage, source: String): Map<String, Any> = mapOf(
            "intervention" to mapOf(
                "stage" to stage.number,
                "stageLabel" to stage.label,
                "enabled" to stage.hasIntervention,
                "updatedAt" to FieldValue.serverTimestamp(),
                "source" to source,          // remote / code / settings / init
                "week" to FieldValue.delete(),
                "type" to FieldValue.delete()
            )
        )
    }
}
