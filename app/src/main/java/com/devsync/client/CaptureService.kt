package com.devsync.client

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.util.DisplayMetrics
import android.view.WindowManager
import org.json.JSONObject
import org.webrtc.DataChannel
import org.webrtc.IceCandidate
import org.webrtc.MediaConstraints
import org.webrtc.MediaStream
import org.webrtc.PeerConnection
import org.webrtc.PeerConnectionFactory
import org.webrtc.RtpReceiver
import org.webrtc.SdpObserver
import org.webrtc.SessionDescription
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.util.concurrent.Executors

class CaptureService : Service() {

    private lateinit var factory: PeerConnectionFactory
    private var pc: PeerConnection? = null
    private var signaling: Signaling? = null
    private var dataChannel: DataChannel? = null
    private val pending = ArrayList<IceCandidate>()
    private var remoteSet = false
    private var code = ""
    private val pcExec = Executors.newSingleThreadExecutor()

    private var projection: MediaProjection? = null
    private var imageReader: ImageReader? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var capThread: HandlerThread? = null
    private var capHandler: Handler? = null
    private var capW = 480
    private var capH = 1040
    private var capDpi = 300
    private var lastSend = 0L
    private var resultCode = 0
    private var resultData: Intent? = null
    @Volatile private var sending = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent == null) return START_NOT_STICKY
        code = intent.getStringExtra("code") ?: ""
        resultCode = intent.getIntExtra("resultCode", Activity.RESULT_CANCELED)
        resultData = intent.getParcelableExtra("data")
        startForegroundNotif()
        if (resultCode == Activity.RESULT_OK && resultData != null) {
            try {
                initFactory()
                prepareCapture()
            } catch (e: Exception) {
                SyncStatus.set("Init failed: ${e.message}")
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

    private fun initFactory() {
        PeerConnectionFactory.initialize(
            PeerConnectionFactory.InitializationOptions.builder(applicationContext).createInitializationOptions()
        )
        factory = PeerConnectionFactory.builder().createPeerConnectionFactory()
    }

    private fun prepareCapture() {
        val metrics = DisplayMetrics()
        val wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        @Suppress("DEPRECATION")
        wm.defaultDisplay.getRealMetrics(metrics)
        val sw = metrics.widthPixels
        val sh = metrics.heightPixels
        val maxW = 480
        val scale = if (sw > maxW) maxW.toFloat() / sw else 1f
        capW = (sw * scale).toInt().let { if (it % 2 != 0) it - 1 else it }
        capH = (sh * scale).toInt().let { if (it % 2 != 0) it - 1 else it }
        capDpi = (metrics.densityDpi * scale).toInt().coerceAtLeast(96)

        val t = HandlerThread("cap").apply { start() }
        capThread = t
        val hh = Handler(t.looper)
        capHandler = hh

        val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        val proj = mpm.getMediaProjection(resultCode, resultData!!)
        projection = proj
        proj.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() {}
        }, hh)

        val reader = ImageReader.newInstance(capW, capH, PixelFormat.RGBA_8888, 2)
        imageReader = reader
        reader.setOnImageAvailableListener({ r -> onFrame(r) }, hh)
        virtualDisplay = proj.createVirtualDisplay(
            "devsync", capW, capH, capDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            reader.surface, null, hh
        )
        SyncStatus.set("Capture ready")
    }

    private fun onFrame(reader: ImageReader) {
        val image = try { reader.acquireLatestImage() } catch (_: Exception) { null } ?: return
        try {
            val dc = dataChannel
            val now = System.currentTimeMillis()
            if (dc == null || dc.state() != DataChannel.State.OPEN || sending ||
                now - lastSend < 110 || dc.bufferedAmount() > 500000L) {
                return
            }
            val plane = image.planes[0]
            val buffer = plane.buffer
            val pixelStride = plane.pixelStride
            val rowStride = plane.rowStride
            val rowPadding = rowStride - pixelStride * capW
            val bmpW = capW + rowPadding / pixelStride
            val bmp = Bitmap.createBitmap(bmpW, capH, Bitmap.Config.ARGB_8888)
            bmp.copyPixelsFromBuffer(buffer)
            val cropped = if (rowPadding == 0) bmp else Bitmap.createBitmap(bmp, 0, 0, capW, capH)
            val baos = ByteArrayOutputStream()
            cropped.compress(Bitmap.CompressFormat.JPEG, 45, baos)
            if (cropped !== bmp) cropped.recycle()
            bmp.recycle()
            val bytes = baos.toByteArray()
            sending = true
            dc.send(DataChannel.Buffer(ByteBuffer.wrap(bytes), true))
            sending = false
            lastSend = now
        } catch (_: Exception) {
            sending = false
        } finally {
            try { image.close() } catch (_: Exception) {}
        }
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
            override fun onDataChannel(dc: DataChannel) {
                dataChannel = dc
                observeControl(dc)
                SyncStatus.set("Control channel ready")
            }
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
                if (buffer.binary) return
                val bytes = ByteArray(buffer.data.remaining())
                buffer.data.get(bytes)
                try { InputService.instance?.handle(JSONObject(String(bytes))) } catch (_: Exception) {}
            }
            override fun onBufferedAmountChange(amount: Long) {}
            override fun onStateChange() {
                if (dc.state() == DataChannel.State.OPEN) SyncStatus.set("Streaming screen")
            }
        })
    }

    override fun onDestroy() {
        try { virtualDisplay?.release() } catch (_: Exception) {}
        try { imageReader?.close() } catch (_: Exception) {}
        try { projection?.stop() } catch (_: Exception) {}
        try { capThread?.quitSafely() } catch (_: Exception) {}
        try { pc?.close() } catch (_: Exception) {}
        try { pcExec.shutdownNow() } catch (_: Exception) {}
        signaling?.close()
        super.onDestroy()
    }
}
