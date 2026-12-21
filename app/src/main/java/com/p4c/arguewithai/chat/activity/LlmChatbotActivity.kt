package com.p4c.arguewithai.chat.activity

import android.annotation.SuppressLint
import android.content.pm.ActivityInfo
import android.os.Build
import android.os.Bundle
import android.os.ResultReceiver
import android.view.View
import android.widget.EditText
import android.widget.ImageButton
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.RecyclerView
import com.google.firebase.ai.type.Content
import com.google.firebase.ai.type.content
import com.p4c.arguewithai.R
import com.p4c.arguewithai.chat.ChatAdapter
import com.p4c.arguewithai.repository.PilotTrialRecorder
import com.p4c.arguewithai.chat.Message
import com.p4c.arguewithai.chat.prompts.FallbackQuestions
import com.p4c.arguewithai.chat.prompts.FirstQuestionCache
import com.p4c.arguewithai.chat.prompts.JustificationPrompts
import com.p4c.arguewithai.chat.ui.*
import com.p4c.arguewithai.platform.ai.chat.ChatAIClient
import com.p4c.arguewithai.platform.ai.chat.ChatContract
import com.p4c.arguewithai.platform.ai.scoring.ScoringAIClient
import com.p4c.arguewithai.platform.ai.scoring.ScoringContract
import com.p4c.arguewithai.repository.intervention.JustificationMessage
import com.p4c.arguewithai.repository.intervention.ExitMethod
import com.p4c.arguewithai.repository.intervention.FirestoreJustificationRepository
import com.p4c.arguewithai.repository.intervention.Sender
import com.p4c.arguewithai.utils.Logger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONObject
import kotlin.random.Random

object LlmChatbotActivityStatus {
    @Volatile var isOpen: Boolean = false
}

private data class JustificationResult(
    val text: String,
    val score: Boolean,
    /** score 가 판정 AI 의 실제 결과인지 (false 면 판정 실패로 통과 처리한 값) */
    val scored: Boolean = true,
    /** text 를 LLM 이 생성했는지 (false: assets 대체 질문·고정 문장) */
    val isLlm: Boolean = true
)

private data class LlmChatbotState(
    var isUserTurn: Boolean = false,
    var finalMessageShown: Boolean = false,
    var hasSentResult: Boolean = false,
    var order: Int = 0, // conversation count
    var index: Int = 0, // 지금 묻고 있는 질문 단계 (0: 앱 실행 의도, 1: 의미성, 2: 감정·후회)
    var step: Int = 0,  // 몇 번째 질문인지 (0: 질문 1, 1: 질문 2)
    var currentUserMessage: JustificationResult = JustificationResult("", false)
)

class LlmChatbotActivity : ComponentActivity() {
    private lateinit var ui: ChatUiRefs
    private lateinit var recycler: RecyclerView
    private lateinit var etMessage: EditText
    private lateinit var btnSend: ImageButton
    private lateinit var bottomBar: View
    private lateinit var adapter: ChatAdapter

    private val messages = mutableListOf<Message>()
    /**
     * 질문 2개: 질문 1은 항상 앱 실행 의도(0), 질문 2는 의미성(1)·감정·후회(2) 중 무작위.
     */
    private val secondStage: Int = JustificationPrompts.SECOND_STAGES.random(Random.Default)
    private val stages: List<Int> = listOf(JustificationPrompts.STAGE_INTENT, secondStage)
    private val CACHED_FIRST_MESSAGE_DELAY_MS: Long = 1000L
    private val AI_TIMEOUT_MS: Long = 10_000L
    private val _chatHistory = mutableListOf<Content>()
    /** 마지막으로 표시한 챗봇 메시지 (판정 AI 에 '직전 질문'으로 넘김) */
    private var lastBotMessage: String = ""

    private val repo = FirestoreJustificationRepository()

