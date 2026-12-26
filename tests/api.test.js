const test = require('node:test');
const assert = require('node:assert/strict');
const { newDb } = require('pg-mem');
const { createApp } = require('../src/server');

async function startTestServer(options = {}) {
  let pool = options.pool;
  let closePool = async () => {};

  if (!pool) {
    if (process.env.TEST_DATABASE_URL) {
      const { Pool } = require('pg');
      pool = new Pool({ connectionString: process.env.TEST_DATABASE_URL });
      closePool = () => pool.end();
    } else {
      const mem = newDb();
      const { Pool } = mem.adapters.createPg();
      pool = new Pool();
      closePool = () => pool.end();
    }
  }

  const { server } = await createApp({ pool, ...options });
  await new Promise((resolve) => server.listen(0, '127.0.0.1', resolve));
  const { port } = server.address();
  const baseUrl = `http://127.0.0.1:${port}`;
  return {
    baseUrl,
    close: () =>
      new Promise((resolve) => {
        server.close(async () => {
          await closePool();
          resolve();
        });
      }),
  };
}

function extractAuthCookies(res) {
  const setCookies = typeof res.headers.getSetCookie === 'function'
    ? res.headers.getSetCookie()
    : [res.headers.get('set-cookie')].filter(Boolean);

  const pairs = [];
  let csrf = '';
  for (const raw of setCookies) {
    const kv = raw.split(';')[0];
    pairs.push(kv);
    if (kv.startsWith('ef_csrf=')) {
      csrf = decodeURIComponent(kv.slice('ef_csrf='.length));
    }
  }
  return { cookie: pairs.join('; '), csrf };
}

