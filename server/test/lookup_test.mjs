// Recherche de profils avec et sans since (src/social.js), sur SQLite en mémoire qui imite D1 :
//   node server/test/lookup_test.mjs
import { DatabaseSync } from "node:sqlite";
import { lookupProfiles, social } from "../src/social.js";

const sql = new DatabaseSync(":memory:");
sql.exec("CREATE TABLE profiles (uuid TEXT PRIMARY KEY, data TEXT, updated INTEGER)");
const stmt = (q) => {
  let args = [];
  const st = {
    bind: (...a) => ((args = a), st),
    first: async () => sql.prepare(q).get(...args) ?? null,
    all: async () => ({ results: sql.prepare(q).all(...args) }),
    run: async () => ({ meta: { changes: Number(sql.prepare(q).run(...args).changes) } }),
  };
  return st;
};
const env = { DB: { prepare: stmt, batch: async (list) => Promise.all(list.map((s) => s.run())) } };
const A = "a".repeat(32), B = "b".repeat(32), C = "c".repeat(32);
const put = (u, skin, at) => sql.prepare("INSERT OR REPLACE INTO profiles VALUES (?, ?, ?)").run(u, JSON.stringify({ skin }), at);

let ok = 0, bad = 0;
const check = (label, cond, detail) => (cond ? ok++ : (bad++, console.log("ECHEC", label, detail ?? "")));
const look = async (b) => (await lookupProfiles(new Request("https://x/v2/lookup", { method: "POST", body: JSON.stringify(b) }), env)).json();

put(A, "u_1", 1000);
put(B, "u_2", 2000);
let r = await look({ uuids: [A, B, C] });
check("sans since : tous les profils", Object.keys(r.profiles).length === 2, r);
check("heure serveur renvoyée", typeof r.now === "number" && r.now > 0, r);
r = await look({ uuids: [A, B, C], since: 1500 });
check("since : seulement les modifiés", Object.keys(r.profiles).join() === B, r);
put(A, "u_3", 3000);
r = await look({ uuids: [A, B], since: 2500 });
check("since : nouveau skin vu", r.profiles[A]?.skin === "u_3" && !r.profiles[B], r);
r = await look({ uuids: [A, B], since: 9999 });
check("since : rien de neuf", Object.keys(r.profiles).length === 0 && r.now > 0, r);
r = await look({ uuids: [] });
check("liste vide", Object.keys(r.profiles).length === 0, r);

// publication : codes de skin acceptés, profil poussé au hub
sql.exec("CREATE TABLE users (uuid TEXT PRIMARY KEY, name TEXT, name_lower TEXT, created INTEGER, last_seen INTEGER, server TEXT)");
sql.exec("CREATE TABLE sessions (token TEXT PRIMARY KEY, uuid TEXT, expires INTEGER)");
const T = "e".repeat(64);
sql.prepare("INSERT INTO users VALUES (?, 'Alice', 'alice', 0, 0, NULL)").run(A);
sql.prepare("INSERT INTO sessions VALUES (?, ?, ?)").run(T, A, Date.now() + 60000);
const pushed = [];
env.HUB = { idFromName: () => "hub", get: () => ({ fetch: async (url, init) => (pushed.push(JSON.parse(init.body)), Response.json({ sent: 1 })) }) };
const publish = (skin) =>
  social(new Request("https://x/v2/profile", { method: "POST", headers: { authorization: "Bearer " + T }, body: JSON.stringify({ style: { colors: ["FFFFFF"] }, skin }) }), env, "/v2/profile");
const stored = () => JSON.parse(sql.prepare("SELECT data FROM profiles WHERE uuid = ?").get(A).data).skin;
const mojang = "m_" + "0123456789abcdef".repeat(4);
check("publication acceptée", (await publish(mojang)).status === 200, "");
check("code skin Mojang gardé", stored() === mojang, stored());
check("profil poussé au hub", pushed.length === 1 && pushed[0].uuid === A && pushed[0].profile.skin === mojang, pushed);
await publish("u_0123456789abcdef");
check("code skin du serveur gardé", stored() === "u_0123456789abcdef", stored());
await publish("m_../../evil");
check("code invalide vidé", stored() === "", stored());
// message à un ami : son client est prévenu tout de suite
sql.exec("CREATE TABLE friendships (a TEXT, b TEXT, since INTEGER, PRIMARY KEY (a, b))");
sql.exec("CREATE TABLE messages (id INTEGER PRIMARY KEY AUTOINCREMENT, from_uuid TEXT, to_uuid TEXT, text TEXT, created INTEGER)");
sql.prepare("INSERT INTO friendships VALUES (?, ?, 0), (?, ?, 0)").run(A, B, B, A);
const nudges = [];
env.HUB = { idFromName: () => "hub", get: () => ({ fetch: async (url, init) => (nudges.push([new URL(url).pathname, JSON.parse(init.body)]), Response.json({ sent: 1 })) }) };
const sent = await social(new Request("https://x/v2/messages", { method: "POST", headers: { authorization: "Bearer " + T }, body: JSON.stringify({ to: B, text: "salut" }) }), env, "/v2/messages");
check("message envoyé", sent.status === 200, sent.status);
check("ami prévenu du message", nudges.some(([p, b]) => p === "/nudge" && b.what === "inbox" && b.to[0] === B), nudges);
// état en direct : poussé aux abonnés, vide quand il s'arrête
const liveReq = (b) => social(new Request("https://x/v2/live", { method: "POST", headers: { authorization: "Bearer " + T }, body: JSON.stringify(b) }), env, "/v2/live");
nudges.length = 0;
check("j'écris", (await liveReq({ typing: true })).status === 200, "");
let lv = nudges.find(([p, b]) => p === "/push" && b.t === "live")?.[1];
check("état poussé : en train d'écrire", lv && lv.uuid === A && lv.live.typing === true, nudges);
nudges.length = 0;
await liveReq({ typing: false });
lv = nudges.find(([p, b]) => p === "/push" && b.t === "live")?.[1];
check("état poussé : arrêt", lv && Object.keys(lv.live).length === 0, nudges);
env.HUB = { idFromName: () => "hub", get: () => ({ fetch: async () => { throw new Error("hub down"); } }) };
check("hub en panne : publication quand même", (await publish(mojang)).status === 200 && stored() === mojang, stored());

console.log(`${ok} réussis, ${bad} échecs`);
process.exit(bad ? 1 : 0);
