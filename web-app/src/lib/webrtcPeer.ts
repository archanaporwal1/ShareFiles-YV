import { DataChannelPacketHeader, FileMetadataDto } from '../types/protocol';

const CHUNK_SIZE = 65536; // 64 KB WebRTC frames
const POLL_INTERVAL_MS = 1750; // 1.75s Hostinger CPU-friendly pairing poll

export type ConnectionBadge = 'LAN Direct' | 'P2P Internet' | 'Enterprise Relay';

export async function computeFileSha256(file: File): Promise<string> {
  const buffer = await file.arrayBuffer();
  const hashBuffer = await crypto.subtle.digest('SHA-256', buffer);
  return Array.from(new Uint8Array(hashBuffer))
    .map((b) => b.toString(16).padStart(2, '0'))
    .join('');
}

export interface StagedWebFile {
  id: string;
  file: File;
  sha256: string;
  isFolderArchive?: boolean;
}

export class WebRtcRelayClient {
  private pc: RTCPeerConnection | null = null;
  private dc: RTCDataChannel | null = null;
  private pollTimer: number | null = null;
  private activeRoomCode = '';
  private activeApiBase = '';
  private lastMessageId = 0;
  private remoteAlias = 'Remote Peer';
  private acceptResolver: ((accepted: boolean) => void) | null = null;

  // Receiver state
  private incomingMeta: DataChannelPacketHeader | null = null;
  private writableStream: FileSystemWritableFileStream | null = null;
  private fallbackChunks: Uint8Array[] = [];
  private receivedBytes = 0;
  private receiveStartMs = 0;

  constructor(
    private readonly localPeerId: string,
    private readonly localAlias: string,
    private readonly onStatus: (status: string) => void,
    private readonly onPeerConnected: (peerAlias: string, badge: ConnectionBadge) => void,
    private readonly onIncomingOffer: (header: DataChannelPacketHeader, respond: (accept: boolean) => void) => void,
    private readonly onProgress: (fileName: string, loaded: number, total: number, speedBps: number, etaSec: number) => void,
    private readonly onFileCompleted: (fileName: string, sizeBytes: number, textSnippet?: string) => void
  ) {}

  async connect(apiBaseUrl: string, roomCode: string): Promise<void> {
    this.disconnect();
    this.activeRoomCode = roomCode;
    this.activeApiBase = apiBaseUrl.replace(/\/+$/, '');
    this.lastMessageId = 0;

    try {
      this.onStatus('Fetching TURN credentials...');
      const iceServers = await this.fetchIceServers();
      this.ensurePeerConnection(iceServers);

      this.onStatus(`Joining Room ${roomCode}...`);
      const joinResp = await fetch(`${this.activeApiBase}/api/signal.php?action=join`, {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({
          action: 'join',
          roomCode,
          peerId: this.localPeerId,
          alias: this.localAlias,
          platform: 'web'
        })
      });

      const joinData = await joinResp.json();
      if (!joinResp.ok || !joinData.ok) {
        throw new Error(joinData.error || 'Failed to join room');
      }
      this.lastMessageId = Number(joinData.lastId || 0);

      // If another peer is already in the room, initiate if our peerId is lexically greater
      const existingPeers: Array<{ peer_id: string; alias: string }> = joinData.existingPeers || [];
      if (existingPeers.length > 0) {
        if (existingPeers[0].alias) this.remoteAlias = existingPeers[0].alias;
        if (this.localPeerId > existingPeers[0].peer_id) {
          await this.initiateOffer();
        }
      }

      this.onStatus(`Room ${roomCode} open • Waiting for peer...`);
      this.startPolling();
    } catch (err) {
      this.onStatus(err instanceof Error ? err.message : 'Signaling connection error');
    }
  }

