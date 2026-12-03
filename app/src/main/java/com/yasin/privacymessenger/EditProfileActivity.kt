package com.yasin.privacymessenger

import android.net.Uri
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import coil.load
import com.yasin.privacymessenger.data.database.AppDatabase
import com.yasin.privacymessenger.data.database.UserAccount
import com.yasin.privacymessenger.network.ProfileUpdateRequest
import com.yasin.privacymessenger.network.RetrofitClient
import com.yasin.privacymessenger.network.SupabaseStorage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class EditProfileActivity : AppCompatActivity() {

    private lateinit var etName: EditText
    private lateinit var etUsername: EditText
    private lateinit var etBio: EditText
    private lateinit var tvUsernameStatus: TextView
    private lateinit var btnSave: Button
    private lateinit var btnChoosePhoto: Button
    private lateinit var ivProfilePhoto: ImageView

    private lateinit var database: AppDatabase

    private var account: UserAccount? = null
    private var usernameCheckJob: Job? = null
    private var usernameAvailable: Boolean? = null
    private var isLoading = true

    private var selectedImageUri: Uri? = null
    private var profilePhotoUrl: String? = null

    private val imagePicker = registerForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { uri ->

        if (uri != null) {
            selectedImageUri = uri
            ivProfilePhoto.setImageURI(uri)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_edit_profile)

        database = AppDatabase.getDatabase(this)

        etName = findViewById(R.id.etProfileName)
        etUsername = findViewById(R.id.etProfileUsername)
        etBio = findViewById(R.id.etProfileBio)
        tvUsernameStatus = findViewById(R.id.tvUsernameStatus)
        btnSave = findViewById(R.id.btnSaveProfile)

        ivProfilePhoto = findViewById(R.id.ivProfilePhoto)
        btnChoosePhoto = findViewById(R.id.btnChoosePhoto)

        btnSave.isEnabled = false

        btnChoosePhoto.setOnClickListener {
            imagePicker.launch(
                PickVisualMediaRequest(
                    ActivityResultContracts.PickVisualMedia.ImageOnly
                )
            )
        }

        loadProfile()
        setupUsernameChecking()

        btnSave.setOnClickListener {
            saveProfile()
        }
    }

    private fun loadProfile() {

        lifecycleScope.launch {

            try {

                val localAccount = withContext(Dispatchers.IO) {
                    database.userAccountDao().getAccount()
                }

                if (localAccount == null) {

                    Toast.makeText(
                        this@EditProfileActivity,
                        "No local account found. Please log in again.",
                        Toast.LENGTH_LONG
                    ).show()

                    finish()
                    return@launch
                }

                account = localAccount

                etName.setText(localAccount.name)
                etUsername.setText(localAccount.username)

                try {

                    val response = withContext(Dispatchers.IO) {
                        RetrofitClient.userApi.search(localAccount.username)
                    }

                    if (response.isSuccessful) {

                        val profile = response.body()?.data

                        if (profile != null) {

                            etName.setText(profile.name)
                            etBio.setText(profile.bio.orEmpty())

                            profilePhotoUrl = profile.profilePhotoUrl

                            if (!profilePhotoUrl.isNullOrBlank()) {
                                ivProfilePhoto.load(profilePhotoUrl) {
                                    crossfade(true)
                                }
                            }
                        }
                    }

                } catch (_: Exception) {

                    Toast.makeText(
                        this@EditProfileActivity,
                        "Could not load online profile. Showing saved local details.",
                        Toast.LENGTH_LONG
                    ).show()
                }

                isLoading = false
                btnSave.isEnabled = true

                tvUsernameStatus.text =
                    "This is your current username."

            } catch (e: Exception) {

                Toast.makeText(
                    this@EditProfileActivity,
                    "Could not load profile: ${e.message}",
                    Toast.LENGTH_LONG
                ).show()

                finish()
            }
        }
    }

    private fun setupUsernameChecking() {

        etUsername.addTextChangedListener(object : TextWatcher {

            override fun beforeTextChanged(
                s: CharSequence?,
                start: Int,
                count: Int,
                after: Int
            ) = Unit

            override fun onTextChanged(
                s: CharSequence?,
                start: Int,
                before: Int,
                count: Int
            ) {

                if (isLoading) return

                usernameCheckJob?.cancel()
                usernameAvailable = null

                val username = s.toString().trim()
                val currentUsername = account?.username ?: return

                if (username.equals(currentUsername, ignoreCase = true)) {

                    tvUsernameStatus.text =
                        "This is your current username."

                    return
                }

                if (!username.matches(
                        Regex("^[a-zA-Z0-9_]{3,30}$")
                    )
                ) {

                    tvUsernameStatus.text =
                        "Use 3–30 letters, numbers or underscores."

                    return
                }

                tvUsernameStatus.text = "Checking username..."

                usernameCheckJob = lifecycleScope.launch {
                    delay(500)
                    checkUsername(username)
                }
            }

            override fun afterTextChanged(s: Editable?) = Unit
        })
    }

    private suspend fun checkUsername(username: String) {

        try {

            val response = withContext(Dispatchers.IO) {
                RetrofitClient.userApi.checkUsernameAvailability(username)
            }

            if (!response.isSuccessful) {

                tvUsernameStatus.text =
                    "Could not check username. Try again."

                return
            }

            val result = response.body()?.data

            if (result == null) {

                tvUsernameStatus.text =
                    "Could not check username. Try again."

                return
            }

            usernameAvailable = result.available

            tvUsernameStatus.text = if (result.available) {
                "Username is available."
            } else {
                "This username is already taken."
            }

        } catch (_: Exception) {

            usernameAvailable = null

            tvUsernameStatus.text =
                "Connection error. Try again."
        }
    }

    private fun saveProfile() {

        val currentAccount = account ?: return

        val name = etName.text.toString().trim()
        val username = etUsername.text.toString().trim()
        val bio = etBio.text.toString().trim()

        if (name.isEmpty()) {
            etName.error = "Enter your name"
            etName.requestFocus()
            return
        }

        if (name.length > 60) {
            etName.error = "Name cannot exceed 60 characters"
            return
        }

        if (!username.matches(
                Regex("^[a-zA-Z0-9_]{3,30}$")
            )
        ) {

            etUsername.error =
                "Username must contain 3–30 letters, numbers or underscores"

            etUsername.requestFocus()
            return
        }

        if (bio.length > 250) {
            etBio.error = "Bio cannot exceed 250 characters"
            return
        }

        usernameCheckJob?.cancel()

        btnSave.isEnabled = false
        btnChoosePhoto.isEnabled = false
        btnSave.text = "Saving..."

        lifecycleScope.launch {

            try {

                val usernameChanged =
                    !username.equals(
                        currentAccount.username,
                        ignoreCase = true
                    )

                if (usernameChanged) {

                    tvUsernameStatus.text =
                        "Checking username..."

                    val availabilityResponse = withContext(Dispatchers.IO) {
                        RetrofitClient.userApi
                            .checkUsernameAvailability(username)
                    }

                    val available =
                        availabilityResponse.isSuccessful &&
                            availabilityResponse.body()?.data?.available == true

                    if (!available) {

                        etUsername.error =
                            "This username is unavailable"

                        tvUsernameStatus.text =
                            "Choose another username."

                        return@launch
                    }
                }

                // Upload a newly selected photo before updating the profile.
                var updatedPhotoUrl: String? = null

                val newImageUri = selectedImageUri

                if (newImageUri != null) {

                    btnSave.text = "Uploading photo..."

                    updatedPhotoUrl = withContext(Dispatchers.IO) {

                        SupabaseStorage.uploadProfilePhoto(
                            this@EditProfileActivity,
                            newImageUri,
                            username
                        )
                    }
                }

                btnSave.text = "Saving profile..."

                val request = ProfileUpdateRequest(
                    currentUsername = currentAccount.username,
                    newUsername = if (usernameChanged) username else null,
                    name = name,
                    bio = bio,
                    profilePhotoUrl = updatedPhotoUrl
                )

                val response = withContext(Dispatchers.IO) {
                    RetrofitClient.userApi.updateProfile(request)
                }

                if (!response.isSuccessful) {

                    val message = if (response.code() == 409) {
                        "This username is already taken."
                    } else {
                        "Server error (${response.code()})."
                    }

                    throw Exception(message)
                }

                val updatedProfile = response.body()?.data
                    ?: throw Exception("The server returned no profile.")

                val updatedAccount = currentAccount.copy(
                    name = updatedProfile.name,
                    username = updatedProfile.username
                )

                withContext(Dispatchers.IO) {
                    database.userAccountDao().insertAccount(updatedAccount)
                }

                account = updatedAccount

                Toast.makeText(
                    this@EditProfileActivity,
                    "Profile updated successfully!",
                    Toast.LENGTH_LONG
                ).show()

                finish()

            } catch (e: Exception) {

                Toast.makeText(
                    this@EditProfileActivity,
                    "Could not update profile: ${e.message}",
                    Toast.LENGTH_LONG
                ).show()

            } finally {

                btnSave.isEnabled = true
                btnChoosePhoto.isEnabled = true
                btnSave.text = "Save Changes"
            }
        }
    }

    override fun onDestroy() {
        usernameCheckJob?.cancel()
        super.onDestroy()
    }
}
