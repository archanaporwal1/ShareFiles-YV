<?php
declare(strict_types=1);

require_once __DIR__ . '/config.php';
applyCorsHeaders();

$method = $_SERVER['REQUEST_METHOD'] ?? 'GET';
$rawInput = file_get_contents('php://input');
$body = ($rawInput !== false && $rawInput !== '') ? (json_decode($rawInput, true) ?? []) : [];
$action = (string) ($_GET['action'] ?? $body['action'] ?? '');

if ($action === '') {
    sendJsonResponse(['error' => 'Missing signaling action'], 400);
}

$pdo = getDbConnection();

// Lightweight automatic cleanup of rooms older than 5 minutes
if ($action === 'create' || $action === 'join' || random_int(1, 10) === 1) {
    cleanupExpiredRooms($pdo);
}

function validateRoomCode(string $code): string
{
    $clean = preg_replace('/\D/', '', $code) ?? '';
    if (strlen($clean) !== 6) {
        sendJsonResponse(['error' => 'Valid 6-digit roomCode is required'], 400);
    }
    return $clean;
}

function validatePeerId(string $peerId): string
{
    $clean = trim($peerId);
    if ($clean === '' || strlen($clean) > 64) {
        sendJsonResponse(['error' => 'Valid peerId is required'], 400);
    }
    return $clean;
}

