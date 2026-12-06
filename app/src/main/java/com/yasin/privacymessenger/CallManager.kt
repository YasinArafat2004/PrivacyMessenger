package com.yasin.privacymessenger

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.util.Log
import io.socket.client.IO
import io.socket.client.Socket
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONObject
import org.webrtc.*
import org.webrtc.audio.JavaAudioDeviceModule

object CallManager {

    private const val TAG = "CallManager"
    private const val SERVER_URL = "https://privacymessenger.onrender.com"

    private const val TURN_USERNAME = "34f590628d56369328deedc7"
    private const val TURN_PASSWORD = "bKksrbruXeyqFrL3"
    private const val CALL_TIMEOUT_MS = 45_000L

    private var socket: Socket? = null
    private var peerConnectionFactory: PeerConnectionFactory? = null
    private var peerConnection: PeerConnection? = null
    private var audioSource: AudioSource? = null
    private var localAudioTrack: AudioTrack? = null

    // Video Track Variables
    private var eglBase: EglBase? = null
    private var videoCapturer: CameraVideoCapturer? = null
    private var videoSource: VideoSource? = null
    private var localVideoTrack: VideoTrack? = null
    private var localVideoView: SurfaceViewRenderer? = null
    private var remoteVideoView: SurfaceViewRenderer? = null
    private var surfaceTextureHelper: SurfaceTextureHelper? = null // FIXED: Added helper

    private var audioManager: AudioManager? = null
    private var audioFocusRequest: AudioFocusRequest? = null
    private var isMuted = false
    private var isSpeakerOn = false

    private var targetCallAddress: String? = null
    private var currentUsername: String = ""
    private var isVideoCall = false

    private val pendingRemoteCandidates = mutableListOf<IceCandidate>()

    private var callTimeoutJob: Job? = null
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    // States
    private val _socketConnected = MutableStateFlow(false)
    val socketConnected: StateFlow<Boolean> = _socketConnected
    private val _registered = MutableStateFlow(false)
    val registered: StateFlow<Boolean> = _registered
    private val _incomingCall = MutableStateFlow<String?>(null)
    val incomingCall: StateFlow<String?> = _incomingCall
    private val _incomingCallerName = MutableStateFlow<String?>(null)
    val incomingCallerName: StateFlow<String?> = _incomingCallerName
    private val _callState = MutableStateFlow("IDLE")
    val callState: StateFlow<String> = _callState

    // Messages
    private val _incomingMessages = MutableSharedFlow<JSONObject>(extraBufferCapacity = 64)
    val incomingMessages: SharedFlow<JSONObject> = _incomingMessages
    private val _messageDelivered = MutableSharedFlow<JSONObject>(extraBufferCapacity = 64)
    val messageDelivered: SharedFlow<JSONObject> = _messageDelivered
    private val _messageUndelivered = MutableSharedFlow<JSONObject>(extraBufferCapacity = 64)
    val messageUndelivered: SharedFlow<JSONObject> = _messageUndelivered
    private val _reactionReceived = MutableSharedFlow<JSONObject>(extraBufferCapacity = 64)
    val reactionReceived: SharedFlow<JSONObject> = _reactionReceived
    private val _reactionRelayed = MutableSharedFlow<JSONObject>(extraBufferCapacity = 64)
    val reactionRelayed: SharedFlow<JSONObject> = _reactionRelayed
    private val _reactionUndelivered = MutableSharedFlow<JSONObject>(extraBufferCapacity = 64)
    val reactionUndelivered: SharedFlow<JSONObject> = _reactionUndelivered

    @Synchronized
    fun init(context: Context, username: String) {
        if (peerConnectionFactory != null) return
        currentUsername = username
        audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        initWebRTC(context.applicationContext)
        initSocket()
    }