  private async fetchIceServers(): Promise<RTCIceServer[]> {
    try {
      const resp = await fetch(`${this.activeApiBase}/api/turn.php`);
      if (resp.ok) {
        const data = await resp.json();
        if (Array.isArray(data.iceServers) && data.iceServers.length > 0) {
          return data.iceServers;
        }
      }
    } catch {
      // Fallback to public STUN if turn.php unreachable
    }
    return [
      { urls: 'stun:stun.l.google.com:19302' },
      { urls: 'stun:stun1.l.google.com:19302' }
    ];
  }

  private startPolling(): void {
    this.stopPolling();
    this.pollTimer = window.setInterval(async () => {
      if (!this.activeRoomCode) return;
      try {
        const url = `${this.activeApiBase}/api/signal.php?action=poll&roomCode=${encodeURIComponent(
          this.activeRoomCode
        )}&peerId=${encodeURIComponent(this.localPeerId)}&afterId=${this.lastMessageId}`;
        const resp = await fetch(url);
        if (!resp.ok) return;
        const data = await resp.json();
        if (typeof data.lastId === 'number' && data.lastId > this.lastMessageId) {
          this.lastMessageId = data.lastId;
        }
        if (Array.isArray(data.messages)) {
          for (const msg of data.messages) {
            await this.handleSignalingMessage(msg);
          }
        }
      } catch {
        // Retry next interval
      }
    }, POLL_INTERVAL_MS);
  }

  private stopPolling(): void {
    if (this.pollTimer !== null) {
      window.clearInterval(this.pollTimer);
      this.pollTimer = null;
    }
  }

  private async handleSignalingMessage(msg: Record<string, unknown>): Promise<void> {
    const type = String(msg.type || '');
    const remotePeerId = String(msg.peerId || '');
    if (typeof msg.alias === 'string' && msg.alias.trim()) {
      this.remoteAlias = msg.alias.trim();
    }

    if (type === 'peer-joined' && remotePeerId && remotePeerId !== this.localPeerId) {
      if (this.localPeerId > remotePeerId && !this.dc) {
        await this.initiateOffer();
      }
    } else if (type === 'offer' && typeof msg.sdp === 'string') {
      await this.pc!.setRemoteDescription({ type: 'offer', sdp: msg.sdp });
      const answer = await this.pc!.createAnswer();
      await this.pc!.setLocalDescription(answer);
      await this.pushSignal({ type: 'answer', sdp: answer.sdp });
    } else if (type === 'answer' && typeof msg.sdp === 'string') {
      await this.pc?.setRemoteDescription({ type: 'answer', sdp: msg.sdp });
    } else if (type === 'ice-candidate' && typeof msg.candidate === 'string') {
      await this.pc?.addIceCandidate({
        candidate: msg.candidate,
        sdpMid: String(msg.sdpMid ?? '0'),
        sdpMLineIndex: Number(msg.sdpMLineIndex ?? 0)
      });
    } else if (type === 'peer-left') {
      this.onStatus('Peer disconnected');
    }
  }

  private async initiateOffer(): Promise<void> {
    if (!this.pc) return;
    this.dc = this.pc.createDataChannel('sharefiles-yv-data', { ordered: true });
    this.attachDataChannel(this.dc);
    const offer = await this.pc.createOffer();
    await this.pc.setLocalDescription(offer);
    await this.pushSignal({ type: 'offer', sdp: offer.sdp });
  }

