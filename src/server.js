const fs = require('node:fs');
const http = require('node:http');
const path = require('node:path');
const { URL } = require('node:url');
const { initDb } = require('./db');
const {
  hashPassword,
  verifyPassword,
  validatePasswordStrength,
  createSessionCookies,
  getSessionUser,
  verifyCsrf,
  clearSessionCookies,
} = require('./auth');

const PUBLIC_DIR = path.join(__dirname, '..', 'public');
const MAX_BODY_BYTES = 64 * 1024;
const USERNAME_RE = /^[a-zA-Z0-9_.-]{3,32}$/;
const DATE_RE = /^\d{4}-\d{2}-\d{2}$/;

const SECURITY_HEADERS = {
  'X-Content-Type-Options': 'nosniff',
  'X-Frame-Options': 'DENY',
  'Referrer-Policy': 'strict-origin-when-cross-origin',
  'Permissions-Policy': 'camera=(), microphone=(), geolocation=()',
  'Content-Security-Policy': [
    "default-src 'self'",
    "script-src 'self' 'unsafe-inline' https://cdn.tailwindcss.com",
    "style-src 'self' 'unsafe-inline' https://fonts.googleapis.com",
    "font-src 'self' https://fonts.gstatic.com",
    "img-src 'self' data:",
    "connect-src 'self'",
    "frame-ancestors 'none'",
  ].join('; '),
};

const MIME_TYPES = {
  '.html': 'text/html; charset=utf-8',
  '.js': 'application/javascript; charset=utf-8',
  '.css': 'text/css; charset=utf-8',
  '.json': 'application/json; charset=utf-8',
  '.jpg': 'image/jpeg',
  '.jpeg': 'image/jpeg',
  '.png': 'image/png',
  '.svg': 'image/svg+xml',
  '.ico': 'image/x-icon',
};

/**
 * Simple sliding-window rate limiter keyed by client IP + route bucket.
 */
function createRateLimiter({ windowMs = 60_000, maxAttempts = 20 } = {}) {
  const hits = new Map();
  return function check(key) {
    const now = Date.now();
    if (hits.size > 1000) {
      for (const [k, timestamps] of hits) {
        if (timestamps.every((ts) => now - ts >= windowMs)) {
          hits.delete(k);
        }
      }
    }
    const recent = (hits.get(key) || []).filter((ts) => now - ts < windowMs);
    if (recent.length >= maxAttempts) {
      const retryAfterSec = Math.ceil((windowMs - (now - recent[0])) / 1000);
      hits.set(key, recent);
      return { allowed: false, retryAfterSec };
    }
    recent.push(now);
    hits.set(key, recent);
    return { allowed: true, retryAfterSec: 0 };
  };
}

function sendJson(res, statusCode, payload, extraHeaders = {}) {
  const body = JSON.stringify(payload);
  res.writeHead(statusCode, {
    ...SECURITY_HEADERS,
    'Content-Type': 'application/json; charset=utf-8',
    'Cache-Control': 'no-store',
    ...extraHeaders,
  });
  res.end(body);
}

function readJsonBody(req) {
  return new Promise((resolve, reject) => {
    let size = 0;
    const chunks = [];
    req.on('data', (chunk) => {
      size += chunk.length;
      if (size > MAX_BODY_BYTES) {
        reject(Object.assign(new Error('Request body too large.'), { statusCode: 413 }));
        req.destroy();
        return;
      }
      chunks.push(chunk);
    });
    req.on('end', () => {
      if (chunks.length === 0) {
        resolve({});
        return;
      }
      try {
        resolve(JSON.parse(Buffer.concat(chunks).toString('utf8')));
      } catch {
        reject(Object.assign(new Error('Invalid JSON payload.'), { statusCode: 400 }));
      }
    });
    req.on('error', reject);
  });
}

