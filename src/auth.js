const crypto = require('node:crypto');

const SESSION_COOKIE_NAME = 'ef_session';
const CSRF_COOKIE_NAME = 'ef_csrf';
const SHORT_SESSION_MS = 24 * 60 * 60 * 1000;
const REMEMBER_SESSION_MS = 30 * 24 * 60 * 60 * 1000;

/**
 * Hashes a plaintext password with a random 16-byte salt using scrypt.
 * @param {string} password
 * @returns {string}
 */
function hashPassword(password) {
  const salt = crypto.randomBytes(16).toString('hex');
  const derived = crypto.scryptSync(password, salt, 64).toString('hex');
  return `${salt}:${derived}`;
}

/**
 * Verifies a plaintext password against a stored `salt:hash` string.
 * @param {string} password
 * @param {string} stored
 * @returns {boolean}
 */
function verifyPassword(password, stored) {
  const [salt, expectedHex] = String(stored).split(':');
  if (!salt || !expectedHex) return false;
  const derived = crypto.scryptSync(password, salt, 64);
  const expected = Buffer.from(expectedHex, 'hex');
  if (derived.length !== expected.length) return false;
  return crypto.timingSafeEqual(derived, expected);
}

/**
 * Validates password strength (8+ chars, at least one letter and one digit).
 * @param {string} password
 * @returns {string | null} Error message or null if valid.
 */
function validatePasswordStrength(password) {
  if (typeof password !== 'string' || password.length < 8 || password.length > 128) {
    return 'Password must be between 8 and 128 characters long.';
  }
  if (!/[a-zA-Z]/.test(password) || !/\d/.test(password)) {
    return 'Password must include at least one letter and one number.';
  }
  return null;
}

function hashToken(token) {
  const secret = process.env.SESSION_SECRET;
  if (secret) {
    return crypto.createHmac('sha256', secret).update(token).digest('hex');
  }
  return crypto.createHash('sha256').update(token).digest('hex');
}

/**
 * Parses cookies from an incoming HTTP request.
 * @param {import('node:http').IncomingMessage} req
 * @returns {Record<string, string>}
 */
function parseCookies(req) {
  const header = req.headers.cookie;
  if (!header) return {};
  const cookies = {};
  for (const part of header.split(';')) {
    const idx = part.indexOf('=');
    if (idx === -1) continue;
    const key = part.slice(0, idx).trim();
    const val = decodeURIComponent(part.slice(idx + 1).trim());
    cookies[key] = val;
  }
  return cookies;
}

function isHttpsRequest(req) {
  if (!req) return false;
  if (req.socket && req.socket.encrypted) return true;
  const proto = req.headers && req.headers['x-forwarded-proto'];
  return typeof proto === 'string' && proto.split(',')[0].trim().toLowerCase() === 'https';
}

/**
 * Creates a new persisted session and returns `[sessionCookie, csrfCookie]`.
 * @param {import('node:sqlite').DatabaseSync} db
 * @param {number} userId
 * @param {boolean} remember
 * @param {import('node:http').IncomingMessage} [req]
 * @returns {string[]}
 */