    private fun initWebRTC(context: Context) {
        PeerConnectionFactory.initialize(
            PeerConnectionFactory.InitializationOptions.builder(context)
                .setEnableInternalTracer(false)
                .createInitializationOptions()
        )

        val audioDeviceModule = JavaAudioDeviceModule.builder(context)
            .setUseHardwareAcousticEchoCanceler(false)
            .setUseHardwareNoiseSuppressor(false)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            .createAudioDeviceModule()

        eglBase = EglBase.create()
        val encoderFactory = DefaultVideoEncoderFactory(eglBase!!.eglBaseContext, true, true)
        val decoderFactory = DefaultVideoDecoderFactory(eglBase!!.eglBaseContext)

        peerConnectionFactory = PeerConnectionFactory.builder()
            .setAudioDeviceModule(audioDeviceModule)
            .setVideoEncoderFactory(encoderFactory)
            .setVideoDecoderFactory(decoderFactory)
            .createPeerConnectionFactory()
    }

    fun initVideoViews(localView: SurfaceViewRenderer, remoteView: SurfaceViewRenderer) {
        this.localVideoView = localView
        this.remoteVideoView = remoteView

        localVideoView?.init(eglBase?.eglBaseContext, null)
        localVideoView?.setMirror(true)
        localVideoView?.setEnableHardwareScaler(true)

        remoteVideoView?.init(eglBase?.eglBaseContext, null)
        remoteVideoView?.setEnableHardwareScaler(true)
    }

    private fun createPeerConnection() {
        closePeerConnection()

        val factory = peerConnectionFactory ?: return

        // Audio
        val audioConstraints = MediaConstraints()
        audioSource = factory.createAudioSource(audioConstraints)
        localAudioTrack = factory.createAudioTrack("audio0", audioSource)

        // Video (FIXED INITIALIZATION)
        if (isVideoCall) {
            videoCapturer = createCameraCapturer()
            videoSource = factory.createVideoSource(false) 
            
            // 1. Create SurfaceTextureHelper
            surfaceTextureHelper = SurfaceTextureHelper.create("CaptureThread", eglBase?.eglBaseContext)
            
            // 2. Initialize Capturer
            videoCapturer?.initialize(surfaceTextureHelper, localVideoView?.context, videoSource?.capturerObserver)
            
            // 3. Start Capture
            videoCapturer?.startCapture(1280, 720, 30)
            
            localVideoTrack = factory.createVideoTrack("video0", videoSource)
            localVideoTrack?.addSink(localVideoView)
        }

        // TURN/STUN
        val iceServers = mutableListOf(PeerConnection.IceServer.builder("stun:stun.relay.metered.ca:80").createIceServer())
        val turnUrls = listOf(
            "turn:global.relay.metered.ca:80", "turn:global.relay.metered.ca:80?transport=tcp",
            "turn:global.relay.metered.ca:443", "turns:global.relay.metered.ca:443?transport=tcp"
        )
        turnUrls.forEach { url ->
            iceServers.add(PeerConnection.IceServer.builder(url).setUsername(TURN_USERNAME).setPassword(TURN_PASSWORD).createIceServer())
        }

        val rtcConfig = PeerConnection.RTCConfiguration(iceServers).apply {
            sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
        }

        peerConnection = factory.createPeerConnection(rtcConfig, object : PeerConnection.Observer {
            override fun onIceCandidate(candidate: IceCandidate) = sendIceCandidate(candidate)

            override fun onTrack(transceiver: RtpTransceiver?) {
                val track = transceiver?.receiver?.track()
                if (track is AudioTrack) {
                    track.setEnabled(true)
                    audioManager?.mode = AudioManager.MODE_IN_COMMUNICATION
                } else if (track is VideoTrack) {
                    track.setEnabled(true)
                    track.addSink(remoteVideoView)
                    runOnUiThread { remoteVideoView?.visibility = android.view.View.VISIBLE }
                }
            }

            override fun onConnectionChange(newState: PeerConnection.PeerConnectionState) {
                if (newState == PeerConnection.PeerConnectionState.CONNECTED) {
                    _callState.value = "CONNECTED"
                    cancelCallTimeout()
                } else if (newState == PeerConnection.PeerConnectionState.FAILED) {
                    finishCallLocally()
                }
            }

            override fun onIceConnectionChange(newState: PeerConnection.IceConnectionState) {
                if (newState == PeerConnection.IceConnectionState.FAILED) finishCallLocally()
            }

            override fun onSignalingChange(p0: PeerConnection.SignalingState?) {}
            override fun onIceConnectionReceivingChange(p0: Boolean) {}
            override fun onIceGatheringChange(p0: PeerConnection.IceGatheringState?) {}
            override fun onIceCandidatesRemoved(p0: Array<out IceCandidate>?) {}
            override fun onAddStream(p0: MediaStream?) {}
            override fun onRemoveStream(p0: MediaStream?) {}
            override fun onDataChannel(p0: DataChannel?) {}
            override fun onRenegotiationNeeded() {}
            override fun onAddTrack(p0: RtpReceiver?, p1: Array<out MediaStream>?) {}
        })

        peerConnection?.addTrack(localAudioTrack)
        if (isVideoCall && localVideoTrack != null) peerConnection?.addTrack(localVideoTrack)
    }

