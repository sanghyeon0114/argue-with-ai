package com.p4c.arguewithai.chat.prompts

import android.content.Context
import com.p4c.arguewithai.app.ExperimentModePrefs
import com.p4c.arguewithai.app.Stage
import com.p4c.arguewithai.platform.ai.chat.ChatAIClient
import com.p4c.arguewithai.platform.ai.chat.ChatContract
import com.p4c.arguewithai.utils.Logger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject

/**
 * Justification 첫 질문(질문 1: 앱 실행 의도 확인)을 미리 만들어 두는 캐시.
 * LLM 응답을 기다리지 않고 바로 보여 주기 위해 [TARGET_SIZE]개를 채워 둔다.
 */
object FirstQuestionCache {
    private const val PREFS = "first_question_cache"
    private fun keyQueue(stage: Int) = "queue_$stage"
    private fun keyLastUsed(stage: Int) = "last_used_$stage"
    private const val TARGET_SIZE = 2
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val refillMutex = Mutex()
    private val lock = Any()

    fun take(context: Context, stage: Int): String? = synchronized(lock) {
        val prefs = prefs(context)
        val queue = readQueue(context, stage)
        if (queue.isEmpty()) return null
        val first = queue.removeAt(0)
        prefs.edit()
            .putString(keyQueue(stage), JSONArray(queue).toString())
            .putString(keyLastUsed(stage), first)
            .apply()
        Logger.d("[FirstQuestionCache] take stage=$stage (remaining=${queue.size})")
        first
    }

    fun refillAsync(context: Context) {
        val appContext = context.applicationContext
        scope.launch { refill(appContext) }
    }

    private suspend fun refill(context: Context) {
        if (!isLlmCondition(context)) return
        refillMutex.withLock {
            try {
                val client = ChatAIClient(JustificationPrompts.SYSTEM_PROMPT)
                for (stage in listOf(JustificationPrompts.STAGE_INTENT)) {
                    while (readQueue(context, stage).size < TARGET_SIZE) {
                        val text = generate(client, stage, avoid = avoidList(context, stage)) ?: break
                        synchronized(lock) {
                            val queue = readQueue(context, stage)
                            queue.add(text)
                            prefs(context).edit().putString(keyQueue(stage), JSONArray(queue).toString()).apply()
                        }
                        Logger.d("[FirstQuestionCache] stored stage=$stage (size=${readQueue(context, stage).size})")
                    }
                }
            } catch (e: Exception) {
                Logger.e("[FirstQuestionCache] refill failed", e)
            }
        }
    }

    private suspend fun generate(client: ChatAIClient, stage: Int, avoid: List<String>): String? {
        val prompt = buildString {
            append(JustificationPrompts.startPrompt())
            if (avoid.isNotEmpty()) {
                append("\n\n[참고]\n- 아래 문장과 똑같은 문장은 피하세요. 단, 표현을 억지로 바꾸지 말고 자연스러움을 우선하세요.\n")
                avoid.forEach { append("- \"").append(it).append("\"\n") }
            }
        }
        val raw = client.generateResponse(prompt, emptyList()).text ?: return null
        val text = runCatching { JSONObject(raw).getString(ChatContract.FIELD_TEXT).trim() }.getOrNull()
        return text?.takeIf { it.isNotEmpty() }
    }

    private fun avoidList(context: Context, stage: Int): List<String> = synchronized(lock) {
        val lastUsed = prefs(context).getString(keyLastUsed(stage), null)
        readQueue(context, stage) + listOfNotNull(lastUsed)
    }

    private fun readQueue(context: Context, stage: Int): MutableList<String> {
        val raw = prefs(context).getString(keyQueue(stage), null) ?: return mutableListOf()
        return runCatching {
            val arr = JSONArray(raw)
            MutableList(arr.length()) { arr.getString(it) }
        }.getOrDefault(mutableListOf())
    }

    private fun isLlmCondition(context: Context): Boolean =
        ExperimentModePrefs.activeIntervention(context) == Stage.JUSTIFICATION

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
