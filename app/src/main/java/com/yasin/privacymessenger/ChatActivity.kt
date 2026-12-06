package com.yasin.privacymessenger

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.text.format.DateUtils
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.ImageView
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.TextView
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.recyclerview.widget.SimpleItemAnimator
import com.yasin.privacymessenger.data.database.AppDatabase
import com.yasin.privacymessenger.data.database.Message
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.Calendar
import java.util.UUID

class ChatActivity : AppCompatActivity() {

    companion object {
        private const val TAG = "PrivacyMessenger"
        private const val MAX_MESSAGE_LENGTH = 4000
        private const val RETRY_CHECK_INTERVAL = 5000L
        private const val RETRY_INTERVAL = 15000L

        private val REACTIONS = listOf(
            "\uD83D\uDC4D", // thumbs up
            "\u2764\uFE0F", // red heart
            "\uD83D\uDE02", // laughing
            "\uD83D\uDE2E", // surprised
            "\uD83D\uDE22", // sad
            "\uD83D\uDE4F"  // folded hands
        )
    }

    private lateinit var tvChatTitle: TextView
    private lateinit var tvAvatar: TextView
    private lateinit var ivAvatar: ImageView
    private lateinit var rvMessages: RecyclerView
    private lateinit var etMessage: EditText
    private lateinit var btnSend: ImageButton
    private lateinit var btnBack: ImageButton
    private lateinit var btnMenu: ImageButton
    private lateinit var btnScrollDown: ImageButton
    private lateinit var scrollDownContainer: View
    private lateinit var tvUnreadBadge: TextView

    private lateinit var replyBar: View
    private lateinit var tvReplyBarName: TextView
    private lateinit var tvReplyBarText: TextView
    private lateinit var btnCancelReply: ImageButton

    // The message the user is currently replying to (null = normal message).
    private var replyingTo: Message? = null
    private var chatDisplayName: String = ""

    private lateinit var layoutManager: LinearLayoutManager
    private lateinit var messageAdapter: MessageAdapter

    private var chatUsername: String = ""
    private var currentUsername: String? = null

    // Prevents simultaneous attempts for the same chat.
    private val sendMutex = Mutex()

    // Tracks recent attempts during this Activity's lifetime.
    // The actual messages remain safely stored in Room.
    private val lastAttemptAt = mutableMapOf<Int, Long>()

    private var initialLoadDone = false
    private var lastMessageId = -1
    private var unreadCount = 0
    private var pendingScrollToEnd = false

