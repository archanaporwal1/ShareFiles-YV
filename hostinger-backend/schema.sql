-- ShareFiles-YV Hostinger MySQL 8.x Schema
-- Automatically expires pairing rooms after 5 minutes to keep shared hosting lightweight.

CREATE TABLE IF NOT EXISTS pairing_rooms (
    room_code CHAR(6) NOT NULL PRIMARY KEY,
    creator_peer_id VARCHAR(64) NOT NULL,
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    expires_at DATETIME NOT NULL,
    INDEX idx_rooms_expires (expires_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS room_peers (
    room_code CHAR(6) NOT NULL,
    peer_id VARCHAR(64) NOT NULL,
    alias VARCHAR(64) NOT NULL DEFAULT 'Peer',
    platform VARCHAR(24) NOT NULL DEFAULT 'web',
    joined_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (room_code, peer_id),
    CONSTRAINT fk_room_peers_room
        FOREIGN KEY (room_code) REFERENCES pairing_rooms(room_code)
        ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS signaling_messages (
    id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT PRIMARY KEY,
    room_code CHAR(6) NOT NULL,
    sender_peer_id VARCHAR(64) NOT NULL,
    target_peer_id VARCHAR(64) DEFAULT NULL,
    msg_type VARCHAR(32) NOT NULL,
    payload_json MEDIUMTEXT NOT NULL,
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    INDEX idx_signal_room_id (room_code, id),
    CONSTRAINT fk_signal_room
        FOREIGN KEY (room_code) REFERENCES pairing_rooms(room_code)
        ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
