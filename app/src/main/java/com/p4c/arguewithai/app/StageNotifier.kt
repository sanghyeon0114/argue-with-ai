package com.p4c.arguewithai.app

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.p4c.arguewithai.R
import com.p4c.arguewithai.utils.Logger

/**
 * 실험 단계가 바뀌면 참가자에게 시스템 알림을 띄운다.
 * InterventionPrefs.setStage 에서 값이 실제로 바뀐 경우에만 호출된다
 * (관리자 페이지 원격 변경 / 메인 화면 코드 / 설정 화면 모두 포함).
 *
 * 문구는 [message] 한 곳에서 바꾼다. 참가자가 조건 이름을 알게 되는 것(요구 특성)을 피하려고
 * 기본값은 단계 번호만 보여준다.
 */
object StageNotifier {
    private const val CHANNEL_ID = "stage_change"
    private const val NOTIFICATION_ID = 2001

    private fun message(stage: Stage): String = "${stage.number}단계로 변경되었습니다."

    @SuppressLint("MissingPermission") // 아래에서 POST_NOTIFICATIONS 권한을 직접 확인한다
    fun notifyChanged(context: Context, stage: Stage) {
        if (!FeatureFlags.INTERVENTIONS_ENABLED) return
        val app = context.applicationContext
        ensureChannel(app)

        if (app.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            Logger.d("🔔 StageNotifier: notification permission not granted, skip")
            return
        }

        val openApp = PendingIntent.getActivity(
            app, 0,
            Intent(app, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val notification = NotificationCompat.Builder(app, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_stage)
            .setContentTitle("실험 단계 변경")
            .setContentText(message(stage))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setAutoCancel(true)
            .setContentIntent(openApp)
            .build()

        // 같은 ID 를 써서 최신 변경 알림 하나만 남긴다
        NotificationManagerCompat.from(app).notify(NOTIFICATION_ID, notification)
    }

    private fun ensureChannel(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL_ID) != null) return
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "실험 단계 변경", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "연구 진행자가 실험 단계를 바꾸면 알려줍니다."
            }
        )
    }
}
