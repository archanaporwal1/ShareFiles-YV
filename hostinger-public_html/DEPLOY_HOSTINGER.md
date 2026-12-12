# Deploying ShareFiles-YV on Hostinger Shared Hosting

## Option 1: Zero-Build Instant Upload (Recommended)
Upload **all files inside `hostinger-public_html/`** directly into your Hostinger `public_html/` folder via File Manager or FTP:

```
public_html/
├── index.html
├── styles.css
├── app.js
├── privacy.html
├── terms.html
├── manifest.json
├── sw.js
├── robots.txt
├── .htaccess
├── schema.sql               (blocked from HTTP access via .htaccess)
├── assets/
│   └── icon.svg
└── api/
    ├── config.php           (blocked from HTTP access via .htaccess)
    ├── config.local.php     (create from config.local.example.php)
    ├── signal.php
    ├── turn.php
    └── health.php
```

### Database & TURN Setup (3 Steps)
1. In **Hostinger hPanel -> Databases -> Management**, create a MySQL database and user, then import `schema.sql` via **phpMyAdmin**.
2. In `public_html/api/`, duplicate `config.local.example.php` as `config.local.php` and fill in `db_name`, `db_user`, `db_pass`, plus your TURN provider API key or `coturn` HMAC secret.
3. Visit `https://yourdomain.com/api/health.php` in your browser to verify `"ok": true`.

## Option 2: Built React/Vite PWA (`web-app/`)
If you prefer the React/Vite codebase in `web-app/`:
1. Run `cd web-app && npm install && npm run build`.
2. Upload the contents of `web-app/dist/` plus `hostinger-backend/api/` and `hostinger-backend/.htaccess` into `public_html/`.
