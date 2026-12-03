package com.yasin.privacymessenger

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.Button
import android.widget.ImageButton
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import org.webrtc.SurfaceViewRenderer

class CallActivity : AppCompatActivity() {

    private lateinit var tvCallerName: TextView
    private lateinit var tvCallStatus: TextView
    private lateinit var tvCallDuration: TextView
    private lateinit var layoutIncoming: View
    private lateinit var layoutControls: View
    private lateinit var remoteVideoView: SurfaceViewRenderer
    private lateinit var localVideoView: SurfaceViewRenderer
    
    private lateinit var btnMute: ImageButton
    private lateinit var btnSpeaker: ImageButton
    private lateinit var btnSwitchCamera: ImageButton

    private var isIncoming = false
    private var isVideoCall = false
    private var targetUsername = ""
    private var targetSocketId = ""
    private var callInitiated = false

    private var timerRunnable: Runnable? = null
    private var secondsElapsed = 0

    private val requestPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { permissions ->
            val audioGranted = permissions[Manifest.permission.RECORD_AUDIO] ?: false
            val cameraGranted = if (isVideoCall) permissions[Manifest.permission.CAMERA] ?: false else true

            if (!audioGranted || !cameraGranted) finish()
            else {
                if (isIncoming) answerCallNow() else makeCallNow()
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_call)

        tvCallerName = findViewById(R.id.tvCallerName)
        tvCallStatus = findViewById(R.id.tvCallStatus)
        tvCallDuration = findViewById(R.id.tvCallDuration)
        layoutIncoming = findViewById(R.id.layoutIncoming)
        layoutControls = findViewById(R.id.layoutControls)
        remoteVideoView = findViewById(R.id.remoteVideoView)
        localVideoView = findViewById(R.id.localVideoView)

        btnMute = findViewById(R.id.btnMute)
        btnSpeaker = findViewById(R.id.btnSpeaker)
        btnSwitchCamera = findViewById(R.id.btnSwitchCamera)
        val btnEndCall = findViewById<ImageButton>(R.id.btnEndCall)
        val btnAccept = findViewById<Button>(R.id.btnAccept)
        val btnDecline = findViewById<Button>(R.id.btnDecline)

        isIncoming = intent.getBooleanExtra("isIncoming", false)
        isVideoCall = intent.getBooleanExtra("isVideo", false)
        targetUsername = intent.getStringExtra("username") ?: "Unknown"
        targetSocketId = intent.getStringExtra("socketId") ?: ""

        tvCallerName.text = targetUsername
        CallManager.initVideoViews(localVideoView, remoteVideoView)

        if (isVideoCall) {
            localVideoView.visibility = View.VISIBLE
        } else {
            btnSwitchCamera.visibility = View.GONE
        }

        if (isIncoming) {
            layoutIncoming.visibility = View.VISIBLE
            tvCallStatus.text = if (isVideoCall) "Incoming video call…" else "Incoming call…"
        } else {
            layoutIncoming.visibility = View.GONE
            layoutControls.visibility = View.VISIBLE
            tvCallStatus.text = "Calling…"
            checkPermissionsAndInitiate()
        }

        btnAccept.setOnClickListener {
            layoutIncoming.visibility = View.GONE
            layoutControls.visibility = View.VISIBLE
            tvCallStatus.text = "Connecting…"
            checkPermissionsAndAnswer()
        }

        btnDecline.setOnClickListener { CallManager.endCall(); finish() }
        btnEndCall.setOnClickListener { CallManager.endCall(); finish() }

        btnMute.setOnClickListener {
            val isMuted = CallManager.toggleMute()
            btnMute.setColorFilter(if (isMuted) 0xFFE0245E.toInt() else 0xFF333333.toInt())
        }

        btnSpeaker.setOnClickListener {
            val isSpeaker = CallManager.toggleSpeaker()
            btnSpeaker.setColorFilter(if (isSpeaker) 0xFF17BF63.toInt() else 0xFF333333.toInt())
        }

        btnSwitchCamera.setOnClickListener { CallManager.switchCamera() }

        lifecycleScope.launch {
            CallManager.callState.collect { state ->
                when (state) {
                    "CONNECTED" -> {
                        tvCallStatus.text = "Connected"
                        tvCallDuration.visibility = View.VISIBLE
                        startCallTimer()
                    }
                    "IDLE" -> { if (!isFinishing) finish() }
                }
            }
        }
    }

    private fun startCallTimer() {
        secondsElapsed = 0
        val handler = Handler(Looper.getMainLooper())
        timerRunnable = object : Runnable {
            override fun run() {
                secondsElapsed++
                val mins = secondsElapsed / 60
                val secs = secondsElapsed % 60
                tvCallDuration.text = String.format("%02d:%02d", mins, secs)
                handler.postDelayed(this, 1000)
            }
        }
        handler.postDelayed(timerRunnable!!, 1000)
    }

    private fun checkPermissionsAndInitiate() {
        val perms = mutableListOf(Manifest.permission.RECORD_AUDIO)
        if (isVideoCall) perms.add(Manifest.permission.CAMERA)

        if (perms.all { ContextCompat.checkSelfPermission(this, it) == PackageManager.PERMISSION_GRANTED }) {
            makeCallNow()
        } else {
            requestPermissionLauncher.launch(perms.toTypedArray())
        }
    }

    private fun checkPermissionsAndAnswer() {
        val perms = mutableListOf(Manifest.permission.RECORD_AUDIO)
        if (isVideoCall) perms.add(Manifest.permission.CAMERA)

        if (perms.all { ContextCompat.checkSelfPermission(this, it) == PackageManager.PERMISSION_GRANTED }) {
            answerCallNow()
        } else {
            requestPermissionLauncher.launch(perms.toTypedArray())
        }
    }

    private fun makeCallNow() {
        if (callInitiated) return
        callInitiated = true
        CallManager.makeCall(targetUsername, targetSocketId, isVideoCall)
    }

    private fun answerCallNow() {
        if (callInitiated) return
        callInitiated = true
        CallManager.answerCall(targetSocketId)
    }

    override fun onDestroy() {
        super.onDestroy()
        timerRunnable?.let { Handler(Looper.getMainLooper()).removeCallbacks(it) }
        if (!callInitiated || CallManager.callState.value != "IDLE") {
            CallManager.endCall()
        }
    }
}
