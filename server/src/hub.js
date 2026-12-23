import { profilesFor } from "./social.js";

/**
 * Live hub, one Durable Object for the whole mod. Clients keep a WebSocket open and subscribe to the players they
 * can see; a profile change is pushed to those subscribers at once instead of waiting for their next lookup.
 * It also keeps media by hash: one location, so a file read right after it was written is never a stale KV copy.
 *
 *   GET  /ws          WebSocket (the Worker checked the session and sets x-uuid)
 *   POST /push        { uuid, profile }  ->  sent to every socket subscribed to uuid
 *   PUT  /blob?k=     body = bytes, x-meta = JSON metadata, kept BLOB_DAYS
 *   GET  /blob?k=     bytes with x-meta, or 404
 *
 * Client messages: {"t":"sub","add":[uuid,...],"remove":[uuid,...]}, answered with
 * {"t":"profiles","asked":[...],"profiles":{...}}. "ping" gets "pong" without waking the object.
 * Pushed: {"t":"profile","uuid":...,"profile":{...}}.
 */

const UUID = /^[0-9a-f]{32}$/;
const MAX_SUBS = 1000;
const BLOB_DAYS = 30;

export class Hub {
  constructor(ctx, env) {
    this.ctx = ctx;
    this.env = env;
    const sql = ctx.storage.sql;
    sql.exec("CREATE TABLE IF NOT EXISTS subs (uuid TEXT NOT NULL, sock TEXT NOT NULL, PRIMARY KEY (uuid, sock))");
    sql.exec("CREATE INDEX IF NOT EXISTS subs_sock ON subs (sock)");
    sql.exec("CREATE TABLE IF NOT EXISTS blobs (k TEXT PRIMARY KEY, data BLOB NOT NULL, meta TEXT NOT NULL, expires INTEGER NOT NULL)");
    ctx.setWebSocketAutoResponse(new WebSocketRequestResponsePair("ping", "pong"));
  }

  async fetch(req) {
    const url = new URL(req.url);
    if (url.pathname === "/ws") return this.open(req);
    if (url.pathname === "/push" && req.method === "POST") return this.push(await req.json());
    if (url.pathname === "/nudge" && req.method === "POST") return this.nudge(await req.json());
    if (url.pathname === "/blob") {
      const k = url.searchParams.get("k") || "";
      if (req.method === "PUT") return this.blobPut(k, await req.arrayBuffer(), req.headers.get("x-meta") || "{}");
      if (req.method === "GET") return this.blobGet(k);
    }
    return new Response("not found", { status: 404 });
  }

  open(req) {
    const uuid = req.headers.get("x-uuid") || "";
    if (req.headers.get("upgrade") !== "websocket" || !UUID.test(uuid)) return new Response("websocket expected", { status: 426 });
    const [client, server] = Object.values(new WebSocketPair());
    const sock = crypto.randomUUID();
    // tags find this socket again after the object hibernated: by socket for subscriptions, by owner for nudges
    this.ctx.acceptWebSocket(server, [sock, "u:" + uuid]);
    server.serializeAttachment({ sock, uuid });
    return new Response(null, { status: 101, webSocket: client });
  }

  /** Tells these players' clients to fetch now: what = "inbox" (new message) or "social" (friends, requests, invites). */
  nudge({ to, what }) {
    if (!Array.isArray(to) || !["inbox", "social"].includes(what)) return new Response("bad", { status: 400 });
    const text = JSON.stringify({ t: "nudge", what });
    let sent = 0;
    for (const u of new Set(to.map(String))) {
      if (!UUID.test(u)) continue;
      for (const ws of this.ctx.getWebSockets("u:" + u)) {
        try {
          ws.send(text);
          sent++;
        } catch {}
      }
    }
    return Response.json({ sent });
  }

  async webSocketMessage(ws, msg) {
    if (typeof msg !== "string") return;
    let m;
    try {
      m = JSON.parse(msg);
    } catch {
      return;
    }
    if (m?.t !== "sub") return;
    const { sock } = ws.deserializeAttachment();
    const clean = (list) => (Array.isArray(list) ? [...new Set(list.map(String))].filter((u) => UUID.test(u)) : []);
    const sql = this.ctx.storage.sql;
    for (const u of clean(m.remove)) sql.exec("DELETE FROM subs WHERE uuid = ? AND sock = ?", u, sock);
    const count = sql.exec("SELECT COUNT(*) AS n FROM subs WHERE sock = ?", sock).one().n;
    const add = clean(m.add).slice(0, Math.max(0, MAX_SUBS - count));
    for (const u of add) sql.exec("INSERT OR IGNORE INTO subs (uuid, sock) VALUES (?, ?)", u, sock);
    // like a first lookup: the current profile of every new subscription, absent = not a mod player
    for (let i = 0; i < add.length; i += 100) {
      const asked = add.slice(i, i + 100);
      const profiles = await profilesFor(this.env, asked);
      ws.send(JSON.stringify({ t: "profiles", asked, profiles }));
    }
  }

  webSocketClose(ws) {
    this.forget(ws);
  }

  webSocketError(ws) {
    this.forget(ws);
  }

  forget(ws) {
    const a = ws.deserializeAttachment();
    if (a?.sock) this.ctx.storage.sql.exec("DELETE FROM subs WHERE sock = ?", a.sock);
  }

  push(body) {
    const uuid = String(body?.uuid || "");
    const live = body?.t === "live";
    if (!UUID.test(uuid) || !(live ? body.live : body.profile)) return new Response("bad request", { status: 400 });
    const msg = JSON.stringify(live ? { t: "live", uuid, now: body.now, live: body.live } : { t: "profile", uuid, profile: body.profile });
    const sql = this.ctx.storage.sql;
    let sent = 0;
    for (const { sock } of sql.exec("SELECT sock FROM subs WHERE uuid = ?", uuid).toArray()) {
      const sockets = this.ctx.getWebSockets(sock);
      // rows left by sockets that closed while the object was evicted
      if (!sockets.length) sql.exec("DELETE FROM subs WHERE sock = ?", sock);
      for (const ws of sockets) {
        try {
          ws.send(msg);
          sent++;
        } catch {}
      }
    }
    return Response.json({ sent });
  }

  blobPut(k, data, meta) {
    if (!k || k.length > 200) return new Response("bad key", { status: 400 });
    const now = Date.now();
    const sql = this.ctx.storage.sql;
    sql.exec("DELETE FROM blobs WHERE expires < ?", now);
    sql.exec("INSERT OR REPLACE INTO blobs (k, data, meta, expires) VALUES (?, ?, ?, ?)", k, data, meta, now + BLOB_DAYS * 86400000);
    return new Response(null, { status: 204 });
  }

  blobGet(k) {
    const row = this.ctx.storage.sql.exec("SELECT data, meta FROM blobs WHERE k = ? AND expires > ?", k, Date.now()).toArray()[0];
    if (!row) return new Response("not found", { status: 404 });
    return new Response(row.data, { headers: { "x-meta": row.meta } });
  }
}