    private val database by lazy {
        AppDatabase.getDatabase(applicationContext)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        enableEdgeToEdge()
        setContentView(R.layout.activity_chat)

        ViewCompat.setOnApplyWindowInsetsListener(
            findViewById(R.id.main)
        ) { view, insets ->

            val systemBars =
                insets.getInsets(WindowInsetsCompat.Type.systemBars())

            val ime =
                insets.getInsets(WindowInsetsCompat.Type.ime())

            view.setPadding(
                systemBars.left,
                systemBars.top,
                systemBars.right,
                maxOf(systemBars.bottom, ime.bottom)
            )

            insets
        }

        tvChatTitle = findViewById(R.id.tvChatTitle)
        tvAvatar = findViewById(R.id.tvAvatar)
        ivAvatar = findViewById(R.id.ivAvatar)
        rvMessages = findViewById(R.id.rvMessages)
        etMessage = findViewById(R.id.etMessage)
        btnSend = findViewById(R.id.btnSend)
        btnBack = findViewById(R.id.btnBack)
        btnMenu = findViewById(R.id.btnMenu)
        btnScrollDown = findViewById(R.id.btnScrollDown)
        scrollDownContainer = findViewById(R.id.scrollDownContainer)
        tvUnreadBadge = findViewById(R.id.tvUnreadBadge)

        replyBar = findViewById(R.id.replyBar)
        tvReplyBarName = findViewById(R.id.tvReplyBarName)
        tvReplyBarText = findViewById(R.id.tvReplyBarText)
        btnCancelReply = findViewById(R.id.btnCancelReply)
        btnCancelReply.setOnClickListener { clearReply() }

        chatUsername = intent.getStringExtra("username") ?: ""

        val displayName =
            intent.getStringExtra("display_name") ?: chatUsername

        chatDisplayName = displayName
        tvChatTitle.text = displayName

        // Shows the contact's profile photo, or the first letter of their name.
        AvatarLoader.bind(ivAvatar, tvAvatar, chatUsername, displayName)

        btnBack.setOnClickListener {
            finish()
        }

        btnMenu.setOnClickListener { anchor ->
            PopupMenu(this, anchor).apply {
                menu.add(0, 1, 0, "Clear chat")

                setOnMenuItemClickListener {
                    showClearChatConfirmation()
                    true
                }

                show()
            }
        }

        layoutManager =
            LinearLayoutManager(this).apply {
                stackFromEnd = true
            }

        rvMessages.layoutManager = layoutManager

        (rvMessages.itemAnimator as? SimpleItemAnimator)
            ?.supportsChangeAnimations = false

        rvMessages.addOnScrollListener(
            object : RecyclerView.OnScrollListener() {

                override fun onScrolled(
                    recyclerView: RecyclerView,
                    dx: Int,
                    dy: Int
                ) {
                    updateScrollDownButton()
                }
            }
        )

        btnScrollDown.setOnClickListener {
            unreadCount = 0
            scrollToEnd(smooth = false)
            updateScrollDownButton()
        }

        btnSend.setOnClickListener {
            sendMessage()
        }

        loadCurrentUsername()

        // Call button
        val btnCall = findViewById<ImageButton>(R.id.btnCall)

        btnCall.setOnClickListener {
            val callIntent =
                Intent(this, CallActivity::class.java)

            callIntent.putExtra("isIncoming", false)
            callIntent.putExtra("username", chatUsername)

            startActivity(callIntent)
        }
	
        val btnVideoCall = findViewById<ImageButton>(R.id.btnVideoCall)
        btnVideoCall.setOnClickListener {
            val videoIntent = Intent(this, CallActivity::class.java)
            videoIntent.putExtra("isIncoming", false)
            videoIntent.putExtra("isVideo", true) // Tell it to start video
            videoIntent.putExtra("username", chatUsername)
            startActivity(videoIntent)
        }
    }

    // ==========================================
    // LOAD CURRENT ACCOUNT
    // ==========================================

    private fun loadCurrentUsername() {

        lifecycleScope.launch {

            val account = withContext(Dispatchers.IO) {
                database.userAccountDao().getAccount()
            }

            if (account == null) {

                Toast.makeText(
                    this@ChatActivity,
                    "Could not load your account.",
                    Toast.LENGTH_SHORT
                ).show()

                finish()
                return@launch
            }

            currentUsername = account.username

            messageAdapter = MessageAdapter(
                currentUsername = account.username,
                otherDisplayName = chatDisplayName,
                onRetryMessage = { message ->
                    retryMessage(message)
                },
                onMessageLongPress = { message ->
                    showMessageActions(message)
                },
                onReplyQuoteClick = { clientMessageId ->
                    scrollToOriginal(clientMessageId)
                }
            )

            rvMessages.adapter = messageAdapter

            setupSwipeToReply()

            startObservingMessages()
            startSocketRetry()
        }
    }

    // ==========================================
    // OBSERVE LOCAL ROOM MESSAGES
    // ==========================================

    private fun startObservingMessages() {

        lifecycleScope.launch {

            repeatOnLifecycle(Lifecycle.State.STARTED) {

                database.messageDao()
                    .observeMessages(chatUsername)
                    .collect { messages ->

                        render(messages)
                    }
            }
        }
    }

    private fun render(messages: List<Message>) {

        val me = currentUsername ?: return

        val wasNearBottom = isNearBottom()
        val previousLastId = lastMessageId
        val isFirstRender = !initialLoadDone

        val newMessages =
            messages.filter { it.id > previousLastId }

        val hasNewMessage = newMessages.isNotEmpty()

        val newOwn =
            newMessages.any { it.senderUsername == me }

        val newIncoming =
            newMessages.count { it.senderUsername != me }

        lastMessageId =
            messages.lastOrNull()?.id ?: -1

        initialLoadDone = true

        when {

            isFirstRender -> {
                pendingScrollToEnd = true
            }

            hasNewMessage && (newOwn || wasNearBottom) -> {
                pendingScrollToEnd = true
            }

            newIncoming > 0 -> {
                unreadCount += newIncoming
            }
        }

        val smooth =
            !isFirstRender &&
                    wasNearBottom &&
                    previousLastId >= 0

        messageAdapter.submitList(buildItems(messages)) {

            if (pendingScrollToEnd) {

                pendingScrollToEnd = false
                scrollToEnd(smooth)
            }

            updateScrollDownButton()
        }
    }

