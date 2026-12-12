<?php
declare(strict_types=1);

/**
 * ShareFiles-YV Hostinger PHP 8.x Configuration & Helpers
 */

function loadAppConfig(): array
{
    static $config = null;
    if ($config !== null) {
        return $config;
    }

    $localPath = __DIR__ . '/config.local.php';
    $local = file_exists($localPath) ? (require $localPath) : [];

    $config = [
        'db_host' => getenv('SF_DB_HOST') ?: ($local['db_host'] ?? '127.0.0.1'),
        'db_name' => getenv('SF_DB_NAME') ?: ($local['db_name'] ?? ''),
        'db_user' => getenv('SF_DB_USER') ?: ($local['db_user'] ?? ''),
        'db_pass' => getenv('SF_DB_PASS') ?: ($local['db_pass'] ?? ''),
        'turn_provider_url' => getenv('SF_TURN_PROVIDER_URL') ?: ($local['turn_provider_url'] ?? ''),
        'turn_api_key' => getenv('SF_TURN_API_KEY') ?: ($local['turn_api_key'] ?? ''),
        'coturn_host' => getenv('SF_COTURN_HOST') ?: ($local['coturn_host'] ?? ''),
        'coturn_hmac_secret' => getenv('SF_COTURN_HMAC_SECRET') ?: ($local['coturn_hmac_secret'] ?? ''),
        'turn_ttl_seconds' => (int) (getenv('SF_TURN_TTL') ?: ($local['turn_ttl_seconds'] ?? 3600)),
        'cors_origin' => getenv('SF_CORS_ORIGIN') ?: ($local['cors_origin'] ?? '*'),
    ];

    return $config;
}

function applyCorsHeaders(): void
{
    $cfg = loadAppConfig();
    header('Content-Type: application/json; charset=utf-8');
    header('Cache-Control: no-store, no-cache, must-revalidate, max-age=0');
    header('Access-Control-Allow-Origin: ' . $cfg['cors_origin']);
    header('Access-Control-Allow-Methods: GET, POST, OPTIONS');
    header('Access-Control-Allow-Headers: Content-Type, Authorization');

    if (($_SERVER['REQUEST_METHOD'] ?? 'GET') === 'OPTIONS') {
        http_response_code(204);
        exit;
    }
}

function sendJsonResponse(array $payload, int $statusCode = 200): never
{
    http_response_code($statusCode);
    echo json_encode($payload, JSON_UNESCAPED_SLASHES | JSON_UNESCAPED_UNICODE);
    exit;
}

function getDbConnection(): PDO
{
    static $pdo = null;
    if ($pdo instanceof PDO) {
        return $pdo;
    }

    $cfg = loadAppConfig();
    if ($cfg['db_name'] === '' || $cfg['db_user'] === '') {
        sendJsonResponse(['error' => 'Database credentials not configured in api/config.local.php'], 500);
    }

    $dsn = sprintf('mysql:host=%s;dbname=%s;charset=utf8mb4', $cfg['db_host'], $cfg['db_name']);
    $pdo = new PDO($dsn, $cfg['db_user'], $cfg['db_pass'], [
        PDO::ATTR_ERRMODE => PDO::ERRMODE_EXCEPTION,
        PDO::ATTR_DEFAULT_FETCH_MODE => PDO::FETCH_ASSOC,
        PDO::ATTR_EMULATE_PREPARES => false,
    ]);
    return $pdo;
}

/**
 * Deletes expired rooms (> 5 minutes old). Cascading FK removes room_peers and signaling_messages.
 */
function cleanupExpiredRooms(PDO $pdo): void
{
    $pdo->exec('DELETE FROM pairing_rooms WHERE expires_at < UTC_TIMESTAMP()');
}
