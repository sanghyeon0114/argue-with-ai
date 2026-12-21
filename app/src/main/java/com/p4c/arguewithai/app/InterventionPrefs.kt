package com.p4c.arguewithai.app

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import com.p4c.arguewithai.chat.prompts.FirstQuestionCache

/**
 * 현재 실험 단계([Stage])와 개입 여부를 기기에 저장한다.
 *
 * 개입 여부는 단계에서 파생된다(Baseline 만 false).
 * MyAccessibilityService 가 KEY("intervention_enabled") 변경을 listen 하고 있으므로
 * 단계 변경 시 두 값을 한 번의 edit 로 같이 기록한다.
 *
 * 단계는 다음 세 곳에서 바뀐다.
 *  - 관리자 페이지(대시보드) 원격 명령 → RemoteStageController
 *  - 메인 화면 인증 코드 입력
 *  - 관리자 설정 화면의 단계 직접 입력
 */
object InterventionPrefs {
    private const val PREFS = "argue_prefs"
    private const val KEY = "intervention_enabled"
    private const val KEY_STAGE = "experiment_stage"

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun getStage(context: Context): Stage =
        Stage.fromNumber(prefs(context).getInt(KEY_STAGE, -1)) ?: Stage.BASELINE

    /**
     * 단계를 저장한다. 값이 실제로 바뀌었으면 참가자에게 알림을 띄우고 true 를 돌려준다.
     * 처음 설정(저장된 단계 없음)일 때는 알림을 띄우지 않는다.
     */
    fun setStage(context: Context, stage: Stage): Boolean {
        val p = prefs(context)
        val previous = Stage.fromNumber(p.getInt(KEY_STAGE, -1))
        p.edit {
            putInt(KEY_STAGE, stage.number)
            putBoolean(KEY, stage.hasIntervention)
        }
        if (previous == stage) return false

        // Self-Justification 단계로 바뀌면 LLM 첫 질문 캐시를 미리 채워 둔다.
        if (stage == Stage.JUSTIFICATION) FirstQuestionCache.refillAsync(context)
        if (previous != null) StageNotifier.notifyChanged(context, stage)
        return true
    }

    /** 단계가 바뀔 때마다 [onChange] 를 부르는 리스너를 등록한다. 돌려받은 값으로 [removeStageListener] 할 것. */
    fun addStageListener(context: Context, onChange: (Stage) -> Unit): SharedPreferences.OnSharedPreferenceChangeListener {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == KEY_STAGE) onChange(getStage(context))
        }
        prefs(context).registerOnSharedPreferenceChangeListener(listener)
        return listener
    }

    fun removeStageListener(context: Context, listener: SharedPreferences.OnSharedPreferenceChangeListener) {
        prefs(context).unregisterOnSharedPreferenceChangeListener(listener)
    }

    fun isEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY, false)
}
