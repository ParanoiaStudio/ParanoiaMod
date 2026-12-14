// Recherche de profils avec et sans since (src/social.js), sur SQLite en mémoire qui imite D1 :
//   node server/test/lookup_test.mjs
import { DatabaseSync } from "node:sqlite";
import { lookupProfiles } from "../src/social.js";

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

console.log(`${ok} réussis, ${bad} échecs`);
process.exit(bad ? 1 : 0);