    // ==========================================
    // BUILD CHAT ITEMS
    // ==========================================

    private fun buildItems(
        messages: List<Message>
    ): List<ChatItem> {

        val items =
            ArrayList<ChatItem>(messages.size + 8)

        var lastDay = Long.MIN_VALUE
        var runningTimestamp = 0L

        for (message in messages) {

            runningTimestamp =
                maxOf(runningTimestamp, message.timestamp)

            val day = startOfDay(runningTimestamp)

            if (day != lastDay) {

                items.add(
                    ChatItem.DateHeader(
                        day,
                        dayLabel(day)
                    )
                )

                lastDay = day
            }

            items.add(ChatItem.Bubble(message))
        }

        return items
    }

    private fun startOfDay(timestamp: Long): Long {

        return Calendar.getInstance().apply {

            timeInMillis = timestamp

            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)

        }.timeInMillis
    }

    private fun dayLabel(dayStart: Long): String {

        return when {

            DateUtils.isToday(
                dayStart + DateUtils.HOUR_IN_MILLIS * 12
            ) -> "Today"

            DateUtils.isToday(
                dayStart + DateUtils.HOUR_IN_MILLIS * 36
            ) -> "Yesterday"

            else -> DateUtils.formatDateTime(
                this,
                dayStart,
                DateUtils.FORMAT_SHOW_DATE or
                        DateUtils.FORMAT_SHOW_YEAR or
                        DateUtils.FORMAT_SHOW_WEEKDAY or
                        DateUtils.FORMAT_ABBREV_ALL
            )
        }
    }

    // ==========================================
    // SCROLL MANAGEMENT
    // ==========================================

    private fun isNearBottom(): Boolean {

        val count =
            rvMessages.adapter?.itemCount ?: 0

        if (count == 0) return true

        return layoutManager.findLastVisibleItemPosition() >= count - 1
    }

    private fun scrollToEnd(smooth: Boolean) {

        val last =
            (rvMessages.adapter?.itemCount ?: 0) - 1

        if (last < 0) return

        if (smooth) {
            rvMessages.smoothScrollToPosition(last)
        } else {
            rvMessages.scrollToPosition(last)
        }
    }

    private fun updateScrollDownButton() {

        if (rvMessages.adapter == null) return

        if (isNearBottom()) {

            unreadCount = 0

            scrollDownContainer.visibility = View.GONE
            tvUnreadBadge.visibility = View.GONE

            return
        }

        scrollDownContainer.visibility = View.VISIBLE

        if (unreadCount > 0) {

            tvUnreadBadge.text = unreadCount.toString()
            tvUnreadBadge.visibility = View.VISIBLE

        } else {

            tvUnreadBadge.visibility = View.GONE
        }
    }

    // ==========================================
    // SEND MESSAGE - SAVE LOCALLY FIRST
    // ==========================================

    private fun sendMessage() {

        val content =
            etMessage.text.toString().trim()

        if (content.isEmpty()) return

        if (chatUsername.isBlank()) {

            Toast.makeText(
                this,
                "Chat recipient is missing.",
                Toast.LENGTH_SHORT
            ).show()

            return
        }

        if (content.length > MAX_MESSAGE_LENGTH) {

            Toast.makeText(
                this,
                "Message is too long.",
                Toast.LENGTH_SHORT
            ).show()

            return
        }

        val me = currentUsername

        if (me == null) {

            Toast.makeText(
                this,
                "Please wait for your account to load.",
                Toast.LENGTH_SHORT
            ).show()

            return
        }

        // Generate the ID once.
        // The same ID is reused for every retry.
        val clientMessageId =
            UUID.randomUUID().toString()

        // If the user is replying, keep a snapshot of the original message.
        val reply = replyingTo

        lifecycleScope.launch {

            try {

                val localId = withContext(Dispatchers.IO) {

                    database.messageDao().insertMessage(
                        Message(
                            chatUsername = chatUsername,
                            senderUsername = me,
                            content = content,
                            clientMessageId = clientMessageId,
                            status = Message.STATUS_PENDING,
                            replyToClientMessageId = reply?.clientMessageId,
                            replyToSender = reply?.senderUsername,
                            replyToContent = reply?.content?.take(200)
                        )
                    )
                }

                if (localId <= 0L) {

                    Toast.makeText(
                        this@ChatActivity,
                        "Could not save message on this device.",
                        Toast.LENGTH_SHORT
                    ).show()

                    return@launch
                }

                // Clear the input only after Room has saved it.
                etMessage.text.clear()
                clearReply()

                // Try Socket.IO delivery.
                sendPendingMessage(localId.toInt())

            } catch (e: CancellationException) {

                throw e

            } catch (e: Exception) {

                Log.e(TAG, "Could not save local message", e)

                Toast.makeText(
                    this@ChatActivity,
                    "Could not save message on this device.",
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
    }

    // ==========================================
    // SOCKET.IO MESSAGE SENDING
    // ==========================================

    private suspend fun sendPendingMessage(
        localId: Int,
        force: Boolean = false
    ) {

        sendMutex.withLock {

            val me = currentUsername ?: return@withLock

            val dao = database.messageDao()

            var message = withContext(Dispatchers.IO) {
                dao.getMessageById(localId)
            } ?: return@withLock

            // Never send deleted or already delivered messages.
            if (
                message.isDeleted ||
                message.senderUsername != me ||
                message.chatUsername != chatUsername ||
                message.status == Message.STATUS_SENT
            ) {
                return@withLock
            }

            val now = System.currentTimeMillis()

            val previousAttempt =
                lastAttemptAt[localId] ?: 0L

            if (
                !force &&
                now - previousAttempt < RETRY_INTERVAL
            ) {
                return@withLock
            }

            // Older pending messages may not have a client ID.
            // Assign one and save it before sending.
            if (message.clientMessageId.isNullOrBlank()) {

                val newClientMessageId =
                    UUID.randomUUID().toString()

                val updated = withContext(Dispatchers.IO) {

                    dao.assignClientMessageId(
                        id = localId,
                        clientMessageId = newClientMessageId
                    )
                }

                if (updated <= 0) {
                    return@withLock
                }

                message = withContext(Dispatchers.IO) {
                    dao.getMessageById(localId)
                } ?: return@withLock
            }

            val clientMessageId =
                message.clientMessageId ?: return@withLock

            val acceptedBySocket = CallManager.sendMessage(
                clientMessageId = clientMessageId,
                receiverUsername = message.chatUsername,
                content = message.content,
                replyToClientMessageId = message.replyToClientMessageId,
                replyToSender = message.replyToSender,
                replyToContent = message.replyToContent
            )

            if (acceptedBySocket) {

                // This means Socket.IO accepted the emit.
                // It does NOT mean the recipient received the message.
                // Keep the message PENDING until delivery acknowledgement.
                lastAttemptAt[localId] = now

                Log.d(
                    TAG,
                    "Message submitted through Socket.IO: $clientMessageId"
                )

            } else {

                Log.d(
                    TAG,
                    "Socket not ready. Message remains pending: $clientMessageId"
                )
            }
        }
    }

    // ==========================================
    // RETRY PENDING MESSAGES
    // ==========================================

    private fun startSocketRetry() {

        // Retry immediately after successful socket registration.
        lifecycleScope.launch {

            repeatOnLifecycle(Lifecycle.State.STARTED) {

                CallManager.registered.collect { isRegistered ->

                    if (isRegistered) {
                        retryPendingMessages()
                    }
                }
            }
        }

        // Also retry periodically while the chat is visible.
        lifecycleScope.launch {

            repeatOnLifecycle(Lifecycle.State.RESUMED) {

                while (true) {

                    retryPendingMessages()

                    delay(RETRY_CHECK_INTERVAL)
                }
            }
        }
    }

    private suspend fun retryPendingMessages() {

        val me = currentUsername ?: return

        if (!CallManager.registered.value) return

        val pending = withContext(Dispatchers.IO) {

            database.messageDao().getPendingMessages(
                chatUsername = chatUsername,
                sender = me
            )
        }

        for (message in pending) {

            sendPendingMessage(message.id)
        }

        retryPendingReactions()
    }

    // ==========================================
    // REACTIONS
    // ==========================================

    /** Resend reactions that have not yet reached the other user. */
    private suspend fun retryPendingReactions() {

        val pending = withContext(Dispatchers.IO) {
            database.messageDao().getPendingReactions(chatUsername)
        }

        for (message in pending) {

            val id = message.clientMessageId ?: continue

            CallManager.sendReaction(
                id,
                chatUsername,
                message.myReaction.orEmpty()
            )
        }
    }

    private fun toggleReaction(message: Message, emoji: String) {

        val id = message.clientMessageId ?: return

        // Tapping the same emoji again removes my reaction.
        val newReaction: String? =
            if (message.myReaction == emoji) null else emoji

        lifecycleScope.launch {

            try {

                withContext(Dispatchers.IO) {
                    database.messageDao().setMyReaction(id, newReaction)
                }

                // If the socket is not ready it stays pending and is retried.
                CallManager.sendReaction(
                    id,
                    chatUsername,
                    newReaction.orEmpty()
                )

            } catch (e: CancellationException) {

                throw e

            } catch (e: Exception) {

                Log.e(TAG, "Could not save reaction", e)
            }
        }
    }

    // ==========================================
    // MESSAGE ACTIONS (long press): react / reply / copy / delete
    // ==========================================

    private fun showMessageActions(message: Message) {

        val me = currentUsername ?: return
        val clientId = message.clientMessageId

        val density = resources.displayMetrics.density
        fun dp(value: Int) = (value * density).toInt()

        val dialog = AlertDialog.Builder(this).create()

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(8))
        }

        // Emoji row. My own message can only be reacted to once delivered.
        val canReact =
            clientId != null &&
                (message.senderUsername != me ||
                    message.status == Message.STATUS_SENT)

        if (canReact) {

            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
            }

            for (emoji in REACTIONS) {

                val chip = TextView(this).apply {
                    text = emoji
                    textSize = 28f
                    setPadding(dp(8), dp(4), dp(8), dp(4))

                    if (message.myReaction == emoji) {
                        setBackgroundResource(R.drawable.bg_chip_pm)
                    }

                    setOnClickListener {
                        dialog.dismiss()
                        toggleReaction(message, emoji)
                    }
                }

                row.addView(chip)
            }

            root.addView(row)
        }

        fun addAction(label: String, onClick: () -> Unit) {

            val action = TextView(this).apply {
                text = label
                textSize = 16f
                setTextColor(ContextCompat.getColor(this@ChatActivity, R.color.pm_text_primary))
                setPadding(dp(8), dp(14), dp(8), dp(14))

                setOnClickListener {
                    dialog.dismiss()
                    onClick()
                }
            }

            root.addView(action)
        }

        if (!clientId.isNullOrBlank()) {
            addAction("Reply") { startReply(message) }
        }

        addAction("Copy") { copyToClipboard(message.content) }

        addAction("Delete for me") { confirmDeleteMessage(message) }

        dialog.setView(root)
        dialog.show()
    }

    private fun copyToClipboard(text: String) {

        val clipboard =
            getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager

        clipboard.setPrimaryClip(ClipData.newPlainText("message", text))

        Toast.makeText(this, "Copied", Toast.LENGTH_SHORT).show()
    }

    private fun confirmDeleteMessage(message: Message) {

        AlertDialog.Builder(this)
            .setTitle("Delete message?")
            .setMessage("This message will be deleted from this device only.")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Delete") { _, _ -> deleteMessage(message) }
            .show()
    }

    // ==========================================
    // REPLY
    // ==========================================

    private fun startReply(message: Message) {

        if (message.clientMessageId.isNullOrBlank()) {

            Toast.makeText(
                this,
                "You cannot reply to this older message.",
                Toast.LENGTH_SHORT
            ).show()

            return
        }

        replyingTo = message

        tvReplyBarName.text =
            if (message.senderUsername == currentUsername) "You" else chatDisplayName

        tvReplyBarText.text = message.content
        replyBar.visibility = View.VISIBLE

        etMessage.requestFocus()

        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        imm.showSoftInput(etMessage, InputMethodManager.SHOW_IMPLICIT)
    }

    private fun clearReply() {

        replyingTo = null
        replyBar.visibility = View.GONE
    }

    /** Scroll to the message that a reply quotes. */
    private fun scrollToOriginal(clientMessageId: String) {

        val index = messageAdapter.currentList.indexOfFirst {
            it is ChatItem.Bubble &&
                it.message.clientMessageId == clientMessageId
        }

        if (index < 0) {

            Toast.makeText(
                this,
                "The original message is no longer available.",
                Toast.LENGTH_SHORT
            ).show()

            return
        }

        layoutManager.scrollToPositionWithOffset(index, 200)
    }

    /** Swipe a message to the right to reply, like WhatsApp. */
    private fun setupSwipeToReply() {

        val maxSwipe = 72 * resources.displayMetrics.density

        val callback = object : ItemTouchHelper.SimpleCallback(
            0,
            ItemTouchHelper.RIGHT
        ) {

            override fun onMove(
                recyclerView: RecyclerView,
                viewHolder: RecyclerView.ViewHolder,
                target: RecyclerView.ViewHolder
            ): Boolean = false

            override fun getSwipeDirs(
                recyclerView: RecyclerView,
                viewHolder: RecyclerView.ViewHolder
            ): Int {

                val position = viewHolder.adapterPosition

                val item =
                    if (position != RecyclerView.NO_POSITION)
                        messageAdapter.currentList.getOrNull(position)
                    else null

                return if (item is ChatItem.Bubble) {
                    super.getSwipeDirs(recyclerView, viewHolder)
                } else {
                    0
                }
            }

            override fun getSwipeThreshold(
                viewHolder: RecyclerView.ViewHolder
            ): Float = 0.15f

            override fun onSwiped(
                viewHolder: RecyclerView.ViewHolder,
                direction: Int
            ) {

                val position = viewHolder.adapterPosition

                if (position == RecyclerView.NO_POSITION) return

                val item =
                    messageAdapter.currentList.getOrNull(position)
                        as? ChatItem.Bubble

                // Snap the row back into place.
                messageAdapter.notifyItemChanged(position)

                if (item != null) {
                    startReply(item.message)
                }
            }

            override fun onChildDraw(
                c: android.graphics.Canvas,
                recyclerView: RecyclerView,
                viewHolder: RecyclerView.ViewHolder,
                dX: Float,
                dY: Float,
                actionState: Int,
                isCurrentlyActive: Boolean
            ) {

                // Only let the row slide a short distance.
                super.onChildDraw(
                    c,
                    recyclerView,
                    viewHolder,
                    minOf(dX, maxSwipe),
                    dY,
                    actionState,
                    isCurrentlyActive
                )
            }
        }

        ItemTouchHelper(callback).attachToRecyclerView(rvMessages)
    }

    // ==========================================
    // MANUAL RETRY FROM MESSAGE ADAPTER
    // ==========================================

    private fun retryMessage(message: Message) {

        lifecycleScope.launch {

            try {

                withContext(Dispatchers.IO) {

                    database.messageDao().setStatus(
                        message.id,
                        Message.STATUS_PENDING
                    )
                }

                // Allow an immediate retry.
                lastAttemptAt.remove(message.id)

                sendPendingMessage(
                    localId = message.id,
                    force = true
                )

            } catch (e: CancellationException) {

                throw e

            } catch (e: Exception) {

                Log.e(TAG, "Could not retry message", e)
            }
        }
    }

    // ==========================================
    // DELETE MESSAGE
    // ==========================================

    private fun deleteMessage(message: Message) {

        lifecycleScope.launch {

            try {

                withContext(Dispatchers.IO) {

                    database.messageDao().deleteMessage(
                        messageId = message.id,
                        chatUsername = chatUsername
                    )
                }

                lastAttemptAt.remove(message.id)

            } catch (e: CancellationException) {

                throw e

            } catch (e: Exception) {

                Log.e(TAG, "Could not delete message", e)

                Toast.makeText(
                    this@ChatActivity,
                    "Could not delete message.",
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
    }

    // ==========================================
    // CLEAR CHAT
    // ==========================================

    private fun showClearChatConfirmation() {

        AlertDialog.Builder(this)
            .setTitle("Clear this chat?")
            .setMessage(
                "All messages in this chat will be removed from this device."
            )
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Clear chat") { _, _ ->
                clearCurrentChat()
            }
            .show()
    }

    private fun clearCurrentChat() {

        lifecycleScope.launch {

            try {

                withContext(Dispatchers.IO) {

                    database.messageDao().clearChat(chatUsername)
                }

                lastAttemptAt.clear()

            } catch (e: CancellationException) {

                throw e

            } catch (e: Exception) {

                Log.e(TAG, "Could not clear chat", e)

                Toast.makeText(
                    this@ChatActivity,
                    "Could not clear chat.",
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
    }
}