    private fun createCameraCapturer(): CameraVideoCapturer? {
        val context = localVideoView?.context ?: return null
        val enumerator = Camera2Enumerator(context)
        for (deviceName in enumerator.deviceNames) {
            if (enumerator.isFrontFacing(deviceName)) return enumerator.createCapturer(deviceName, null)
        }
        return null
    }

    private fun closePeerConnection() {
        pendingRemoteCandidates.clear()
        try { videoCapturer?.stopCapture() } catch (e: Exception) {}
        
        videoCapturer?.dispose(); videoCapturer = null
        videoSource?.dispose(); videoSource = null
        localVideoTrack?.dispose(); localVideoTrack = null
        surfaceTextureHelper?.dispose(); surfaceTextureHelper = null // FIXED: Dispose helper
        
        peerConnection?.close(); peerConnection?.dispose(); peerConnection = null
        localAudioTrack?.dispose(); localAudioTrack = null
        audioSource?.dispose(); audioSource = null
        targetCallAddress = null
        
        localVideoView?.clearImage()
        remoteVideoView?.clearImage()
    }

    private fun drainPendingCandidates() {
        val pc = peerConnection ?: return
        pendingRemoteCandidates.forEach { pc.addIceCandidate(it) }
        pendingRemoteCandidates.clear()
    }

