package com.p4c.arguewithai.intervention.prompt

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.ResultReceiver
import com.p4c.arguewithai.app.ExperimentModePrefs
import com.p4c.arguewithai.app.Stage
import com.p4c.arguewithai.chat.activity.LlmChatbotActivity
import com.p4c.arguewithai.chat.activity.RuleBasedChatbotActivity
import com.p4c.arguewithai.repository.SessionId
import com.p4c.arguewithai.utils.Logger

class Prompt(
    private val context: Context,
    private val onClosed: (reason: String) -> Unit = {}
) {
    private var lastShownSessionId: SessionId? = null

    private val resultReceiver = object : ResultReceiver(Handler(Looper.getMainLooper())) {
        override fun onReceiveResult(resultCode: Int, resultData: Bundle?) {
            val reason = resultData?.getString("reason") ?: "unknown"
            Logger.d("ChatActivity closed. reason=$reason")
            onClosed(reason)
        }
    }

    fun show(sessionId: SessionId?): Boolean {
        // 사전 실험: 선택한 과제 / 실험: 현재 단계 (Baseline 이면 개입 없음)
        val intervention = ExperimentModePrefs.activeIntervention(context) ?: return false
        if (sessionId != null && sessionId == lastShownSessionId) {
            //Logger.d("❌ showPrompt: already shown for sessionId=$sessionId, skip")
            return true
        }

        lastShownSessionId = sessionId

        val i = when (intervention) {
            Stage.JUSTIFICATION -> Intent(context, LlmChatbotActivity::class.java)
            Stage.AFFIRMATION -> Intent(context, RuleBasedChatbotActivity::class.java)
                .putExtra(RuleBasedChatbotActivity.EXTRA_SCRIPT, RuleBasedChatbotActivity.SCRIPT_AFFIRMATION)
            Stage.NUMBER_INPUT -> Intent(context, RuleBasedChatbotActivity::class.java)
                .putExtra(RuleBasedChatbotActivity.EXTRA_SCRIPT, RuleBasedChatbotActivity.SCRIPT_NUMBER_INPUT)
            Stage.BASELINE -> return false
        }

        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        i.putExtra("receiver", resultReceiver)
        i.putExtra("session_id", sessionId?.value ?: "")

        context.startActivity(i)
        return true
    }
}