// Hub en direct (src/hub.js) avec un faux Durable Object sur SQLite en mémoire :
//   node server/test/hub_test.mjs
import { DatabaseSync } from "node:sqlite";

globalThis.WebSocketRequestResponsePair = class {
  constructor(req, res) {
    this.req = req;
    this.res = res;
  }
};
const { Hub } = await import("../src/hub.js");

// base D1 du Worker : profils publiés
const d1 = new DatabaseSync(":memory:");
d1.exec("CREATE TABLE profiles (uuid TEXT PRIMARY KEY, data TEXT, updated INTEGER)");
const stmt = (q) => {
  let args = [];
  const st = {
    bind: (...a) => ((args = a), st),
    first: async () => d1.prepare(q).get(...args) ?? null,
    all: async () => ({ results: d1.prepare(q).all(...args) }),
    run: async () => ({ meta: { changes: Number(d1.prepare(q).run(...args).changes) } }),
  };
  return st;
};
const env = { DB: { prepare: stmt, batch: async (list) => Promise.all(list.map((s) => s.run())) } };

// stockage SQL et sockets du Durable Object
const local = new DatabaseSync(":memory:");
const tagged = new Map();
const ctx = {
  storage: {
    sql: {
      exec(q, ...raw) {
        // the Durable Object binds ArrayBuffer as BLOB, node:sqlite wants a typed array
        const args = raw.map((a) => (a instanceof ArrayBuffer ? new Uint8Array(a) : a));
        const st = local.prepare(q);
        const rows = /^\s*SELECT/i.test(q) ? st.all(...args) : (st.run(...args), []);
        return { toArray: () => rows, one: () => rows[0] };
      },
    },
  },
  setWebSocketAutoResponse() {},
  acceptWebSocket(ws, tags) {
    for (const t of tags) tagged.set(t, [...(tagged.get(t) || []), ws]);
  },
  getWebSockets(tag) {
    return tagged.get(tag) || [];
  },
};
const hub = new Hub(ctx, env);

let ok = 0, bad = 0;
const check = (label, cond, detail) => (cond ? ok++ : (bad++, console.log("ECHEC", label, detail ?? "")));
const A = "a".repeat(32), B = "b".repeat(32), C = "c".repeat(32);

function socket(sock, uuid) {
  const ws = {
    sent: [],
    send(m) {
      this.sent.push(JSON.parse(m));
    },
    serializeAttachment(a) {
      this.att = a;
    },
    deserializeAttachment() {
      return this.att;
    },
  };
  ctx.acceptWebSocket(ws, [sock]);
  ws.serializeAttachment({ sock, uuid });
  return ws;
}

d1.prepare("INSERT INTO profiles VALUES (?, ?, ?)").run(B, JSON.stringify({ skin: "u_1111111111111111" }), 1000);
const wsA = socket("s1", A);
await hub.webSocketMessage(wsA, JSON.stringify({ t: "sub", add: [B, C, "pas-un-uuid"] }));
const first = wsA.sent[0];
check("abonnement : profils actuels", first?.t === "profiles" && first.profiles[B]?.skin === "u_1111111111111111", first);
check("abonnement : joueur sans le mod absent", first && first.asked.length === 2 && !first.profiles[C], first);

let res, r = await (await hub.fetch(new Request("https://hub/push", { method: "POST", body: JSON.stringify({ uuid: B, profile: { skin: "m_" + "f".repeat(64) } }) }))).json();
check("push : un abonné prévenu", r.sent === 1, r);
check("push : profil reçu", wsA.sent[1]?.t === "profile" && wsA.sent[1].uuid === B && wsA.sent[1].profile.skin.startsWith("m_"), wsA.sent[1]);
r = await (await hub.fetch(new Request("https://hub/push", { method: "POST", body: JSON.stringify({ uuid: A, profile: {} }) }))).json();
check("push : personne abonné", r.sent === 0, r);

await hub.webSocketMessage(wsA, JSON.stringify({ t: "sub", remove: [B] }));
r = await (await hub.fetch(new Request("https://hub/push", { method: "POST", body: JSON.stringify({ uuid: B, profile: {} }) }))).json();
check("désabonnement", r.sent === 0, r);

const wsB = socket("s2", B);
await hub.webSocketMessage(wsB, JSON.stringify({ t: "sub", add: [C] }));
hub.webSocketClose(wsB);
r = await (await hub.fetch(new Request("https://hub/push", { method: "POST", body: JSON.stringify({ uuid: C, profile: {} }) }))).json();
check("socket fermé : plus prévenu", r.sent === 1, r);
tagged.delete("s1");
r = await (await hub.fetch(new Request("https://hub/push", { method: "POST", body: JSON.stringify({ uuid: C, profile: {} }) }))).json();
const left = local.prepare("SELECT COUNT(*) AS n FROM subs").get().n;
check("socket disparu : lignes nettoyées", r.sent === 0 && left === 0, { r, left });

const wsC = socket("s3", C);
ctx.acceptWebSocket(wsC, ["u:" + C]);
await hub.webSocketMessage(wsC, JSON.stringify({ t: "sub", add: [A] }));
r = await (await hub.fetch(new Request("https://hub/push", { method: "POST", body: JSON.stringify({ t: "live", uuid: A, now: 5, live: { typing: true } }) }))).json();
check("état en direct poussé", r.sent === 1 && wsC.sent.at(-1)?.t === "live" && wsC.sent.at(-1).live.typing === true && wsC.sent.at(-1).now === 5, wsC.sent.at(-1));

// alerte (message, amis) : seulement aux sockets de ce joueur
r = await (await hub.fetch(new Request("https://hub/nudge", { method: "POST", body: JSON.stringify({ to: [C, B], what: "inbox" }) }))).json();
check("alerte envoyée au bon joueur", r.sent === 1 && wsC.sent.at(-1)?.t === "nudge" && wsC.sent.at(-1).what === "inbox", { r, sent: wsC.sent });
res = await hub.fetch(new Request("https://hub/nudge", { method: "POST", body: JSON.stringify({ to: [C], what: "<script>" }) }));
check("alerte inconnue refusée", res.status === 400, res.status);

const bytes = new Uint8Array([1, 2, 3, 4]);
res = await hub.fetch(new Request("https://hub/blob?k=skin:x:h1", { method: "PUT", body: bytes, headers: { "x-meta": '{"hash":"h1"}' } }));
check("fichier gardé", res.status === 204, res.status);
res = await hub.fetch(new Request("https://hub/blob?k=skin:x:h1"));
const back = new Uint8Array(await res.arrayBuffer());
check("fichier relu tout de suite", res.status === 200 && back.join() === "1,2,3,4" && JSON.parse(res.headers.get("x-meta")).hash === "h1", back);
res = await hub.fetch(new Request("https://hub/blob?k=skin:x:inconnu"));
check("fichier inconnu", res.status === 404, res.status);

console.log(`${ok} réussis, ${bad} échecs`);
process.exit(bad ? 1 : 0);