    private var state = LlmChatbotState(index = JustificationPrompts.STAGE_INTENT)
    /** 사용자가 보낸 메시지 전체의 글자 수(공백 포함). 종료 시 Firestore exit.totalChars 로 저장 */
    private var totalChars = 0
    /** 사전 실험 모드일 때 시행 기록(수행 시간·글자 수)을 users/{ID}/Pilot 에 저장 */
    private val pilotTrial = PilotTrialRecorder("justification")
    private val sessionId: String by lazy {
        intent.getStringExtra("session_id") ?: System.currentTimeMillis().toString()
    }
    private val receiver by lazy {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra("receiver", ResultReceiver::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra("receiver")
        }
    }
    private val scoringClient = ScoringAIClient(JustificationPrompts.SCORING_SYSTEM_PROMPT)
    private val chatClient = ChatAIClient(JustificationPrompts.SYSTEM_PROMPT)

    @SuppressLint("SourceLockedOrientationActivity")
    override fun onCreate(savedInstanceState: Bundle?) {
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        super.onCreate(savedInstanceState)
        LlmChatbotActivityStatus.isOpen = true
        setupUI()
        lifecycleScope.launch {
            runCatching { repo.logStart(sessionId) }.onFailure { it.printStackTrace() }
        }
        sendFirstChatbotMessage()
    }
    // ---------------------------
    // Basic Code
    // ---------------------------
    private fun sendUserMessage(currentMessage: String) {
        if (!state.isUserTurn) return
        state.isUserTurn = false
        updateSendButtonState()

        showMessage(Sender.USER, currentMessage, state.order, state.index)
        state.currentUserMessage = state.currentUserMessage.copy(text = currentMessage)
        sendChatbotMessage()
    }

    private fun sendFirstChatbotMessage() {
        lifecycleScope.launch {
            try {
                Logger.d("[Justification] stages=$stages")
                val cached = FirstQuestionCache.take(this@LlmChatbotActivity, JustificationPrompts.STAGE_INTENT)
                val firstText = if (cached != null) {
                    simulateTypingDelay { delay(CACHED_FIRST_MESSAGE_DELAY_MS); cached }
                } else {
                    getChatbotMessage { callAi("first") { getFirstJustificationResponse() } }?.text
                }
                val source = when {
                    cached != null -> "cache"
                    firstText != null -> "live"
                    else -> "fallback"
                }
                Logger.d("first message source=$source")
                FirstQuestionCache.refillAsync(this@LlmChatbotActivity)
                showMessage(Sender.CHATBOT, firstText ?: FallbackQuestions.random(this@LlmChatbotActivity, JustificationPrompts.STAGE_INTENT), state.order, state.index, isLlm = firstText != null)
                state.isUserTurn = true
                handleTurnTransition()
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                Logger.e("[LlmChatbot] first message failed → fallback", e)
                showMessage(Sender.CHATBOT, FallbackQuestions.random(this@LlmChatbotActivity, JustificationPrompts.STAGE_INTENT), state.order, state.index, isLlm = false)
                state.isUserTurn = true
                updateSendButtonState()
            }
        }
    }

    private fun sendChatbotMessage() {
        lifecycleScope.launch {
            try {
                val currentIdx = state.index
                val isLastStep = state.step >= stages.lastIndex
                val currentOrder = state.order
                val currentMessage = state.currentUserMessage

                val response = getChatbotMessage { getJustificationResponse(currentIdx, currentMessage.text, isLastStep) }
                state.currentUserMessage = state.currentUserMessage.copy(score = response.score)
                if (response.scored) saveScoreInFirebase(response.score, currentOrder)

                // 성의 있는 답: 질문 1 → 질문 2로, 질문 2 → 종료 메시지
                // 성의 없는 답: 같은 질문을 다시 묻는다 (재질문 횟수 제한 없음)
                if (response.score) {
                    if (isLastStep) {
                        state.finalMessageShown = true
                    } else {
                        state.step++
                        state.index = stages[state.step]
                    }
                }

                state.order++
                showMessage(Sender.CHATBOT, response.text, state.order, state.index, isLlm = response.isLlm)

                handleTurnTransition()
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                Logger.e("[LlmChatbot] turn failed → fallback", e)
                state.order++
                showMessage(Sender.CHATBOT, fallbackText(state.index), state.order, state.index, isLlm = false)
                state.isUserTurn = true
                updateSendButtonState()
            }
        }
    }

    // ---------------------------
    // Process Chat Flow
    // ---------------------------
    private suspend fun <T> getChatbotMessage(promptFunction: suspend () -> T): T {
        val response: T = simulateTypingDelay {
            promptFunction()
        }
        return response
    }

