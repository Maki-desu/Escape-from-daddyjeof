"use strict";

const http = require("http");
const crypto = require("crypto");
const express = require("express");
const { WebSocketServer, WebSocket } = require("ws");

const PORT = Number(process.env.PORT || 10000);
const MAX_PLAYERS = 4;
const MAX_PAYLOAD_BYTES = 16 * 1024;
const ROOM_CODE_REGEX = /^[A-Z0-9]{5}$/;
const VALID_DIFFICULTIES = new Set(["EASY", "NORMAL", "NIGHTMARE"]);
const VALID_STATUSES = new Set(["WAITING", "PLAYING", "ESCAPED", "ALL_CAUGHT"]);

const app = express();
app.use(express.json({ limit: "8kb" }));

// CORS for health checks / browser debugging
app.use((_req, res, next) => {
  res.setHeader("Access-Control-Allow-Origin", "*");
  res.setHeader("Access-Control-Allow-Headers", "Content-Type");
  next();
});

// In-memory rooms map: code -> Room
const rooms = new Map();

function sanitizeName(raw) {
  if (typeof raw !== "string") return "Runner";
  const cleaned = raw.trim().replace(/\s+/g, " ").slice(0, 24);
  return cleaned.length > 0 ? cleaned : "Runner";
}

function clampNum(val, min, max, fallback = 0) {
  const n = Number(val);
  if (!Number.isFinite(n)) return fallback;
  return Math.max(min, Math.min(max, n));
}

function clampCharId(raw) {
  const n = Math.floor(Number(raw));
  if (!Number.isFinite(n)) return 0;
  return Math.max(0, Math.min(6, n));
}

function randomRoomCode() {
  const alphabet = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
  for (let attempt = 0; attempt < 25; attempt++) {
    let code = "";
    for (let i = 0; i < 5; i++) {
      code += alphabet[crypto.randomInt(alphabet.length)];
    }
    if (!rooms.has(code)) return code;
  }
  return crypto.randomBytes(3).toString("hex").slice(0, 5).toUpperCase();
}

function randomSeed() {
  return crypto.randomInt(100000, 2147483000);
}

function sendJson(ws, payload) {
  if (ws && ws.readyState === WebSocket.OPEN) {
    ws.send(JSON.stringify(payload));
  }
}

function serializeRoom(room) {
  const players = [];
  for (const p of room.players.values()) {
    players.push({
      uid: p.uid,
      displayName: p.displayName,
      characterId: p.characterId,
      x: p.x,
      z: p.z,
      yaw: p.yaw,
      alive: p.alive,
      escaped: p.escaped,
      speaking: p.speaking,
    });
  }
  return {
    type: "room_state",
    roomCode: room.roomCode,
    hostUid: room.hostUid,
    status: room.status,
    difficulty: room.difficulty,
    mazeSeed: room.mazeSeed,
    maxPlayers: MAX_PLAYERS,
    fusesCollectedMask: room.fusesCollectedMask,
    exitUnlocked: room.exitUnlocked,
    chasers: room.chasers,
    players,
  };
}

function broadcastRoom(room, payload) {
  const encoded = JSON.stringify(payload);
  for (const p of room.players.values()) {
    if (p.ws && p.ws.readyState === WebSocket.OPEN) {
      p.ws.send(encoded);
    }
  }
}

function broadcastRoomState(room) {
  room.updatedAt = Date.now();
  broadcastRoom(room, serializeRoom(room));
}

function removeClientFromRoom(client) {
  const code = client.roomCode;
  if (!code) return;
  client.roomCode = null;

  const room = rooms.get(code);
  if (!room) return;
  room.players.delete(client.uid);

  if (room.players.size === 0) {
    rooms.delete(code);
    return;
  }

  if (room.hostUid === client.uid) {
    const next = room.players.values().next().value;
    if (next) room.hostUid = next.uid;
  }

  checkTerminalConditions(room);
  broadcastRoomState(room);
}

function checkTerminalConditions(room) {
  if (room.status !== "PLAYING" || room.players.size === 0) return;
  let anyRunning = false;
  let anyEscaped = false;
  for (const p of room.players.values()) {
    if (p.escaped) anyEscaped = true;
    else if (p.alive) anyRunning = true;
  }
  if (!anyRunning) {
    room.status = anyEscaped ? "ESCAPED" : "ALL_CAUGHT";
  }
}

// Health check endpoints for Render
app.get("/", (_req, res) => {
  res.json({
    ok: true,
    service: "escape-from-jeof-multiplayer",
    wsPath: "/ws",
    activeRooms: rooms.size,
  });
});

