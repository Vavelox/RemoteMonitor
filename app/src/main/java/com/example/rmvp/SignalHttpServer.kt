package com.example.rmvp

import fi.iki.elonen.NanoWSD
import org.json.JSONObject
import java.io.IOException

class SignalHttpServer(
    port: Int,
    private val onClientConnected: () -> Unit,
    private val onSignal: (JSONObject) -> Unit,
) : NanoWSD(port) {

    @Volatile
    private var ws: WebSocket? = null

    override fun serveHttp(session: IHTTPSession): Response {
        if (session.uri == "/health") {
            return newFixedLengthResponse(Response.Status.OK, "application/json", """{"ok":true}""")
        }
        return newFixedLengthResponse(Response.Status.OK, "text/html; charset=utf-8", INDEX_HTML)
    }

    override fun openWebSocket(handshake: IHTTPSession): WebSocket {
        return object : WebSocket(handshake) {
            override fun onOpen() {
                try {
                    ws?.close(WebSocketFrame.CloseCode.NormalClosing, "replaced", false)
                } catch (_: Exception) {}
                ws = this
                onClientConnected()
            }

            override fun onClose(
                code: WebSocketFrame.CloseCode,
                reason: String?,
                initiatedByRemote: Boolean
            ) {
                if (ws === this) ws = null
            }

            override fun onMessage(message: WebSocketFrame) {
                if (message.type == NanoWSD.WebSocketFrame.Type.Text) {
                    try {
                        onSignal(JSONObject(message.textPayload))
                    } catch (e: Exception) {
                        e.printStackTrace()
                    }
                }
            }

            override fun onPong(payload: WebSocketFrame) {}

            override fun onException(e: IOException) {
                e.printStackTrace()
            }
        }
    }

    fun send(msg: JSONObject) {
        try {
            ws?.send(msg.toString())
        } catch (_: Exception) {}
    }

    companion object {
        private const val INDEX_HTML = """<!doctype html>
<html lang="ru">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1">
<title>RemoteMonitorMVP — LAN Viewer</title>
<style>
  body { margin:0; background:#0f172a; color:#f8fafc; font-family:system-ui,-apple-system,sans-serif; padding:20px; }
  .bar { display:flex; align-items:center; justify-content:space-between; max-width:1200px; margin:0 auto 14px; gap:12px; flex-wrap:wrap; }
  .title { font-size:18px; font-weight:600; }
  .controls { display:flex; align-items:center; gap:10px; }
  button { background:#2563eb; color:#fff; border:0; border-radius:8px; padding:8px 14px; font-size:14px; cursor:pointer; }
  button.sec { background:#1e293b; border:1px solid #334155; }
  #st { font-size:13px; color:#94a3b8; font-family:monospace; }
  video { display:block; width:100%; max-width:1200px; max-height:82vh; margin:0 auto; background:#020617; border-radius:10px; border:1px solid #1e293b; }
</style>
</head>
<body>
<div class="bar">
  <div>
    <div class="title">RemoteMonitorMVP (LAN)</div>
    <div id="st">connecting…</div>
  </div>
  <div class="controls">
    <button id="unmute" type="button">Включить звук</button>
    <button id="reconnect" class="sec" type="button">Переподключить</button>
  </div>
</div>
<video id="v" autoplay playsinline muted controls></video>
<script>
const v = document.getElementById('v');
const st = document.getElementById('st');
const unmuteBtn = document.getElementById('unmute');
let ws = null;
let pc = null;

unmuteBtn.onclick = () => {
  v.muted = !v.muted;
  if (!v.muted) v.play().catch(() => {});
  unmuteBtn.textContent = v.muted ? 'Включить звук' : 'Выключить звук';
};

async function connect() {
  if (ws) try { ws.close(); } catch {}
  if (pc) try { pc.close(); } catch {}
  st.textContent = 'connecting…';

  pc = new RTCPeerConnection({ iceServers: [{ urls: 'stun:stun.l.google.com:19302' }] });
  const inbound = new MediaStream();
  v.srcObject = inbound;

  pc.ontrack = e => {
    e.streams[0]?.getTracks().forEach(t => inbound.addTrack(t));
    if (inbound.getTracks().length === 0) inbound.addTrack(e.track);
    v.play().catch(() => {});
  };
  pc.oniceconnectionstatechange = () => {
    st.textContent = 'ice: ' + pc.iceConnectionState;
  };
  pc.onicecandidate = e => {
    if (e.candidate && ws && ws.readyState === WebSocket.OPEN) {
      ws.send(JSON.stringify({ type: 'ice', candidate: e.candidate }));
    }
  };

  ws = new WebSocket((location.protocol === 'https:' ? 'wss://' : 'ws://') + location.host + '/ws');
  ws.onopen = async () => {
    st.textContent = 'negotiating…';
    const offer = await pc.createOffer({ offerToReceiveVideo: true, offerToReceiveAudio: true });
    await pc.setLocalDescription(offer);
    ws.send(JSON.stringify({ type: 'offer', sdp: offer.sdp }));
  };
  ws.onmessage = async ev => {
    const m = JSON.parse(ev.data);
    if (m.type === 'answer') {
      await pc.setRemoteDescription({ type: 'answer', sdp: m.sdp });
      st.textContent = 'live';
    } else if (m.type === 'ice' && m.candidate) {
      try { await pc.addIceCandidate(m.candidate); } catch {}
    }
  };
  ws.onclose = () => { st.textContent = 'disconnected'; };
}

document.getElementById('reconnect').onclick = connect;
connect();
</script>
</body>
</html>"""
    }
}
