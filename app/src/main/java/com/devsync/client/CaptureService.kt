package com.devsync.client

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.projection.MediaProjection
import android.os.Build
import android.os.IBinder
import android.util.DisplayMetrics
import android.view.WindowManager
import org.json.JSONObject
import org.webrtc.DataChannel
import org.webrtc.DefaultVideoDecoderFactory
import org.webrtc.EglBase
import org.webrtc.IceCandidate
import org.webrtc.MediaConstraints
import org.webrtc.MediaStream
import org.webrtc.PeerConnection
import org.webrtc.PeerConnectionFactory
import org.webrtc.RtpReceiver
import org.webrtc.ScreenCapturerAndroid
import org.webrtc.SdpObserver
import org.webrtc.SessionDescription
import org.webrtc.SoftwareVideoEncoderFactory
import org.webrtc.SurfaceTextureHelper
import org.webrtc.VideoSource
import org.webrtc.VideoTrack
import java.util.concurrent.Executors

class CaptureService : Service() {

    private lateinit var factory: PeerConnectionFactory
    private lateinit var eglBase: EglBase
    private var videoSource: VideoSource? = null
    private var videoTrack: VideoTrack? = null
    private var capturer: ScreenCapturerAndroid? = null
    private var surfaceHelper: SurfaceTextureHelper? = null
    private var pc: PeerConnection? = null
    private var signaling: Signaling? = null
    private val pending = ArrayList<IceCandidate>()
    private var remoteSet = false
    private var code = ""
    private val pcExec = Executors.newSingleThreadExecutor()

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent == null) return START_NOT_STICKY
        code = intent.getStringExtra("code") ?: ""
        val resultCode = intent.getIntExtra("resultCode", Activity.RESULT_CANCELED)
        val data = intent.getParcelableExtra<Intent>("data")
        startForegroundNotif()
        if (resultCode == Activity.RESULT_OK && data != null) {
            try {
                initWebRtc(data)
            } catch (e: Exception) {
                SyncStatus.set("Capture init failed: ${e.message}")
                stopSelf()
                return START_NOT_STICKY
            }
            startSignaling()
        } else {
            stopSelf()
        }
        return START_NOT_STICKY
    }

    private fun startForegroundNotif() {
        val chanId = "devsync"
        val nm = getSystemService(NotificationManager::class.java)
        val ch = NotificationChannel(chanId, "Device Sync", NotificationManager.IMPORTANCE_LOW)
        nm.createNotificationChannel(ch)
        val notif = Notification.Builder(this, chanId)
            .setContentTitle("Device Sync")
            .setContentText("Syncing device status")
            .setSmallIcon(android.R.drawable.stat_sys_upload)
            .build()
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(1, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        } else {
            startForeground(1, notif)
        }
    }

    private fun initWebRtc(data: Intent) {
        PeerConnectionFactory.initialize(
            PeerConnectionFactory.InitializationOptions.builder(applicationContext).createInitializationOptions()
        )
        eglBase = EglBase.create()
        // Software VP8 encoder avoids crashy hardware encoders on some chipsets.
        val encoder = SoftwareVideoEncoderFactory()
        val decoder = DefaultVideoDecoderFactory(eglBase.eglBaseContext)
        factory = PeerConnectionFactory.builder()
            .setVideoEncoderFactory(encoder)
            .setVideoDecoderFactory(decoder)
            .createPeerConnectionFactory()

        val metrics = DisplayMetrics()
        val wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        @Suppress("DEPRECATION")
        wm.defaultDisplay.getRealMetrics(metrics)
        var w = metrics.widthPixels
        var h = metrics.heightPixels
        val maxW = 540
        if (w > maxW) {
            val r = maxW.toFloat() / w
            w = maxW
            h = (h * r).toInt()
        }
        if (w % 2 != 0) w--
        if (h % 2 != 0) h--

        val src = factory.createVideoSource(true)
        videoSource = src
        val helper = SurfaceTextureHelper.create("capture", eglBase.eglBaseContext)
        surfaceHelper = helper
        val cap = ScreenCapturerAndroid(data, object : MediaProjection.Callback() {
            override fun onStop() {}
        })
        capturer = cap
        cap.initialize(helper, applicationContext, src.capturerObserver)
        cap.startCapture(w, h, 20)
        videoTrack = factory.createVideoTrack("screen0", src)
    }

    private fun startSignaling() {
        val s = Signaling("devsync$code", object : Signaling.Listener {
            override fun onOpen() {}
            override fun onOffer(fromId: String, sdp: String) { pcExec.execute { handleOffer(fromId, sdp) } }
            override fun onCandidate(c: IceCandidate) {
                pcExec.execute { if (remoteSet) pc?.addIceCandidate(c) else pending.add(c) }
            }
            override fun onError(msg: String) { SyncStatus.set("Signaling error: $msg") }
        })
        signaling = s
        s.connect()
        SyncStatus.set("Signaling connecting...")
    }

    private fun handleOffer(fromId: String, sdp: String) {
        SyncStatus.set("Offer received. Answering...")
        val cfg = PeerConnection.RTCConfiguration(
            listOf(PeerConnection.IceServer.builder("stun:stun.l.google.com:19302").createIceServer())
        )
        cfg.sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
        pc = factory.createPeerConnection(cfg, object : PeerConnection.Observer {
            override fun onIceCandidate(c: IceCandidate) { signaling?.sendCandidate(fromId, c) }
            override fun onDataChannel(dc: DataChannel) { SyncStatus.set("Control channel ready"); observeControl(dc) }
            override fun onSignalingChange(s: PeerConnection.SignalingState?) {}
            override fun onIceConnectionChange(s: PeerConnection.IceConnectionState?) { SyncStatus.set("ICE: $s") }
            override fun onIceConnectionReceivingChange(b: Boolean) {}
            override fun onIceGatheringChange(s: PeerConnection.IceGatheringState?) {}
            override fun onIceCandidatesRemoved(c: Array<out IceCandidate>?) {}
            override fun onAddStream(s: MediaStream?) {}
            override fun onRemoveStream(s: MediaStream?) {}
            override fun onRenegotiationNeeded() {}
            override fun onAddTrack(r: RtpReceiver?, s: Array<out MediaStream>?) {}
            override fun onConnectionChange(s: PeerConnection.PeerConnectionState?) { SyncStatus.set("Peer: $s") }
        })
        val offer = SessionDescription(SessionDescription.Type.OFFER, sdp)
        pc?.setRemoteDescription(object : SdpObserver {
            override fun onSetSuccess() {
                videoTrack?.let { pc?.addTrack(it, listOf("stream0")) }
                remoteSet = true
                for (c in pending) pc?.addIceCandidate(c)
                pending.clear()
                createAnswer(fromId)
            }
            override fun onCreateSuccess(d: SessionDescription?) {}
            override fun onCreateFailure(e: String?) {}
            override fun onSetFailure(e: String?) { SyncStatus.set("setRemote failed: $e") }
        }, offer)
    }

    private fun createAnswer(toId: String) {
        pc?.createAnswer(object : SdpObserver {
            override fun onCreateSuccess(desc: SessionDescription) {
                pc?.setLocalDescription(object : SdpObserver {
                    override fun onSetSuccess() { signaling?.sendAnswer(toId, desc.description); SyncStatus.set("Answer sent. Connecting...") }
                    override fun onCreateSuccess(d: SessionDescription?) {}
                    override fun onCreateFailure(e: String?) {}
                    override fun onSetFailure(e: String?) { SyncStatus.set("setLocal failed: $e") }
                }, desc)
            }
            override fun onSetSuccess() {}
            override fun onCreateFailure(e: String?) { SyncStatus.set("answer failed: $e") }
            override fun onSetFailure(e: String?) {}
        }, MediaConstraints())
    }

    private fun observeControl(dc: DataChannel) {
        dc.registerObserver(object : DataChannel.Observer {
            override fun onMessage(buffer: DataChannel.Buffer) {
                val bytes = ByteArray(buffer.data.remaining())
                buffer.data.get(bytes)
                try { InputService.instance?.handle(JSONObject(String(bytes))) } catch (_: Exception) {}
            }
            override fun onBufferedAmountChange(amount: Long) {}
            override fun onStateChange() {}
        })
    }

    override fun onDestroy() {
        try { capturer?.stopCapture() } catch (_: Exception) {}
        try { capturer?.dispose() } catch (_: Exception) {}
        try { surfaceHelper?.dispose() } catch (_: Exception) {}
        try { videoSource?.dispose() } catch (_: Exception) {}
        try { pc?.close() } catch (_: Exception) {}
        try { pcExec.shutdownNow() } catch (_: Exception) {}
        signaling?.close()
        super.onDestroy()
    }
}
