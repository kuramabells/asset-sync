package com.devsync.client

import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import org.webrtc.IceCandidate

class Signaling(private val myId: String, private val listener: Listener) {

    interface Listener {
        fun onOpen()
        fun onOffer(fromId: String, sdp: String)
        fun onCandidate(c: IceCandidate)
        fun onError(msg: String)
    }

    private val client = OkHttpClient()
    private var ws: WebSocket? = null
    private var alive = false
    private var connectionId: String = ""

    fun connect() {
        val chars = "abcdefghijklmnopqrstuvwxyz0123456789"
        val token = buildString { repeat(10) { append(chars[kotlin.random.Random.nextInt(chars.length)]) } }
        val url = "wss://0.peerjs.com/peerjs?key=peerjs&id=$myId&token=$token&version=1.5.4"
        val req = Request.Builder().url(url).build()
        ws = client.newWebSocket(req, object : WebSocketListener() {
            override fun onMessage(webSocket: WebSocket, text: String) {
                val m = try { JSONObject(text) } catch (_: Exception) { return }
                when (m.optString("type")) {
                    "OPEN" -> { alive = true; listener.onOpen(); startHeartbeat() }
                    "OFFER" -> {
                        val src = m.optString("src")
                        val p = m.optJSONObject("payload") ?: return
                        connectionId = p.optString("connectionId")
                        val sdpObj = p.optJSONObject("sdp")
                        val sdp = sdpObj?.optString("sdp") ?: p.optString("sdp")
                        listener.onOffer(src, sdp)
                    }
                    "CANDIDATE" -> {
                        val p = m.optJSONObject("payload") ?: return
                        val candObj = p.optJSONObject("candidate")
                        val c = if (candObj != null)
                            IceCandidate(candObj.optString("sdpMid"), candObj.optInt("sdpMLineIndex"), candObj.optString("candidate"))
                        else
                            IceCandidate(p.optString("sdpMid"), p.optInt("sdpMLineIndex"), p.optString("candidate"))
                        listener.onCandidate(c)
                    }
                    "ERROR", "ID-TAKEN" -> listener.onError(m.optString("type"))
                }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                alive = false
                listener.onError(t.message ?: "ws failure")
            }
        })
    }

    private fun startHeartbeat() {
        Thread {
            try {
                while (alive) {
                    Thread.sleep(4000)
                    ws?.send("{\"type\":\"HEARTBEAT\"}")
                }
            } catch (_: Exception) {}
        }.start()
    }

    fun sendAnswer(dst: String, sdp: String) {
        val payload = JSONObject()
            .put("sdp", JSONObject().put("type", "answer").put("sdp", sdp))
            .put("type", "data")
            .put("connectionId", connectionId)
        send("ANSWER", dst, payload)
    }

    fun sendCandidate(dst: String, c: IceCandidate) {
        val cand = JSONObject()
            .put("candidate", c.sdp)
            .put("sdpMid", c.sdpMid)
            .put("sdpMLineIndex", c.sdpMLineIndex)
        val payload = JSONObject()
            .put("candidate", cand)
            .put("type", "data")
            .put("connectionId", connectionId)
        send("CANDIDATE", dst, payload)
    }

    private fun send(type: String, dst: String, payload: JSONObject) {
        val o = JSONObject().put("type", type).put("dst", dst).put("payload", payload)
        ws?.send(o.toString())
    }

    fun close() {
        alive = false
        ws?.close(1000, null)
    }
}
