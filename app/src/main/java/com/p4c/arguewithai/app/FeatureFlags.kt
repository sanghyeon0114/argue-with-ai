package com.p4c.arguewithai.app

/**
 * 앱 기능 스위치.
 *
 * INTERVENTIONS_ENABLED = false (현재)
 *  - 개입(Number Input / Self-Affirmation / Self-Justification)이 절대 뜨지 않는다.
 *  - 메인 화면에는 참여자 정보만 보이고, 개입 관련 버튼(자기확언 가치 선택, 사전 실험/실험 전환,
 *    사전 실험 과제, 주차 변경, App Check 확인)과 설정 화면의 '실험 단계 변경'이 숨겨진다.
 *  - 단계 변경 알림·알림 권한 요청도 하지 않는다.
 * 다시 개입을 켜려면 true 로 바꾸기만 하면 된다 (관련 코드는 지우지 않았다).
 */
object FeatureFlags {
    const val INTERVENTIONS_ENABLED = false
}
