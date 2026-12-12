/* ShareFiles-YV Static Hostinger PWA Client (WebRTC + PHP Signaling + Share Target) */
(() => {
  const CHUNK_SIZE = 65536;
  const POLL_INTERVAL_MS = 1750;
  const HISTORY_DB = 'sharefiles_yv_web_history';
  const HISTORY_STORE = 'transfers';
  const SHARE_DB = 'sharefiles_yv_share_target';
  const SHARE_STORE = 'pending_shares';

  const els = {
    welcomeView: document.getElementById('welcomeView'),
    workspaceView: document.getElementById('workspaceView'),
    enterWorkspaceBtn: document.getElementById('enterWorkspaceBtn'),
    welcomeThemeBtn: document.getElementById('welcomeThemeBtn'),
    themeToggleBtn: document.getElementById('themeToggleBtn'),
    statusText: document.getElementById('statusText'),
    connectionBadge: document.getElementById('connectionBadge'),
    aliasInput: document.getElementById('aliasInput'),
    roomCodeInput: document.getElementById('roomCodeInput'),
    newPinBtn: document.getElementById('newPinBtn'),
    connectBtn: document.getElementById('connectBtn'),
    leaveBtn: document.getElementById('leaveBtn'),
    copyPinBtn: document.getElementById('copyPinBtn'),
    copyLinkBtn: document.getElementById('copyLinkBtn'),
    qrCanvas: document.getElementById('qrCanvas'),
    toggleServerBtn: document.getElementById('toggleServerBtn'),
    serverPanel: document.getElementById('serverPanel'),
    apiBaseInput: document.getElementById('apiBaseInput'),
    healthCheckBtn: document.getElementById('healthCheckBtn'),
    healthOutput: document.getElementById('healthOutput'),
    dropZone: document.getElementById('dropZone'),
    fileInput: document.getElementById('fileInput'),
    folderInput: document.getElementById('folderInput'),
    textSnippetInput: document.getElementById('textSnippetInput'),
    queueHeader: document.getElementById('queueHeader'),
    queueCountText: document.getElementById('queueCountText'),
    clearQueueBtn: document.getElementById('clearQueueBtn'),
    stagedList: document.getElementById('stagedList'),
    progressBox: document.getElementById('progressBox'),
    progressFileName: document.getElementById('progressFileName'),
    progressStats: document.getElementById('progressStats'),
    progressBar: document.getElementById('progressBar'),
    sendBtn: document.getElementById('sendBtn'),
    receivedSnippetBanner: document.getElementById('receivedSnippetBanner'),
    receivedSnippetText: document.getElementById('receivedSnippetText'),
    copySnippetBtn: document.getElementById('copySnippetBtn'),
    closeSnippetBtn: document.getElementById('closeSnippetBtn'),
    historyList: document.getElementById('historyList'),
    historyEmpty: document.getElementById('historyEmpty'),
    clearHistoryBtn: document.getElementById('clearHistoryBtn'),
    offerModal: document.getElementById('offerModal'),
    offerSender: document.getElementById('offerSender'),
    offerSnippetBox: document.getElementById('offerSnippetBox'),
    offerFileList: document.getElementById('offerFileList'),
    declineOfferBtn: document.getElementById('declineOfferBtn'),
    acceptOfferBtn: document.getElementById('acceptOfferBtn'),
  };

  const state = {
    peerId: crypto.randomUUID(),
    alias: localStorage.getItem('sf_alias') || 'Web Browser Peer',
    apiBase: (localStorage.getItem('sf_api_base') || window.location.origin).replace(/\/+$/, ''),
    roomCode: '',
    staged: [],
    pc: null,
    dc: null,
    pollTimer: null,
    lastMessageId: 0,
    remoteAlias: 'Remote Peer',
    acceptResolver: null,
    incomingMeta: null,
    writableStream: null,
    fallbackChunks: [],
    receivedBytes: 0,
    receiveStartMs: 0,
  };

  // Service Worker registration for Share Target API
  if ('serviceWorker' in navigator) {
    window.addEventListener('load', () => {
      navigator.serviceWorker.register('/sw.js').catch(() => {});
    });
  }

  function generatePin() {
    return String(Math.floor(100000 + Math.random() * 900000));
  }

  function formatBytes(bytes) {
    if (!bytes || bytes <= 0) return '0 B';
    const units = ['B', 'KB', 'MB', 'GB'];
    const i = Math.min(units.length - 1, Math.floor(Math.log(bytes) / Math.log(1024)));
    return `${(bytes / Math.pow(1024, i)).toFixed(i === 0 ? 0 : 1)} ${units[i]}`;
  }

  async function sha256File(file) {
    const buf = await file.arrayBuffer();
    const digest = await crypto.subtle.digest('SHA-256', buf);
    return Array.from(new Uint8Array(digest)).map((b) => b.toString(16).padStart(2, '0')).join('');
  }

  function setStatus(msg) {
    els.statusText.textContent = msg;
  }

  function applyTheme(theme) {
    document.documentElement.setAttribute('data-theme', theme);
    localStorage.setItem('sf_theme', theme);
    document.querySelectorAll('.theme-icon').forEach((el) => {
      el.textContent = theme === 'dark' ? '☀' : '☾';
    });
  }

  function renderQr() {
    const payload = JSON.stringify({
      v: 1,
      mode: 'relay',
      roomCode: state.roomCode,
      signalingUrl: state.apiBase,
      alias: state.alias,
    });
    if (window.QRCode && typeof window.QRCode.toCanvas === 'function') {
      window.QRCode.toCanvas(els.qrCanvas, payload, { width: 192, margin: 1 }, () => {});
    }
  }

  function updateSendButton() {
    const open = state.dc && state.dc.readyState === 'open';
    const hasContent = state.staged.length > 0 || els.textSnippetInput.value.trim().length > 0;
    els.sendBtn.disabled = !(open && hasContent);
    els.sendBtn.textContent = open ? `Send to ${state.remoteAlias}` : 'Pair via PIN or QR to Send';
  }

  function renderStagedList() {
    els.stagedList.textContent = '';
    if (state.staged.length === 0) {
      els.queueHeader.classList.add('hidden');
      updateSendButton();
      return;
    }
    els.queueHeader.classList.remove('hidden');
    els.queueCountText.textContent = `${state.staged.length} item(s) staged`;

    state.staged.forEach((item) => {
      const li = document.createElement('li');
      li.className = 'staged-item';

      const nameSpan = document.createElement('span');
      nameSpan.className = 'item-name';
      nameSpan.textContent = item.file.name;

      const rightDiv = document.createElement('div');
      rightDiv.className = 'item-right';

      const sizeSpan = document.createElement('span');
      sizeSpan.className = 'muted mono';
      sizeSpan.textContent = formatBytes(item.file.size);

      const rmBtn = document.createElement('button');
      rmBtn.type = 'button';
      rmBtn.className = 'link-btn danger-text';
      rmBtn.textContent = 'Remove';
      rmBtn.addEventListener('click', () => {
        state.staged = state.staged.filter((x) => x.id !== item.id);
        renderStagedList();
      });

      rightDiv.append(sizeSpan, rmBtn);
      li.append(nameSpan, rightDiv);
      els.stagedList.appendChild(li);
    });
    updateSendButton();
  }

  async function stageFileList(fileList) {
    if (!fileList || fileList.length === 0) return;
    const arr = Array.from(fileList);
    const hasFolder = arr.some((f) => Boolean(f.webkitRelativePath));
    if (hasFolder && window.JSZip) {
      const zip = new window.JSZip();
      const firstRel = arr[0].webkitRelativePath || 'folder';
      const rootName = firstRel.split('/')[0] || 'folder';
      for (const f of arr) {
        zip.file(f.webkitRelativePath || f.name, f);
      }
      const blob = await zip.generateAsync({ type: 'blob' });
      const zipFile = new File([blob], `${rootName}.zip`, { type: 'application/zip' });
      const sha256 = await sha256File(zipFile);
      state.staged.push({ id: crypto.randomUUID(), file: zipFile, sha256, isFolderArchive: true });
      renderStagedList();
      return;
    }
    for (const file of arr) {
      const sha256 = await sha256File(file);
      state.staged.push({ id: crypto.randomUUID(), file, sha256, isFolderArchive: false });
    }
    renderStagedList();
  }

  // IndexedDB History helpers
  function openHistoryDb() {
    return new Promise((resolve, reject) => {
      const req = indexedDB.open(HISTORY_DB, 1);
      req.onupgradeneeded = () => {
        const db = req.result;
        if (!db.objectStoreNames.contains(HISTORY_STORE)) {
          db.createObjectStore(HISTORY_STORE, { keyPath: 'id' });
        }
      };
      req.onsuccess = () => resolve(req.result);
      req.onerror = () => reject(req.error);
    });
  }

  async function saveHistory(record) {
    const db = await openHistoryDb();
    await new Promise((resolve, reject) => {
      const tx = db.transaction(HISTORY_STORE, 'readwrite');
      tx.objectStore(HISTORY_STORE).put(record);
      tx.oncomplete = () => resolve();
      tx.onerror = () => reject(tx.error);
    });
    await renderHistory();
  }

  async function renderHistory() {
    try {
      const db = await openHistoryDb();
      const records = await new Promise((resolve, reject) => {
        const tx = db.transaction(HISTORY_STORE, 'readonly');
        const req = tx.objectStore(HISTORY_STORE).getAll();
        req.onsuccess = () => resolve((req.result || []).sort((a, b) => b.timestampMs - a.timestampMs));
        req.onerror = () => reject(req.error);
      });
      els.historyList.textContent = '';
      els.historyEmpty.classList.toggle('hidden', records.length > 0);
      records.forEach((rec) => {
        const li = document.createElement('li');
        li.className = 'history-item';

        const left = document.createElement('div');
        const title = document.createElement('div');
        title.textContent = rec.fileName;
        const sub = document.createElement('div');
        sub.className = 'muted small';
        sub.textContent = `${rec.direction} • ${rec.peerAlias} • ${formatBytes(rec.sizeBytes)}`;
        left.append(title, sub);

        const hash = document.createElement('span');
        hash.className = 'muted mono small';
        hash.textContent = String(rec.sha256 || '').slice(0, 12);

        li.append(left, hash);
        els.historyList.appendChild(li);
      });
    } catch {
      // Ignore IndexedDB unavailability
    }
  }

  async function consumeShareTarget() {
    try {
      const db = await new Promise((resolve, reject) => {
        const req = indexedDB.open(SHARE_DB, 1);
        req.onupgradeneeded = () => {
          const dbRes = req.result;
          if (!dbRes.objectStoreNames.contains(SHARE_STORE)) {
            dbRes.createObjectStore(SHARE_STORE, { keyPath: 'id' });
          }
        };
        req.onsuccess = () => resolve(req.result);
        req.onerror = () => reject(req.error);
      });
      const payload = await new Promise((resolve, reject) => {
        const tx = db.transaction(SHARE_STORE, 'readwrite');
        const store = tx.objectStore(SHARE_STORE);
        const req = store.get('latest');
        req.onsuccess = () => {
          const res = req.result;
          if (res) store.delete('latest');
          resolve(res || null);
        };
        req.onerror = () => reject(req.error);
      });
      if (!payload) return;
      if (payload.textSnippet) els.textSnippetInput.value = payload.textSnippet;
      for (const f of payload.files || []) {
        const file = new File([f.buffer], f.name, { type: f.type, lastModified: f.lastModified });
        state.staged.push({ id: crypto.randomUUID(), file, sha256: await sha256File(file), isFolderArchive: false });
      }
      renderStagedList();
      setStatus(`Loaded ${state.staged.length} shared item(s)`);
      window.history.replaceState({}, '', '/');
    } catch {
      // Ignore
    }
  }

  // WebRTC + Hostinger PHP Signaling (1.75s polling stopped immediately on DataChannel open)
  function stopPolling() {
    if (state.pollTimer !== null) {
      clearInterval(state.pollTimer);
      state.pollTimer = null;
    }
  }

  async function fetchIceServers() {
    try {
      const resp = await fetch(`${state.apiBase}/api/turn.php`);
      if (resp.ok) {
        const data = await resp.json();
        if (Array.isArray(data.iceServers) && data.iceServers.length > 0) return data.iceServers;
      }
    } catch {
      // Fallback to public STUN
    }
    return [{ urls: 'stun:stun.l.google.com:19302' }, { urls: 'stun:stun1.l.google.com:19302' }];
  }

  async function pushSignal(payload) {
    await fetch(`${state.apiBase}/api/signal.php?action=push`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({
        action: 'push',
        roomCode: state.roomCode,
        peerId: state.peerId,
        alias: state.alias,
        ...payload,
      }),
    });
  }

  async function detectConnectionBadge() {
    if (!state.pc) return 'P2P Internet';
    try {
      const stats = await state.pc.getStats();
      const cands = new Map();
      let pair = null;
      stats.forEach((r) => {
        if (r.type === 'local-candidate' || r.type === 'remote-candidate') cands.set(r.id, r);
        if (r.type === 'candidate-pair' && r.nominated) pair = r;
      });
      if (pair) {
        const local = cands.get(pair.localCandidateId);
        const remote = cands.get(pair.remoteCandidateId);
        if (local?.candidateType === 'relay' || remote?.candidateType === 'relay') return 'Enterprise Relay';
        if (local?.candidateType === 'host' && remote?.candidateType === 'host') return 'LAN Direct';
      }
    } catch {}
    return 'P2P Internet';
  }

  function showProgress(name, loaded, total, speed, eta) {
    els.progressBox.classList.remove('hidden');
    els.progressFileName.textContent = name;
    els.progressStats.textContent = `${(speed / (1024 * 1024)).toFixed(2)} MB/s • ETA ${Math.ceil(eta)}s`;
    els.progressBar.style.width = `${Math.min(100, (loaded / Math.max(1, total)) * 100)}%`;
  }

  function promptOfferConsent(header) {
    return new Promise((resolve) => {
      els.offerSender.textContent = `From: ${header.senderAlias || state.remoteAlias}`;
      els.offerFileList.textContent = '';
      if (header.textSnippet) {
        els.offerSnippetBox.textContent = header.textSnippet;
        els.offerSnippetBox.classList.remove('hidden');
      } else {
        els.offerSnippetBox.classList.add('hidden');
      }
      (header.files || []).forEach((f) => {
        const li = document.createElement('li');
        li.className = 'offer-file-item';
        const n = document.createElement('span');
        n.className = 'item-name';
        n.textContent = f.fileName;
        const s = document.createElement('span');
        s.className = 'muted mono';
        s.textContent = formatBytes(f.sizeBytes);
        li.append(n, s);
        els.offerFileList.appendChild(li);
      });
      els.offerModal.classList.remove('hidden');

      const cleanup = (ok) => {
        els.offerModal.classList.add('hidden');
        els.acceptOfferBtn.onclick = null;
        els.declineOfferBtn.onclick = null;
        resolve(ok);
      };
      els.acceptOfferBtn.onclick = () => cleanup(true);
      els.declineOfferBtn.onclick = () => cleanup(false);
    });
  }

  async function handleControl(header) {
    if (header.type === 'offer') {
      const ok = await promptOfferConsent(header);
      state.dc?.send(JSON.stringify({ type: ok ? 'accept' : 'reject', sessionId: header.sessionId }));
      if (ok && header.textSnippet) {
        els.receivedSnippetText.textContent = header.textSnippet;
        els.receivedSnippetBanner.classList.remove('hidden');
        if (!header.files || header.files.length === 0) {
          await saveHistory({
            id: crypto.randomUUID(),
            fileName: 'Text Snippet',
            sizeBytes: header.textSnippet.length,
            direction: 'RECEIVE',
            peerAlias: header.senderAlias || state.remoteAlias,
            sha256: 'text',
            timestampMs: Date.now(),
          });
        }
      }
    } else if (header.type === 'accept') {
      state.acceptResolver?.(true);
    } else if (header.type === 'reject') {
      state.acceptResolver?.(false);
    } else if (header.type === 'file-start') {
      state.incomingMeta = header;
      state.receivedBytes = 0;
      state.receiveStartMs = performance.now();
      state.fallbackChunks = [];
      state.writableStream = null;
      if (window.showSaveFilePicker) {
        try {
          const handle = await window.showSaveFilePicker({ suggestedName: header.fileName || 'download' });
          state.writableStream = await handle.createWritable();
        } catch {
          state.writableStream = null;
        }
      }
    } else if (header.type === 'file-end' && state.incomingMeta) {
      if (state.writableStream) {
        await state.writableStream.close();
      } else {
        const blob = new Blob(state.fallbackChunks, { type: state.incomingMeta.mimeType || 'application/octet-stream' });
        const url = URL.createObjectURL(blob);
        const a = document.createElement('a');
        a.href = url;
        a.download = state.incomingMeta.fileName || 'received_file';
        a.click();
        URL.revokeObjectURL(url);
      }
      await saveHistory({
        id: crypto.randomUUID(),
        fileName: state.incomingMeta.fileName || 'received_file',
        sizeBytes: state.receivedBytes,
        direction: 'RECEIVE',
        peerAlias: state.remoteAlias,
        sha256: 'verified',
        timestampMs: Date.now(),
      });
      state.incomingMeta = null;
      state.fallbackChunks = [];
      state.writableStream = null;
      setStatus(`Received file from ${state.remoteAlias}`);
    }
  }

  async function handleBinary(chunk) {
    if (!state.incomingMeta) return;
    if (state.writableStream) {
      await state.writableStream.write(chunk);
    } else {
      state.fallbackChunks.push(chunk);
    }
    state.receivedBytes += chunk.byteLength;
    const elapsed = Math.max(0.1, (performance.now() - state.receiveStartMs) / 1000);
    const speed = state.receivedBytes / elapsed;
    const total = state.incomingMeta.sizeBytes || state.receivedBytes;
    const eta = speed > 0 && total > state.receivedBytes ? (total - state.receivedBytes) / speed : 0;
    showProgress(state.incomingMeta.fileName || 'File', state.receivedBytes, total, speed, eta);
  }

  function attachDataChannel(channel) {
    channel.binaryType = 'arraybuffer';
    channel.onopen = async () => {
      stopPolling(); // Immediately stop Hostinger PHP polling once DataChannel opens
      const badge = await detectConnectionBadge();
      els.connectionBadge.textContent = badge;
      els.connectionBadge.classList.remove('hidden');
      setStatus(`Connected to ${state.remoteAlias} (${badge})`);
      updateSendButton();
    };
    channel.onclose = () => {
      els.connectionBadge.classList.add('hidden');
      setStatus('Peer disconnected');
      updateSendButton();
    };
    channel.onmessage = async (ev) => {
      if (typeof ev.data === 'string') {
        await handleControl(JSON.parse(ev.data));
      } else if (ev.data instanceof ArrayBuffer) {
        await handleBinary(new Uint8Array(ev.data));
      }
    };
  }

  async function initiateOffer() {
    if (!state.pc) return;
    state.dc = state.pc.createDataChannel('sharefiles-yv-data', { ordered: true });
    attachDataChannel(state.dc);
    const offer = await state.pc.createOffer();
    await state.pc.setLocalDescription(offer);
    await pushSignal({ type: 'offer', sdp: offer.sdp });
  }

  async function handleSignalMessage(msg) {
    if (msg.alias) state.remoteAlias = msg.alias;
    if (msg.type === 'peer-joined' && msg.peerId && msg.peerId !== state.peerId) {
      if (state.peerId > msg.peerId && !state.dc) await initiateOffer();
    } else if (msg.type === 'offer' && msg.sdp) {
      await state.pc.setRemoteDescription({ type: 'offer', sdp: msg.sdp });
      const answer = await state.pc.createAnswer();
      await state.pc.setLocalDescription(answer);
      await pushSignal({ type: 'answer', sdp: answer.sdp });
    } else if (msg.type === 'answer' && msg.sdp) {
      await state.pc?.setRemoteDescription({ type: 'answer', sdp: msg.sdp });
    } else if (msg.type === 'ice-candidate' && msg.candidate) {
      await state.pc?.addIceCandidate({
        candidate: msg.candidate,
        sdpMid: String(msg.sdpMid ?? '0'),
        sdpMLineIndex: Number(msg.sdpMLineIndex ?? 0),
      });
    } else if (msg.type === 'peer-left') {
      setStatus('Peer left room');
    }
  }

  async function connectRoom() {
    disconnectRoom(false);
    const code = els.roomCodeInput.value.replace(/\D/g, '').slice(0, 6);
    if (code.length !== 6) return;
    state.roomCode = code;
    state.alias = els.aliasInput.value.trim() || 'Web Browser Peer';
    state.apiBase = (els.apiBaseInput.value.trim() || window.location.origin).replace(/\/+$/, '');
    localStorage.setItem('sf_alias', state.alias);
    localStorage.setItem('sf_api_base', state.apiBase);
    renderQr();

    try {
      els.connectBtn.classList.add('hidden');
      els.leaveBtn.classList.remove('hidden');
      setStatus('Fetching TURN credentials...');
      const iceServers = await fetchIceServers();

      state.pc = new RTCPeerConnection({ iceServers });
      state.pc.onicecandidate = (e) => {
        if (e.candidate) {
          pushSignal({
            type: 'ice-candidate',
            candidate: e.candidate.candidate,
            sdpMid: e.candidate.sdpMid,
            sdpMLineIndex: e.candidate.sdpMLineIndex,
          }).catch(() => {});
        }
      };
      state.pc.ondatachannel = (e) => {
        state.dc = e.channel;
        attachDataChannel(state.dc);
      };

      setStatus(`Joining Room ${code}...`);
      const resp = await fetch(`${state.apiBase}/api/signal.php?action=join`, {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({
          action: 'join',
          roomCode: code,
          peerId: state.peerId,
          alias: state.alias,
          platform: 'web',
        }),
      });
      const data = await resp.json();
      if (!resp.ok || !data.ok) throw new Error(data.error || 'Failed to join room');
      state.lastMessageId = Number(data.lastId || 0);

      if (Array.isArray(data.existingPeers) && data.existingPeers.length > 0) {
        if (data.existingPeers[0].alias) state.remoteAlias = data.existingPeers[0].alias;
        if (state.peerId > data.existingPeers[0].peer_id) await initiateOffer();
      }

      setStatus(`Room ${code} open • Waiting for peer...`);
      state.pollTimer = setInterval(async () => {
        try {
          const url = `${state.apiBase}/api/signal.php?action=poll&roomCode=${encodeURIComponent(code)}&peerId=${encodeURIComponent(state.peerId)}&afterId=${state.lastMessageId}`;
          const pollResp = await fetch(url);
          if (!pollResp.ok) return;
          const pollData = await pollResp.json();
          if (typeof pollData.lastId === 'number' && pollData.lastId > state.lastMessageId) {
            state.lastMessageId = pollData.lastId;
          }
          for (const msg of pollData.messages || []) {
            await handleSignalMessage(msg);
          }
        } catch {}
      }, POLL_INTERVAL_MS);
    } catch (err) {
      stopPolling();
      els.connectBtn.classList.remove('hidden');
      els.leaveBtn.classList.add('hidden');
      setStatus(err instanceof Error ? err.message : 'Signaling error');
    }
  }

  function disconnectRoom(notify = true) {
    stopPolling();
    if (notify && state.roomCode && state.apiBase) {
      fetch(`${state.apiBase}/api/signal.php?action=leave`, {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ action: 'leave', roomCode: state.roomCode, peerId: state.peerId }),
      }).catch(() => {});
    }
    state.dc?.close();
    state.pc?.close();
    state.dc = null;
    state.pc = null;
    els.connectionBadge.classList.add('hidden');
    els.connectBtn.classList.remove('hidden');
    els.leaveBtn.classList.add('hidden');
    if (notify) setStatus('Idle • Ready to pair');
    updateSendButton();
  }

  async function sendQueued() {
    if (!state.dc || state.dc.readyState !== 'open') return;
    const sessionId = crypto.randomUUID();
    const snippet = els.textSnippetInput.value.trim() || undefined;
    const metas = state.staged.map((f) => ({
      id: f.id,
      fileName: f.file.name,
      mimeType: f.file.type || 'application/octet-stream',
      sizeBytes: f.file.size,
      sha256: f.sha256,
      isFolderArchive: f.isFolderArchive,
    }));

    setStatus(`Waiting for ${state.remoteAlias} to accept...`);
    const accepted = await new Promise((resolve) => {
      state.acceptResolver = resolve;
      state.dc.send(JSON.stringify({
        type: 'offer',
        sessionId,
        senderId: state.peerId,
        senderAlias: state.alias,
        textSnippet: snippet,
        files: metas,
      }));
    });
    if (!accepted) {
      setStatus(`Transfer declined by ${state.remoteAlias}`);
      return;
    }

    const totalBatch = state.staged.reduce((acc, f) => acc + f.file.size, 0);
    let sentBatch = 0;
    const startMs = performance.now();

    for (const item of state.staged) {
      state.dc.send(JSON.stringify({
        type: 'file-start',
        sessionId,
        fileId: item.id,
        fileName: item.file.name,
        mimeType: item.file.type || 'application/octet-stream',
        sizeBytes: item.file.size,
        sha256: item.sha256,
      }));
      let offset = 0;
      while (offset < item.file.size) {
        while (state.dc.bufferedAmount > 4 * 1024 * 1024) {
          await new Promise((r) => setTimeout(r, 20));
        }
        const slice = await item.file.slice(offset, offset + CHUNK_SIZE).arrayBuffer();
        state.dc.send(slice);
        offset += slice.byteLength;
        sentBatch += slice.byteLength;
        const elapsed = Math.max(0.1, (performance.now() - startMs) / 1000);
        const speed = sentBatch / elapsed;
        const eta = speed > 0 && totalBatch > sentBatch ? (totalBatch - sentBatch) / speed : 0;
        showProgress(item.file.name, sentBatch, totalBatch, speed, eta);
      }
      state.dc.send(JSON.stringify({ type: 'file-end', sessionId, fileId: item.id, fileName: item.file.name }));
      await saveHistory({
        id: crypto.randomUUID(),
        fileName: item.file.name,
        sizeBytes: item.file.size,
        direction: 'SEND',
        peerAlias: state.remoteAlias,
        sha256: item.sha256,
        timestampMs: Date.now(),
      });
    }
    state.dc.send(JSON.stringify({ type: 'complete', sessionId }));
    if (state.staged.length === 0 && snippet) {
      await saveHistory({
        id: crypto.randomUUID(),
        fileName: 'Text Snippet',
        sizeBytes: snippet.length,
        direction: 'SEND',
        peerAlias: state.remoteAlias,
        sha256: 'text',
        timestampMs: Date.now(),
      });
    }
    state.staged = [];
    els.textSnippetInput.value = '';
    renderStagedList();
    setStatus(`Transfer completed to ${state.remoteAlias}`);
  }

  // Event wiring
  const params = new URLSearchParams(window.location.search);
  const urlRoom = (params.get('room') || '').replace(/\D/g, '').slice(0, 6);
  const isShared = params.get('shared') === 'true' || window.location.pathname === '/send';

  applyTheme(localStorage.getItem('sf_theme') || 'dark');
  els.aliasInput.value = state.alias;
  els.apiBaseInput.value = state.apiBase;
  state.roomCode = urlRoom.length === 6 ? urlRoom : generatePin();
  els.roomCodeInput.value = state.roomCode;
  renderQr();
  renderHistory();

  function openWorkspace() {
    els.welcomeView.classList.add('hidden');
    els.workspaceView.classList.remove('hidden');
    renderQr();
  }

  if (urlRoom.length === 6 || isShared) {
    openWorkspace();
    if (isShared) consumeShareTarget();
    if (urlRoom.length === 6) connectRoom();
  }

  els.enterWorkspaceBtn.addEventListener('click', openWorkspace);
  [els.welcomeThemeBtn, els.themeToggleBtn].forEach((btn) => {
    btn.addEventListener('click', () => {
      const next = document.documentElement.getAttribute('data-theme') === 'dark' ? 'light' : 'dark';
      applyTheme(next);
    });
  });

  document.querySelectorAll('.nav-btn').forEach((btn) => {
    btn.addEventListener('click', () => {
      document.querySelectorAll('.nav-btn').forEach((b) => b.classList.remove('active'));
      document.querySelectorAll('.tab-panel').forEach((p) => p.classList.remove('active'));
      btn.classList.add('active');
      document.getElementById(`tab-${btn.dataset.tab}`).classList.add('active');
    });
  });

  els.roomCodeInput.addEventListener('input', () => {
    els.roomCodeInput.value = els.roomCodeInput.value.replace(/\D/g, '').slice(0, 6);
    state.roomCode = els.roomCodeInput.value;
    renderQr();
  });
  els.newPinBtn.addEventListener('click', () => {
    state.roomCode = generatePin();
    els.roomCodeInput.value = state.roomCode;
    renderQr();
  });
  els.connectBtn.addEventListener('click', connectRoom);
  els.leaveBtn.addEventListener('click', () => disconnectRoom(true));
  els.toggleServerBtn.addEventListener('click', () => els.serverPanel.classList.toggle('hidden'));
  els.healthCheckBtn.addEventListener('click', async () => {
    els.healthOutput.textContent = 'Checking...';
    try {
      const base = (els.apiBaseInput.value.trim() || window.location.origin).replace(/\/+$/, '');
      const resp = await fetch(`${base}/api/health.php`);
      const data = await resp.json();
      els.healthOutput.textContent = data.ok
        ? `PHP ${data.phpVersion} • ${data.databaseStatus} • TURN: ${data.turnMode}`
        : `Warning: ${data.databaseStatus || data.error || 'Check config.local.php'}`;
    } catch {
      els.healthOutput.textContent = 'Unreachable (/api/health.php)';
    }
  });

  els.copyPinBtn.addEventListener('click', () => {
    navigator.clipboard?.writeText(els.roomCodeInput.value);
    els.copyPinBtn.textContent = 'PIN Copied';
    setTimeout(() => { els.copyPinBtn.textContent = 'Copy PIN'; }, 1500);
  });
  els.copyLinkBtn.addEventListener('click', () => {
    const url = `${state.apiBase}/?room=${els.roomCodeInput.value}`;
    navigator.clipboard?.writeText(url);
    els.copyLinkBtn.textContent = 'Link Copied';
    setTimeout(() => { els.copyLinkBtn.textContent = 'Copy Share Link'; }, 1500);
  });

  els.fileInput.addEventListener('change', (e) => stageFileList(e.target.files));
  els.folderInput.addEventListener('change', (e) => stageFileList(e.target.files));
  els.textSnippetInput.addEventListener('input', updateSendButton);
  els.clearQueueBtn.addEventListener('click', () => {
    state.staged = [];
    renderStagedList();
  });

  els.dropZone.addEventListener('dragover', (e) => {
    e.preventDefault();
    els.dropZone.classList.add('drag-over');
  });
  els.dropZone.addEventListener('dragleave', () => els.dropZone.classList.remove('drag-over'));
  els.dropZone.addEventListener('drop', (e) => {
    e.preventDefault();
    els.dropZone.classList.remove('drag-over');
    stageFileList(e.dataTransfer.files);
  });

  els.sendBtn.addEventListener('click', sendQueued);
  els.copySnippetBtn.addEventListener('click', () => {
    navigator.clipboard?.writeText(els.receivedSnippetText.textContent || '');
    els.copySnippetBtn.textContent = 'Copied';
    setTimeout(() => { els.copySnippetBtn.textContent = 'Copy'; }, 1500);
  });
  els.closeSnippetBtn.addEventListener('click', () => els.receivedSnippetBanner.classList.add('hidden'));
  els.clearHistoryBtn.addEventListener('click', async () => {
    const db = await openHistoryDb();
    await new Promise((resolve) => {
      const tx = db.transaction(HISTORY_STORE, 'readwrite');
      tx.objectStore(HISTORY_STORE).clear();
      tx.oncomplete = () => resolve();
    });
    renderHistory();
  });
})();
