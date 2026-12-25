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
      return { error: 'Amount must be at least ₹0.01.' };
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
 * Creates the ExpenseFlow HTTP server and backing SQLite database.
 * @param {{ dbPath?: string, authRateLimit?: { windowMs?: number, maxAttempts?: number } }} [options]
 */
function createApp(options = {}) {
  const db = initDb(options.dbPath);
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
        return sendJson(res, 200, { ok: true });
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

        const existing = db
          .prepare('SELECT id FROM users WHERE LOWER(username) = LOWER(?)')
          .get(username);
        if (existing) {
          return sendJson(res, 409, { error: 'That username is already taken.' });
        }

        const passwordHash = hashPassword(password);
        const result = db
          .prepare('INSERT INTO users (username, password_hash) VALUES (?, ?)')
          .run(username, passwordHash);

        const userId = Number(result.lastInsertRowid);
        const cookies = createSessionCookies(db, userId, false, req);
        return sendJson(
          res,
          201,
          { user: { id: userId, username } },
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

        const user = db
          .prepare('SELECT id, username, password_hash FROM users WHERE LOWER(username) = LOWER(?)')
          .get(username);

        if (!user || !verifyPassword(password, user.password_hash)) {
          return sendJson(res, 401, { error: 'Invalid username or password.' });
        }

        const cookies = createSessionCookies(db, user.id, remember, req);
        return sendJson(
          res,
          200,
          { user: { id: user.id, username: user.username } },
          { 'Set-Cookie': cookies }
        );
      }

      if (pathname === '/api/auth/logout' && method === 'POST') {
        const user = getSessionUser(db, req);
        if (user && !verifyCsrf(req)) {
          return sendJson(res, 403, { error: 'Invalid or missing CSRF token.' });
        }
        const cookies = clearSessionCookies(db, req);
        return sendJson(res, 200, { ok: true }, { 'Set-Cookie': cookies });
      }

      if (pathname === '/api/auth/me' && method === 'GET') {
        const user = getSessionUser(db, req);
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
        const user = getSessionUser(db, req);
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
        db.prepare('UPDATE users SET monthly_budget_cents = ? WHERE id = ?').run(cents, user.id);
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
        const user = getSessionUser(db, req);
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

        const row = db
          .prepare('SELECT password_hash FROM users WHERE id = ?')
          .get(user.id);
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

        db.prepare('UPDATE users SET password_hash = ? WHERE id = ?').run(
          hashPassword(newPassword),
          user.id
        );
        // Revoke all other active sessions for this user
        db.prepare('DELETE FROM sessions WHERE user_id = ? AND token_hash != ?').run(
          user.id,
          user.tokenHash
        );

        return sendJson(res, 200, { ok: true });
      }

      if (pathname === '/api/auth/sessions' && method === 'GET') {
        const user = getSessionUser(db, req);
        if (!user) {
          return sendJson(res, 401, { error: 'Authentication required.' });
        }
        const rows = db
          .prepare(
            `SELECT token_hash, session_id, user_agent, ip_address, expires_at, created_at
             FROM sessions WHERE user_id = ? AND expires_at > ?
             ORDER BY created_at DESC`
          )
          .all(user.id, Date.now());
        return sendJson(res, 200, {
          sessions: rows.map((r) => ({
            id: r.session_id || r.token_hash.slice(0, 12),
            current: r.token_hash === user.tokenHash,
            user_agent: r.user_agent || '',
            ip_address: r.ip_address || '',
            created_at: r.created_at,
            expires_at: r.expires_at,
          })),
        });
      }

      if (pathname === '/api/auth/sessions' && method === 'DELETE') {
        const user = getSessionUser(db, req);
        if (!user) {
          return sendJson(res, 401, { error: 'Authentication required.' });
        }
        if (!verifyCsrf(req)) {
          return sendJson(res, 403, { error: 'Invalid or missing CSRF token.' });
        }
        const result = db
          .prepare('DELETE FROM sessions WHERE user_id = ? AND token_hash != ?')
          .run(user.id, user.tokenHash);
        return sendJson(res, 200, { ok: true, revoked: result.changes });
      }

      const sessionIdMatch = pathname.match(/^\/api\/auth\/sessions\/([a-zA-Z0-9-]+)$/);
      if (sessionIdMatch && method === 'DELETE') {
        const user = getSessionUser(db, req);
        if (!user) {
          return sendJson(res, 401, { error: 'Authentication required.' });
        }
        if (!verifyCsrf(req)) {
          return sendJson(res, 403, { error: 'Invalid or missing CSRF token.' });
        }
        const targetId = sessionIdMatch[1];
        const target = db
          .prepare('SELECT token_hash FROM sessions WHERE user_id = ? AND session_id = ?')
          .get(user.id, targetId);
        if (!target) {
          return sendJson(res, 404, { error: 'Session not found.' });
        }
        if (target.token_hash === user.tokenHash) {
          const cookies = clearSessionCookies(db, req);
          return sendJson(res, 200, { ok: true, currentRevoked: true }, { 'Set-Cookie': cookies });
        }
        db.prepare('DELETE FROM sessions WHERE user_id = ? AND token_hash = ?').run(
          user.id,
          target.token_hash
        );
        return sendJson(res, 200, { ok: true, currentRevoked: false });
      }

      if (pathname === '/api/auth/account' && method === 'DELETE') {
        const user = getSessionUser(db, req);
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
        const cookies = clearSessionCookies(db, req);
        db.prepare('DELETE FROM users WHERE id = ?').run(user.id);
        return sendJson(res, 200, { ok: true }, { 'Set-Cookie': cookies });
      }

      // --- Expense routes (authenticated) ---
      if (pathname.startsWith('/api/expenses')) {
        const user = getSessionUser(db, req);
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

          const allRows = db
            .prepare(
              `SELECT id, title, amount_cents, category, expense_date, notes, created_at
               FROM expenses
               WHERE user_id = ?
               ORDER BY expense_date DESC, id DESC`
            )
            .all(user.id);

          const currentMonth = new Date().toISOString().slice(0, 7);
          let totalCents = 0;
          let thisMonthCents = 0;
          const byCategory = {};
          const byMonth = {};
          const byMonthCategory = {};

          for (const row of allRows) {
            totalCents += row.amount_cents;
            if (row.expense_date.startsWith(currentMonth)) {
              thisMonthCents += row.amount_cents;
            }
            byCategory[row.category] = (byCategory[row.category] || 0) + row.amount_cents;
            const ym = row.expense_date.slice(0, 7);
            byMonth[ym] = (byMonth[ym] || 0) + row.amount_cents;
            if (!byMonthCategory[ym]) byMonthCategory[ym] = {};
            byMonthCategory[ym][row.category] =
              (byMonthCategory[ym][row.category] || 0) + row.amount_cents;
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
          const result = db
            .prepare(
              `INSERT INTO expenses (user_id, title, amount_cents, category, expense_date, notes)
               VALUES (?, ?, ?, ?, ?, ?)`
            )
            .run(user.id, title, amount_cents, category, expense_date, notes);

          const created = db
            .prepare(
              `SELECT id, title, amount_cents, category, expense_date, notes, created_at
               FROM expenses WHERE id = ? AND user_id = ?`
            )
            .get(Number(result.lastInsertRowid), user.id);

          return sendJson(res, 201, { expense: created });
        }

        const idMatch = pathname.match(/^\/api\/expenses\/(\d+)$/);
        if (idMatch) {
          const expenseId = Number(idMatch[1]);
          const existing = db
            .prepare('SELECT id FROM expenses WHERE id = ? AND user_id = ?')
            .get(expenseId, user.id);
          if (!existing) {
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
            const setClause = fields.map((f) => `${f} = ?`).join(', ');
            const values = fields.map((f) => parsed.data[f]);
            db.prepare(`UPDATE expenses SET ${setClause} WHERE id = ? AND user_id = ?`).run(
              ...values,
              expenseId,
              user.id
            );

            const updated = db
              .prepare(
                `SELECT id, title, amount_cents, category, expense_date, notes, created_at
                 FROM expenses WHERE id = ? AND user_id = ?`
              )
              .get(expenseId, user.id);
            return sendJson(res, 200, { expense: updated });
          }

          if (method === 'DELETE') {
            db.prepare('DELETE FROM expenses WHERE id = ? AND user_id = ?').run(expenseId, user.id);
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
  const envPath = path.join(__dirname, '..', '.env');
  if (fs.existsSync(envPath) && typeof process.loadEnvFile === 'function') {
    process.loadEnvFile(envPath);
  }
  const port = Number(process.env.PORT || 3000);
  const { server } = createApp();
  server.listen(port, () => {
    console.log(`ExpenseFlow server running at http://localhost:${port}`);
  });
}

module.exports = { createApp };