app.get("/health", (_req, res) => {
  res.status(200).json({ ok: true, activeRooms: rooms.size });
});

const server = http.createServer(app);
const wss = new WebSocketServer({
  server,
  path: "/ws",
  maxPayload: MAX_PAYLOAD_BYTES,
});

wss.on("connection", (ws) => {
  const client = {
    uid: "p_" + crypto.randomBytes(6).toString("hex"),
    ws,
    roomCode: null,
    alive: true,
    lastVoiceAt: 0,
  };

  sendJson(ws, { type: "welcome", uid: client.uid });

  ws.on("pong", () => {
    client.alive = true;
  });

  ws.on("message", (raw) => {
    let msg;
    try {
      msg = JSON.parse(raw.toString("utf8"));
    } catch {
      return;
    }
    if (!msg || typeof msg.type !== "string") return;

    switch (msg.type) {
      case "ping":
        sendJson(ws, { type: "pong", t: msg.t || Date.now() });
        break;

      case "create_room": {
        removeClientFromRoom(client);
        const roomCode = randomRoomCode();
        const difficulty = VALID_DIFFICULTIES.has(msg.difficulty) ? msg.difficulty : "NORMAL";
        const player = {
          uid: client.uid,
          ws,
          displayName: sanitizeName(msg.displayName),
          characterId: clampCharId(msg.characterId),
          x: 0,
          z: 0,
          yaw: 0,
          alive: true,
          escaped: false,
          speaking: false,
        };
        const room = {
          roomCode,
          hostUid: client.uid,
          status: "WAITING",
          difficulty,
          mazeSeed: randomSeed(),
          fusesCollectedMask: 0,
          exitUnlocked: false,
          chasers: [],
          players: new Map([[client.uid, player]]),
          updatedAt: Date.now(),
        };
        rooms.set(roomCode, room);
        client.roomCode = roomCode;
        broadcastRoomState(room);
        break;
      }

      case "join_room": {
        const code = typeof msg.roomCode === "string" ? msg.roomCode.trim().toUpperCase() : "";
        if (!ROOM_CODE_REGEX.test(code)) {
          sendJson(ws, { type: "error", message: "Enter a valid 5-character room code." });
          return;
        }
        const room = rooms.get(code);
        if (!room) {
          sendJson(ws, { type: "error", message: `Room ${code} not found.` });
          return;
        }
        if (room.roomCode !== client.roomCode) {
          if (room.status !== "WAITING") {
            sendJson(ws, { type: "error", message: "Match already in progress." });
            return;
          }
          if (room.players.size >= MAX_PLAYERS) {
            sendJson(ws, { type: "error", message: "Room is full (4/4 players)." });
            return;
          }
          removeClientFromRoom(client);
        }
        const player = {
          uid: client.uid,
          ws,
          displayName: sanitizeName(msg.displayName),
          characterId: clampCharId(msg.characterId),
          x: 0,
          z: 0,
          yaw: 0,
          alive: true,
          escaped: false,
          speaking: false,
        };
        room.players.set(client.uid, player);
        client.roomCode = code;
        broadcastRoomState(room);
        break;
      }

      case "leave_room": {
        removeClientFromRoom(client);
        sendJson(ws, { type: "left_room" });
        break;
      }

      case "update_profile": {
        const room = rooms.get(client.roomCode);
        const p = room && room.players.get(client.uid);
        if (!room || !p) return;
        p.displayName = sanitizeName(msg.displayName);
        p.characterId = clampCharId(msg.characterId);
        broadcastRoomState(room);
        break;
      }

      case "set_difficulty": {
        const room = rooms.get(client.roomCode);
        if (!room || room.hostUid !== client.uid || room.status !== "WAITING") return;
        if (VALID_DIFFICULTIES.has(msg.difficulty)) {
          room.difficulty = msg.difficulty;
          broadcastRoomState(room);
        }
        break;
      }

      case "start_match": {
        const room = rooms.get(client.roomCode);
        if (!room || room.hostUid !== client.uid) return;
        room.status = "PLAYING";
        room.mazeSeed = randomSeed();
        room.fusesCollectedMask = 0;
        room.exitUnlocked = false;
        room.chasers = [];
        for (const p of room.players.values()) {
          p.alive = true;
          p.escaped = false;
          p.speaking = false;
        }
        broadcastRoomState(room);
        break;
      }

      case "return_to_lobby": {
        const room = rooms.get(client.roomCode);
        if (!room || room.hostUid !== client.uid) return;
        room.status = "WAITING";
        room.mazeSeed = randomSeed();
        room.fusesCollectedMask = 0;
        room.exitUnlocked = false;
        room.chasers = [];
        for (const p of room.players.values()) {
          p.alive = true;
          p.escaped = false;
          p.speaking = false;
        }
        broadcastRoomState(room);
        break;
      }

      case "player_state": {
        const room = rooms.get(client.roomCode);
        const p = room && room.players.get(client.uid);
        if (!room || !p) return;
        p.x = clampNum(msg.x, -199, 199, p.x);
        p.z = clampNum(msg.z, -199, 199, p.z);
        p.yaw = clampNum(msg.yaw, -999, 999, p.yaw);
        if (typeof msg.alive === "boolean") p.alive = msg.alive;
        if (typeof msg.escaped === "boolean") p.escaped = msg.escaped;
        if (typeof msg.speaking === "boolean") p.speaking = msg.speaking;
        if (typeof msg.displayName === "string") p.displayName = sanitizeName(msg.displayName);
        if (msg.characterId !== undefined) p.characterId = clampCharId(msg.characterId);
        checkTerminalConditions(room);
        broadcastRoomState(room);
        break;
      }

      case "host_chasers": {
        const room = rooms.get(client.roomCode);
        if (!room || room.hostUid !== client.uid || room.status !== "PLAYING") return;
        if (!Array.isArray(msg.chasers)) return;
        room.chasers = msg.chasers.slice(0, 5).map((c) => ({
          type: Math.max(0, Math.min(4, Math.floor(Number(c.type) || 0))),
          x: clampNum(c.x, -199, 199, 0),
          z: clampNum(c.z, -199, 199, 0),
          yaw: clampNum(c.yaw, -999, 999, 0),
          chasing: Boolean(c.chasing),
        }));
        room.updatedAt = Date.now();
        broadcastRoom(room, { type: "chasers_state", chasers: room.chasers });
        break;
      }

      case "objective_update": {
        const room = rooms.get(client.roomCode);
        if (!room || room.status !== "PLAYING" || !room.players.has(client.uid)) return;
        const incomingMask = Math.floor(clampNum(msg.fusesCollectedMask, 0, 7, room.fusesCollectedMask));
        if (incomingMask >= room.fusesCollectedMask) {
          room.fusesCollectedMask = room.fusesCollectedMask | incomingMask;
        }
        if (msg.exitUnlocked === true) {
          room.exitUnlocked = true;
        }
        if (VALID_STATUSES.has(msg.status) && msg.status !== "WAITING") {
          room.status = msg.status;
        }
        broadcastRoomState(room);
        break;
      }

      case "voice_chunk": {
        const room = rooms.get(client.roomCode);
        if (!room || !room.players.has(client.uid)) return;
        const now = Date.now();
        if (now - client.lastVoiceAt < 80) return; // lightweight rate limit
        client.lastVoiceAt = now;
        const b64 = typeof msg.pcmMulawB64 === "string" ? msg.pcmMulawB64 : "";
        if (b64.length === 0 || b64.length > 8192) return;
        const packet = JSON.stringify({
          type: "voice_chunk",
          uid: client.uid,
          seq: Math.max(0, Math.floor(Number(msg.seq) || 0)),
          pcmMulawB64: b64,
          sampleRate: 8000,
          x: clampNum(msg.x, -199, 199, 0),
          z: clampNum(msg.z, -199, 199, 0),
        });
        // Relay ONLY to other players inside the same room
        for (const p of room.players.values()) {
          if (p.uid !== client.uid && p.ws && p.ws.readyState === WebSocket.OPEN) {
            p.ws.send(packet);
          }
        }
        break;
      }

      default:
        break;
    }
  });

  ws.on("close", () => {
    removeClientFromRoom(client);
  });

  ws.on("error", () => {
    removeClientFromRoom(client);
  });
});

// Keepalive sweep to drop dead sockets & clean stale rooms
const interval = setInterval(() => {
  for (const ws of wss.clients) {
    if (ws.readyState === WebSocket.OPEN) {
      ws.ping();
    }
  }
  const cutoff = Date.now() - 1000 * 60 * 30;
  for (const [code, room] of rooms.entries()) {
    if (room.players.size === 0 || room.updatedAt < cutoff) {
      rooms.delete(code);
    }
  }
}, 25000);

wss.on("close", () => clearInterval(interval));

server.listen(PORT, () => {
  console.log(`Escape from Jeof multiplayer server listening on port ${PORT} (ws path /ws)`);
});