    private suspend fun <T> simulateTypingDelay(fetchAction: suspend () -> T): T {
        val typing = addTypingBubble()
        val result = fetchAction()
        removeTypingBubble(typing)

        return result
    }

    private suspend fun handleTurnTransition() {
        if (state.finalMessageShown) {
            state.isUserTurn = false
            updateSendButtonState()

            // Baseline·Self-Affirmation 과 동일하게 종료 메시지 표시 0.5초 뒤 자동 종료
            delay(500)
            closePrompt(reason = "final_ack")
        } else {
            state.isUserTurn = true
            updateSendButtonState()
        }
    }

    // ---------------------------
    // AI
    // ---------------------------
    private suspend fun getFirstJustificationResponse(): ChatContract.Type? {
        val chatPrompt: String = JustificationPrompts.startPrompt()
        return getChatResponse(chatPrompt)
    }

    /**
     * 판정 AI 1개 + 문장 AI(질문 2로 넘어가는 문장 / 재질문 문장)를 동시에 호출하고, 판정 결과에 맞는 문장을 고른다.
     *  - 질문 1, 성의 있음 : 질문 2(secondStage)로 넘어가는 문장 (실패하면 FallbackQuestions.next)
     *  - 질문 2, 성의 있음 : 고정 종료 메시지
     *  - 성의 없음         : 같은 질문 재질문 (실패하면 assets 대체 질문)
     *  - 판정 실패 : 대화가 멈추지 않도록 통과(true)로 처리 (scored = false 로 표시, Firestore 에 기록하지 않음)
     */
    private suspend fun getJustificationResponse(currentIdx: Int, prevMessage: String, isLastStep: Boolean): JustificationResult = supervisorScope {
        val scoring = async { callAi("scoring") { getScoringResponse(JustificationPrompts.scoringPrompt(lastBotMessage, prevMessage)) } }
        val nextReply = if (isLastStep) null else async { callAi("reply:next") { getChatResponse(JustificationPrompts.nextPrompt(prevMessage, secondStage)) } }
        val retryReply = async { callAi("reply:retry") { getChatResponse(JustificationPrompts.retryPrompt(currentIdx, prevMessage)) } }

        val scoringResult = scoring.await()
        val score = scoringResult?.score ?: true
        Logger.d("[Justification] idx=$currentIdx last=$isLastStep score=$score scored=${scoringResult != null}")

        if (score && isLastStep) {
            retryReply.cancel()
            return@supervisorScope JustificationResult(
                text = JustificationPrompts.FINAL_MESSAGE,
                score = true,
                scored = scoringResult != null,
                isLlm = false
            )
        }

        val text = if (score) {
            retryReply.cancel()
            nextReply?.await()?.text
        } else {
            nextReply?.cancel()
            retryReply.await()?.text
        }
        if (text == null) Logger.w("[Justification] reply failed → fallback (score=$score)")

        JustificationResult(
            text = text ?: if (score) FallbackQuestions.next(this@LlmChatbotActivity, secondStage) else fallbackText(currentIdx),
            score = score,
            scored = scoringResult != null,
            isLlm = text != null
        )
    }

    /** 같은 단계 재질문용 대체 질문 (stage 0~2 → q1~q3) */
    private fun fallbackText(stage: Int): String = FallbackQuestions.random(this, stage)

    /** AI 호출을 시간 제한과 함께 실행한다. 에러·시간 초과·해석 실패면 null. */
    private suspend fun <T : Any> callAi(tag: String, block: suspend () -> T?): T? {
        return try {
            val result = withTimeoutOrNull(AI_TIMEOUT_MS) { block() }
            if (result == null) Logger.w("[AI:$tag] no result (timeout or invalid response)")
            result
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Logger.e("[AI:$tag] failed", e)
            null
        }
    }

    /** 문장 AI 응답. 비어 있거나 해석에 실패하면 null. */
    private suspend fun getChatResponse(prompt: String): ChatContract.Type? {
        val response = chatClient.generateResponse(prompt, historyForPrompt())
        val raw = response.text ?: return null
        return runCatching {
            JSONObject(raw).getString(ChatContract.FIELD_TEXT).trim()
        }.getOrNull()
            ?.takeIf { it.isNotEmpty() }
            ?.let { ChatContract.Type(text = it) }
    }