function parseExpenseInput(body, partial = false) {
  const out = {};

  if (!partial || body.title !== undefined) {
    const title = typeof body.title === 'string' ? body.title.trim() : '';
    if (!title || title.length > 120) {
      return { error: 'Title is required and must be 120 characters or less.' };
    }
    out.title = title;
  }

  if (!partial || body.amount !== undefined) {
    const amount = Number(body.amount);
    if (!Number.isFinite(amount) || amount <= 0 || amount > 10000000) {
      return { error: 'Amount must be a positive number.' };
    }
    const cents = Math.round(amount * 100);
    if (cents <= 0) {
      return { error: 'Amount must be at least $0.01.' };
    }
    out.amount_cents = cents;
  }

  if (!partial || body.category !== undefined) {
    const category = typeof body.category === 'string' ? body.category.trim() : '';
    if (!category || category.length > 40) {
      return { error: 'Category is required.' };
    }
    out.category = category;
  }

  if (!partial || body.expense_date !== undefined) {
    const date = typeof body.expense_date === 'string' ? body.expense_date.trim() : '';
    if (!DATE_RE.test(date) || Number.isNaN(Date.parse(date))) {
      return { error: 'Date must be a valid YYYY-MM-DD date.' };
    }
    out.expense_date = date;
  }

  if (!partial || body.notes !== undefined) {
    const notes = typeof body.notes === 'string' ? body.notes.trim() : '';
    if (notes.length > 500) {
      return { error: 'Notes must be 500 characters or less.' };
    }
    out.notes = notes;
  }

  return { data: out };
}

function serveStaticFile(res, pathname) {
  const relPath = pathname === '/' ? 'index.html' : pathname.replace(/^\/+/, '');
  const resolved = path.resolve(PUBLIC_DIR, relPath);
  if (!resolved.startsWith(PUBLIC_DIR)) {
    res.writeHead(403, SECURITY_HEADERS);
    res.end('Forbidden');
    return;
  }

  fs.stat(resolved, (err, stat) => {
    if (err || !stat.isFile()) {
      res.writeHead(404, { ...SECURITY_HEADERS, 'Content-Type': 'text/plain; charset=utf-8' });
      res.end('Not found');
      return;
    }
    const ext = path.extname(resolved).toLowerCase();
    res.writeHead(200, {
      ...SECURITY_HEADERS,
      'Content-Type': MIME_TYPES[ext] || 'application/octet-stream',
    });
    fs.createReadStream(resolved).pipe(res);
  });
}

function isSameOrigin(req) {
  const origin = req.headers.origin;
  if (!origin) return true;
  try {
    const parsed = new URL(origin);
    return parsed.host === req.headers.host;
  } catch {
    return false;
  }
}

/**
 * Creates the ExpenseFlow HTTP server and backing PostgreSQL pool.
 * @param {{ connectionString?: string, pool?: import('pg').Pool, authRateLimit?: { windowMs?: number, maxAttempts?: number } }} [options]
 */
