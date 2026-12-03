package com.yasin.privacymessenger

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.*
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import com.yasin.privacymessenger.data.database.AppDatabase
import com.yasin.privacymessenger.data.database.Contact
import com.yasin.privacymessenger.network.FriendRequestSend
import com.yasin.privacymessenger.network.FriendRespondRequest
import com.yasin.privacymessenger.network.RetrofitClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class FindPeopleActivity : AppCompatActivity() {

    private lateinit var btnBack: Button
    private lateinit var etSearchUsername: EditText
    private lateinit var btnSearch: Button
    private lateinit var resultContainer: LinearLayout
    private lateinit var tvResultName: TextView
    private lateinit var tvResultUsername: TextView
    private lateinit var resultActions: LinearLayout
    private lateinit var tvSearchMessage: TextView
    private lateinit var requestsContainer: LinearLayout
    private lateinit var tvRequestsHeader: TextView

    private var currentResultUsername: String = ""
    private var currentResultName: String = ""

    private val database by lazy { AppDatabase.getDatabase(this) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContentView(R.layout.activity_find_people)

        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.main)) { view, insets ->
            val systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            view.setPadding(systemBars.left, systemBars.top, systemBars.right, systemBars.bottom)
            insets
        }

        btnBack = findViewById(R.id.btnBack)
        etSearchUsername = findViewById(R.id.etSearchUsername)
        btnSearch = findViewById(R.id.btnSearch)
        resultContainer = findViewById(R.id.resultContainer)
        tvResultName = findViewById(R.id.tvResultName)
        tvResultUsername = findViewById(R.id.tvResultUsername)
        resultActions = findViewById(R.id.resultActions)
        tvSearchMessage = findViewById(R.id.tvSearchMessage)
        requestsContainer = findViewById(R.id.requestsContainer)
        tvRequestsHeader = findViewById(R.id.tvRequestsHeader)

        btnBack.setOnClickListener { finish() }
        btnSearch.setOnClickListener { searchPerson() }

        loadIncomingRequests()
    }

    override fun onResume() {
        super.onResume()
        loadIncomingRequests()
    }

    // ==========================================
    // INCOMING FRIEND REQUESTS LIST
    // ==========================================
    private fun loadIncomingRequests() {
        lifecycleScope.launch {
            try {
                val account = withContext(Dispatchers.IO) { database.userAccountDao().getAccount() } ?: return@launch
                val response = withContext(Dispatchers.IO) { RetrofitClient.userApi.getReceivedRequests(account.username) }

                if (response.isSuccessful) {
                    val requests = response.body()?.data ?: emptyList()
                    renderRequests(requests)
                }
            } catch (e: Exception) { /* Ignore network errors here */ }
        }
    }

    private fun renderRequests(requests: List<com.yasin.privacymessenger.network.FriendRequestItem>) {
        requestsContainer.removeAllViews()
        tvRequestsHeader.visibility = if (requests.isEmpty()) View.GONE else View.VISIBLE

        for (req in requests) {
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(20, 20, 20, 20)
                setBackgroundColor(Color.WHITE)
            }
            val name = TextView(this).apply { text = "${req.senderName} (@${req.senderUsername})"; setTypeface(null, android.graphics.Typeface.BOLD) }
            val buttons = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.END }

            val btnAccept = Button(this).apply { text = "Accept" }
            val btnReject = Button(this).apply { text = "Reject" }
            
            btnAccept.setOnClickListener { respondToRequest(req.id, req.senderUsername, req.senderName, true) }
            btnReject.setOnClickListener { respondToRequest(req.id, req.senderUsername, req.senderName, false) }

            buttons.addView(btnAccept)
            buttons.addView(btnReject)
            card.addView(name)
            card.addView(buttons)

            val params = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { setMargins(0, 0, 0, 16) }
            requestsContainer.addView(card, params)
        }
    }

    // FIXED: Changed requestId from String to Int
    private fun respondToRequest(requestId: Int, senderUsername: String, senderName: String, accept: Boolean) {
        lifecycleScope.launch {
            try {
                val account = withContext(Dispatchers.IO) { database.userAccountDao().getAccount() } ?: return@launch
                val response = withContext(Dispatchers.IO) {
                    RetrofitClient.userApi.respondToRequest(requestId, FriendRespondRequest(account.username, accept))
                }

                if (response.isSuccessful) {
                    if (accept) {
                        withContext(Dispatchers.IO) {
                            database.contactDao().insertContact(Contact(username = senderUsername, displayName = senderName))
                        }
                        Toast.makeText(this@FindPeopleActivity, "Friend added!", Toast.LENGTH_SHORT).show()
                    }
                    loadIncomingRequests() // refresh list
                }
            } catch (e: Exception) {
                Toast.makeText(this@FindPeopleActivity, "Network error", Toast.LENGTH_SHORT).show()
            }
        }
    }

    // ==========================================
    // SEARCH & DYNAMIC ACTION LOGIC
    // ==========================================
    private fun searchPerson() {
        val username = etSearchUsername.text.toString().trim().removePrefix("@")
        if (username.isEmpty()) { etSearchUsername.error = "Enter a username"; return }

        btnSearch.isEnabled = false
        tvSearchMessage.text = "Searching..."
        resultContainer.visibility = View.GONE
        currentResultUsername = ""

        lifecycleScope.launch {
            try {
                val account = withContext(Dispatchers.IO) { database.userAccountDao().getAccount() }
                if (account != null && account.username.equals(username, ignoreCase = true)) {
                    tvSearchMessage.text = "You cannot search yourself"; return@launch
                }

                val response = withContext(Dispatchers.IO) { RetrofitClient.userApi.search(username) }
                val user = response.body()?.data

                if (user == null) {
                    tvSearchMessage.text = "No user found"; return@launch
                }

                currentResultUsername = user.username
                currentResultName = user.name
                tvResultName.text = user.name
                tvResultUsername.text = "@${user.username}"
                resultContainer.visibility = View.VISIBLE
                tvSearchMessage.text = ""

                // Determine Relationship Status
                val contacts = withContext(Dispatchers.IO) { database.contactDao().getAllContacts() }
                val isFriend = contacts.any { it.username == user.username }

                val receivedRequests = withContext(Dispatchers.IO) { RetrofitClient.userApi.getReceivedRequests(account?.username ?: "") }
                val hasSentMeRequest = receivedRequests.body()?.data?.any { it.senderUsername == user.username } == true

                setupActionButtons(isFriend, hasSentMeRequest, user.username)

            } catch (e: Exception) {
                tvSearchMessage.text = "Network error: ${e.message}"
            } finally {
                btnSearch.isEnabled = true
            }
        }
    }

    private fun setupActionButtons(isFriend: Boolean, hasSentMeRequest: Boolean, username: String) {
        resultActions.removeAllViews()

        if (isFriend) {
            // User is already a friend -> Show Chat
            val btnChat = Button(this).apply {
                text = "Message"
                setOnClickListener {
                    val intent = Intent(this@FindPeopleActivity, ChatActivity::class.java)
                    intent.putExtra("username", username)
                    startActivity(intent)
                }
            }
            resultActions.addView(btnChat, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))

        } else if (hasSentMeRequest) {
            // User sent me a request -> Show Accept/Reject
            val btnAccept = Button(this).apply { text = "Accept Request"; setOnClickListener { Toast.makeText(context, "Accept from list above", Toast.LENGTH_SHORT).show() } }
            val btnReject = Button(this).apply { text = "Reject"; setOnClickListener { Toast.makeText(context, "Reject from list above", Toast.LENGTH_SHORT).show() } }
            resultActions.addView(btnAccept)
            resultActions.addView(btnReject)

        } else {
            // Stranger -> Show Add Friend
            val btnAdd = Button(this).apply {
                text = "Send Friend Request"
                setOnClickListener { sendFriendRequest() }
            }
            resultActions.addView(btnAdd, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        }
    }

    private fun sendFriendRequest() {
        if (currentResultUsername.isEmpty()) return
        val btn = resultActions.getChildAt(0) as Button
        btn.isEnabled = false
        btn.text = "Sending..."

        lifecycleScope.launch {
            try {
                val account = withContext(Dispatchers.IO) { database.userAccountDao().getAccount() } ?: return@launch
                val response = withContext(Dispatchers.IO) {
                    RetrofitClient.userApi.sendFriendRequest(FriendRequestSend(account.username, currentResultUsername))
                }

                if (response.isSuccessful && response.body()?.success == true) {
                    btn.text = "Request Sent"
                    Toast.makeText(this@FindPeopleActivity, "Request sent to $currentResultUsername", Toast.LENGTH_SHORT).show()
                } else {
                    btn.isEnabled = true
                    btn.text = "Send Friend Request"
                    Toast.makeText(this@FindPeopleActivity, "Failed (${response.code()})", Toast.LENGTH_SHORT).show()
                }
            } catch (e: Exception) {
                btn.isEnabled = true
                btn.text = "Send Friend Request"
                Toast.makeText(this@FindPeopleActivity, "Network error", Toast.LENGTH_SHORT).show()
            }
        }
    }
}