switch ($action) {
    case 'create':
    case 'join': {
        if ($method !== 'POST') {
            sendJsonResponse(['error' => 'POST required for create/join'], 405);
        }
        $roomCode = validateRoomCode((string) ($body['roomCode'] ?? ''));
        $peerId = validatePeerId((string) ($body['peerId'] ?? ''));
        $alias = substr(trim((string) ($body['alias'] ?? 'Peer')), 0, 64) ?: 'Peer';
        $platform = substr(trim((string) ($body['platform'] ?? 'web')), 0, 24) ?: 'web';

        $pdo->beginTransaction();
        try {
            $stmt = $pdo->prepare(
                'INSERT INTO pairing_rooms (room_code, creator_peer_id, created_at, expires_at)
                 VALUES (:code, :peer, UTC_TIMESTAMP(), DATE_ADD(UTC_TIMESTAMP(), INTERVAL 5 MINUTE))
                 ON DUPLICATE KEY UPDATE expires_at = DATE_ADD(UTC_TIMESTAMP(), INTERVAL 5 MINUTE)'
            );
            $stmt->execute([':code' => $roomCode, ':peer' => $peerId]);

            $peerStmt = $pdo->prepare(
                'INSERT INTO room_peers (room_code, peer_id, alias, platform, joined_at)
                 VALUES (:code, :peer, :alias, :platform, UTC_TIMESTAMP())
                 ON DUPLICATE KEY UPDATE alias = VALUES(alias), platform = VALUES(platform), joined_at = UTC_TIMESTAMP()'
            );
            $peerStmt->execute([
                ':code' => $roomCode,
                ':peer' => $peerId,
                ':alias' => $alias,
                ':platform' => $platform,
            ]);

            // Notify existing peer(s) that this peer joined
            $joinMsg = json_encode([
                'type' => 'peer-joined',
                'roomCode' => $roomCode,
                'peerId' => $peerId,
                'alias' => $alias,
                'platform' => $platform,
                'timestamp' => (int) (microtime(true) * 1000),
            ], JSON_UNESCAPED_SLASHES);

            $insertSignal = $pdo->prepare(
                'INSERT INTO signaling_messages (room_code, sender_peer_id, msg_type, payload_json, created_at)
                 VALUES (:code, :sender, :mtype, :payload, UTC_TIMESTAMP())'
            );
            $insertSignal->execute([
                ':code' => $roomCode,
                ':sender' => $peerId,
                ':mtype' => 'peer-joined',
                ':payload' => $joinMsg,
            ]);

            // Fetch existing peers already inside the room
            $existingStmt = $pdo->prepare(
                'SELECT peer_id, alias, platform FROM room_peers WHERE room_code = :code AND peer_id != :peer'
            );
            $existingStmt->execute([':code' => $roomCode, ':peer' => $peerId]);
            $existingPeers = $existingStmt->fetchAll();

            // Fetch latest cursor ID so caller does not replay old messages
            $cursorStmt = $pdo->prepare('SELECT COALESCE(MAX(id), 0) AS max_id FROM signaling_messages WHERE room_code = :code');
            $cursorStmt->execute([':code' => $roomCode]);
            $lastId = (int) ($cursorStmt->fetch()['max_id'] ?? 0);

            $pdo->commit();

            sendJsonResponse([
                'ok' => true,
                'roomCode' => $roomCode,
                'existingPeers' => $existingPeers,
                'lastId' => $lastId,
                'ttlSeconds' => 300,
            ]);
        } catch (Throwable $e) {
            if ($pdo->inTransaction()) {
                $pdo->rollBack();
            }
            sendJsonResponse(['error' => 'Failed to join room'], 500);
        }
    }

    case 'push': {
        if ($method !== 'POST') {
            sendJsonResponse(['error' => 'POST required for push'], 405);
        }
        $roomCode = validateRoomCode((string) ($body['roomCode'] ?? ''));
        $peerId = validatePeerId((string) ($body['peerId'] ?? ''));
        $msgType = substr(trim((string) ($body['type'] ?? '')), 0, 32);
        if (!in_array($msgType, ['offer', 'answer', 'ice-candidate'], true)) {
            sendJsonResponse(['error' => 'Unsupported signaling type'], 400);
        }

        // Refresh room expiry (+5 mins) while active signaling is underway
        $pdo->prepare('UPDATE pairing_rooms SET expires_at = DATE_ADD(UTC_TIMESTAMP(), INTERVAL 5 MINUTE) WHERE room_code = :code')
            ->execute([':code' => $roomCode]);

        $payload = json_encode([
            'type' => $msgType,
            'roomCode' => $roomCode,
            'peerId' => $peerId,
            'alias' => $body['alias'] ?? null,
            'targetPeerId' => $body['targetPeerId'] ?? null,
            'sdp' => $body['sdp'] ?? null,
            'candidate' => $body['candidate'] ?? null,
            'sdpMid' => $body['sdpMid'] ?? null,
            'sdpMLineIndex' => $body['sdpMLineIndex'] ?? null,
            'timestamp' => (int) (microtime(true) * 1000),
        ], JSON_UNESCAPED_SLASHES);

        $stmt = $pdo->prepare(
            'INSERT INTO signaling_messages (room_code, sender_peer_id, target_peer_id, msg_type, payload_json, created_at)
             VALUES (:code, :sender, :target, :mtype, :payload, UTC_TIMESTAMP())'
        );
        $stmt->execute([
            ':code' => $roomCode,
            ':sender' => $peerId,
            ':target' => $body['targetPeerId'] ?? null,
            ':mtype' => $msgType,
            ':payload' => $payload,
        ]);

        sendJsonResponse(['ok' => true, 'id' => (int) $pdo->lastInsertId()]);
    }

    case 'poll': {
        $roomCode = validateRoomCode((string) ($_GET['roomCode'] ?? $body['roomCode'] ?? ''));
        $peerId = validatePeerId((string) ($_GET['peerId'] ?? $body['peerId'] ?? ''));
        $afterId = max(0, (int) ($_GET['afterId'] ?? $body['afterId'] ?? 0));

        $stmt = $pdo->prepare(
            'SELECT id, payload_json
             FROM signaling_messages
             WHERE room_code = :code
               AND sender_peer_id != :peer
               AND (target_peer_id IS NULL OR target_peer_id = :target)
               AND id > :after_id
             ORDER BY id ASC
             LIMIT 50'
        );
        $stmt->execute([
            ':code' => $roomCode,
            ':peer' => $peerId,
            ':target' => $peerId,
            ':after_id' => $afterId,
        ]);

        $rows = $stmt->fetchAll();
        $messages = [];
        $maxId = $afterId;
        foreach ($rows as $row) {
            $id = (int) $row['id'];
            if ($id > $maxId) {
                $maxId = $id;
            }
            $decoded = json_decode((string) $row['payload_json'], true);
            if (is_array($decoded)) {
                $messages[] = $decoded;
            }
        }

        sendJsonResponse([
            'ok' => true,
            'roomCode' => $roomCode,
            'lastId' => $maxId,
            'messages' => $messages,
        ]);
    }

    case 'leave': {
        $roomCode = validateRoomCode((string) ($body['roomCode'] ?? $_GET['roomCode'] ?? ''));
        $peerId = validatePeerId((string) ($body['peerId'] ?? $_GET['peerId'] ?? ''));

        $pdo->prepare('DELETE FROM room_peers WHERE room_code = :code AND peer_id = :peer')
            ->execute([':code' => $roomCode, ':peer' => $peerId]);

        $leaveMsg = json_encode([
            'type' => 'peer-left',
            'roomCode' => $roomCode,
            'peerId' => $peerId,
            'timestamp' => (int) (microtime(true) * 1000),
        ], JSON_UNESCAPED_SLASHES);

        $pdo->prepare(
            'INSERT INTO signaling_messages (room_code, sender_peer_id, msg_type, payload_json, created_at)
             VALUES (:code, :sender, :mtype, :payload, UTC_TIMESTAMP())'
        )->execute([
            ':code' => $roomCode,
            ':sender' => $peerId,
            ':mtype' => 'peer-left',
            ':payload' => $leaveMsg,
        ]);

        $countStmt = $pdo->prepare('SELECT COUNT(*) AS cnt FROM room_peers WHERE room_code = :code');
        $countStmt->execute([':code' => $roomCode]);
        if ((int) ($countStmt->fetch()['cnt'] ?? 0) === 0) {
            $pdo->prepare('DELETE FROM pairing_rooms WHERE room_code = :code')->execute([':code' => $roomCode]);
        }

        sendJsonResponse(['ok' => true]);
    }

    default:
        sendJsonResponse(['error' => 'Unknown action'], 400);
}