test('Auth, CSRF, Password Policy, and Expense CRUD end-to-end', async (t) => {
  const { baseUrl, close } = await startTestServer();
  t.after(close);

  // Health check + security headers
  const healthRes = await fetch(`${baseUrl}/api/health`);
  assert.equal(healthRes.status, 200);
  assert.equal(healthRes.headers.get('x-content-type-options'), 'nosniff');
  assert.equal(healthRes.headers.get('x-frame-options'), 'DENY');
  assert.ok(healthRes.headers.get('content-security-policy'));
  assert.deepEqual(await healthRes.json(), { ok: true, database: 'postgres' });

  // Unauthenticated /me returns 401
  const unauthMe = await fetch(`${baseUrl}/api/auth/me`);
  assert.equal(unauthMe.status, 401);

  // Weak password rejected
  const weakReg = await fetch(`${baseUrl}/api/auth/register`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({
      username: 'alex_morgan',
      password: 'onlyletters',
      confirm_password: 'onlyletters',
    }),
  });
  assert.equal(weakReg.status, 400);

  // Register validation: mismatched passwords
  const badReg = await fetch(`${baseUrl}/api/auth/register`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({
      username: 'alex_morgan',
      password: 'password123',
      confirm_password: 'different123',
    }),
  });
  assert.equal(badReg.status, 400);

  // Register user A
  const regA = await fetch(`${baseUrl}/api/auth/register`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({
      username: 'alex_morgan',
      password: 'password123',
      confirm_password: 'password123',
    }),
  });
  assert.equal(regA.status, 201);
  const authA = extractAuthCookies(regA);
  assert.ok(authA.cookie.includes('ef_session='));
  assert.ok(authA.csrf.length > 0);
  assert.equal((await regA.json()).user.username, 'alex_morgan');

  // Duplicate username rejected
  const dupReg = await fetch(`${baseUrl}/api/auth/register`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({
      username: 'Alex_Morgan',
      password: 'password123',
      confirm_password: 'password123',
    }),
  });
  assert.equal(dupReg.status, 409);

  // Authenticated /me
  const meA = await fetch(`${baseUrl}/api/auth/me`, {
    headers: { Cookie: authA.cookie },
  });
  assert.equal(meA.status, 200);
  const meAData = await meA.json();
  assert.equal(meAData.user.username, 'alex_morgan');
  assert.equal(meAData.user.monthly_budget_cents, 450000);

  // Update monthly budget (CSRF required)
  const badBudget = await fetch(`${baseUrl}/api/auth/budget`, {
    method: 'PATCH',
    headers: { 'Content-Type': 'application/json', Cookie: authA.cookie },
    body: JSON.stringify({ monthly_budget: 5000 }),
  });
  assert.equal(badBudget.status, 403);

  const goodBudget = await fetch(`${baseUrl}/api/auth/budget`, {
    method: 'PATCH',
    headers: {
      'Content-Type': 'application/json',
      Cookie: authA.cookie,
      'X-CSRF-Token': authA.csrf,
    },
    body: JSON.stringify({ monthly_budget: 5000 }),
  });
  assert.equal(goodBudget.status, 200);
  assert.equal((await goodBudget.json()).monthly_budget_cents, 500000);

  // CSRF check: POST /api/expenses without X-CSRF-Token fails with 403
  const today = new Date().toISOString().slice(0, 10);
  const noCsrf = await fetch(`${baseUrl}/api/expenses`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json', Cookie: authA.cookie },
    body: JSON.stringify({
      title: 'Coffee & Bagel',
      amount: 12.5,
      category: 'Food & Dining',
      expense_date: today,
    }),
  });
  assert.equal(noCsrf.status, 403);

  // Create expenses with valid CSRF token
  const exp1Res = await fetch(`${baseUrl}/api/expenses`, {
    method: 'POST',
    headers: {
      'Content-Type': 'application/json',
      Cookie: authA.cookie,
      'X-CSRF-Token': authA.csrf,
    },
    body: JSON.stringify({
      title: 'Coffee & Bagel',
      amount: 12.5,
      category: 'Food & Dining',
      expense_date: today,
      notes: 'Morning standup',
    }),
  });
  assert.equal(exp1Res.status, 201);
  const exp1 = (await exp1Res.json()).expense;
  assert.equal(exp1.amount_cents, 1250);

  const exp2Res = await fetch(`${baseUrl}/api/expenses`, {
    method: 'POST',
    headers: {
      'Content-Type': 'application/json',
      Cookie: authA.cookie,
      'X-CSRF-Token': authA.csrf,
    },
    body: JSON.stringify({
      title: 'Metro Pass',
      amount: 33.0,
      category: 'Transport',
      expense_date: today,
    }),
  });
  assert.equal(exp2Res.status, 201);

  // List & summary (including byMonth and byMonthCategory)
  const listRes = await fetch(`${baseUrl}/api/expenses`, {
    headers: { Cookie: authA.cookie },
  });
  assert.equal(listRes.status, 200);
  const listData = await listRes.json();
  assert.equal(listData.expenses.length, 2);
  assert.equal(listData.summary.totalCents, 4550);
  assert.equal(listData.summary.count, 2);
  const ym = today.slice(0, 7);
  assert.equal(listData.summary.byMonth[ym], 4550);
  assert.equal(listData.summary.byMonthCategory[ym]['Food & Dining'], 1250);
  assert.equal(listData.summary.byMonthCategory[ym]['Transport'], 3300);

  // Filter by category
  const filteredRes = await fetch(`${baseUrl}/api/expenses?category=Transport`, {
    headers: { Cookie: authA.cookie },
  });
  const filteredData = await filteredRes.json();
  assert.equal(filteredData.expenses.length, 1);
  assert.equal(filteredData.expenses[0].title, 'Metro Pass');

  // Update expense
  const patchRes = await fetch(`${baseUrl}/api/expenses/${exp1.id}`, {
    method: 'PATCH',
    headers: {
      'Content-Type': 'application/json',
      Cookie: authA.cookie,
      'X-CSRF-Token': authA.csrf,
    },
    body: JSON.stringify({ amount: 15.25, title: 'Coffee & Pastry' }),
  });
  assert.equal(patchRes.status, 200);
  const updated = (await patchRes.json()).expense;
  assert.equal(updated.amount_cents, 1525);
  assert.equal(updated.title, 'Coffee & Pastry');

  // Register user B and verify isolation
  const regB = await fetch(`${baseUrl}/api/auth/register`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({
      username: 'sam_taylor',
      password: 'password456',
      confirm_password: 'password456',
    }),
  });
  assert.equal(regB.status, 201);
  const authB = extractAuthCookies(regB);

  const listB = await fetch(`${baseUrl}/api/expenses`, {
    headers: { Cookie: authB.cookie },
  });
  assert.equal((await listB.json()).expenses.length, 0);

  const delByB = await fetch(`${baseUrl}/api/expenses/${exp1.id}`, {
    method: 'DELETE',
    headers: { Cookie: authB.cookie, 'X-CSRF-Token': authB.csrf },
  });
  assert.equal(delByB.status, 404);

  // Untracked transactions API (for Android companion sync)
  const untrackedCreate = await fetch(`${baseUrl}/api/untracked`, {
    method: 'POST',
    headers: {
      'Content-Type': 'application/json',
      Cookie: authA.cookie,
      'X-CSRF-Token': authA.csrf,
    },
    body: JSON.stringify({
      source_app: 'com.bank.demo',
      title: 'Airport Taxi',
      amount: 28.5,
      raw_text: 'Spent $28.50 at Airport Taxi',
    }),
  });
  assert.equal(untrackedCreate.status, 201);
  const createdTx = (await untrackedCreate.json()).transaction;
  assert.equal(createdTx.amount_cents, 2850);

  const untrackedList = await fetch(`${baseUrl}/api/untracked`, {
    headers: { Cookie: authA.cookie },
  });
  assert.equal(untrackedList.status, 200);
  assert.equal((await untrackedList.json()).transactions.length, 1);

  const untrackedDel = await fetch(`${baseUrl}/api/untracked/${createdTx.id}`, {
    method: 'DELETE',
    headers: { Cookie: authA.cookie, 'X-CSRF-Token': authA.csrf },
  });
  assert.equal(untrackedDel.status, 200);

  // Delete by owner A
  const delByA = await fetch(`${baseUrl}/api/expenses/${exp1.id}`, {
    method: 'DELETE',
    headers: { Cookie: authA.cookie, 'X-CSRF-Token': authA.csrf },
  });
  assert.equal(delByA.status, 200);

  // Password change + active session verification + individual/bulk revocation
  const secondLogin = await fetch(`${baseUrl}/api/auth/login`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json', 'User-Agent': 'TestBrowser/1.0' },
    body: JSON.stringify({ username: 'alex_morgan', password: 'password123' }),
  });
  assert.equal(secondLogin.status, 200);
  const authA2 = extractAuthCookies(secondLogin);

  const thirdLogin = await fetch(`${baseUrl}/api/auth/login`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json', 'User-Agent': 'MobileApp/2.0' },
    body: JSON.stringify({ username: 'alex_morgan', password: 'password123' }),
  });
  assert.equal(thirdLogin.status, 200);
  const authA3 = extractAuthCookies(thirdLogin);

  const sessionsRes = await fetch(`${baseUrl}/api/auth/sessions`, {
    headers: { Cookie: authA.cookie },
  });
  assert.equal(sessionsRes.status, 200);
  const sessionsData = await sessionsRes.json();
  assert.equal(sessionsData.sessions.length, 3);
  const otherSession = sessionsData.sessions.find((s) => !s.current);
  assert.ok(otherSession.id);

  // Revoke one specific other session
  const revokeOneRes = await fetch(`${baseUrl}/api/auth/sessions/${otherSession.id}`, {
    method: 'DELETE',
    headers: { Cookie: authA.cookie, 'X-CSRF-Token': authA.csrf },
  });
  assert.equal(revokeOneRes.status, 200);

  const sessionsAfterOne = await (await fetch(`${baseUrl}/api/auth/sessions`, {
    headers: { Cookie: authA.cookie },
  })).json();
  assert.equal(sessionsAfterOne.sessions.length, 2);

  // Revoke all remaining other sessions
  const revokeOthersRes = await fetch(`${baseUrl}/api/auth/sessions`, {
    method: 'DELETE',
    headers: { Cookie: authA.cookie, 'X-CSRF-Token': authA.csrf },
  });
  assert.equal(revokeOthersRes.status, 200);
  assert.equal((await revokeOthersRes.json()).revoked, 1);

  const meA3Revoked = await fetch(`${baseUrl}/api/auth/me`, {
    headers: { Cookie: authA3.cookie },
  });
  assert.equal(meA3Revoked.status, 401);

  // Re-login to verify change-password also revokes other sessions
  const fourthLogin = await fetch(`${baseUrl}/api/auth/login`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ username: 'alex_morgan', password: 'password123' }),
  });
  const authA4 = extractAuthCookies(fourthLogin);

  const changePwRes = await fetch(`${baseUrl}/api/auth/change-password`, {
    method: 'POST',
    headers: {
      'Content-Type': 'application/json',
      Cookie: authA.cookie,
      'X-CSRF-Token': authA.csrf,
    },
    body: JSON.stringify({
      current_password: 'password123',
      new_password: 'newpassword99',
      confirm_password: 'newpassword99',
    }),
  });
  assert.equal(changePwRes.status, 200);

  // Other session (authA4) was revoked on password change
  const meRevoked = await fetch(`${baseUrl}/api/auth/me`, {
    headers: { Cookie: authA4.cookie },
  });
  assert.equal(meRevoked.status, 401);

  // Logout invalidates current session
  const logoutRes = await fetch(`${baseUrl}/api/auth/logout`, {
    method: 'POST',
    headers: { Cookie: authA.cookie, 'X-CSRF-Token': authA.csrf },
  });
  assert.equal(logoutRes.status, 200);

  const meAfterLogout = await fetch(`${baseUrl}/api/auth/me`, {
    headers: { Cookie: authA.cookie },
  });
  assert.equal(meAfterLogout.status, 401);

  // Old password fails, new password succeeds
  const oldLogin = await fetch(`${baseUrl}/api/auth/login`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ username: 'alex_morgan', password: 'password123' }),
  });
  assert.equal(oldLogin.status, 401);

  const goodLogin = await fetch(`${baseUrl}/api/auth/login`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ username: 'alex_morgan', password: 'newpassword99', remember: true }),
  });
  assert.equal(goodLogin.status, 200);
  assert.ok(goodLogin.headers.get('set-cookie').includes('Max-Age='));
  const authAFinal = extractAuthCookies(goodLogin);

  // Account deletion requires valid confirmation phrase and CSRF
  const badDeleteAcct = await fetch(`${baseUrl}/api/auth/account`, {
    method: 'DELETE',
    headers: {
      'Content-Type': 'application/json',
      Cookie: authAFinal.cookie,
      'X-CSRF-Token': authAFinal.csrf,
    },
    body: JSON.stringify({ confirm_phrase: 'no' }),
  });
  assert.equal(badDeleteAcct.status, 400);

  const deleteAcctRes = await fetch(`${baseUrl}/api/auth/account`, {
    method: 'DELETE',
    headers: {
      'Content-Type': 'application/json',
      Cookie: authAFinal.cookie,
      'X-CSRF-Token': authAFinal.csrf,
    },
    body: JSON.stringify({ confirm_phrase: 'yes, delete the account' }),
  });
  assert.equal(deleteAcctRes.status, 200);

  const meDeleted = await fetch(`${baseUrl}/api/auth/me`, {
    headers: { Cookie: authAFinal.cookie },
  });
  assert.equal(meDeleted.status, 401);

  const loginDeleted = await fetch(`${baseUrl}/api/auth/login`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ username: 'alex_morgan', password: 'newpassword99' }),
  });
  assert.equal(loginDeleted.status, 401);
});

test('Auth rate limiting returns 429 after threshold', async (t) => {
  const { baseUrl, close } = await startTestServer({
    authRateLimit: { windowMs: 60_000, maxAttempts: 3 },
  });
  t.after(close);

  for (let i = 0; i < 3; i++) {
    const res = await fetch(`${baseUrl}/api/auth/login`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ username: 'nobody', password: 'password123' }),
    });
    assert.equal(res.status, 401);
  }

  const limited = await fetch(`${baseUrl}/api/auth/login`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ username: 'nobody', password: 'password123' }),
  });
  assert.equal(limited.status, 429);
  assert.ok(limited.headers.get('retry-after'));
});
