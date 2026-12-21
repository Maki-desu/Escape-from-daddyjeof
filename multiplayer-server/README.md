# Escape from Jeof — Render Multiplayer Server

Lightweight, free-tier-friendly **Node.js + WebSocket** relay server for:
- 4-player rooms with 5-character join codes
- Live position, yaw, and animated character sync
- Host-synced chasers, fuses, exit unlock, and spectator mode
- Real-time distance-faded proximity voice chat (mu-law audio chunks relayed directly in memory — no database needed!)

## Deploy on Render (2 minutes)

### Option A: Deploy directly as a Render Web Service
1. Push this repository (or the `multiplayer-server/` folder) to GitHub.
2. In **Render Dashboard → New → Web Service**, select the repo.
3. Set:
   - **Root Directory:** `multiplayer-server`
   - **Environment:** `Node`
   - **Build Command:** `npm install`
   - **Start Command:** `npm start`
   - **Plan:** `Free`
4. Copy your Render URL (for example `https://your-app.onrender.com`) and paste it into the **Server URL** field inside the game's Multiplayer Hub (pre-filled with `https://hutaotiktok-mja6.onrender.com`).

### Option B: Merge into your existing Express server (`hutaotiktok-mja6.onrender.com`)
Add `"ws": "^8.18.0"` to your existing `package.json`, attach the `WebSocketServer` on path `"/ws"` from `server.js` to your existing `http.createServer(app)`, and redeploy on Render.

## Health Check
- `GET /` or `GET /health` returns `{ "ok": true, "wsPath": "/ws", "activeRooms": ... }`
- WebSocket endpoint: `wss://<your-render-host>/ws`