  private async pushSignal(payload: Record<string, unknown>): Promise<void> {
    await fetch(`${this.activeApiBase}/api/signal.php?action=push`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({
        action: 'push',
        roomCode: this.activeRoomCode,
        peerId: this.localPeerId,
        alias: this.localAlias,
        ...payload
      })
    });
  }

  private ensurePeerConnection(iceServers: RTCIceServer[]): void {
    if (this.pc) return;
    this.pc = new RTCPeerConnection({ iceServers });
    this.pc.onicecandidate = (e) => {
      if (e.candidate) {
        this.pushSignal({
          type: 'ice-candidate',
          candidate: e.candidate.candidate,
          sdpMid: e.candidate.sdpMid,
          sdpMLineIndex: e.candidate.sdpMLineIndex
        }).catch(() => {});
      }
    };
    this.pc.ondatachannel = (e) => {
      this.dc = e.channel;
      this.attachDataChannel(this.dc);
    };
  }

  private async detectConnectionBadge(): Promise<ConnectionBadge> {
    if (!this.pc) return 'P2P Internet';
    try {
      const stats = await this.pc.getStats();
      let selectedPair: Record<string, unknown> | null = null;
      const candidates = new Map<string, Record<string, unknown>>();
      stats.forEach((report) => {
        if (report.type === 'local-candidate' || report.type === 'remote-candidate') {
          candidates.set(report.id, report);
        }
        if (report.type === 'candidate-pair' && report.nominated) {
          selectedPair = report;
        }
      });
      if (selectedPair) {
        const local = candidates.get(String((selectedPair as Record<string, unknown>).localCandidateId));
        const remote = candidates.get(String((selectedPair as Record<string, unknown>).remoteCandidateId));
        if (local?.candidateType === 'relay' || remote?.candidateType === 'relay') {
          return 'Enterprise Relay';
        }
        if (local?.candidateType === 'host' && remote?.candidateType === 'host') {
          return 'LAN Direct';
        }
      }
    } catch {
      // Ignore stats error
    }
    return 'P2P Internet';
  }

  private attachDataChannel(channel: RTCDataChannel): void {
    channel.binaryType = 'arraybuffer';
    channel.onopen = async () => {
      // Hostinger CPU protection: immediately stop PHP polling once DataChannel opens!
      this.stopPolling();
      const badge = await this.detectConnectionBadge();
      this.onStatus(`Connected (${badge})`);
      this.onPeerConnected(this.remoteAlias, badge);
    };
    channel.onmessage = async (ev) => {
      if (typeof ev.data === 'string') {
        const header = JSON.parse(ev.data) as DataChannelPacketHeader;
        await this.handleControl(header);
      } else if (ev.data instanceof ArrayBuffer) {
        await this.handleBinary(new Uint8Array(ev.data));
      }
    };
  }

  private async handleControl(header: DataChannelPacketHeader): Promise<void> {
    if (header.type === 'offer') {
      const accepted = await new Promise<boolean>((resolve) => {
        this.onIncomingOffer(header, resolve);
      });
      this.dc?.send(JSON.stringify({ type: accepted ? 'accept' : 'reject', sessionId: header.sessionId }));
      if (accepted && header.textSnippet && (!header.files || header.files.length === 0)) {
        this.onFileCompleted('Text Snippet', header.textSnippet.length, header.textSnippet);
      }
    } else if (header.type === 'accept') {
      this.acceptResolver?.(true);
    } else if (header.type === 'reject') {
      this.acceptResolver?.(false);
    } else if (header.type === 'file-start') {
      this.incomingMeta = header;
      this.receivedBytes = 0;
      this.receiveStartMs = performance.now();
      this.fallbackChunks = [];
      this.writableStream = null;
      if ('showSaveFilePicker' in window) {
        try {
          const handle = await (window as unknown as { showSaveFilePicker: (opts: unknown) => Promise<FileSystemFileHandle> }).showSaveFilePicker({
            suggestedName: header.fileName || 'download'
          });
          this.writableStream = await handle.createWritable();
        } catch {
          this.writableStream = null;
        }
      }
    } else if (header.type === 'file-end' && this.incomingMeta) {
      if (this.writableStream) {
        await this.writableStream.close();
      } else {
        const blob = new Blob(this.fallbackChunks, { type: this.incomingMeta.mimeType || 'application/octet-stream' });
        const url = URL.createObjectURL(blob);
        const a = document.createElement('a');
        a.href = url;
        a.download = this.incomingMeta.fileName || 'received_file';
        a.click();
        URL.revokeObjectURL(url);
      }
      this.onFileCompleted(this.incomingMeta.fileName || 'received_file', this.receivedBytes);
      this.incomingMeta = null;
      this.fallbackChunks = [];
      this.writableStream = null;
    }
  }

  private async handleBinary(chunk: Uint8Array): Promise<void> {
    if (!this.incomingMeta) return;
    if (this.writableStream) {
      await this.writableStream.write(chunk);
    } else {
      this.fallbackChunks.push(chunk);
    }
    this.receivedBytes += chunk.byteLength;
    const elapsedSec = Math.max(0.1, (performance.now() - this.receiveStartMs) / 1000);
    const speed = this.receivedBytes / elapsedSec;
    const total = this.incomingMeta.sizeBytes || this.receivedBytes;
    const eta = speed > 0 && total > this.receivedBytes ? (total - this.receivedBytes) / speed : 0;
    this.onProgress(this.incomingMeta.fileName || 'File', this.receivedBytes, total, speed, eta);
  }

  async sendFiles(files: StagedWebFile[], textSnippet?: string): Promise<void> {
    if (!this.dc || this.dc.readyState !== 'open') {
      throw new Error('WebRTC DataChannel is not open');
    }
    const sessionId = crypto.randomUUID();
    const metas: FileMetadataDto[] = files.map((f) => ({
      id: f.id,
      fileName: f.file.name,
      mimeType: f.file.type || 'application/octet-stream',
      sizeBytes: f.file.size,
      sha256: f.sha256,
      isFolderArchive: f.isFolderArchive
    }));

    const accepted = await new Promise<boolean>((resolve) => {
      this.acceptResolver = resolve;
      this.dc!.send(
        JSON.stringify({
          type: 'offer',
          sessionId,
          senderId: this.localPeerId,
          senderAlias: this.localAlias,
          textSnippet,
          files: metas
        } satisfies DataChannelPacketHeader)
      );
    });
    if (!accepted) throw new Error('Transfer declined by peer');

    const totalBatch = files.reduce((acc, f) => acc + f.file.size, 0);
    let sentBatch = 0;
    const startMs = performance.now();

    for (const item of files) {
      this.dc.send(
        JSON.stringify({
          type: 'file-start',
          sessionId,
          fileId: item.id,
          fileName: item.file.name,
          mimeType: item.file.type || 'application/octet-stream',
          sizeBytes: item.file.size,
          sha256: item.sha256
        } satisfies DataChannelPacketHeader)
      );

      let offset = 0;
      while (offset < item.file.size) {
        while (this.dc.bufferedAmount > 4 * 1024 * 1024) {
          await new Promise((r) => setTimeout(r, 20));
        }
        const slice = await item.file.slice(offset, offset + CHUNK_SIZE).arrayBuffer();
        this.dc.send(slice);
        offset += slice.byteLength;
        sentBatch += slice.byteLength;
        const elapsed = Math.max(0.1, (performance.now() - startMs) / 1000);
        const speed = sentBatch / elapsed;
        const eta = speed > 0 && totalBatch > sentBatch ? (totalBatch - sentBatch) / speed : 0;
        this.onProgress(item.file.name, sentBatch, totalBatch, speed, eta);
      }

      this.dc.send(JSON.stringify({ type: 'file-end', sessionId, fileId: item.id, fileName: item.file.name }));
    }
    this.dc.send(JSON.stringify({ type: 'complete', sessionId }));
  }

  disconnect(): void {
    this.stopPolling();
    if (this.activeRoomCode && this.activeApiBase) {
      fetch(`${this.activeApiBase}/api/signal.php?action=leave`, {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({
          action: 'leave',
          roomCode: this.activeRoomCode,
          peerId: this.localPeerId
        })
      }).catch(() => {});
    }
    this.dc?.close();
    this.pc?.close();
    this.dc = null;
    this.pc = null;
    this.activeRoomCode = '';
  }
}
