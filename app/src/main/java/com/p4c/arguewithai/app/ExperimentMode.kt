package com.p4c.arguewithai.app

import android.content.Context
import androidx.core.content.edit
import com.p4c.arguewithai.chat.prompts.FirstQuestionCache

/**
 * 실험 모드. 수동적 시청이 얼마나 이어져야 개입을 띄울지 결정한다.
 *  - PRETEST   (사전 실험): 5초 — 오리엔테이션에서 개입 화면을 바로 보여주고 연습시키기 위함
 *  - EXPERIMENT (실험 시작): 10분 — 실제 현장 실험 기준
 *
 * [key] 는 Firestore(users/{ID}.experiment.mode, 세션 문서의 mode 필드)에 쓰이므로 바꾸지 말 것.
 */
enum class ExperimentMode(val key: String, val label: String, val passiveThresholdMs: Long) {
    PRETEST("pretest", "사전 실험", 5_000L),
    EXPERIMENT("experiment", "실험", 10 * 60_000L);

    val thresholdLabel: String
        get() = if (passiveThresholdMs < 60_000L) "${passiveThresholdMs / 1000}초" else "${passiveThresholdMs / 60_000}분"

    companion object {
        fun fromKey(key: String?): ExperimentMode? = entries.firstOrNull { it.key == key }
    }
}

object ExperimentModePrefs {
    private const val PREFS = "argue_prefs"
    const val KEY = "experiment_mode"

    @Volatile
    private var appContext: Context? = null

    /** Application.onCreate 에서 호출. Context 없이 [isRecording] 을 쓰기 위함 */
    fun init(context: Context) {
        appContext = context.applicationContext
    }

    /**
     * 연구 데이터(세션 로그·개입 대화 기록)를 Firebase 에 저장할지.
     * 실험 모드일 때만 true — 사전 실험 중 기록은 저장하지 않는다.
     * (단계·원격 명령 확인·모드 등 앱 제어용 기록은 이 값과 무관하게 저장된다)
     */
    fun isRecording(): Boolean {
        // 개입 기능이 꺼진 버전(Baseline 수집용)은 모드와 상관없이 항상 저장한다
        if (!FeatureFlags.INTERVENTIONS_ENABLED) return true
        val ctx = appContext ?: return false
        return get(ctx) == ExperimentMode.EXPERIMENT
    }

    /** 처음 설치하면 사전 실험 모드 (오리엔테이션에서 연습 → 진행자가 실험 시작으로 전환) */
    fun get(context: Context): ExperimentMode =
        ExperimentMode.fromKey(prefs(context).getString(KEY, null)) ?: ExperimentMode.PRETEST

    fun set(context: Context, mode: ExperimentMode) {
        prefs(context).edit { putString(KEY, mode.key) }
    }

    // ── 사전 실험 과제: 1 Number Input · 2 Self-Affirmation · 3 Self-Justification ──
    private const val KEY_PRETEST_TASK = "pretest_task"

    /** 사전 실험 과제 번호(1~3) 순서대로의 개입. 실험 단계(Stage)와 별개로, 사전 실험 모드에서만 쓰인다. */
    val PRETEST_TASKS: List<Stage> = listOf(Stage.NUMBER_INPUT, Stage.AFFIRMATION, Stage.JUSTIFICATION)

    fun getPretestTask(context: Context): Stage {
        val stored = Stage.fromNumber(prefs(context).getInt(KEY_PRETEST_TASK, -1))
        return stored?.takeIf { it in PRETEST_TASKS } ?: Stage.NUMBER_INPUT
    }

    fun setPretestTask(context: Context, task: Stage) {
        require(task in PRETEST_TASKS) { "pretest task must be an intervention, was $task" }
        prefs(context).edit { putInt(KEY_PRETEST_TASK, task.number) }
        if (task == Stage.JUSTIFICATION) FirstQuestionCache.refillAsync(context)
    }

    /**
     * 지금 개입을 띄운다면 어떤 개입인지. 띄우지 않으면 null.
     *  - 사전 실험: 실험 단계와 무관하게 선택한 사전 실험 과제
     *  - 실험: 현재 실험 단계 (Baseline 이면 null)
     */
    fun activeIntervention(context: Context): Stage? =
        if (!FeatureFlags.INTERVENTIONS_ENABLED) null // 개입 기능 꺼짐
        else if (get(context) == ExperimentMode.PRETEST) getPretestTask(context)
        else InterventionPrefs.getStage(context).takeIf { it.hasIntervention }

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
