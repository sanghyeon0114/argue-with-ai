package com.p4c.arguewithai.app

import android.content.Context

/** 릴리스 빌드에서는 아무것도 하지 않는다. 참가자 폰에서 앱 업데이트 시 상태가 지워지면 안 되므로. (src/debug 참고) */
object DevFreshStart {
    @Suppress("UNUSED_PARAMETER")
    fun apply(context: Context) = Unit
}