async function createApp(options = {}) {
  const db = await initDb({ connectionString: options.connectionString, pool: options.pool });
  const checkAuthRate = createRateLimiter(
    options.authRateLimit || { windowMs: 60_000, maxAttempts: 20 }
  );

  const server = http.createServer(async (req, res) => {
    const url = new URL(req.url || '/', 'http://localhost');
    const pathname = url.pathname;
    const method = (req.method || 'GET').toUpperCase();
    const clientIp = req.socket?.remoteAddress || 'unknown';

    try {
      if (pathname === '/api/health' && method === 'GET') {
        await db.query('SELECT 1');
        return sendJson(res, 200, { ok: true, database: 'postgres' });
      }

      if (pathname.startsWith('/api/') && !['GET', 'HEAD', 'OPTIONS'].includes(method)) {
        if (!isSameOrigin(req)) {
          return sendJson(res, 403, { error: 'Cross-origin request blocked.' });
        }
      }

      // --- Auth routes ---
      if (pathname === '/api/auth/register' && method === 'POST') {
        const rate = checkAuthRate(`register:${clientIp}`);
        if (!rate.allowed) {
          return sendJson(
            res,
            429,
            { error: 'Too many registration attempts. Please try again shortly.' },
            { 'Retry-After': String(rate.retryAfterSec) }
          );
        }

        const body = await readJsonBody(req);
        const username = typeof body.username === 'string' ? body.username.trim() : '';
        const password = typeof body.password === 'string' ? body.password : '';
        const confirm = typeof body.confirm_password === 'string' ? body.confirm_password : '';

        if (!USERNAME_RE.test(username)) {
          return sendJson(res, 400, {
            error: 'Username must be 3-32 characters (letters, numbers, _, ., -).',
          });
        }
        const pwErr = validatePasswordStrength(password);
        if (pwErr) {
          return sendJson(res, 400, { error: pwErr });
        }
        if (password !== confirm) {
          return sendJson(res, 400, {
            error: 'Passwords do not match. Please re-enter them.',
          });
        }

        const existingRes = await db.query(
          'SELECT id FROM users WHERE LOWER(username) = LOWER($1)',
          [username]
        );
        if (existingRes.rows.length > 0) {
          return sendJson(res, 409, { error: 'That username is already taken.' });
        }

        const passwordHash = hashPassword(password);
        const insertRes = await db.query(
          'INSERT INTO users (username, password_hash) VALUES ($1, $2) RETURNING id, username',
          [username, passwordHash]
        );

        const createdUser = insertRes.rows[0];
        const cookies = await createSessionCookies(db, Number(createdUser.id), false, req);
        return sendJson(
          res,
          201,
          { user: { id: Number(createdUser.id), username: createdUser.username } },
          { 'Set-Cookie': cookies }
        );
      }

      if (pathname === '/api/auth/login' && method === 'POST') {
        const rate = checkAuthRate(`login:${clientIp}`);
        if (!rate.allowed) {
          return sendJson(
            res,
            429,
            { error: 'Too many sign-in attempts. Please wait a moment and try again.' },
            { 'Retry-After': String(rate.retryAfterSec) }
          );
        }

        const body = await readJsonBody(req);
        const username = typeof body.username === 'string' ? body.username.trim() : '';
        const password = typeof body.password === 'string' ? body.password : '';
        const remember = Boolean(body.remember);

        if (!username || !password) {
          return sendJson(res, 400, {
            error: 'Please enter both your username and password.',
          });
        }

        const userRes = await db.query(
          'SELECT id, username, password_hash FROM users WHERE LOWER(username) = LOWER($1)',
          [username]
        );
        const user = userRes.rows[0];

        if (!user || !verifyPassword(password, user.password_hash)) {
          return sendJson(res, 401, { error: 'Invalid username or password.' });
        }

        const cookies = await createSessionCookies(db, Number(user.id), remember, req);
        return sendJson(
          res,
          200,
          { user: { id: Number(user.id), username: user.username } },
          { 'Set-Cookie': cookies }
        );
      }

      if (pathname === '/api/auth/logout' && method === 'POST') {
        const user = await getSessionUser(db, req);
        if (user && !verifyCsrf(req)) {
          return sendJson(res, 403, { error: 'Invalid or missing CSRF token.' });
        }
        const cookies = await clearSessionCookies(db, req);
        return sendJson(res, 200, { ok: true }, { 'Set-Cookie': cookies });
      }

      if (pathname === '/api/auth/me' && method === 'GET') {
        const user = await getSessionUser(db, req);
        if (!user) {
          return sendJson(res, 401, { error: 'Not authenticated.' });
        }
        return sendJson(res, 200, {
          user: {
            id: user.id,
            username: user.username,
            monthly_budget_cents: user.monthlyBudgetCents,
          },
        });
      }

      if (pathname === '/api/auth/budget' && method === 'PATCH') {
        const user = await getSessionUser(db, req);
        if (!user) {
          return sendJson(res, 401, { error: 'Authentication required.' });
        }
        if (!verifyCsrf(req)) {
          return sendJson(res, 403, { error: 'Invalid or missing CSRF token.' });
        }
        const body = await readJsonBody(req);
        const amount = Number(body.monthly_budget);
        if (!Number.isFinite(amount) || amount <= 0 || amount > 10000000) {
          return sendJson(res, 400, { error: 'Monthly budget must be a positive number.' });
        }
        const cents = Math.round(amount * 100);
        await db.query('UPDATE users SET monthly_budget_cents = $1 WHERE id = $2', [cents, user.id]);
        return sendJson(res, 200, { monthly_budget_cents: cents });
      }

      if (pathname === '/api/auth/change-password' && method === 'POST') {
        const rate = checkAuthRate(`change-password:${clientIp}`);
        if (!rate.allowed) {
          return sendJson(
            res,
            429,
            { error: 'Too many password change attempts. Please try again shortly.' },
            { 'Retry-After': String(rate.retryAfterSec) }
          );
        }
        const user = await getSessionUser(db, req);
        if (!user) {
          return sendJson(res, 401, { error: 'Authentication required.' });
        }
        if (!verifyCsrf(req)) {
          return sendJson(res, 403, { error: 'Invalid or missing CSRF token.' });
        }

        const body = await readJsonBody(req);
        const currentPassword = typeof body.current_password === 'string' ? body.current_password : '';
        const newPassword = typeof body.new_password === 'string' ? body.new_password : '';
        const confirmPassword = typeof body.confirm_password === 'string' ? body.confirm_password : '';

        const rowRes = await db.query('SELECT password_hash FROM users WHERE id = $1', [user.id]);
        const row = rowRes.rows[0];
        if (!row || !verifyPassword(currentPassword, row.password_hash)) {
          return sendJson(res, 401, { error: 'Current password is incorrect.' });
        }

        const pwErr = validatePasswordStrength(newPassword);
        if (pwErr) {
          return sendJson(res, 400, { error: pwErr });
        }
        if (newPassword !== confirmPassword) {
          return sendJson(res, 400, { error: 'New passwords do not match.' });
        }

        await db.query('UPDATE users SET password_hash = $1 WHERE id = $2', [
          hashPassword(newPassword),
          user.id,
        ]);
        await db.query('DELETE FROM sessions WHERE user_id = $1 AND token_hash != $2', [
          user.id,
          user.tokenHash,
        ]);

        return sendJson(res, 200, { ok: true });
      }

      if (pathname === '/api/auth/sessions' && method === 'GET') {
        const user = await getSessionUser(db, req);
        if (!user) {
          return sendJson(res, 401, { error: 'Authentication required.' });
        }
        const { rows } = await db.query(
          `SELECT token_hash, session_id, user_agent, ip_address, expires_at, created_at
           FROM sessions WHERE user_id = $1 AND expires_at > $2
           ORDER BY created_at DESC`,
          [user.id, Date.now()]
        );
        return sendJson(res, 200, {
          sessions: rows.map((r) => ({
            id: r.session_id || r.token_hash.slice(0, 12),
            current: r.token_hash === user.tokenHash,
            user_agent: r.user_agent || '',
            ip_address: r.ip_address || '',
            created_at: r.created_at,
            expires_at: Number(r.expires_at),
          })),
        });
      }

      if (pathname === '/api/auth/sessions' && method === 'DELETE') {
        const user = await getSessionUser(db, req);
        if (!user) {
          return sendJson(res, 401, { error: 'Authentication required.' });
        }
        if (!verifyCsrf(req)) {
          return sendJson(res, 403, { error: 'Invalid or missing CSRF token.' });
        }
        const result = await db.query(
          'DELETE FROM sessions WHERE user_id = $1 AND token_hash != $2',
          [user.id, user.tokenHash]
        );
        return sendJson(res, 200, { ok: true, revoked: result.rowCount || 0 });
      }

      const sessionIdMatch = pathname.match(/^\/api\/auth\/sessions\/([a-zA-Z0-9-]+)$/);
      if (sessionIdMatch && method === 'DELETE') {
        const user = await getSessionUser(db, req);
        if (!user) {
          return sendJson(res, 401, { error: 'Authentication required.' });
        }
        if (!verifyCsrf(req)) {
          return sendJson(res, 403, { error: 'Invalid or missing CSRF token.' });
        }
        const targetId = sessionIdMatch[1];
        const targetRes = await db.query(
          'SELECT token_hash FROM sessions WHERE user_id = $1 AND session_id = $2',
          [user.id, targetId]
        );
        const target = targetRes.rows[0];
        if (!target) {
          return sendJson(res, 404, { error: 'Session not found.' });
        }
        if (target.token_hash === user.tokenHash) {
          const cookies = await clearSessionCookies(db, req);
          return sendJson(res, 200, { ok: true, currentRevoked: true }, { 'Set-Cookie': cookies });
        }
        await db.query('DELETE FROM sessions WHERE user_id = $1 AND token_hash = $2', [
          user.id,
          target.token_hash,
        ]);
        return sendJson(res, 200, { ok: true, currentRevoked: false });
      }

      if (pathname === '/api/auth/account' && method === 'DELETE') {
        const user = await getSessionUser(db, req);
        if (!user) {
          return sendJson(res, 401, { error: 'Authentication required.' });
        }
        if (!verifyCsrf(req)) {
          return sendJson(res, 403, { error: 'Invalid or missing CSRF token.' });
        }
        const body = await readJsonBody(req);
        const phrase = typeof body.confirm_phrase === 'string' ? body.confirm_phrase.trim().toLowerCase() : '';
        if (phrase !== 'yes, delete the account') {
          return sendJson(res, 400, {
            error: 'Please type "yes, delete the account" to confirm account deletion.',
          });
        }
        const cookies = await clearSessionCookies(db, req);
        await db.query('DELETE FROM users WHERE id = $1', [user.id]);
        return sendJson(res, 200, { ok: true }, { 'Set-Cookie': cookies });
      }

      // --- Untracked transactions routes (authenticated) ---
      if (pathname.startsWith('/api/untracked')) {
        const user = await getSessionUser(db, req);
        if (!user) {
          return sendJson(res, 401, { error: 'Authentication required.' });
        }
        if (['POST', 'PATCH', 'DELETE'].includes(method) && !verifyCsrf(req)) {
          return sendJson(res, 403, { error: 'Invalid or missing CSRF token.' });
        }

        if (pathname === '/api/untracked' && method === 'GET') {
          const { rows } = await db.query(
            `SELECT id, source_app, title, amount_cents, raw_text, detected_at, status, created_at
             FROM untracked_transactions
             WHERE user_id = $1 AND status = 'untracked'
             ORDER BY detected_at DESC, id DESC`,
            [user.id]
          );
          return sendJson(res, 200, { transactions: rows });
        }

        if (pathname === '/api/untracked' && method === 'POST') {
          const body = await readJsonBody(req);
          const title = typeof body.title === 'string' ? body.title.trim().slice(0, 120) : '';
          const amount = Number(body.amount);
          const sourceApp = typeof body.source_app === 'string' ? body.source_app.trim().slice(0, 120) : '';
          const rawText = typeof body.raw_text === 'string' ? body.raw_text.trim().slice(0, 500) : '';
          const detectedAt = Number.isFinite(Number(body.detected_at)) ? Number(body.detected_at) : Date.now();
          if (!title || !Number.isFinite(amount) || amount <= 0) {
            return sendJson(res, 400, { error: 'Valid title and positive amount are required.' });
          }
          const cents = Math.round(amount * 100);
          const { rows } = await db.query(
            `INSERT INTO untracked_transactions (user_id, source_app, title, amount_cents, raw_text, detected_at)
             VALUES ($1, $2, $3, $4, $5, $6)
             RETURNING id, source_app, title, amount_cents, raw_text, detected_at, status, created_at`,
            [user.id, sourceApp, title, cents, rawText, detectedAt]
          );
          return sendJson(res, 201, { transaction: rows[0] });
        }

        const untrackedIdMatch = pathname.match(/^\/api\/untracked\/(\d+)$/);
        if (untrackedIdMatch && method === 'DELETE') {
          const txId = Number(untrackedIdMatch[1]);
          const result = await db.query(
            'DELETE FROM untracked_transactions WHERE id = $1 AND user_id = $2',
            [txId, user.id]
          );
          if ((result.rowCount || 0) === 0) {
            return sendJson(res, 404, { error: 'Untracked transaction not found.' });
          }
          return sendJson(res, 200, { ok: true });
        }
      }

      // --- Expense routes (authenticated) ---
      if (pathname.startsWith('/api/expenses')) {
        const user = await getSessionUser(db, req);
        if (!user) {
          return sendJson(res, 401, { error: 'Authentication required.' });
        }
        if (['POST', 'PATCH', 'DELETE'].includes(method) && !verifyCsrf(req)) {
          return sendJson(res, 403, { error: 'Invalid or missing CSRF token.' });
        }

        if (pathname === '/api/expenses' && method === 'GET') {
          const category = (url.searchParams.get('category') || '').trim();
          const search = (url.searchParams.get('search') || '').trim();
          const month = (url.searchParams.get('month') || '').trim();

          const { rows: allRows } = await db.query(
            `SELECT id, title, amount_cents, category, expense_date, notes, created_at
             FROM expenses
             WHERE user_id = $1
             ORDER BY expense_date DESC, id DESC`,
            [user.id]
          );

          const currentMonth = new Date().toISOString().slice(0, 7);
          let totalCents = 0;
          let thisMonthCents = 0;
          const byCategory = {};
          const byMonth = {};
          const byMonthCategory = {};

          for (const row of allRows) {
            const cents = Number(row.amount_cents);
            totalCents += cents;
            if (row.expense_date.startsWith(currentMonth)) {
              thisMonthCents += cents;
            }
            byCategory[row.category] = (byCategory[row.category] || 0) + cents;
            const ym = row.expense_date.slice(0, 7);
            byMonth[ym] = (byMonth[ym] || 0) + cents;
            if (!byMonthCategory[ym]) byMonthCategory[ym] = {};
            byMonthCategory[ym][row.category] = (byMonthCategory[ym][row.category] || 0) + cents;
          }

          const filtered = allRows.filter((row) => {
            if (category && category !== 'All' && row.category !== category) return false;
            if (month && !row.expense_date.startsWith(month)) return false;
            if (search) {
              const q = search.toLowerCase();
              const hay = `${row.title} ${row.category} ${row.notes}`.toLowerCase();
              if (!hay.includes(q)) return false;
            }
            return true;
          });

          return sendJson(res, 200, {
            expenses: filtered,
            summary: {
              totalCents,
              thisMonthCents,
              count: allRows.length,
              byCategory,
              byMonth,
              byMonthCategory,
            },
          });
        }

        if (pathname === '/api/expenses' && method === 'POST') {
          const body = await readJsonBody(req);
          const parsed = parseExpenseInput(body, false);
          if (parsed.error) {
            return sendJson(res, 400, { error: parsed.error });
          }
          const { title, amount_cents, category, expense_date, notes } = parsed.data;
          const { rows } = await db.query(
            `INSERT INTO expenses (user_id, title, amount_cents, category, expense_date, notes)
             VALUES ($1, $2, $3, $4, $5, $6)
             RETURNING id, title, amount_cents, category, expense_date, notes, created_at`,
            [user.id, title, amount_cents, category, expense_date, notes]
          );

          return sendJson(res, 201, { expense: rows[0] });
        }

        const idMatch = pathname.match(/^\/api\/expenses\/(\d+)$/);
        if (idMatch) {
          const expenseId = Number(idMatch[1]);
          const existingRes = await db.query(
            'SELECT id FROM expenses WHERE id = $1 AND user_id = $2',
            [expenseId, user.id]
          );
          if (existingRes.rows.length === 0) {
            return sendJson(res, 404, { error: 'Expense not found.' });
          }

          if (method === 'PATCH') {
            const body = await readJsonBody(req);
            const parsed = parseExpenseInput(body, true);
            if (parsed.error) {
              return sendJson(res, 400, { error: parsed.error });
            }
            const fields = Object.keys(parsed.data);
            if (fields.length === 0) {
              return sendJson(res, 400, { error: 'No fields provided to update.' });
            }
            const setClause = fields.map((f, idx) => `${f} = $${idx + 1}`).join(', ');
            const values = fields.map((f) => parsed.data[f]);
            const { rows } = await db.query(
              `UPDATE expenses SET ${setClause}
               WHERE id = $${fields.length + 1} AND user_id = $${fields.length + 2}
               RETURNING id, title, amount_cents, category, expense_date, notes, created_at`,
              [...values, expenseId, user.id]
            );
            return sendJson(res, 200, { expense: rows[0] });
          }

          if (method === 'DELETE') {
            await db.query('DELETE FROM expenses WHERE id = $1 AND user_id = $2', [
              expenseId,
              user.id,
            ]);
            return sendJson(res, 200, { ok: true });
          }
        }
      }

      if (pathname.startsWith('/api/')) {
        return sendJson(res, 404, { error: 'API endpoint not found.' });
      }

      // Static frontend assets
      if (method === 'GET' || method === 'HEAD') {
        return serveStaticFile(res, pathname);
      }

      res.writeHead(405, SECURITY_HEADERS);
      res.end('Method Not Allowed');
    } catch (err) {
      const status = err.statusCode || 500;
      sendJson(res, status, { error: err.message || 'Internal server error.' });
    }
  });

  return { server, db };
}

if (require.main === module) {
  const port = Number(process.env.PORT || 3000);
  createApp()
    .then(({ server }) => {
      server.listen(port, () => {
        console.log(`ExpenseFlow server running at http://localhost:${port}`);
      });
    })
    .catch((err) => {
      console.error('Failed to start ExpenseFlow server:', err);
      process.exit(1);
    });
}

module.exports = { createApp };
