const fs = require('node:fs');
const path = require('node:path');
const { DatabaseSync } = require('node:sqlite');

/**
 * Opens (or creates) the SQLite database and ensures all required tables exist.
 * @param {string} [dbPath]
 * @returns {DatabaseSync}
 */
function defaultDbPath() {
  if (process.env.DB_PATH) return process.env.DB_PATH;
  if (process.env.VERCEL) return '/tmp/expenseflow.db';
  return path.join(__dirname, '..', 'data', 'expenseflow.db');
}

function initDb(dbPath = defaultDbPath()) {
  if (dbPath !== ':memory:') {
    fs.mkdirSync(path.dirname(dbPath), { recursive: true });
  }

  const db = new DatabaseSync(dbPath);
  db.exec('PRAGMA foreign_keys = ON;');
  try {
    db.exec('PRAGMA journal_mode = WAL;');
  } catch {
    // Fallback for filesystems that do not support WAL mode
  }

  db.exec(`
    CREATE TABLE IF NOT EXISTS users (
      id INTEGER PRIMARY KEY AUTOINCREMENT,
      username TEXT NOT NULL UNIQUE,
      password_hash TEXT NOT NULL,
      monthly_budget_cents INTEGER NOT NULL DEFAULT 450000,
      created_at TEXT NOT NULL DEFAULT (datetime('now'))
    );

    CREATE TABLE IF NOT EXISTS sessions (
      token_hash TEXT PRIMARY KEY,
      session_id TEXT NOT NULL DEFAULT '',
      user_id INTEGER NOT NULL,
      user_agent TEXT NOT NULL DEFAULT '',
      ip_address TEXT NOT NULL DEFAULT '',
      expires_at INTEGER NOT NULL,
      created_at TEXT NOT NULL DEFAULT (datetime('now')),
      FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE
    );

    CREATE TABLE IF NOT EXISTS expenses (
      id INTEGER PRIMARY KEY AUTOINCREMENT,
      user_id INTEGER NOT NULL,
      title TEXT NOT NULL,
      amount_cents INTEGER NOT NULL CHECK (amount_cents > 0),
      category TEXT NOT NULL,
      expense_date TEXT NOT NULL,
      notes TEXT NOT NULL DEFAULT '',
      created_at TEXT NOT NULL DEFAULT (datetime('now')),
      FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE
    );

    CREATE INDEX IF NOT EXISTS idx_expenses_user_date
      ON expenses(user_id, expense_date DESC, id DESC);

    CREATE INDEX IF NOT EXISTS idx_sessions_user_expires
      ON sessions(user_id, expires_at);
  `);

  // Safe migrations for existing databases created before these columns existed
  const userCols = new Set(db.prepare('PRAGMA table_info(users)').all().map((c) => c.name));
  if (!userCols.has('monthly_budget_cents')) {
    db.exec('ALTER TABLE users ADD COLUMN monthly_budget_cents INTEGER NOT NULL DEFAULT 450000;');
  }

  const sessionCols = new Set(db.prepare('PRAGMA table_info(sessions)').all().map((c) => c.name));
  if (!sessionCols.has('session_id')) {
    db.exec("ALTER TABLE sessions ADD COLUMN session_id TEXT NOT NULL DEFAULT '';");
  }
  if (!sessionCols.has('user_agent')) {
    db.exec("ALTER TABLE sessions ADD COLUMN user_agent TEXT NOT NULL DEFAULT '';");
  }
  if (!sessionCols.has('ip_address')) {
    db.exec("ALTER TABLE sessions ADD COLUMN ip_address TEXT NOT NULL DEFAULT '';");
  }

  return db;
}

module.exports = { initDb };
