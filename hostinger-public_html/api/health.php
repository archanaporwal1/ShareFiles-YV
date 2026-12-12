<?php
declare(strict_types=1);

require_once __DIR__ . '/config.php';
applyCorsHeaders();

$cfg = loadAppConfig();
$dbConnected = false;
$tablesReady = false;
$dbMessage = 'Not configured';

if ($cfg['db_name'] !== '' && $cfg['db_user'] !== '') {
    try {
        $dsn = sprintf('mysql:host=%s;dbname=%s;charset=utf8mb4', $cfg['db_host'], $cfg['db_name']);
        $pdo = new PDO($dsn, $cfg['db_user'], $cfg['db_pass'], [
            PDO::ATTR_ERRMODE => PDO::ERRMODE_EXCEPTION,
            PDO::ATTR_DEFAULT_FETCH_MODE => PDO::FETCH_ASSOC,
        ]);
        $dbConnected = true;

        $check = $pdo->query("SHOW TABLES LIKE 'pairing_rooms'")->fetchAll();
        $tablesReady = count($check) > 0;
        $dbMessage = $tablesReady ? 'Connected and schema ready' : 'Connected, run schema.sql in phpMyAdmin';
    } catch (Throwable $e) {
        $dbMessage = 'Database connection failed — verify api/config.local.php credentials';
    }
}

$turnMode = 'public-stun-only';
if ($cfg['turn_provider_url'] !== '' && $cfg['turn_api_key'] !== '') {
    $turnMode = 'external-turn-rest-proxy';
} elseif ($cfg['coturn_host'] !== '' && $cfg['coturn_hmac_secret'] !== '') {
    $turnMode = 'coturn-hmac-443';
}

sendJsonResponse([
    'ok' => $dbConnected && $tablesReady,
    'service' => 'ShareFiles-YV Hostinger PHP Signaling',
    'phpVersion' => PHP_VERSION,
    'dbConnected' => $dbConnected,
    'tablesReady' => $tablesReady,
    'databaseStatus' => $dbMessage,
    'turnMode' => $turnMode,
    'timestampUtc' => gmdate('c'),
]);
