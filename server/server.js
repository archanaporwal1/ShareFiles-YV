const http = require('http');
const { WebSocketServer, WebSocket } = require('ws');

const PORT = process.env.PORT || 443;
const ROOM_TTL_MS = 30 * 60 * 1000;
const HEARTBEAT_TIMEOUT_MS = 65 * 1000;

/** @type {Map<string, Map<string, { ws: WebSocket, peerId: string, alias: string, platform: string }>>} */
const rooms = new Map();

const server = http.createServer((req, res) => {
  if (req.url === '/health') {
    res.writeHead(200, { 'Content-Type': 'application/json' });
    res.end(JSON.stringify({ status: 'ok', rooms: rooms.size, service: 'ShareFiles-YV Signaling' }));
    return;
  }
  res.writeHead(200, { 'Content-Type': 'text/plain' });
  res.end('ShareFiles-YV Signaling Server');
});

const wss = new WebSocketServer({ server });

function sendJson(ws, payload) {
  if (ws.readyState === WebSocket.OPEN) {
    ws.send(JSON.stringify(payload));
  }
}

wss.on('connection', (ws) => {
  ws.isAlive = true;
  ws.lastSeen = Date.now();
  ws.roomCode = null;
  ws.peerId = null;

  ws.on('pong', () => {
    ws.isAlive = true;
    ws.lastSeen = Date.now();
  });

  ws.on('message', (raw) => {
    ws.isAlive = true;
    ws.lastSeen = Date.now();
    let msg;
    try {
      msg = JSON.parse(raw.toString('utf8'));
    } catch {
      return;
    }

    const { type, roomCode, peerId, alias, platform } = msg;

    if (type === 'heartbeat') {
      sendJson(ws, { type: 'heartbeat-ack', timestamp: Date.now() });
      return;
    }

    if (type === 'join') {
      if (!roomCode || !/^\d{6}$/.test(String(roomCode)) || !peerId) {
        sendJson(ws, { type: 'error', message: 'Valid 6-digit roomCode and peerId required' });
        return;
      }

      const code = String(roomCode);
      ws.roomCode = code;
      ws.peerId = peerId;

      if (!rooms.has(code)) {
        rooms.set(code, new Map());
      }
      const room = rooms.get(code);
      room.set(peerId, { ws, peerId, alias: alias || 'Peer', platform: platform || 'web' });

      // Notify existing peers in the room and inform the joiner about existing peers
      for (const [otherId, peer] of room.entries()) {
        if (otherId !== peerId) {
          sendJson(peer.ws, {
            type: 'peer-joined',
            roomCode: code,
            peerId,
            alias: alias || 'Peer',
            platform: platform || 'web',
            timestamp: Date.now()
          });
          sendJson(ws, {
            type: 'peer-joined',
            roomCode: code,
            peerId: peer.peerId,
            alias: peer.alias,
            platform: peer.platform,
            timestamp: Date.now()
          });
        }
      }
      return;
    }

    // Relay offer, answer, and ice-candidate messages inside the room
    if (type === 'offer' || type === 'answer' || type === 'ice-candidate') {
      const code = ws.roomCode || String(roomCode || '');
      const room = rooms.get(code);
      if (!room) return;

      for (const [otherId, peer] of room.entries()) {
        if (otherId !== ws.peerId && (!msg.targetPeerId || msg.targetPeerId === otherId)) {
          sendJson(peer.ws, {
            ...msg,
            roomCode: code,
            peerId: ws.peerId,
            timestamp: Date.now()
          });
        }
      }
    }
  });

  ws.on('close', () => {
    if (ws.roomCode && ws.peerId) {
      const room = rooms.get(ws.roomCode);
      if (room) {
        room.delete(ws.peerId);
        for (const peer of room.values()) {
          sendJson(peer.ws, {
            type: 'peer-left',
            roomCode: ws.roomCode,
            peerId: ws.peerId,
            timestamp: Date.now()
          });
        }
        if (room.size === 0) {
          rooms.delete(ws.roomCode);
        }
      }
    }
  });
});

// Corporate proxy keep-alive & stale socket reaper
const interval = setInterval(() => {
  const now = Date.now();
  wss.clients.forEach((ws) => {
    if (!ws.isAlive || now - ws.lastSeen > HEARTBEAT_TIMEOUT_MS) {
      ws.terminate();
      return;
    }
    ws.isAlive = false;
    ws.ping();
  });
}, 25000);

wss.on('close', () => clearInterval(interval));

server.listen(PORT, () => {
  console.log(`ShareFiles-YV WebSocket Signaling Server listening on port ${PORT}`);
});
