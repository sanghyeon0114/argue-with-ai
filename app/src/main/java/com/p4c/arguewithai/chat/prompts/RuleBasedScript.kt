package com.p4c.arguewithai.chat.prompts

/**
 * RuleBasedChatbotActivity가 진행할 대화 스크립트.
 * index 0..maxIndex-1 은 사용자 입력을 받는 질문, maxIndex 는 종료 메시지.
 */
interface RuleBasedScript {
    val maxIndex: Int
    fun getPrompt(index: Int): String
    fun isValidMessage(index: Int, text: String): Boolean
    fun onMessageAccepted(index: Int, text: String) {}
}

/**
 * Self-Affirmation 스크립트(AffirmationPrompts)를 RuleBasedScript로 감싼 것.
 *
 * @param selectedValues 사전에 고른 가치 목록 (비어 있으면 전체 가치에서 고름)
 * @param lastValue 직전 개입에서 쓴 가치 (연속 반복을 피하기 위함)
 * @param onValueChosen 이번 개입에서 쓴 가치를 저장하기 위한 콜백
 */
class AffirmationScript(
    selectedValues: List<String>,
    lastValue: String? = null,
    onValueChosen: (String) -> Unit = {}
) : RuleBasedScript {
    private val value: String = AffirmationPrompts.pickValue(selectedValues, lastValue)
        .also(onValueChosen)
    private val valueSentence: String = AffirmationPrompts.buildValueSentence(value)
    private val actionTemplate: String = AffirmationPrompts.templateAction.random()

    override val maxIndex: Int = AffirmationPrompts.maxIndex

    override fun getPrompt(index: Int): String = when (index) {
        0 -> AffirmationPrompts.basePrompts[0] + valueSentence
        1 -> AffirmationPrompts.basePrompts[1] + actionTemplate + "\n\n" + AffirmationPrompts.ACTION_EXAMPLE
        else -> AffirmationPrompts.basePrompts.getOrNull(index) ?: ""
    }

    override fun isValidMessage(index: Int, text: String): Boolean =
        AffirmationPrompts.isValidMessage(index, text, valueSentence, actionTemplate)
}
