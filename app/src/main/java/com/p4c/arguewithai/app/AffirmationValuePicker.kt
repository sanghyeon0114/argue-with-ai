package com.p4c.arguewithai.app

import android.app.Activity
import android.app.AlertDialog
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.Toast
import com.google.firebase.auth.FirebaseAuth
import com.p4c.arguewithai.chat.prompts.AffirmationPrompts
import com.p4c.arguewithai.repository.profiles.FirestoreUserRepository
import com.p4c.arguewithai.utils.Logger

/**
 * Self-Affirmation 가치 선택 UI.
 * 컨테이너(LinearLayout)에 가치 체크박스를 채운다. 개수 제한은 없다.
 * 1개 이상 체크된 상태에서는 마지막 1개를 해제할 수 없다(0개로 돌아갈 수 없음).
 * 메인 화면에서 쓴다.
 */
class AffirmationValuePicker(
    private val container: LinearLayout,
    initial: List<String>
) {
    private val checkBoxes: List<CheckBox>

    init {
        container.removeAllViews()
        val context = container.context
        checkBoxes = AffirmationPrompts.keyword.map { value ->
            CheckBox(context).apply {
                text = value
                textSize = 16f
                isChecked = value in initial
                setOnCheckedChangeListener { buttonView, isChecked ->
                    if (!isChecked && selected().isEmpty()) {
                        buttonView.isChecked = true
                        Toast.makeText(
                            context,
                            "가치는 최소 1개 이상 선택되어 있어야 합니다.",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                }
            }.also { container.addView(it) }
        }
    }

    /** 고른 가치 (목록 순서) */
    fun selected(): List<String> = checkBoxes.filter { it.isChecked }.map { it.text.toString() }

    fun isComplete(): Boolean = selected().isNotEmpty()

    companion object {
        val instruction: String =
            "아래 가치 중 나에게 중요하다고 생각하는 것을 1개 이상 골라주세요."

        /** 현재 선택 상태를 보여 주는 문구 */
        fun statusText(activity: Activity): String {
            val values = OnboardingPrefs.getAffirmationValues(activity)
            return if (values.isNotEmpty()) {
                "선택한 가치: ${values.joinToString(", ")}"
            } else {
                "선택한 가치 없음 (전체 가치 중 무작위로 나옵니다)"
            }
        }

        /** 가치 선택 창. 저장하면 기기와 Firestore에 저장하고 [onSaved]를 부른다. */
        fun showDialog(activity: Activity, onSaved: () -> Unit = {}) {
            val padding = (20 * activity.resources.displayMetrics.density).toInt()
            val container = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(padding, padding / 2, padding, 0)
            }
            val picker = AffirmationValuePicker(container, OnboardingPrefs.getAffirmationValues(activity))

            val dialog = AlertDialog.Builder(activity)
                .setTitle("중요한 가치 선택")
                .setMessage(instruction)
                .setView(container)
                .setPositiveButton("저장", null)
                .setNegativeButton("취소", null)
                .create()

            dialog.setOnShowListener {
                dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                    if (!picker.isComplete()) {
                        Toast.makeText(activity, instruction, Toast.LENGTH_SHORT).show()
                        return@setOnClickListener
                    }
                    val values = picker.selected()
                    OnboardingPrefs.setAffirmationValues(activity, values)
                    if (FirebaseAuth.getInstance().currentUser != null) {
                        FirestoreUserRepository().setAffirmationValues(values) { ok ->
                            if (!ok) Logger.e("Firestore setAffirmationValues failed", null)
                        }
                    }
                    Toast.makeText(activity, "✅ 가치가 저장되었습니다.", Toast.LENGTH_SHORT).show()
                    dialog.dismiss()
                    onSaved()
                }
            }
            dialog.show()
        }
    }
}
