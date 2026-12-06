package com.yasin.privacymessenger

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.yasin.privacymessenger.data.database.Message
import java.text.DateFormat
import java.util.Date

/** One row of the conversation: either a day separator or a message bubble. */
sealed class ChatItem {
    data class DateHeader(val dayStartMillis: Long, val label: String) : ChatItem()
    data class Bubble(val message: Message) : ChatItem()
}

class MessageAdapter(
    private val currentUsername: String,
    /** Display name of the person I am chatting with (used in reply quotes). */
    private val otherDisplayName: String,
    private val onRetryMessage: (Message) -> Unit,
    private val onMessageLongPress: (Message) -> Unit,
    /** Called with the clientMessageId of the original message when a quote is tapped. */
    private val onReplyQuoteClick: (String) -> Unit
) : ListAdapter<ChatItem, RecyclerView.ViewHolder>(DIFF) {

    private val timeFormat: DateFormat = DateFormat.getTimeInstance(DateFormat.SHORT)

    companion object {
        private const val TYPE_SENT = 1
        private const val TYPE_RECEIVED = 2
        private const val TYPE_DATE = 3

        private const val COLOR_FAILED = 0xFFD32F2F.toInt()

        private val DIFF = object : DiffUtil.ItemCallback<ChatItem>() {
            override fun areItemsTheSame(oldItem: ChatItem, newItem: ChatItem): Boolean {
                return when {
                    oldItem is ChatItem.DateHeader && newItem is ChatItem.DateHeader ->
                        oldItem.dayStartMillis == newItem.dayStartMillis

                    oldItem is ChatItem.Bubble && newItem is ChatItem.Bubble ->
                        oldItem.message.id == newItem.message.id

                    else -> false
                }
            }

            override fun areContentsTheSame(oldItem: ChatItem, newItem: ChatItem): Boolean {
                return oldItem == newItem
            }
        }
    }

    override fun getItemViewType(position: Int): Int {
        return when (val item = getItem(position)) {
            is ChatItem.DateHeader -> TYPE_DATE
            is ChatItem.Bubble ->
                if (item.message.senderUsername == currentUsername) TYPE_SENT else TYPE_RECEIVED
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val inflater = LayoutInflater.from(parent.context)

        return when (viewType) {
            TYPE_DATE -> DateViewHolder(inflater.inflate(R.layout.item_date_header, parent, false))
            TYPE_SENT -> MessageViewHolder(inflater.inflate(R.layout.item_message_sent, parent, false))
            else -> MessageViewHolder(inflater.inflate(R.layout.item_message_received, parent, false))
        }
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        when (val item = getItem(position)) {
            is ChatItem.DateHeader -> (holder as DateViewHolder).tvDate.text = item.label
            is ChatItem.Bubble -> bindMessage(holder as MessageViewHolder, item.message)
        }
    }

    private fun bindMessage(holder: MessageViewHolder, message: Message) {
        val context = holder.itemView.context

        holder.tvMessage.text = message.content

        val time = timeFormat.format(Date(message.timestamp))
        val isMine = message.senderUsername == currentUsername

        holder.tvTimestamp.setTextColor(ContextCompat.getColor(context, R.color.pm_chat_hint))

        holder.tvTimestamp.text = when {
            !isMine -> time
            message.status == Message.STATUS_PENDING -> "$time  🕓"
            message.status == Message.STATUS_FAILED -> {
                holder.tvTimestamp.setTextColor(COLOR_FAILED)
                "Not sent • tap to retry"
            }
            else -> "$time  ✓"
        }

        // ----- Reply quote -----
        val replyId = message.replyToClientMessageId
        if (replyId != null && message.replyToContent != null) {
            holder.replyContainer.visibility = View.VISIBLE
            holder.tvReplyName.text =
                if (message.replyToSender == currentUsername) "You" else otherDisplayName
            holder.tvReplyText.text = message.replyToContent
            holder.replyContainer.setOnClickListener { onReplyQuoteClick(replyId) }
        } else {
            holder.replyContainer.visibility = View.GONE
            holder.replyContainer.setOnClickListener(null)
        }

        // ----- Reactions -----
        val reactions = listOfNotNull(message.theirReaction, message.myReaction)
        if (reactions.isEmpty()) {
            holder.tvReactions.visibility = View.GONE
        } else {
            holder.tvReactions.visibility = View.VISIBLE
            holder.tvReactions.text = reactions.joinToString(" ")
        }

        // Tap a failed message to retry it (like WhatsApp).
        if (isMine && message.status == Message.STATUS_FAILED) {
            holder.itemView.setOnClickListener { onRetryMessage(message) }
        } else {
            holder.itemView.setOnClickListener(null)
            holder.itemView.isClickable = false
        }

        // Long-press anywhere on the row: react / reply / copy / delete.
        val longPress = View.OnLongClickListener {
            onMessageLongPress(message)
            true
        }
        holder.itemView.setOnLongClickListener(longPress)
        holder.bubble.setOnLongClickListener(longPress)
    }

    class MessageViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        val bubble: View = itemView.findViewById(R.id.bubble)
        val tvMessage: TextView = itemView.findViewById(R.id.tvMessage)
        val tvTimestamp: TextView = itemView.findViewById(R.id.tvTimestamp)
        val replyContainer: View = itemView.findViewById(R.id.replyContainer)
        val tvReplyName: TextView = itemView.findViewById(R.id.tvReplyName)
        val tvReplyText: TextView = itemView.findViewById(R.id.tvReplyText)
        val tvReactions: TextView = itemView.findViewById(R.id.tvReactions)
    }

    class DateViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        val tvDate: TextView = itemView.findViewById(R.id.tvDate)
    }
}