function createSessionCookies(db, userId, remember, req) {
  const token = crypto.randomBytes(32).toString('hex');
  const csrfToken = crypto.randomBytes(24).toString('hex');
  const sessionId = crypto.randomUUID();
  const ttlMs = remember ? REMEMBER_SESSION_MS : SHORT_SESSION_MS;
  const now = Date.now();
  const expiresAt = now + ttlMs;

  const rawUa = req && typeof req.headers?.['user-agent'] === 'string' ? req.headers['user-agent'] : '';
  const userAgent = rawUa.slice(0, 200);
  const rawIp = req && (req.headers?.['x-forwarded-for'] || req.socket?.remoteAddress || '');
  const ipAddress = String(rawIp).split(',')[0].trim().slice(0, 64);

  // Prune expired sessions opportunistically
  db.prepare('DELETE FROM sessions WHERE expires_at <= ?').run(now);

  db.prepare(
    `INSERT INTO sessions (token_hash, session_id, user_id, user_agent, ip_address, expires_at)
     VALUES (?, ?, ?, ?, ?, ?)`
  ).run(hashToken(token), sessionId, userId, userAgent, ipAddress, expiresAt);

  const secure = isHttpsRequest(req);
  const isSecure = process.env.COOKIE_SECURE === 'true';
  const sessionParts = [
    `${SESSION_COOKIE_NAME}=${encodeURIComponent(token)}`,
    'Path=/',
    'HttpOnly',
    'SameSite=Lax',
    ...(isSecure ? ['Secure'] : []),
  ];
  const csrfParts = [
    `${CSRF_COOKIE_NAME}=${encodeURIComponent(csrfToken)}`,
    'Path=/',
    'SameSite=Lax',
    ...(isSecure ? ['Secure'] : []),
  ];

  if (secure) {
    sessionParts.push('Secure');
    csrfParts.push('Secure');
  }

  if (remember) {
    const maxAge = Math.floor(ttlMs / 1000);
    sessionParts.push(`Max-Age=${maxAge}`);
    csrfParts.push(`Max-Age=${maxAge}`);
  }
  return [sessionParts.join('; '), csrfParts.join('; ')];
}

/**
 * Looks up the authenticated user for the current request, or returns null.
 * @param {import('node:sqlite').DatabaseSync} db
 * @param {import('node:http').IncomingMessage} req
 * @returns {{ id: number, username: string, monthlyBudgetCents: number, tokenHash: string } | null}
 */
function getSessionUser(db, req) {
  const token = parseCookies(req)[SESSION_COOKIE_NAME];
  if (!token) return null;
  const tokenHash = hashToken(token);

  const row = db
    .prepare(
      `SELECT u.id, u.username, u.monthly_budget_cents, s.expires_at
       FROM sessions s
       JOIN users u ON u.id = s.user_id
       WHERE s.token_hash = ?`
    )
    .get(tokenHash);

  if (!row) return null;
  if (row.expires_at <= Date.now()) {
    db.prepare('DELETE FROM sessions WHERE token_hash = ?').run(tokenHash);
    return null;
  }
  return {
    id: row.id,
    username: row.username,
    monthlyBudgetCents: row.monthly_budget_cents,
    tokenHash,
  };
}

/**
 * Verifies the double-submit CSRF cookie against the `X-CSRF-Token` header.
 * @param {import('node:http').IncomingMessage} req
 * @returns {boolean}
 */
function verifyCsrf(req) {
  const cookieToken = parseCookies(req)[CSRF_COOKIE_NAME];
  const headerToken = req.headers['x-csrf-token'];
  if (!cookieToken || typeof headerToken !== 'string' || !headerToken) {
    return false;
  }
  const a = Buffer.from(cookieToken);
  const b = Buffer.from(headerToken);
  if (a.length !== b.length) return false;
  return crypto.timingSafeEqual(a, b);
}

/**
 * Deletes the current session (if present) and returns clearing cookie headers.
 * @param {import('node:sqlite').DatabaseSync} db
 * @param {import('node:http').IncomingMessage} req
 * @returns {string[]}
 */
function clearSessionCookies(db, req) {
  const token = parseCookies(req)[SESSION_COOKIE_NAME];
  if (token) {
    db.prepare('DELETE FROM sessions WHERE token_hash = ?').run(hashToken(token));
  }
  const securePart = isHttpsRequest(req) ? '; Secure' : '';
  return [
    `${SESSION_COOKIE_NAME}=; Path=/; HttpOnly; SameSite=Lax; Max-Age=0${securePart}`,
    `${CSRF_COOKIE_NAME}=; Path=/; SameSite=Lax; Max-Age=0${securePart}`,
  ];
}

module.exports = {
  hashPassword,
  verifyPassword,
  validatePasswordStrength,
  createSessionCookies,
  getSessionUser,
  verifyCsrf,
  clearSessionCookies,
};
