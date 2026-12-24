const http = require("http");
const WebSocket = require("ws");
const { WebcastPushConnection } = require("tiktok-live-connector");

const PORT = process.env.PORT || 3000;

// Ganti dengan username TikTok default (tanpa tanda @) jika tidak dikirim lewat URL
const DEFAULT_TIKTOK_USERNAME = process.env.TIKTOK_USERNAME || "homefinds.id";

// Buat HTTP server agar mudah dicek statusnya (health check untuk Render/Railway)
const server = http.createServer((req, res) => {
  res.writeHead(200, { "Content-Type": "application/json" });
  res.end(
    JSON.stringify({
      status: "ok",
      service: "KetelStream Real Viewer Server",
      usage: "ws://HOST/?user=username_tiktok"
    })
  );
});

const wss = new WebSocket.Server({ server });

// Menyimpan koneksi aktif ke TikTok Live per username agar tidak duplikat
const activeRooms = new Map();

function getOrCreateRoom(username) {
  const cleanUser = username.replace(/^@/, "").trim().toLowerCase();
  if (activeRooms.has(cleanUser)) {
    return activeRooms.get(cleanUser);
  }

  const roomState = {
    username: cleanUser,
    clients: new Set(),
    viewerCount: 0,
    connection: new WebcastPushConnection(cleanUser),
    connected: false,
    reconnectTimer: null
  };

  function broadcast(payload) {
    const data = JSON.stringify(payload);
    for (const client of roomState.clients) {
      if (client.readyState === WebSocket.OPEN) {
        client.send(data);
      }
    }
  }

  function connectToTikTok() {
    if (roomState.clients.size === 0) return;

    roomState.connection
      .connect()
      .then((state) => {
        roomState.connected = true;
        console.log(`[TikTok] Terhubung ke @${cleanUser} (Room ID: ${state.roomId})`);
        broadcast({ type: "status", connected: true, username: cleanUser, viewerCount: roomState.viewerCount });
      })
      .catch((err) => {
        roomState.connected = false;
        console.error(`[TikTok] Gagal terhubung ke @${cleanUser}:`, err.message || err);
        broadcast({ type: "status", connected: false, error: "Menunggu LIVE dimulai..." });

        // Coba sambungkan ulang setiap 10 detik selama masih ada HP/app yang terhubung
        clearTimeout(roomState.reconnectTimer);
        if (roomState.clients.size > 0) {
          roomState.reconnectTimer = setTimeout(connectToTikTok, 10000);
        }
      });
  }

  // Event utama: Jumlah penonton asli berubah
  roomState.connection.on("roomUser", (data) => {
    if (typeof data.viewerCount === "number") {
      roomState.viewerCount = data.viewerCount;
      broadcast({
        type: "viewer",
        viewerCount: data.viewerCount,
        username: cleanUser
      });
    }
  });

  // Event tambahan: Komentar asli
  roomState.connection.on("chat", (data) => {
    broadcast({
      type: "chat",
      uniqueId: data.uniqueId,
      nickname: data.nickname,
      comment: data.comment
    });
  });

  // Event tambahan: Gift asli
  roomState.connection.on("gift", (data) => {
    broadcast({
      type: "gift",
      uniqueId: data.uniqueId,
      nickname: data.nickname,
      giftName: data.giftName,
      repeatCount: data.repeatCount || 1
    });
  });

  roomState.connection.on("streamEnd", () => {
    console.log(`[TikTok] LIVE @${cleanUser} telah berakhir.`);
    roomState.connected = false;
    roomState.viewerCount = 0;
    broadcast({ type: "viewer", viewerCount: 0, streamEnded: true });
  });

  roomState.connection.on("disconnected", () => {
    roomState.connected = false;
    clearTimeout(roomState.reconnectTimer);
    if (roomState.clients.size > 0) {
      roomState.reconnectTimer = setTimeout(connectToTikTok, 5000);
    }
  });

  roomState.start = connectToTikTok;
  activeRooms.set(cleanUser, roomState);
  connectToTikTok();
  return roomState;
}

wss.on("connection", (ws, req) => {
  const url = new URL(req.url, `http://${req.headers.host}`);
  const requestedUser = url.searchParams.get("user") || DEFAULT_TIKTOK_USERNAME;
  const cleanUser = requestedUser.replace(/^@/, "").trim().toLowerCase();

  console.log(`[WS] KetelStream terhubung memantau @${cleanUser}`);

  const room = getOrCreateRoom(cleanUser);
  room.clients.add(ws);

  // Kirim angka terakhir yang sudah tersimpan saat app baru terhubung
  ws.send(
    JSON.stringify({
      type: "viewer",
      viewerCount: room.viewerCount,
      username: cleanUser
    })
  );

  ws.on("close", () => {
    room.clients.delete(ws);
    console.log(`[WS] KetelStream terputus dari @${cleanUser} (sisa klien: ${room.clients.size})`);

    // Jika tidak ada lagi yang memantau, tutup koneksi ke TikTok agar hemat RAM
    if (room.clients.size === 0) {
      clearTimeout(room.reconnectTimer);
      try {
        room.connection.disconnect();
      } catch (_) {}
      activeRooms.delete(cleanUser);
    }
  });
});

server.listen(PORT, () => {
  console.log(`KetelStream Real Viewer Server berjalan di port ${PORT}`);
});
