package com.p4c.arguewithai.app

import android.app.Application
import com.google.firebase.FirebaseApp
import com.p4c.arguewithai.chat.prompts.FirstQuestionCache
import com.p4c.arguewithai.repository.ParticipantId
class ArgueWithAi : Application() {
    override fun onCreate() {
        super.onCreate()
        // 디버그 빌드: Android Studio Run 으로 새로 설치되면 온보딩부터 다시 (릴리스는 아무것도 안 함)
        DevFreshStart.apply(this)
        ParticipantId.init(this)
        ExperimentModePrefs.init(this)
        FirebaseApp.initializeApp(this)
        AppCheckInstaller.install()
        FirstQuestionCache.refillAsync(this)
    }
}