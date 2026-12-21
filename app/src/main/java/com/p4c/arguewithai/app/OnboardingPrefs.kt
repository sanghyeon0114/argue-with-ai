package com.p4c.arguewithai.app

import android.accessibilityservice.AccessibilityServiceInfo
import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.view.accessibility.AccessibilityManager
import androidx.core.content.edit
import androidx.core.net.toUri
import com.p4c.arguewithai.chat.prompts.AffirmationPrompts
import com.p4c.arguewithai.platform.accessibility.MyAccessibilityService
import com.p4c.arguewithai.repository.ParticipantId

object OnboardingPrefs {
    private const val PREFS = "app_prefs"
    private const val KEY_PARTICIPANT_NAME = "participant_name"
    private const val KEY_PIP_CONFIRMED = "pip_setup_confirmed"
    /** 온보딩에서 사용자가 '다음'으로 마친 단계 수 (0~4). 권한이 이미 있어도 단계를 건너뛰지 않기 위함 */
    private const val KEY_ONBOARDING_PROGRESS = "onboarding_progress"
    const val ONBOARDING_STEP_COUNT = 4
    private const val KEY_AFFIRMATION_VALUES = "affirmation_values"
    /** 참가자 실명 (참여자 ID 와 별개. ID 는 KEY_PARTICIPANT_NAME 에 "PN" 형태로 저장) */
    private const val KEY_REAL_NAME = "participant_real_name"
    private const val KEY_LAST_AFFIRMATION_VALUE = "last_affirmation_value"

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun getCachedName(context: Context): String? =
        prefs(context).getString(KEY_PARTICIPANT_NAME, null)?.takeIf { it.isNotBlank() }

    fun setCachedName(context: Context, name: String) {
        prefs(context).edit { putString(KEY_PARTICIPANT_NAME, name) }
    }

    /** 참가자 이름 (온보딩 1단계에서 번호와 함께 입력). 없으면 null */
    fun getRealName(context: Context): String? =
        prefs(context).getString(KEY_REAL_NAME, null)?.takeIf { it.isNotBlank() }

    fun setRealName(context: Context, name: String) {
        prefs(context).edit { putString(KEY_REAL_NAME, name.trim()) }
    }

    fun isOverlayGranted(context: Context): Boolean = Settings.canDrawOverlays(context)

    fun isAccessibilityGranted(context: Context): Boolean {
        val am = context.getSystemService(Context.ACCESSIBILITY_SERVICE) as AccessibilityManager
        val enabled = am.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK)
        val target = ComponentName(context, MyAccessibilityService::class.java)
        return enabled.any {
            val s = it.resolveInfo.serviceInfo
            s.packageName == target.packageName && s.name == target.className
        }
    }

    /**
     * 마친 단계 수. 이 값이 생기기 전에 온보딩을 끝낸 기기(번호·이름·PIP 확인이 모두 있음)는 모두 마친 것으로 본다.
     */
    fun getOnboardingProgress(context: Context): Int {
        val p = prefs(context)
        if (p.contains(KEY_ONBOARDING_PROGRESS)) return p.getInt(KEY_ONBOARDING_PROGRESS, 0)
        val legacyDone = ParticipantId.isValid(getCachedName(context)) && getRealName(context) != null && isPipConfirmed(context)
        return if (legacyDone) ONBOARDING_STEP_COUNT else 0
    }

    /** [step] 번째 단계(1부터)를 마쳤다고 기록한다. 이미 더 진행했으면 그대로 둔다. */
    fun completeOnboardingStep(context: Context, step: Int) {
        if (getOnboardingProgress(context) >= step) return
        prefs(context).edit { putInt(KEY_ONBOARDING_PROGRESS, step) }
    }

    fun isPipConfirmed(context: Context): Boolean = prefs(context).getBoolean(KEY_PIP_CONFIRMED, false)

    fun setPipConfirmed(context: Context, confirmed: Boolean) {
        prefs(context).edit { putBoolean(KEY_PIP_CONFIRMED, confirmed) }
    }

    /** 사전에 고른 Self-Affirmation 가치 (고른 순서 유지). 없으면 빈 리스트 */
    fun getAffirmationValues(context: Context): List<String> =
        prefs(context).getString(KEY_AFFIRMATION_VALUES, null)
            ?.split(",")
            ?.map { it.trim() }
            ?.filter { it in AffirmationPrompts.keyword }
            .orEmpty()

    fun setAffirmationValues(context: Context, values: List<String>) {
        prefs(context).edit { putString(KEY_AFFIRMATION_VALUES, values.joinToString(",")) }
    }

    fun hasAffirmationValues(context: Context): Boolean =
        getAffirmationValues(context).isNotEmpty()

    fun getLastAffirmationValue(context: Context): String? =
        prefs(context).getString(KEY_LAST_AFFIRMATION_VALUE, null)

    fun setLastAffirmationValue(context: Context, value: String) {
        prefs(context).edit { putString(KEY_LAST_AFFIRMATION_VALUE, value) }
    }

    fun isOnboardingComplete(context: Context): Boolean {
        return getOnboardingProgress(context) >= ONBOARDING_STEP_COUNT &&
            ParticipantId.isValid(getCachedName(context)) &&
            getRealName(context) != null &&
            isOverlayGranted(context) &&
            isAccessibilityGranted(context) &&
            isPipConfirmed(context)
    }

    fun requestOverlayPermission(activity: Activity) {
        val intent = Intent(
            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
            "package:${activity.packageName}".toUri()
        )
        activity.startActivity(intent)
    }

    fun openAccessibilitySettings(activity: Activity) {
        val intent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).apply {
            addCategory(Intent.CATEGORY_DEFAULT)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { activity.startActivity(intent) }
    }

    fun openPipSettingsForApp(context: Context, packageName: String) {
        try {
            val intent = Intent("android.settings.PICTURE_IN_PICTURE_SETTINGS").apply {
                data = "package:$packageName".toUri()
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        } catch (_: Exception) {
            val fallback = Intent(
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                "package:$packageName".toUri()
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(fallback)
        }
    }
}
