<?php
declare(strict_types=1);

// Copy this file to config.local.php on Hostinger and fill in your real credentials.
// config.local.php is ignored by git and blocked from HTTP access via .htaccess.

return [
    'db_host' => '127.0.0.1',
    'db_name' => 'u123456789_sharefiles_yv',
    'db_user' => 'u123456789_sf_user',
    'db_pass' => 'REPLACE_WITH_HOSTINGER_MYSQL_PASSWORD',

    // Option A: Metered.ca / Cloudflare TURN REST API (kept hidden server-side)
    'turn_provider_url' => '', // e.g. https://yourapp.metered.live/api/v1/turn/credentials?apiKey=
    'turn_api_key' => '',

    // Option B: Self-hosted coturn HMAC-SHA1 ephemeral credentials
    'coturn_host' => '', // e.g. turn.yourview.in
    'coturn_hmac_secret' => '',
    'turn_ttl_seconds' => 3600,

    // Allowed frontend origin (or '*' for Android + PWA cross-origin)
    'cors_origin' => '*',
];
