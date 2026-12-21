package com.p4c.arguewithai.app

import android.content.Context
import android.os.Build
import android.content.pm.PackageManager
import com.p4c.arguewithai.utils.Logger

/**
 * [디버그 빌드 전용] Android Studio 에서 Run 으로 새로 설치될 때마다 앱 상태를 처음으로 되돌린다.
 * → 온보딩(참여자 번호 입력)부터 다시 시작.
 *
 * 새 설치 판단: 패키지의 lastUpdateTime 이 지난 실행 때와 다르면 Run 으로 다시 설치된 것.
 * 지우는 것: app_prefs(참여자 번호·온보딩·자기확언 가치), argue_prefs(단계·모드·사전 실험 과제 등)
 * 남기는 것:
 *  - App Check 디버그 토큰 (Firebase SDK 저장소) → 매번 콘솔에 다시 등록할 필요 없음
 *  - Firebase 로그인 상태, LLM 첫 질문 캐시
 *  - 기기에만 있는 NASA-TLX 응답, 디버그 오버레이 설정
 * 오버레이·접근성 권한은 시스템 설정이라 유지되며, 온보딩에서 해당 단계는 자동으로 건너뛴다.
 *
 * 릴리스 빌드에는 아무것도 하지 않는 같은 이름의 객체가 있다 (src/release).
 */
object DevFreshStart {
    private const val MARKER_PREFS = "dev_fresh_start"
    private const val KEY_LAST_UPDATE = "last_update_time"
    private val KEEP_ARGUE_KEYS = setOf("tlx_records", DebugOverlayPrefs.KEY)

    fun apply(context: Context) {
        val lastUpdate = runCatching {
            val pm = context.packageManager
            if (Build.VERSION.SDK_INT >= 33) pm.getPackageInfo(context.packageName, PackageManager.PackageInfoFlags.of(0)).lastUpdateTime
            else @Suppress("DEPRECATION") pm.getPackageInfo(context.packageName, 0).lastUpdateTime
        }.getOrNull() ?: return

        val marker = context.getSharedPreferences(MARKER_PREFS, Context.MODE_PRIVATE)
        if (marker.getLong(KEY_LAST_UPDATE, -1L) == lastUpdate) return

        // 다른 코드가 읽기 전에 끝나야 하므로 commit()(동기)로 지운다
        context.getSharedPreferences("app_prefs", Context.MODE_PRIVATE).edit().clear().commit()

        val argue = context.getSharedPreferences("argue_prefs", Context.MODE_PRIVATE)
        val keep = argue.all.filterKeys { it in KEEP_ARGUE_KEYS }
        argue.edit().apply {
            clear()
            keep.forEach { (k, v) ->
                when (v) {
                    is String -> putString(k, v)
                    is Boolean -> putBoolean(k, v)
                    is Int -> putInt(k, v)
                    is Long -> putLong(k, v)
                    is Float -> putFloat(k, v)
                }
            }
        }.commit()

        marker.edit().putLong(KEY_LAST_UPDATE, lastUpdate).commit()
        Logger.d("🧹 DevFreshStart: new install detected → app state reset (onboarding from step 1)")
    }
}