    private fun requestAudioFocus() {
        val am = audioManager ?: return
        am.mode = AudioManager.MODE_IN_COMMUNICATION
        if (isSpeakerOn) am.isSpeakerphoneOn = true
        
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val attrs = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION).build()
            audioFocusRequest = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT).setAudioAttributes(attrs).build()
            am.requestAudioFocus(audioFocusRequest!!)
        }
    }

    private fun abandonAudioFocus() {
        val am = audioManager ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) audioFocusRequest?.let { am.abandonAudioFocusRequest(it) }
        am.mode = AudioManager.MODE_NORMAL
        am.isSpeakerphoneOn = false
    }

    fun toggleMute(): Boolean {
        isMuted = !isMuted
        localAudioTrack?.setEnabled(!isMuted)
        return isMuted
    }

    fun toggleSpeaker(): Boolean {
        isSpeakerOn = !isSpeakerOn
        audioManager?.isSpeakerphoneOn = isSpeakerOn
        return isSpeakerOn
    }

    fun switchCamera() {
        videoCapturer?.switchCamera(object : CameraVideoCapturer.CameraSwitchHandler {
            override fun onCameraSwitchDone(isFrontFacing: Boolean) {}
            override fun onCameraSwitchError(error: String?) {}
        })
    }

    private fun initSocket() {
        try {
            val options = IO.Options().apply { reconnection = true }
            socket = IO.socket(SERVER_URL, options)

            socket?.on(Socket.EVENT_CONNECT) { _socketConnected.value = true; socket?.emit("register", currentUsername) }
            socket?.on("registration-success") { _registered.value = true }
            socket?.on("receive-message") { args -> (args.firstOrNull() as? JSONObject)?.let { _incomingMessages.tryEmit(it) } }
            socket?.on("message-delivered") { args -> (args.firstOrNull() as? JSONObject)?.let { _messageDelivered.tryEmit(it) } }
            socket?.on("message-undelivered") { args -> (args.firstOrNull() as? JSONObject)?.let { _messageUndelivered.tryEmit(it) } }
            socket?.on("receive-reaction") { args -> (args.firstOrNull() as? JSONObject)?.let { _reactionReceived.tryEmit(it) } }
            socket?.on("reaction-relayed") { args -> (args.firstOrNull() as? JSONObject)?.let { _reactionRelayed.tryEmit(it) } }
            socket?.on("reaction-undelivered") { args -> (args.firstOrNull() as? JSONObject)?.let { _reactionUndelivered.tryEmit(it) } }

            socket?.on("incoming-call") { args ->
                val data = args.firstOrNull() as? JSONObject ?: return@on
                isVideoCall = data.optBoolean("isVideo", false)
                createPeerConnection()
                localAudioTrack?.setEnabled(false)

                targetCallAddress = data.optString("fromSocketId").ifEmpty { data.optString("from") }
                _incomingCall.value = targetCallAddress
                _incomingCallerName.value = data.optString("fromUsername").ifEmpty { "Unknown" }
                _callState.value = "RINGING"

                val remoteDesc = SessionDescription(SessionDescription.Type.OFFER, data.getJSONObject("offer").getString("sdp"))
                peerConnection?.setRemoteDescription(object : SimpleSdpObserver() { override fun onSetSuccess() = drainPendingCandidates() }, remoteDesc)
            }

            socket?.on("call-answered") { args ->
                val data = args.firstOrNull() as? JSONObject ?: return@on
                if (data.optString("from").isNotEmpty()) targetCallAddress = data.optString("from")
                val remoteDesc = SessionDescription(SessionDescription.Type.ANSWER, data.getJSONObject("answer").getString("sdp"))
                peerConnection?.setRemoteDescription(object : SimpleSdpObserver() { override fun onSetSuccess() = drainPendingCandidates() }, remoteDesc)
                _callState.value = "CONNECTING"
            }

            socket?.on("ice-candidate") { args ->
                val data = args.firstOrNull() as? JSONObject ?: return@on
                val c = data.getJSONObject("candidate")
                val candidate = IceCandidate(c.getString("sdpMid"), c.getInt("sdpMLineIndex"), c.getString("candidate"))
                if (peerConnection?.remoteDescription == null) pendingRemoteCandidates.add(candidate)
                else peerConnection?.addIceCandidate(candidate)
            }

            socket?.on("call-ended") { finishCallLocally() }
            socket?.on("call-failed") { finishCallLocally() }
            socket?.connect()
        } catch (e: Exception) { Log.e(TAG, "Socket init error", e) }
    }

    fun sendMessage(
        clientMessageId: String,
        receiverUsername: String,
        content: String,
        replyToClientMessageId: String? = null,
        replyToSender: String? = null,
        replyToContent: String? = null
    ): Boolean {
        if (socket?.connected() != true || !_registered.value) return false
        socket?.emit("send-message", JSONObject().apply {
            put("clientMessageId", clientMessageId)
            put("receiverUsername", receiverUsername)
            put("content", content)
            if (!replyToClientMessageId.isNullOrBlank() && !replyToSender.isNullOrBlank()) {
                put("replyTo", JSONObject().apply {
                    put("clientMessageId", replyToClientMessageId)
                    put("senderUsername", replyToSender)
                    put("content", replyToContent.orEmpty())
                })
            }
        })
        return true
    }

    /** reaction = "" removes my reaction. */
    fun sendReaction(clientMessageId: String, receiverUsername: String, reaction: String): Boolean {
        if (socket?.connected() != true || !_registered.value) return false
        socket?.emit("send-reaction", JSONObject().apply {
            put("clientMessageId", clientMessageId)
            put("receiverUsername", receiverUsername)
            put("reaction", reaction)
        })
        return true
    }
    
    fun acknowledgeMessage(clientMessageId: String, senderUsername: String): Boolean {
        if (socket?.connected() != true || !_registered.value) return false
        socket?.emit("message-delivered", JSONObject().apply { 
            put("clientMessageId", clientMessageId)
            put("senderUsername", senderUsername) 
        })
        return true
    }

    fun makeCall(receiverUsername: String, receiverSocketId: String, video: Boolean) {
        isVideoCall = video
        requestAudioFocus()
        createPeerConnection()
        localAudioTrack?.setEnabled(true)
        targetCallAddress = receiverSocketId.ifEmpty { receiverUsername }
        _callState.value = "RINGING"
        startCallTimeout()

        peerConnection?.createOffer(object : SimpleSdpObserver() {
            override fun onCreateSuccess(desc: SessionDescription?) {
                if (desc == null) return
                peerConnection?.setLocalDescription(SimpleSdpObserver(), desc)
                socket?.emit("call-user", JSONObject().apply {
                    put("to", receiverUsername)
                    put("offer", JSONObject().put("sdp", desc.description))
                    put("isVideo", isVideoCall)
                })
            }
        }, MediaConstraints())
    }

    fun answerCall(fromSocketId: String) {
        targetCallAddress = fromSocketId
        requestAudioFocus()
        _callState.value = "CONNECTING"

        peerConnection?.createAnswer(object : SimpleSdpObserver() {
            override fun onCreateSuccess(desc: SessionDescription?) {
                if (desc == null) return
                peerConnection?.setLocalDescription(object : SimpleSdpObserver() { override fun onSetSuccess() { localAudioTrack?.setEnabled(true) } }, desc)
                socket?.emit("answer-call", JSONObject().apply {
                    put("to", fromSocketId)
                    put("answer", JSONObject().put("sdp", desc.description))
                })
            }
        }, MediaConstraints())
    }

    private fun sendIceCandidate(candidate: IceCandidate) {
        val target = targetCallAddress ?: return
        socket?.emit("ice-candidate", JSONObject().apply {
            put("to", target)
            put("candidate", JSONObject().apply {
                put("sdpMid", candidate.sdpMid); put("sdpMLineIndex", candidate.sdpMLineIndex); put("candidate", candidate.sdp)
            })
        })
    }

    fun endCall() {
        targetCallAddress?.let { socket?.emit("end-call", JSONObject().put("to", it)) }
        finishCallLocally()
    }

    private fun finishCallLocally() {
        cancelCallTimeout()
        closePeerConnection()
        abandonAudioFocus()
        _incomingCall.value = null
        _incomingCallerName.value = null
        _callState.value = "IDLE"
        isMuted = false
        isSpeakerOn = false
    }

    private fun startCallTimeout() {
        cancelCallTimeout()
        callTimeoutJob = scope.launch {
            delay(CALL_TIMEOUT_MS)
            if (_callState.value == "RINGING" || _callState.value == "CONNECTING") endCall()
        }
    }

    private fun cancelCallTimeout() { callTimeoutJob?.cancel(); callTimeoutJob = null }

    private open class SimpleSdpObserver : SdpObserver {
        override fun onCreateSuccess(desc: SessionDescription?) {}
        override fun onSetSuccess() {}
        override fun onCreateFailure(error: String?) {}
        override fun onSetFailure(error: String?) {}
    }

    private fun runOnUiThread(action: () -> Unit) {
        android.os.Handler(android.os.Looper.getMainLooper()).post(action)
    }
}
