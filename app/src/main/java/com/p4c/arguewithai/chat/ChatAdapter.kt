package com.p4c.arguewithai.chat

import android.graphics.Color
import android.text.SpannableString
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.p4c.arguewithai.R
import com.p4c.arguewithai.chat.prompts.AffirmationPrompts
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class ChatAdapter(
    private val items: List<Message>
) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {

    companion object {
        private const val TYPE_OUT = 1
        private const val TYPE_IN = 2
        private const val MINUTE_MS = 60_000L

        /** 예시 문구 글씨 크기 (본문 대비) 와 색 (TypeOut hint 색 #8b8b8b) */
        private const val HINT_SIZE_RATIO = 0.85f
        private val HINT_COLOR = Color.parseColor("#8B8B8B")

        /** 챗봇 메시지 안의 예시 문구(AffirmationPrompts.ACTION_EXAMPLE)만 작은 회색 글씨로 보여 준다. */
        private fun styleHint(text: String): CharSequence {
            val hint = AffirmationPrompts.ACTION_EXAMPLE
            val start = text.indexOf(hint)
            if (start < 0) return text
            val end = start + hint.length
            return SpannableString(text).apply {
                setSpan(RelativeSizeSpan(HINT_SIZE_RATIO), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                setSpan(ForegroundColorSpan(HINT_COLOR), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
        }
    }

    private val timeFormat = SimpleDateFormat("a h:mm", Locale.KOREA).apply {
        isLenient = false
    }

    override fun getItemViewType(position: Int): Int {
        val msg = items[position]
        return if (msg.isUser) TYPE_OUT else TYPE_IN
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val inflater = LayoutInflater.from(parent.context)
        return if (viewType == TYPE_OUT) {
            val v = inflater.inflate(R.layout.item_message_out, parent, false)
            OutVH(v)
        } else {
            val v = inflater.inflate(R.layout.item_message_in, parent, false)
            InVH(v)
        }
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        val msg = items[position]

        if (msg.isTyping) {
            when (holder) {
                is OutVH -> holder.bindTyping()
                is InVH  -> holder.bindTyping()
            }
            return
        }

        val timeText = timeFormat.format(Date(msg.timestamp))
        val showTime = shouldShowTime(position)

        when (holder) {
            is OutVH -> holder.bind(msg.text, timeText, showTime)
            is InVH  -> holder.bind(msg.text, timeText, showTime)
        }
    }

    override fun getItemCount(): Int = items.size

    private class OutVH(v: View) : RecyclerView.ViewHolder(v) {
        private val tvMessage: TextView = v.findViewById(R.id.tvMessage)
        private val tvTime: TextView = v.findViewById(R.id.tvTime)
        fun bind(text: String, timeText: String, showTime: Boolean) {
            tvMessage.visibility = View.VISIBLE
            tvMessage.text = text
            tvTime.text = timeText
            tvTime.visibility = if (showTime) View.VISIBLE else View.GONE
        }

        fun bindTyping() {
            tvMessage.text = "..."
            tvTime.visibility = View.GONE
        }
    }

    private class InVH(v: View) : RecyclerView.ViewHolder(v) {
        private val tvMessage: TextView = v.findViewById(R.id.tvMessage)
        private val tvTime: TextView = v.findViewById(R.id.tvTime)
        private val ivTyping: ImageView = v.findViewById(R.id.ivTyping)

        fun bind(text: String, timeText: String, showTime: Boolean) {
            tvMessage.visibility = View.VISIBLE
            ivTyping.visibility = View.GONE

            tvMessage.text = styleHint(text)
            tvTime.text = timeText
            tvTime.visibility = if (showTime) View.VISIBLE else View.GONE
        }

        fun bindTyping() {
            tvMessage.visibility = View.GONE
            ivTyping.visibility = View.VISIBLE
            tvTime.visibility = View.GONE
        }
    }

    private fun shouldShowTime(position: Int): Boolean {
        if (position == items.lastIndex) return true

        val cur = items[position]
        val next = items[position + 1]

        val sameSenderAsNext = (cur.isUser == next.isUser)
        val sameMinuteAsNext = (cur.timestamp / MINUTE_MS == next.timestamp / MINUTE_MS)

        return !(sameSenderAsNext && sameMinuteAsNext)
    }
}