    /** 판정 AI 응답. 해석에 실패하면 null. */
    private suspend fun getScoringResponse(prompt: String): ScoringContract.Type? {
        // 질문·답이 프롬프트에 모두 들어 있으므로 대화 기록 없이 단독 호출
        val response = scoringClient.generateResponse(prompt, emptyList())
        val raw = response.text ?: return null
        return runCatching {
            ScoringContract.Type(score = JSONObject(raw).getBoolean(ScoringContract.FIELD_SCORE))
        }.getOrNull()
    }

    // ---------------------------
    // Chatting System
    // ---------------------------
    private fun sendUserText() {
        val raw = etMessage.text?.toString().orEmpty()
        val text = raw.trim()
        val decision = validateInput(text) ?: return

        when (decision) {
            InputDecision.CloseStopKeyword -> {
                closePrompt(reason = "user_stop_keyword")
                return
            }
            InputDecision.CloseFinalAck -> {
                closePrompt(reason = "final_ack")
                return
            }
            InputDecision.Accept -> {
                totalChars += text.length
                etMessage.setText("")
                updateSendButtonState()
                sendUserMessage(text)
            }
        }
    }

    /** @param isLlm 챗봇 메시지를 LLM 이 생성했는지. 사용자 메시지는 null. */
    private fun showMessage(sender: Sender, text: String, order: Int, questionIdx: Int, isLlm: Boolean? = null) {
        val prev = messages.lastIndex
        if (prev >= 0) adapter.notifyItemChanged(prev)

        val isUser = (sender == Sender.USER)
        messages.add(Message(text = text, isUser = isUser))

        addMessageInList(sender, text)
        adapter.notifyItemInserted(messages.lastIndex)
        recycler.post { recycler.scrollToPosition(messages.lastIndex) }

        //printChatHistory() // DEBUG CODE
        saveChatInFirebase(sender, text, order, questionIdx, isLlm)
        pilotTrial.onMessage(sender, text, questionIdx = questionIdx, isLlm = isLlm)
    }
    /**
     * 문장 AI 에 넘길 대화 기록. Gemini 대화는 user 로 시작해 user/model 이 번갈아야 하므로 정리한다.
     *  - 맨 앞이 챗봇(model) 메시지면 앞에 대화 시작을 알리는 user 메시지를 하나 둔다
     *  - 맨 끝의 참가자 답(user)은 뺀다: 답은 프롬프트([이전 대답 내용])에 이미 들어 있고,
     *    그대로 두면 프롬프트(user)와 user 메시지가 연달아 온다
     */
    private fun historyForPrompt(): List<Content> {
        val list = _chatHistory.toMutableList()
        while (list.isNotEmpty() && list.last().role == "user") list.removeAt(list.lastIndex)
        if (list.firstOrNull()?.role == "model") {
            list.add(0, content(role = "user") { text("(숏폼 시청이 이어져 대화를 시작합니다)") })
        }
        return list
    }

    private fun addMessageInList(sender: Sender, text: String) {
        if (sender == Sender.CHATBOT) lastBotMessage = text
        val role = if (sender == Sender.USER) "user" else "model"
        _chatHistory.add(content(role = role) { text(text) })
    }

    private fun saveChatInFirebase(sender: Sender, text: String, order: Int, questionIdx: Int, isLlm: Boolean?) {
        lifecycleScope.launch(Dispatchers.Main) {
            runCatching {
                repo.updateMessage(
                    JustificationMessage(sessionId = sessionId, sender = sender, text = text, isLlm = isLlm),
                    order,
                    questionIdx
                )
            }.onFailure { it.printStackTrace() }
        }
    }

    private fun saveScoreInFirebase(score: Boolean, index: Int) {
        lifecycleScope.launch(Dispatchers.IO) {
            runCatching {
                repo.updateScore(sessionId, index, score)
            }.onFailure { it.printStackTrace() }
        }
    }

