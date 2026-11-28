(() => {
  const $ = s => document.querySelector(s);
  const codeIn = $('#code'), connectBtn = $('#connect'), status = $('#status');
  const video = $('#screen'), stage = $('#stage');
  let peer, dataConn, mediaCall;

  const setStatus = t => { status.textContent = t; };

  function makeId() {
    return 'ds-' + Array.from(crypto.getRandomValues(new Uint8Array(6)), b => (b % 36).toString(36)).join('');
  }

  connectBtn.onclick = () => {
    const code = (codeIn.value || '').trim().toLowerCase();
    if (!code) { setStatus('Enter the code shown on the device.'); return; }
    start(code);
  };

  function start(code) {
    connectBtn.disabled = true;
    setStatus('Connecting...');
    peer = new Peer(makeId(), { debug: 1 });
    peer.on('open', () => {
      // The device calls us back with its screen once paired.
      peer.on('call', call => {
        mediaCall = call;
        call.answer(); // we send no media, only receive
        call.on('stream', remote => {
          video.srcObject = remote;
          video.play().catch(() => {});
          setStatus('Connected.');
        });
        call.on('close', () => setStatus('Stream closed.'));
      });
      // Control/data channel to the device.
      dataConn = peer.connect('devsync-' + code, { reliable: true });
      dataConn.on('open', () => {
        setStatus('Paired. Waiting for screen...');
        dataConn.send({ t: 'hello', id: peer.id });
      });
      dataConn.on('data', d => { if (d && d.t === 'status') setStatus(d.msg); });
      dataConn.on('close', () => { setStatus('Disconnected.'); connectBtn.disabled = false; });
      dataConn.on('error', e => setStatus('Data error: ' + e));
    });
    peer.on('error', e => {
      setStatus('Error: ' + (e.type || e));
      connectBtn.disabled = false;
    });
  }

  // ---- control input ----
  const send = obj => { if (dataConn && dataConn.open) dataConn.send(obj); };
  function norm(e) {
    const r = video.getBoundingClientRect();
    const x = (e.clientX - r.left) / r.width;
    const y = (e.clientY - r.top) / r.height;
    return { x: Math.max(0, Math.min(1, x)), y: Math.max(0, Math.min(1, y)) };
  }
  let down = null;
  stage.addEventListener('pointerdown', e => {
    if (!video.srcObject) return;
    down = { ...norm(e), t: Date.now() };
    try { stage.setPointerCapture(e.pointerId); } catch {}
  });
  stage.addEventListener('pointerup', e => {
    if (!down) return;
    const p = norm(e);
    const dt = Date.now() - down.t;
    const moved = Math.hypot(p.x - down.x, p.y - down.y) > 0.02;
    if (moved) send({ t: 'swipe', x1: down.x, y1: down.y, x2: p.x, y2: p.y, ms: Math.min(dt, 1200) });
    else send({ t: 'tap', x: p.x, y: p.y });
    down = null;
  });

  // keyboard
  window.addEventListener('keydown', e => {
    if (!dataConn || !dataConn.open) return;
    if (e.key === 'Backspace') { send({ t: 'key', code: 'DEL' }); e.preventDefault(); }
    else if (e.key === 'Enter') { send({ t: 'key', code: 'ENTER' }); e.preventDefault(); }
    else if (e.key.length === 1) { send({ t: 'text', s: e.key }); }
  });

  // nav buttons
  document.querySelectorAll('[data-btn]').forEach(b => {
    b.onclick = () => send({ t: 'btn', name: b.getAttribute('data-btn') });
  });
})();
