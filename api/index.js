let cachedAppPromise;

async function getApp() {
  if (!cachedAppPromise) {
    const { createApp } = require('../src/server');
    cachedAppPromise = createApp().catch((err) => {
      cachedAppPromise = null;
      throw err;
    });
  }
  return cachedAppPromise;
}

module.exports = async (req, res) => {
  try {
    const { server } = await getApp();
    server.emit('request', req, res);
  } catch (err) {
    console.error('Vercel function error:', err);
    res.statusCode = 500;
    res.setHeader('Content-Type', 'application/json; charset=utf-8');
    res.end(
      JSON.stringify({
        error: 'Function initialization failed.',
        detail: err && err.message ? err.message : String(err),
      })
    );
  }
};