    private fun addTypingBubble(): Message {
        val typing = Message(text = "...", isUser = false, isTyping = true)
        messages.add(typing)
        adapter.notifyItemInserted(messages.lastIndex)
        recycler.post { recycler.scrollToPosition(messages.lastIndex) }
        return typing
    }

    private fun removeTypingBubble(typing: Message) {
        val idx = messages.indexOf(typing)
        if (idx >= 0) {
            messages.removeAt(idx)
            adapter.notifyItemRemoved(idx)
        }
    }

    //////////////////////////////////////////////////////////////////////////////////////////////////////////
    //////////////////////////////////////////////////////////////////////////////////////////////////////////
    // ---------------------------
    // UI Setup
    // ---------------------------

    private fun setupUI() {
        enableEdgeToEdge()
        setContentView(R.layout.activity_chat)

        disableSystemBackForChat()
        hideNavigationBarForChat()

        ui = bindChatUi()
        recycler = ui.recycler
        etMessage = ui.etMessage
        btnSend = ui.btnSend
        bottomBar = ui.bottomBar

        adapter = ChatAdapter(messages)
        ui.recycler.setupChatRecycler(adapter)

        ui.applyInsetsForChat {
            if (messages.isNotEmpty()) recycler.post { recycler.scrollToPosition(messages.lastIndex) }
        }

        ui.bindSendActions { sendUserText() }

        etMessage.addTextChangedListener(ChatTextWatcher { updateSendButtonState() })

        etMessage.requestFocus()
        showKeyboardFor(etMessage)
        updateSendButtonState()
    }
    // ---------------------------
    // Input validation & button state
    // ---------------------------

    private sealed interface InputDecision {
        data object Accept : InputDecision
        data object CloseStopKeyword : InputDecision
        data object CloseFinalAck : InputDecision
    }

    private fun validateInput(text: String): InputDecision? {
        if (text.isEmpty()) return null

        // 종료 메시지가 화면에 뜨기 전(응답 생성 중)에는 입력을 받지 않는다.
        if (!state.isUserTurn) {
            Logger.d("❌ Not user's turn")
            return null
        }

        if (state.finalMessageShown) return InputDecision.CloseFinalAck

        return InputDecision.Accept
    }

    private fun updateSendButtonState() {
        val text = etMessage.text?.toString()?.trim().orEmpty()
        btnSend.isEnabled = when {
            !state.isUserTurn -> false
            state.finalMessageShown -> text.isNotEmpty()
            else -> text.isNotEmpty()
        }
        if (btnSend.isEnabled) {
            btnSend.backgroundTintList = android.content.res.ColorStateList.valueOf(
                ContextCompat.getColor(this, R.color.activate_send_button)
            )
        } else {
            btnSend.backgroundTintList = android.content.res.ColorStateList.valueOf(
                ContextCompat.getColor(this, R.color.inactivate_send_button)
            )
        }
    }

    private fun exitMethodFor(reason: String): ExitMethod {
        return when (reason) {
            "final_ack" -> ExitMethod.COMPLETE
            else -> ExitMethod.BACKGROUND
        }
    }

    private fun closePrompt(reason: String = "user_closed", resultCode: Int = RESULT_OK) {
        val finished = state.finalMessageShown
        val method = exitMethodFor(reason)

        lifecycleScope.launch {
            runCatching {
                repo.logExit(
                    sessionId = sessionId,
                    finished = finished,
                    method = method,
                    note = reason,
                    totalChars = totalChars
                )
            }.onFailure { it.printStackTrace() }
        }

        if (!state.hasSentResult) {
            receiver?.send(resultCode, Bundle().apply {
                putString("reason", reason)
            })
            state.hasSentResult = true
        }
        pilotTrial.finish(this, totalChars, reason)
        finish()
    }

    override fun onDestroy() {
        super.onDestroy()
        if (!isChangingConfigurations && !state.hasSentResult) {
            closePrompt(reason = "destroyed", resultCode = RESULT_CANCELED)
        }
    }

    override fun onStop() {
        super.onStop()
        if (!isFinishing && !isChangingConfigurations && !state.hasSentResult) {
            closePrompt("backgrounded_or_home")
        }
        if (isFinishing) LlmChatbotActivityStatus.isOpen = false
    }
}
