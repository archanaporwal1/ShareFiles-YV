import React, { useEffect, useMemo, useRef, useState } from 'react';
import JSZip from 'jszip';
import { QRCodeSVG } from 'qrcode.react';
import {
  Check,
  Copy,
  FileUp,
  FolderUp,
  HelpCircle,
  History,
  Link2,
  Moon,
  RefreshCw,
  Send,
  ShieldCheck,
  SlidersHorizontal,
  Sun,
  Trash2,
  Upload,
  Wifi,
  X
} from 'lucide-react';
import { DataChannelPacketHeader, formatBytes, TransferHistoryRecord } from './types/protocol';
import { clearHistoryRecords, loadHistoryRecords, saveHistoryRecord } from './lib/indexedDbHistory';
import { consumePendingSharedPayload } from './lib/shareTargetCache';
import { computeFileSha256, ConnectionBadge, StagedWebFile, WebRtcRelayClient } from './lib/webrtcPeer';

function generatePin(): string {
  return String(Math.floor(100000 + Math.random() * 900000));
}

export function App() {
  const params = new URLSearchParams(window.location.search);
  const urlRoom = (params.get('room') || '').replace(/\D/g, '').slice(0, 6);
  const isSharedRoute = params.get('shared') === 'true' || window.location.pathname === '/send';

  const [darkMode, setDarkMode] = useState(() => localStorage.getItem('sf_theme') !== 'light');
  const [showWelcome, setShowWelcome] = useState(!isSharedRoute && urlRoom.length !== 6);
  const [apiBaseUrl, setApiBaseUrl] = useState(() => localStorage.getItem('sf_api_base') || window.location.origin);
  const [roomCode, setRoomCode] = useState(() => (urlRoom.length === 6 ? urlRoom : generatePin()));
  const [alias, setAlias] = useState(() => localStorage.getItem('sf_alias') || 'Web Browser Peer');
  const [peerId] = useState(() => crypto.randomUUID());

  const [status, setStatus] = useState('Idle');
  const [isConnectingOrOpen, setIsConnectingOrOpen] = useState(false);
  const [connectionBadge, setConnectionBadge] = useState<ConnectionBadge | null>(null);
  const [peerConnected, setPeerConnected] = useState<string | null>(null);
  const [staged, setStaged] = useState<StagedWebFile[]>([]);
  const [textSnippet, setTextSnippet] = useState('');
  const [receivedTextBanner, setReceivedTextBanner] = useState<string | null>(null);
  const [progress, setProgress] = useState<{ name: string; loaded: number; total: number; speed: number; eta: number } | null>(null);
  const [pendingOffer, setPendingOffer] = useState<{ header: DataChannelPacketHeader; respond: (ok: boolean) => void } | null>(null);
  const [history, setHistory] = useState<TransferHistoryRecord[]>([]);
  const [tab, setTab] = useState<'transfer' | 'history' | 'legal'>('transfer');
  const [showAdvanced, setShowAdvanced] = useState(false);
  const [healthResult, setHealthResult] = useState<string | null>(null);
  const [copiedKey, setCopiedKey] = useState<string | null>(null);

  const clientRef = useRef<WebRtcRelayClient | null>(null);
  const folderInputRef = useRef<HTMLInputElement | null>(null);

  useEffect(() => {
    localStorage.setItem('sf_theme', darkMode ? 'dark' : 'light');
  }, [darkMode]);

  useEffect(() => {
    localStorage.setItem('sf_alias', alias);
  }, [alias]);

  useEffect(() => {
    localStorage.setItem('sf_api_base', apiBaseUrl);
  }, [apiBaseUrl]);

  useEffect(() => {
    if (folderInputRef.current) {
      folderInputRef.current.setAttribute('webkitdirectory', '');
      folderInputRef.current.setAttribute('directory', '');
    }
  }, [tab, showWelcome]);

  useEffect(() => {
    loadHistoryRecords().then(setHistory).catch(() => {});
  }, []);

  useEffect(() => {
    if (!isSharedRoute) return;
    consumePendingSharedPayload()
      .then(async (payload) => {
        if (!payload) return;
        setShowWelcome(false);
        setTab('transfer');
        if (payload.textSnippet) setTextSnippet(payload.textSnippet);
        if (payload.files.length > 0) {
          const prepared: StagedWebFile[] = [];
          for (const file of payload.files) {
            prepared.push({ id: crypto.randomUUID(), file, sha256: await computeFileSha256(file) });
          }
          setStaged((prev) => [...prev, ...prepared]);
          setStatus(`Loaded ${prepared.length} shared file(s) from Share Sheet`);
        } else if (payload.textSnippet) {
          setStatus('Loaded shared text from Share Sheet');
        }
        window.history.replaceState({}, '', '/');
      })
      .catch(() => {});
  }, [isSharedRoute]);

  const shareRoomUrl = useMemo(() => {
    const cleanBase = apiBaseUrl.replace(/\/+$/, '') || window.location.origin;
    return `${cleanBase}/?room=${roomCode}`;
  }, [apiBaseUrl, roomCode]);

  const qrValue = useMemo(
    () =>
      JSON.stringify({
        v: 1,
        mode: 'relay',
        roomCode,
        signalingUrl: apiBaseUrl.replace(/\/+$/, ''),
        alias
      }),
    [roomCode, apiBaseUrl, alias]
  );

  const copyText = async (key: string, value: string) => {
    try {
      await navigator.clipboard.writeText(value);
      setCopiedKey(key);
      setTimeout(() => setCopiedKey(null), 1800);
    } catch {
      // Ignore clipboard failure
    }
  };

  const disconnectRoom = () => {
    clientRef.current?.disconnect();
    clientRef.current = null;
    setIsConnectingOrOpen(false);
    setPeerConnected(null);
    setConnectionBadge(null);
    setStatus('Idle');
  };

  const connectRoom = (targetCode = roomCode) => {
    if (targetCode.length !== 6) return;
    const client = new WebRtcRelayClient(
      peerId,
      alias.trim() || 'Web Browser Peer',
      setStatus,
      (remote, badge) => {
        setPeerConnected(remote);
        setConnectionBadge(badge);
      },
      (header, respond) => setPendingOffer({ header, respond }),
      (name, loaded, total, speed, eta) => setProgress({ name, loaded, total, speed, eta }),
      async (fileName, sizeBytes, snippet) => {
        if (snippet) setReceivedTextBanner(snippet);
        const rec: TransferHistoryRecord = {
          id: crypto.randomUUID(),
          fileName,
          sizeBytes,
          direction: 'RECEIVE',
          peerAlias: peerConnected || 'Remote Peer',
          sha256: 'verified',
          timestampMs: Date.now(),
          textSnippet: snippet
        };
        await saveHistoryRecord(rec);
        setHistory(await loadHistoryRecords());
      }
    );
    clientRef.current = client;
    setIsConnectingOrOpen(true);
    client.connect(apiBaseUrl, targetCode);
  };

  useEffect(() => {
    if (urlRoom.length === 6) {
      connectRoom(urlRoom);
    }
    return () => {
      clientRef.current?.disconnect();
    };
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, []);

  const stageFiles = async (fileList: FileList | null) => {
    if (!fileList || fileList.length === 0) return;
    const arr = Array.from(fileList);
    const hasRelativePaths = arr.some((f) => Boolean((f as File & { webkitRelativePath?: string }).webkitRelativePath));
    if (hasRelativePaths && arr.length > 0) {
      const zip = new JSZip();
      const firstRel = (arr[0] as File & { webkitRelativePath?: string }).webkitRelativePath || 'folder';
      const rootFolder = firstRel.split('/')[0] || 'folder';
      for (const f of arr) {
        const rel = (f as File & { webkitRelativePath?: string }).webkitRelativePath || f.name;
        zip.file(rel, f);
      }
      const blob = await zip.generateAsync({ type: 'blob' });
      const zipFile = new File([blob], `${rootFolder}.zip`, { type: 'application/zip' });
      const sha256 = await computeFileSha256(zipFile);
      setStaged((prev) => [...prev, { id: crypto.randomUUID(), file: zipFile, sha256, isFolderArchive: true }]);
      return;
    }
    const prepared: StagedWebFile[] = [];
    for (const file of arr) {
      prepared.push({ id: crypto.randomUUID(), file, sha256: await computeFileSha256(file) });
    }
    setStaged((prev) => [...prev, ...prepared]);
  };

  const handleSend = async () => {
    if (!clientRef.current) return;
    await clientRef.current.sendFiles(staged, textSnippet || undefined);
    if (staged.length > 0) {
      for (const item of staged) {
        await saveHistoryRecord({
          id: crypto.randomUUID(),
          fileName: item.file.name,
          sizeBytes: item.file.size,
          direction: 'SEND',
          peerAlias: peerConnected || 'Remote Peer',
          sha256: item.sha256,
          timestampMs: Date.now()
        });
      }
    } else if (textSnippet.trim()) {
      await saveHistoryRecord({
        id: crypto.randomUUID(),
        fileName: 'Text Snippet',
        sizeBytes: textSnippet.length,
        direction: 'SEND',
        peerAlias: peerConnected || 'Remote Peer',
        sha256: 'text',
        timestampMs: Date.now(),
        textSnippet
      });
    }
    setHistory(await loadHistoryRecords());
    setStaged([]);
    setTextSnippet('');
  };

  const runHealthCheck = async () => {
    setHealthResult('Checking Hostinger backend...');
    try {
      const resp = await fetch(`${apiBaseUrl.replace(/\/+$/, '')}/api/health.php`);
      const data = await resp.json();
      setHealthResult(
        data.ok
          ? `PHP ${data.phpVersion} • ${data.databaseStatus} • TURN: ${data.turnMode}`
          : `Backend warning: ${data.databaseStatus || data.error || 'Check config.local.php'}`
      );
    } catch {
      setHealthResult('Could not reach /api/health.php (verify HTTPS URL & .htaccess)');
    }
  };

  const surfaceBg = darkMode ? 'bg-[#0E1730]/90 border-[#283A63]' : 'bg-white border-slate-200 shadow-sm';
  const inputBg = darkMode ? 'bg-[#162244] border-[#283A63] text-slate-100' : 'bg-slate-50 border-slate-300 text-slate-900';

  if (showWelcome) {
    return (
      <div className={darkMode ? 'min-h-screen bg-[#070D1F] text-slate-100 flex items-center justify-center p-6' : 'min-h-screen bg-[#F3F7FC] text-slate-900 flex items-center justify-center p-6'}>
        <div className={`max-w-xl w-full rounded-3xl border p-8 md:p-10 shadow-2xl ${surfaceBg}`}>
          <div className="flex items-center justify-between mb-6">
            <div className="flex items-center gap-3">
              <img src="/icon.svg" alt="ShareFiles-YV Logo" className="h-14 w-14 rounded-2xl shadow-lg" />
              <div>
                <h1 className="text-2xl md:text-3xl font-bold tracking-tight">ShareFiles-YV</h1>
                <p className="text-xs opacity-70">Cross-Platform Hybrid File Transfer</p>
              </div>
            </div>
            <button onClick={() => setDarkMode(!darkMode)} className={`p-2.5 rounded-xl border ${inputBg}`} aria-label="Toggle theme">
              {darkMode ? <Sun size={18} /> : <Moon size={18} />}
            </button>
          </div>

          <p className="text-sm md:text-base opacity-85 leading-relaxed">
            Transfer photos, videos, APKs, documents, folders, and links in original quality across Android devices and browsers—with zero accounts, zero cloud storage, and zero ads.
          </p>

          <div className="mt-6 grid sm:grid-cols-3 gap-3 text-xs">
            <div className={`rounded-2xl border p-3.5 ${darkMode ? 'bg-[#162244]/70 border-[#283A63]' : 'bg-slate-50 border-slate-200'}`}>
              <div className="font-semibold text-emerald-400">1. Same Wi-Fi / LAN</div>
              <p className="mt-1 opacity-75">Full-speed direct local transfer & 1-tap hotspot support.</p>
            </div>
            <div className={`rounded-2xl border p-3.5 ${darkMode ? 'bg-[#162244]/70 border-[#283A63]' : 'bg-slate-50 border-slate-200'}`}>
              <div className="font-semibold text-sky-400">2. Cross-Network</div>
              <p className="mt-1 opacity-75">Pair across Wi-Fi & 4G/5G via 6-digit PIN or QR code.</p>
            </div>
            <div className={`rounded-2xl border p-3.5 ${darkMode ? 'bg-[#162244]/70 border-[#283A63]' : 'bg-slate-50 border-slate-200'}`}>
              <div className="font-semibold text-violet-400">3. Firewall Bypass</div>
              <p className="mt-1 opacity-75">DTLS E2EE DataChannel with TCP/TLS 443 TURN fallback.</p>
            </div>
          </div>

          <button
            onClick={() => setShowWelcome(false)}
            className="mt-7 w-full rounded-2xl bg-gradient-to-r from-emerald-400 to-sky-400 text-slate-950 font-bold py-3.5 hover:opacity-95 transition shadow-lg"
          >
            Enter Transfer Workspace
          </button>
        </div>
      </div>
    );
  }

  return (
    <div className={darkMode ? 'min-h-screen bg-[#070D1F] text-slate-100' : 'min-h-screen bg-[#F3F7FC] text-slate-900'}>
      <header className="max-w-5xl mx-auto px-4 py-4 flex flex-wrap items-center justify-between gap-3">
        <div className="flex items-center gap-3">
          <img src="/icon.svg" alt="ShareFiles-YV" className="h-10 w-10 rounded-xl" />
          <div>
            <div className="font-bold flex flex-wrap items-center gap-2">
              <span>ShareFiles-YV</span>
              {connectionBadge && (
                <span className="text-[11px] px-2.5 py-0.5 rounded-full bg-emerald-500/20 text-emerald-400 font-semibold border border-emerald-500/30">
                  {connectionBadge}
                </span>
              )}
            </div>
            <div className="text-xs opacity-70">{status}</div>
          </div>
        </div>

        <div className="flex items-center gap-2">
          <button
            onClick={() => setTab('transfer')}
            className={`px-3 py-1.5 rounded-xl text-sm font-medium flex items-center gap-1.5 transition ${
              tab === 'transfer' ? 'bg-emerald-500/20 text-emerald-400 border border-emerald-500/30' : 'opacity-75 hover:opacity-100'
            }`}
          >
            <Wifi size={15} /> Pair & Share
          </button>
          <button
            onClick={() => setTab('history')}
            className={`px-3 py-1.5 rounded-xl text-sm font-medium flex items-center gap-1.5 transition ${
              tab === 'history' ? 'bg-sky-500/20 text-sky-400 border border-sky-500/30' : 'opacity-75 hover:opacity-100'
            }`}
          >
            <History size={15} /> History
          </button>
          <button
            onClick={() => setTab('legal')}
            className={`px-3 py-1.5 rounded-xl text-sm font-medium flex items-center gap-1.5 transition ${
              tab === 'legal' ? 'bg-violet-500/20 text-violet-400 border border-violet-500/30' : 'opacity-75 hover:opacity-100'
            }`}
          >
            <HelpCircle size={15} /> Help & Privacy
          </button>
          <button onClick={() => setDarkMode(!darkMode)} className={`p-2 rounded-xl border ${inputBg}`} aria-label="Toggle theme">
            {darkMode ? <Sun size={16} /> : <Moon size={16} />}
          </button>
        </div>
      </header>

      <main className="max-w-5xl mx-auto px-4 pb-12 space-y-5">
        {receivedTextBanner && (
          <div className={`rounded-2xl border p-4 flex items-start justify-between gap-4 ${surfaceBg}`}>
            <div className="space-y-1 min-w-0">
              <div className="text-xs font-semibold text-emerald-400 uppercase tracking-wider">Received Text / Link</div>
              <p className="text-sm break-all">{receivedTextBanner}</p>
            </div>
            <div className="flex items-center gap-2 shrink-0">
              <button
                onClick={() => copyText('snippet', receivedTextBanner)}
                className="px-3 py-1.5 rounded-xl bg-emerald-400 text-slate-950 text-xs font-semibold flex items-center gap-1"
              >
                {copiedKey === 'snippet' ? <Check size={14} /> : <Copy size={14} />}
                {copiedKey === 'snippet' ? 'Copied' : 'Copy'}
              </button>
              <button onClick={() => setReceivedTextBanner(null)} className="p-1.5 opacity-70 hover:opacity-100" aria-label="Close">
                <X size={16} />
              </button>
            </div>
          </div>
        )}

        {tab === 'transfer' && (
          <div className="grid md:grid-cols-2 gap-6">
            <section className={`rounded-3xl border p-6 space-y-4 ${surfaceBg}`}>
              <div className="flex items-center justify-between">
                <h2 className="font-bold text-lg flex items-center gap-2">
                  <ShieldCheck size={19} className="text-emerald-400" /> Instant Pairing
                </h2>
                <button
                  onClick={() => setShowAdvanced(!showAdvanced)}
                  className="text-xs opacity-75 hover:opacity-100 flex items-center gap-1"
                >
                  <SlidersHorizontal size={14} /> Server
                </button>
              </div>

              <div className="space-y-2">
                <label className="text-xs font-medium opacity-75 block">Your Browser Alias</label>
                <input
                  value={alias}
                  onChange={(e) => setAlias(e.target.value)}
                  className={`w-full rounded-xl border px-3 py-2 text-sm ${inputBg}`}
                  placeholder="Web Browser Peer"
                />
              </div>

              <div className="space-y-2">
                <div className="flex items-center justify-between">
                  <label className="text-xs font-medium opacity-75">6-Digit Room PIN</label>
                  <button
                    onClick={() => setRoomCode(generatePin())}
                    className="text-xs text-sky-400 hover:underline flex items-center gap-1"
                  >
                    <RefreshCw size={12} /> New PIN
                  </button>
                </div>
                <div className="flex gap-2">
                  <input
                    value={roomCode}
                    onChange={(e) => setRoomCode(e.target.value.replace(/\D/g, '').slice(0, 6))}
                    className={`flex-1 rounded-xl border px-3 py-2.5 font-mono text-2xl tracking-[0.25em] text-center ${inputBg}`}
                    placeholder="000000"
                  />
                  {!isConnectingOrOpen ? (
                    <button
                      disabled={roomCode.length !== 6}
                      onClick={() => connectRoom(roomCode)}
                      className="px-5 py-2.5 rounded-xl bg-emerald-400 text-slate-950 font-bold disabled:opacity-40"
                    >
                      Connect
                    </button>
                  ) : (
                    <button
                      onClick={disconnectRoom}
                      className="px-4 py-2.5 rounded-xl bg-rose-500/20 text-rose-400 border border-rose-500/30 font-semibold"
                    >
                      Leave
                    </button>
                  )}
                </div>
                <div className="flex gap-2 pt-1">
                  <button
                    onClick={() => copyText('pin', roomCode)}
                    className={`flex-1 py-2 rounded-xl border text-xs font-medium flex items-center justify-center gap-1.5 ${inputBg}`}
                  >
                    {copiedKey === 'pin' ? <Check size={14} className="text-emerald-400" /> : <Copy size={14} />}
                    {copiedKey === 'pin' ? 'PIN Copied' : 'Copy PIN'}
                  </button>
                  <button
                    onClick={() => copyText('link', shareRoomUrl)}
                    className={`flex-1 py-2 rounded-xl border text-xs font-medium flex items-center justify-center gap-1.5 ${inputBg}`}
                  >
                    {copiedKey === 'link' ? <Check size={14} className="text-emerald-400" /> : <Link2 size={14} />}
                    {copiedKey === 'link' ? 'Link Copied' : 'Copy Share Link'}
                  </button>
                </div>
              </div>

              <div className="flex flex-col items-center justify-center p-4 bg-white rounded-2xl border border-slate-200">
                <QRCodeSVG value={qrValue} size={184} />
                <span className="mt-2 text-[11px] font-mono text-slate-600">Scan from ShareFiles-YV Android App</span>
              </div>

              {showAdvanced && (
                <div className={`rounded-2xl border p-3.5 space-y-2.5 text-xs ${darkMode ? 'bg-[#162244]/60 border-[#283A63]' : 'bg-slate-50 border-slate-200'}`}>
                  <label className="font-semibold block">Hostinger PHP Signaling Base URL</label>
                  <input
                    value={apiBaseUrl}
                    onChange={(e) => setApiBaseUrl(e.target.value)}
                    className={`w-full rounded-xl border px-3 py-2 text-xs font-mono ${inputBg}`}
                    placeholder="https://your-hostinger-domain.com"
                  />
                  <div className="flex items-center justify-between gap-2">
                    <button
                      onClick={runHealthCheck}
                      className="px-3 py-1.5 rounded-lg bg-sky-400 text-slate-950 font-semibold"
                    >
                      Test /api/health.php
                    </button>
                    {healthResult && <span className="opacity-80 text-right">{healthResult}</span>}
                  </div>
                </div>
              )}
            </section>

            <section
              onDragOver={(e) => e.preventDefault()}
              onDrop={(e) => {
                e.preventDefault();
                stageFiles(e.dataTransfer.files);
              }}
              className={`rounded-3xl border-2 border-dashed border-sky-400/40 p-6 flex flex-col justify-between space-y-4 ${surfaceBg}`}
            >
              <div className="space-y-4">
                <h2 className="font-bold text-lg flex items-center gap-2">
                  <Upload size={19} className="text-sky-400" /> Files, Folders & Text Queue
                </h2>

                <div className="grid grid-cols-2 gap-2.5">
                  <label className={`cursor-pointer rounded-xl border px-3 py-3 text-xs font-semibold flex items-center justify-center gap-2 hover:border-emerald-400/60 transition ${inputBg}`}>
                    <FileUp size={16} className="text-emerald-400" />
                    Select Files
                    <input type="file" multiple onChange={(e) => stageFiles(e.target.files)} className="hidden" />
                  </label>
                  <label className={`cursor-pointer rounded-xl border px-3 py-3 text-xs font-semibold flex items-center justify-center gap-2 hover:border-sky-400/60 transition ${inputBg}`}>
                    <FolderUp size={16} className="text-sky-400" />
                    Zip Folder
                    <input ref={folderInputRef} type="file" multiple onChange={(e) => stageFiles(e.target.files)} className="hidden" />
                  </label>
                </div>

                <textarea
                  value={textSnippet}
                  onChange={(e) => setTextSnippet(e.target.value)}
                  placeholder="Or paste notes, passwords, or URLs to send alongside files..."
                  className={`w-full rounded-xl border p-3 text-sm ${inputBg}`}
                  rows={3}
                />

                {staged.length > 0 && (
                  <div className="space-y-2 max-h-52 overflow-y-auto pr-1">
                    <div className="flex items-center justify-between text-xs opacity-75">
                      <span>{staged.length} item(s) staged</span>
                      <button onClick={() => setStaged([])} className="text-rose-400 hover:underline">
                        Clear Queue
                      </button>
                    </div>
                    {staged.map((s) => (
                      <div key={s.id} className={`flex items-center justify-between gap-2 text-xs px-3 py-2 rounded-xl border ${inputBg}`}>
                        <span className="truncate font-medium">{s.file.name}</span>
                        <div className="flex items-center gap-2 shrink-0">
                          <span className="opacity-70 font-mono">{formatBytes(s.file.size)}</span>
                          <button
                            onClick={() => setStaged((prev) => prev.filter((item) => item.id !== s.id))}
                            className="text-rose-400 hover:opacity-80"
                            aria-label="Remove file"
                          >
                            <Trash2 size={14} />
                          </button>
                        </div>
                      </div>
                    ))}
                  </div>
                )}

                {progress && (
                  <div className={`rounded-2xl border p-3.5 text-xs space-y-2 ${inputBg}`}>
                    <div className="flex justify-between font-medium">
                      <span className="truncate pr-2">{progress.name}</span>
                      <span className="font-mono shrink-0">
                        {(progress.speed / (1024 * 1024)).toFixed(2)} MB/s • ETA {Math.ceil(progress.eta)}s
                      </span>
                    </div>
                    <div className="w-full h-2.5 rounded-full bg-slate-700/60 overflow-hidden">
                      <div
                        className="h-full bg-gradient-to-r from-emerald-400 to-sky-400 transition-all"
                        style={{ width: `${Math.min(100, (progress.loaded / Math.max(1, progress.total)) * 100)}%` }}
                      />
                    </div>
                  </div>
                )}
              </div>

              <button
                disabled={!peerConnected || (staged.length === 0 && !textSnippet.trim())}
                onClick={handleSend}
                className="w-full py-3.5 rounded-2xl bg-gradient-to-r from-sky-400 to-emerald-400 text-slate-950 font-bold disabled:opacity-35 flex items-center justify-center gap-2 shadow-lg"
              >
                <Send size={17} />
                {peerConnected ? `Send to ${peerConnected}` : 'Pair via PIN or QR to Send'}
              </button>
            </section>
          </div>
        )}

        {tab === 'history' && (
          <div className={`rounded-3xl border p-6 space-y-4 ${surfaceBg}`}>
            <div className="flex justify-between items-center">
              <h2 className="font-bold text-lg">Local Transfer History (IndexedDB)</h2>
              {history.length > 0 && (
                <button
                  onClick={async () => {
                    await clearHistoryRecords();
                    setHistory([]);
                  }}
                  className="text-xs text-rose-400 hover:underline flex items-center gap-1"
                >
                  <Trash2 size={14} /> Clear All
                </button>
              )}
            </div>
            {history.length === 0 ? (
              <p className="text-sm opacity-70 py-6 text-center">No transfers recorded in this browser yet.</p>
            ) : (
              <div className="space-y-2">
                {history.map((h) => (
                  <div key={h.id} className={`flex justify-between items-center p-3.5 rounded-2xl border text-sm ${inputBg}`}>
                    <div>
                      <div className="font-semibold">{h.fileName}</div>
                      <div className="text-xs opacity-70">
                        {h.direction} • {h.peerAlias} • {formatBytes(h.sizeBytes)}
                      </div>
                    </div>
                    <span className="text-xs font-mono opacity-65">{h.sha256.slice(0, 12)}</span>
                  </div>
                ))}
              </div>
            )}
          </div>
        )}

        {tab === 'legal' && (
          <div className={`rounded-3xl border p-6 space-y-5 text-sm leading-relaxed ${surfaceBg}`}>
            <div>
              <h2 className="font-bold text-lg">Privacy Policy & Zero-Storage Architecture</h2>
              <p className="mt-1 opacity-80">
                ShareFiles-YV requires no accounts, tracks no analytics, displays zero ads, and never uploads your files to Hostinger storage. Signaling rooms auto-expire in 5 minutes, and transfers stream directly peer-to-peer over encrypted DTLS/TLS channels.
              </p>
            </div>
            <div>
              <h2 className="font-bold text-lg">Corporate Wi-Fi & Firewall Help</h2>
              <p className="mt-1 opacity-80">
                On strict office networks that block multicast or peer UDP, ShareFiles-YV automatically negotiates via HTTPS port 443 and streams through ephemeral TURN relay credentials fetched server-side.
              </p>
            </div>
            <div>
              <h2 className="font-bold text-lg">Terms & Support</h2>
              <p className="mt-1 opacity-80">
                Support & Inquiries:{' '}
                <a className="text-emerald-400 underline font-medium" href="mailto:yourview.in@gmail.com">
                  yourview.in@gmail.com
                </a>
              </p>
            </div>
          </div>
        )}
      </main>

      {pendingOffer && (
        <div className="fixed inset-0 bg-black/70 backdrop-blur-sm flex items-center justify-center p-4 z-50">
          <div className="max-w-md w-full rounded-3xl bg-[#0E1730] text-white p-6 space-y-4 border border-[#283A63] shadow-2xl">
            <h3 className="font-bold text-lg">Incoming Transfer from {pendingOffer.header.senderAlias}</h3>
            {pendingOffer.header.textSnippet && (
              <div className="text-xs rounded-xl bg-[#162244] p-3 break-all border border-[#283A63]">
                {pendingOffer.header.textSnippet}
              </div>
            )}
            <div className="text-sm opacity-85 space-y-1 max-h-40 overflow-y-auto">
              {(pendingOffer.header.files || []).map((f) => (
                <div key={f.id} className="flex justify-between text-xs py-1 border-b border-white/10">
                  <span className="truncate pr-2">{f.fileName}</span>
                  <span className="font-mono shrink-0">{formatBytes(f.sizeBytes)}</span>
                </div>
              ))}
            </div>
            <div className="flex gap-3 justify-end pt-2">
              <button
                onClick={() => {
                  pendingOffer.respond(false);
                  setPendingOffer(null);
                }}
                className="px-4 py-2 rounded-xl bg-slate-700 hover:bg-slate-600 text-sm font-medium"
              >
                Decline
              </button>
              <button
                onClick={() => {
                  pendingOffer.respond(true);
                  setPendingOffer(null);
                }}
                className="px-5 py-2 rounded-xl bg-emerald-400 text-slate-950 font-bold text-sm"
              >
                Accept
              </button>
            </div>
          </div>
        </div>
      )}
    </div>
  );
}

export default App;
