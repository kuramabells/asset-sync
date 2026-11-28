(() => {
  const $ = s => document.querySelector(s);
  const codeIn = $('#code'), connectBtn = $('#connect'), status = $('#status');
  const canvas = $('#screen');
  const ctx = canvas.getContext('2d');
  const HOST = 'wss://0.peerjs.com/peerjs', KEY = 'peerjs';
  let ws, pc, dc, myId, peerId, hbTimer, connId;
  let rendering = false, haveFrame = false, frames = 0;

  const setStatus = t => { status.textContent = t; };
  const rid = n => Array.from(crypto.getRandomValues(new Uint8Array(n)), b => (b % 36).toString(36)).join('');

  const log = [];
  function dbg(s) {
    log.push(new Date().toLocaleTimeString().slice(0, 8) + '  ' + s);
    let el = document.getElementById('dbg');
    if (!el) {
      el = document.createElement('pre');
      el.id = 'dbg';
      el.style.cssText = 'font-size:11px;color:#888;white-space:pre-wrap;word-break:break-all;margin-top:14px;border-top:1px solid #ccc;padding-top:8px';
      document.querySelector('main').appendChild(el);
    }
    el.textContent = log.slice(-16).join('\n');
    try { console.log('[devsync] ' + s); } catch {}
  }

  connectBtn.onclick = () => {
    const code = (codeIn.value || '').trim().toLowerCase().replace(/[^a-z0-9]/g, '');
    if (!code) { setStatus('Enter the code shown on the device.'); return; }
    peerId = 'devsync' + code;
    connId = 'dc_' + rid(12);
    openSignaling();
  };

  function openSignaling() {
    setStatus('Connecting...');
    myId = 'ds' + rid(8);
    const tok = rid(10);
    dbg('my id = ' + myId);
    dbg('target = ' + peerId);
    ws = new WebSocket(`${HOST}?key=${KEY}&id=${myId}&token=${tok}&version=1.5.4`);
    ws.onopen = () => dbg('ws open');
    ws.onmessage = ev => {
      let m; try { m = JSON.parse(ev.data); } catch { return; }
      dbg('rx ' + (m.type || '?'));
      if (m.type === 'OPEN') { heartbeat(); startCall(); }
      else if (m.type === 'ANSWER') {
        setStatus('Device answered. Negotiating...');
        const p = m.payload || {};
        const desc = (p.sdp && p.sdp.sdp) ? p.sdp : { type: 'answer', sdp: p.sdp };
        pc && pc.setRemoteDescription(desc).catch(e => dbg('setRemote err ' + e));
      }
      else if (m.type === 'CANDIDATE') {
        const p = m.payload || {};
        const c = p.candidate;
        if (pc && c) {
          const cand = (typeof c === 'object') ? c : { candidate: c, sdpMid: p.sdpMid, sdpMLineIndex: p.sdpMLineIndex };
          pc.addIceCandidate(cand).catch(e => dbg('addIce err ' + e));
        }
      }
      else if (m.type === 'EXPIRE' || m.type === 'ERROR' || m.type === 'ID-TAKEN') {
        dbg('server: ' + ev.data);
        setStatus('Device not reachable (' + m.type + ').');
        connectBtn.disabled = false;
      }
    };
    ws.onerror = () => { dbg('ws error'); setStatus('Signaling error.'); connectBtn.disabled = false; };
    ws.onclose = e => { dbg('ws close ' + e.code); if (hbTimer) clearInterval(hbTimer); };
  }

  function heartbeat() {
    hbTimer = setInterval(() => { if (ws && ws.readyState === 1) ws.send('{"type":"HEARTBEAT"}'); }, 4000);
  }
  function sendMsg(type, payload) {
    if (ws && ws.readyState === 1) { ws.send(JSON.stringify({ type, dst: peerId, payload })); dbg('tx ' + type); }
  }
  function gather() {
    return new Promise(res => {
      if (pc.iceGatheringState === 'complete') return res();
      const check = () => { if (pc.iceGatheringState === 'complete') { pc.removeEventListener('icegatheringstatechange', check); res(); } };
      pc.addEventListener('icegatheringstatechange', check);
      setTimeout(res, 3000);
    });
  }

  async function startCall() {
    setStatus('Signaling open. Contacting device...');
    pc = new RTCPeerConnection({ iceServers: [{ urls: 'stun:stun.l.google.com:19302' }] });
    dc = pc.createDataChannel('control', { ordered: true });
    dc.binaryType = 'arraybuffer';
    dc.onopen = () => { dbg('datachannel open'); setStatus('Connected. Waiting for frames...'); };
    dc.onmessage = onFrame;
    pc.onicecandidate = e => { if (!e.candidate) dbg('ice gathering done'); };
    pc.oniceconnectionstatechange = () => dbg('ice ' + pc.iceConnectionState);
    pc.onconnectionstatechange = () => {
      dbg('peer ' + pc.connectionState);
      if (pc.connectionState === 'failed') setStatus('Connection failed (likely NAT). Try again.');
    };
    const offer = await pc.createOffer();
    await pc.setLocalDescription(offer);
    await gather();
    sendMsg('OFFER', {
      sdp: { type: 'offer', sdp: pc.localDescription.sdp },
      type: 'data', connectionId: connId, label: connId, reliable: true, serialization: 'none', metadata: {}
    });
    setStatus('Waiting for device to answer...');
  }

  async function onFrame(ev) {
    if (typeof ev.data === 'string') return;
    if (rendering) return;
    rendering = true;
    try {
      const blob = new Blob([ev.data], { type: 'image/jpeg' });
      const bmp = await createImageBitmap(blob);
      if (canvas.width !== bmp.width || canvas.height !== bmp.height) { canvas.width = bmp.width; canvas.height = bmp.height; }
      ctx.drawImage(bmp, 0, 0);
      bmp.close();
      haveFrame = true;
      if (++frames % 15 === 0) dbg('frames ' + frames);
      setStatus('Connected (live).');
    } catch (e) { dbg('frame err ' + e); }
    rendering = false;
  }

  // ---- control input (over the same data channel) ----
  const send = o => { if (dc && dc.readyState === 'open') dc.send(JSON.stringify(o)); };
  function norm(e) {
    const r = canvas.getBoundingClientRect();
    const x = (e.clientX - r.left) / r.width;
    const y = (e.clientY - r.top) / r.height;
    return { x: Math.max(0, Math.min(1, x)), y: Math.max(0, Math.min(1, y)) };
  }
  let down = null;
  canvas.addEventListener('pointerdown', e => {
    if (!haveFrame) return;
    down = { ...norm(e), t: Date.now() };
    try { canvas.setPointerCapture(e.pointerId); } catch {}
  });
  canvas.addEventListener('pointerup', e => {
    if (!down) return;
    const p = norm(e);
    const dt = Date.now() - down.t;
    const moved = Math.hypot(p.x - down.x, p.y - down.y) > 0.02;
    if (moved) send({ t: 'swipe', x1: down.x, y1: down.y, x2: p.x, y2: p.y, ms: Math.min(dt, 1200) });
    else send({ t: 'tap', x: p.x, y: p.y });
    down = null;
  });

  window.addEventListener('keydown', e => {
    if (!dc || dc.readyState !== 'open') return;
    if (e.key === 'Backspace') { send({ t: 'key', code: 'DEL' }); e.preventDefault(); }
    else if (e.key === 'Enter') { send({ t: 'key', code: 'ENTER' }); e.preventDefault(); }
    else if (e.key.length === 1) { send({ t: 'text', s: e.key }); }
  });

  document.querySelectorAll('[data-btn]').forEach(b => {
    b.onclick = () => send({ t: 'btn', name: b.getAttribute('data-btn') });
  });
})();
