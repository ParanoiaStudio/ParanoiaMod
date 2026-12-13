// Test local des profils de packs (src/packs.js) sur une base SQLite en mémoire qui imite D1 (aucun déploiement) :
//   node server/test/profiles_test.mjs
import { DatabaseSync } from "node:sqlite";
import { packs } from "../src/packs.js";

const sql = new DatabaseSync(":memory:");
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
// D1 uses ?1 ?2 … ; node:sqlite accepts the same numbered form
const env = { DB: { prepare: stmt, batch: async (list) => Promise.all(list.map((s) => s.run())) } };
const A = { uuid: "a".repeat(32), name: "Alice" }, B = { uuid: "b".repeat(32), name: "Bob" };
const U = [B, { uuid: "c".repeat(32) }, { uuid: "d".repeat(32) }];

let ok = 0, bad = 0;
const check = (label, cond, detail) => (cond ? ok++ : (bad++, console.log("ECHEC", label, detail ?? "")));
const call = async (user, method, path, body) => {
  const r = await packs(new Request("https://x" + path, { method, body: body && JSON.stringify(body) }), env, user, new URL("https://x" + path).pathname);
  return r ? { status: r.status, body: await r.json() } : null;
};

let r = await call(A, "POST", "/v2/packs/profiles", { name: "x", packs: [{ name: "a.zip" }] });
check("nom trop court", r.status === 400, r.body);
r = await call(A, "POST", "/v2/packs/profiles", { name: "PvP clair", packs: [] });
check("profil vide", r.status === 400, r.body);
r = await call(A, "POST", "/v2/packs/profiles", { name: "PvP clair", packs: [{ name: "../evil" }] });
check("chemin refusé", r.status === 400, r.body);
r = await call(A, "POST", "/v2/packs/profiles", { name: "PvP clair", packs: [{ name: "vanilla" }, { name: "file/Faithful.zip", id: "0123456789abcdef" }, { name: "file/Mine.zip", id: "nope" }] });
check("profil publié", r.status === 200 && /^[0-9a-f]{16}$/.test(r.body.id), r.body);
const id = r.body.id;
r = await call(B, "GET", "/v2/packs/profiles?sort=new");
const p = r.body.profiles[0];
check("liste", r.status === 200 && r.body.profiles.length === 1, r.body);
check("packs gardés dans l'ordre, id invalide retiré", p.packs.length === 3 && p.packs[1].id === "0123456789abcdef" && !("id" in p.packs[2]), p.packs);
check("pas à moi", p.mine === false && p.author === "Alice", p);
await call(B, "POST", `/v2/packs/profiles/${id}/use`);
await call(B, "POST", `/v2/packs/profiles/${id}/use`);
r = await call(A, "GET", "/v2/packs/profiles");
check("utilisation comptée une fois", r.body.profiles[0].uses === 1 && r.body.profiles[0].mine === true, r.body.profiles[0]);
r = await call(B, "POST", `/v2/packs/profiles/${id}/delete`);
check("suppression par un autre refusée", r.status === 403, r.body);
for (const u of U) await call(u, "POST", `/v2/packs/profiles/${id}/report`);
r = await call(A, "GET", "/v2/packs/profiles");
check("masqué après 3 signalements", r.body.profiles.length === 0, r.body);
r = await call(A, "POST", `/v2/packs/profiles/${id}/delete`);
check("supprimé par l'auteur", r.status === 200, r.body);
check("route inconnue -> null", (await call(A, "GET", "/v2/packs/profiles/zz")) === null);

// item styles travel with the profile, and a profile can hold only them
const map = "cat:crystal=Potato.zip;item:minecraft:cobweb=Blue_cobs.zip";
r = await call(A, "POST", "/v2/packs/profiles", { name: "Styles only", packs: [], items: { map, packs: [{ name: "Potato.zip", id: "0123456789abcdef" }] } });
check("styles seuls publiés", r.status === 200, r.body);
r = await call(B, "GET", "/v2/packs/profiles?sort=new");
const it = r.body.profiles.find((x) => x.name === "Styles only");
check("styles renvoyés", it && it.items.map === map && it.items.packs[0].id === "0123456789abcdef" && it.packs.length === 0, it);
r = await call(A, "POST", "/v2/packs/profiles", { name: "Bad styles", packs: [], items: { map: "cat:crystal=../evil.zip" } });
check("style avec chemin refusé", r.status === 400, r.body);
r = await call(A, "POST", "/v2/packs/profiles", { name: "Bad key", packs: [{ name: "a.zip" }], items: { map: "drop table=x.zip" } });
check("clé de style refusée", r.status === 400, r.body);
const colored = "cat:steak=\u00a7aReimagined\u00a70_\u00a78[v1.47.1]\u00a70.zip";
r = await call(A, "POST", "/v2/packs/profiles", { name: "Colored", packs: [{ name: "file/\u00a7aReimagined.zip" }], items: { map: colored, packs: [{ name: "\u00a7aReimagined\u00a70_\u00a78[v1.47.1]\u00a70.zip" }] } });
check("nom de pack avec \u00a7 accepté", r.status === 200, r.body);
r = await call(B, "GET", "/v2/packs/profiles?sort=new");
const col = r.body.profiles.find((x) => x.name === "Colored");
check("\u00a7 gardé tel quel", col && col.items.map === colored && col.packs[0].name === "file/\u00a7aReimagined.zip", col);
r = await call(A, "POST", "/v2/packs/profiles", { name: "Plain packs", packs: [{ name: "file/a.zip" }] });
r = await call(B, "GET", "/v2/packs/profiles?sort=new");
check("sans styles -> items null", r.body.profiles.find((x) => x.name === "Plain packs").items === null, r.body);

// shared again under the same name: the same folder, updated with the packs' ids
r = await call(A, "POST", "/v2/packs/profiles", { name: "Shared twice", packs: [{ name: "file/K.zip" }] });
const once = r.body.id;
r = await call(A, "POST", "/v2/packs/profiles", { name: "Shared twice", packs: [{ name: "file/K.zip", id: "0123456789abcdef" }] });
check("repartage : même id", r.body.id === once, r.body);
r = await call(B, "GET", "/v2/packs/profiles?sort=new");
const twice = r.body.profiles.filter((x) => x.name === "Shared twice");
check("repartage : une seule entrée, avec l'id du pack", twice.length === 1 && twice[0].packs[0].id === "0123456789abcdef", twice);
r = await call(B, "POST", "/v2/packs/profiles", { name: "Shared twice", packs: [{ name: "file/B.zip" }] });
check("même nom par un autre joueur : nouvelle entrée", r.body.id && r.body.id !== once, r.body);

console.log(`${ok} réussis, ${bad} échecs`);
process.exit(bad ? 1 : 0);
