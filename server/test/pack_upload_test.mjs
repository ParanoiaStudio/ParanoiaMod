// Test local de la publication de packs (src/packs.js) : quota normal, quota des packs envoyés avec un dossier,
// et pas de doublon quand un dossier renvoie un pack déjà publié. SQLite en mémoire, aucun déploiement :
//   node server/test/pack_upload_test.mjs
import { DatabaseSync } from "node:sqlite";
import { readFileSync } from "node:fs";
import { packs, looksLikePack } from "../src/packs.js";

const sql = new DatabaseSync(":memory:");
const schema = readFileSync(new URL("../schema.sql", import.meta.url), "utf8");
sql.exec(schema.slice(schema.indexOf("CREATE TABLE IF NOT EXISTS packs ("), schema.indexOf(");", schema.indexOf("CREATE TABLE IF NOT EXISTS packs (")) + 2));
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
const store = new Map();
const env = {
  DB: { prepare: stmt, batch: async (list) => Promise.all(list.map((s) => s.run())) },
  PROFILES: { put: async (k, v) => store.set(k, v), get: async (k) => store.get(k) ?? null, delete: async (k) => store.delete(k) },
};
const A = { uuid: "a".repeat(32), name: "Alice" };

let ok = 0, bad = 0;
const check = (label, cond, detail) => (cond ? ok++ : (bad++, console.log("ECHEC", label, detail ?? "")));
/** A zip-looking body: local file header magic, then pack.mcmeta in the tail. */
const zip = (n) => new Uint8Array([0x50, 0x4b, 0x03, 0x04, ...new TextEncoder().encode("x".repeat(n) + "pack.mcmeta"), ...new Array(22).fill(0)]);
const publish = async (name, body, folder) => {
  const headers = { "x-pack-name": encodeURIComponent(name), "content-type": "application/zip" };
  if (folder) headers["x-pack-folder"] = "1";
  const r = await packs(new Request("https://x/v2/packs", { method: "POST", headers, body }), env, A, "/v2/packs");
  return { status: r.status, body: await r.json() };
};

const ids = [];
for (let i = 0; i < 3; i++) ids.push((await publish("Pack " + i, zip(i), false)).body.id);
check("3 packs par jour publiés", ids.every(Boolean), ids);
let r = await publish("Pack 3", zip(3), false);
check("4e pack seul refusé (quota normal)", r.status === 429, r);

r = await publish("Folder pack", zip(10), true);
check("pack envoyé avec un dossier accepté au-delà de 3", r.status === 200 && r.body.id, r);
const first = r.body.id;
r = await publish("Folder pack", zip(10), true);
check("même pack renvoyé par un dossier : même id, pas de doublon", r.status === 200 && r.body.id === first, r);
check("une seule copie en base", sql.prepare("SELECT COUNT(*) AS n FROM packs WHERE name = 'Folder pack'").get().n === 1);
r = await publish("Folder pack", zip(11), true);
check("même nom mais autre contenu : nouveau pack", r.status === 200 && r.body.id !== first, r);

for (let i = 0; i < 40; i++) r = await publish("Bulk " + i, zip(100 + i), true);
check("quota des dossiers atteint à 40 par jour", r.status === 429 && /40/.test(r.body.message), r);

// a pack with thousands of files: pack.mcmeta is listed early in a central directory far bigger than 256 KB
{
  const enc = new TextEncoder();
  const dir = enc.encode("PK\x01\x02pack.mcmeta" + "PK\x01\x02assets/minecraft/textures/x.png".repeat(15000));
  const big = (name) => {
    const head = new Uint8Array([0x50, 0x4b, 0x03, 0x04, ...new Array(100).fill(0)]);
    const d = name === "pack.mcmeta" ? dir : enc.encode(new TextDecoder().decode(dir).replace("pack.mcmeta", "other.json"));
    const end = new Uint8Array(22);
    end.set([0x50, 0x4b, 0x05, 0x06]);
    new DataView(end.buffer).setUint32(12, d.length, true);
    new DataView(end.buffer).setUint32(16, head.length, true);
    const out = new Uint8Array(head.length + d.length + 22);
    out.set(head);
    out.set(d, head.length);
    out.set(end, head.length + d.length);
    return out;
  };
  check("pack à grand répertoire accepté", dir.length > 262144 && looksLikePack(big("pack.mcmeta")));
  check("zip sans pack.mcmeta refusé", !looksLikePack(big("other")));
}

console.log(`${ok} réussis, ${bad} échecs`);
process.exit(bad ? 1 : 0);
