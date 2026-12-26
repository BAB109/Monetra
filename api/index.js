let cachedApp;

function getApp() {
  if (!cachedApp) {
    const { createApp } = require('../src/server');
    cachedApp = createApp();
  }
  return cachedApp;
}

module.exports = (req, res) => {
  try {
    const { server } = getApp();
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
