const { createApp } = require('../src/server');

let cachedApp;

function getApp() {
  if (!cachedApp) {
    cachedApp = createApp();
  }
  return cachedApp;
}

module.exports = (req, res) => {
  const { server } = getApp();
  server.emit('request', req, res);
};
