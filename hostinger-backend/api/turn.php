<?php
declare(strict_types=1);

require_once __DIR__ . '/config.php';
applyCorsHeaders();

$cfg = loadAppConfig();

$iceServers = [
    ['urls' => 'stun:stun.l.google.com:19302'],
    ['urls' => 'stun:stun1.l.google.com:19302'],
];

// Option A: Fetch short-lived TURN credentials from external provider using server-side API key
if ($cfg['turn_provider_url'] !== '' && $cfg['turn_api_key'] !== '') {
    $ch = curl_init($cfg['turn_provider_url'] . urlencode($cfg['turn_api_key']));
    if ($ch !== false) {
        curl_setopt_array($ch, [
            CURLOPT_RETURNTRANSFER => true,
            CURLOPT_TIMEOUT => 5,
            CURLOPT_HTTPHEADER => ['Accept: application/json'],
        ]);
        $raw = curl_exec($ch);
        $httpCode = (int) curl_getinfo($ch, CURLINFO_HTTP_CODE);
        curl_close($ch);

        if ($raw !== false && $httpCode >= 200 && $httpCode < 300) {
            $decoded = json_decode($raw, true);
            if (is_array($decoded)) {
                $providerServers = $decoded['iceServers'] ?? $decoded;
                if (is_array($providerServers) && count($providerServers) > 0) {
                    $iceServers = $providerServers;
                }
            }
        }
    }
} elseif ($cfg['coturn_host'] !== '' && $cfg['coturn_hmac_secret'] !== '') {
    // Option B: Generate ephemeral coturn HMAC-SHA1 credentials (TCP/TLS port 443 fallback)
    $expiry = time() + max(300, $cfg['turn_ttl_seconds']);
    $username = $expiry . ':sharefiles_yv';
    $credential = base64_encode(hash_hmac('sha1', $username, $cfg['coturn_hmac_secret'], true));
    $host = $cfg['coturn_host'];

    $iceServers[] = [
        'urls' => [
            "turn:{$host}:3478?transport=udp",
            "turn:{$host}:443?transport=tcp",
            "turns:{$host}:443?transport=tcp",
        ],
        'username' => $username,
        'credential' => $credential,
    ];
}

sendJsonResponse([
    'ok' => true,
    'ttlSeconds' => $cfg['turn_ttl_seconds'],
    'iceServers' => $iceServers,
]);
