import { json, fail } from "./http.js";

/**
 * Community texture packs. Metadata and counters live in D1, the zip in KV (limit 25 MiB per value).
 * Every route needs a session, so each like, view and download is tied to one verified account.
 *
 * GET  /v2/packs?sort=popular|new     list
 * POST /v2/packs                      publish: zip as body, x-pack-name header
 * GET  /v2/packs/:id/file             download
 * POST /v2/packs/:id/like             toggle
 * POST /v2/packs/views                { ids: [...] }, counted once per account
 * POST /v2/packs/:id/report           hidden after REPORT_LIMIT accounts report it
 * POST /v2/packs/:id/delete           by its author
 *
 * Pack profiles (a set of enabled packs and their order, shared so others can switch to the same look):
 * GET  /v2/packs/profiles?sort=popular|new          list
 * POST /v2/packs/profiles                           { name, packs: [{ name, id? }], items?: { map, packs } } bottom to top; id = community pack
 *                                                   (same owner and name as a folder already shared: that one is updated)
 * POST /v2/packs/profiles/:id/use                   counted once per account
 * POST /v2/packs/profiles/:id/report                hidden after REPORT_LIMIT accounts report it
 * POST /v2/packs/profiles/:id/delete                by its author
 */

const MAX_BYTES = 20 * 1024 * 1024;
const UPLOADS_PER_DAY = 3;
/** Packs sent while sharing a folder (x-pack-folder: 1): a folder holds up to 32 packs. */
const FOLDER_UPLOADS_PER_DAY = 40;
const REPORT_LIMIT = 3;
const DAY = 86400000;


function cleanName(raw) {
  const name = decodeURIComponent(String(raw || ""))
    .replace(/§./g, "")
    .replace(/\.zip$/i, "")
    .replace(/[\u0000-\u001f]/g, "")
    .trim();
  return name.length >= 3 && name.length <= 40 ? name : null;
}

/**
 * A resource pack: zip magic, and pack.mcmeta in the central directory. Its place comes from the end record, so packs
 * with thousands of files (a directory far bigger than the tail) pass; without a readable end record, the tail is read.
 */
export function looksLikePack(bytes) {
  if (bytes.length < 22 || bytes[0] !== 0x50 || bytes[1] !== 0x4b || bytes[2] !== 0x03 || bytes[3] !== 0x04) return false;
  const latin1 = (a, b) => new TextDecoder("latin1").decode(bytes.subarray(a, b));
  const u32 = (i) => (bytes[i] | (bytes[i + 1] << 8) | (bytes[i + 2] << 16) | (bytes[i + 3] << 24)) >>> 0;
  // end of central directory record: 22 bytes plus a comment of up to 65535
  for (let i = bytes.length - 22; i >= Math.max(0, bytes.length - 22 - 65535); i--) {
    if (bytes[i] !== 0x50 || bytes[i + 1] !== 0x4b || bytes[i + 2] !== 0x05 || bytes[i + 3] !== 0x06) continue;
    const size = u32(i + 12), offset = u32(i + 16);
    if (size !== 0xffffffff && offset !== 0xffffffff && offset + size <= i) return latin1(offset, offset + size).includes("pack.mcmeta");
    break;
  }
  return latin1(Math.max(0, bytes.length - 262144), bytes.length).includes("pack.mcmeta");
}

async function list(req, env, user) {
  const sort = new URL(req.url).searchParams.get("sort") === "new" ? "created DESC" : "likes DESC, downloads DESC, created DESC";
  const { results } = await env.DB.prepare(
    `SELECT p.id, p.name, p.author, p.owner, p.size, p.created, p.likes, p.views, p.downloads,
            EXISTS(SELECT 1 FROM pack_likes l WHERE l.pack = p.id AND l.user = ?1) AS liked
     FROM packs p WHERE p.hidden = 0 ORDER BY ${sort} LIMIT 60`,
  ).bind(user.uuid).all();
  return json({
    packs: results.map((p) => ({ ...p, liked: !!p.liked, mine: p.owner === user.uuid, owner: undefined })),
  });
}

async function publish(req, env, user) {
  const name = cleanName(req.headers.get("x-pack-name"));
  if (!name) return fail("bad_name", "The name must be 3 to 40 characters");
  if (Number(req.headers.get("content-length") || 0) > MAX_BYTES) return fail("too_big", "Packs are limited to 20 MB", 413);
  const forFolder = req.headers.get("x-pack-folder") === "1";
  const file = await req.arrayBuffer();
  if (file.byteLength > MAX_BYTES) return fail("too_big", "Packs are limited to 20 MB", 413);
  if (!looksLikePack(new Uint8Array(file))) return fail("bad_pack", "This file is not a resource pack");
  if (forFolder) {
    // shared again, or by a second folder: the copy already published, not a new one
    const same = await env.DB.prepare("SELECT id FROM packs WHERE owner = ?1 AND name = ?2 AND size = ?3 AND hidden = 0 LIMIT 1")
      .bind(user.uuid, name, file.byteLength).first();
    if (same) return json({ id: same.id });
  }
  const limit = forFolder ? FOLDER_UPLOADS_PER_DAY : UPLOADS_PER_DAY;
  const today = await env.DB.prepare("SELECT COUNT(*) AS n FROM packs WHERE owner = ?1 AND created > ?2").bind(user.uuid, Date.now() - DAY).first();
  if (today.n >= limit) return fail("limit", `You can publish ${limit} packs per day`, 429);
  const id = crypto.randomUUID().replace(/-/g, "").slice(0, 16);
  await env.PROFILES.put(`pack:${id}`, file);
  await env.DB.prepare("INSERT INTO packs (id, owner, author, name, size, created) VALUES (?1, ?2, ?3, ?4, ?5, ?6)")
    .bind(id, user.uuid, user.name, name, file.byteLength, Date.now()).run();
  return json({ id });
}

async function download(env, user, id) {
  const pack = await env.DB.prepare("SELECT name FROM packs WHERE id = ?1 AND hidden = 0").bind(id).first();
  if (!pack) return fail("not_found", "This pack is gone", 404);
  const file = await env.PROFILES.get(`pack:${id}`, "arrayBuffer");
  if (!file) return fail("not_found", "This pack is gone", 404);
  const first = await env.DB.prepare("INSERT OR IGNORE INTO pack_downloads (pack, user) VALUES (?1, ?2)").bind(id, user.uuid).run();
  if (first.meta.changes) await env.DB.prepare("UPDATE packs SET downloads = downloads + 1 WHERE id = ?1").bind(id).run();
  return new Response(file, { headers: { "content-type": "application/zip", "cache-control": "no-store" } });
}

async function like(env, user, id) {
  const added = await env.DB.prepare("INSERT OR IGNORE INTO pack_likes (pack, user) VALUES (?1, ?2)").bind(id, user.uuid).run();
  if (added.meta.changes) {
    await env.DB.prepare("UPDATE packs SET likes = likes + 1 WHERE id = ?1").bind(id).run();
    return json({ liked: true });
  }
  await env.DB.batch([
    env.DB.prepare("DELETE FROM pack_likes WHERE pack = ?1 AND user = ?2").bind(id, user.uuid),
    env.DB.prepare("UPDATE packs SET likes = MAX(0, likes - 1) WHERE id = ?1").bind(id),
  ]);
  return json({ liked: false });
}

async function views(req, env, user) {
  let ids = [];
  try {
    ids = (await req.json()).ids;
  } catch {
    return fail("bad_request", "Invalid body");
  }
  if (!Array.isArray(ids)) return fail("bad_request", "Invalid body");
  for (const id of ids.slice(0, 30).map(String)) {
    const seen = await env.DB.prepare("INSERT OR IGNORE INTO pack_views (pack, user) VALUES (?1, ?2)").bind(id, user.uuid).run();
    if (seen.meta.changes) await env.DB.prepare("UPDATE packs SET views = views + 1 WHERE id = ?1").bind(id).run();
  }
  return json({ ok: true });
}

async function report(env, user, id) {
  const first = await env.DB.prepare("INSERT OR IGNORE INTO pack_reports (pack, user) VALUES (?1, ?2)").bind(id, user.uuid).run();
  if (first.meta.changes) {
    await env.DB.prepare("UPDATE packs SET reports = reports + 1, hidden = CASE WHEN reports + 1 >= ?2 THEN 1 ELSE hidden END WHERE id = ?1")
      .bind(id, REPORT_LIMIT).run();
  }
  return json({ ok: true });
}

async function remove(env, user, id) {
  const done = await env.DB.prepare("DELETE FROM packs WHERE id = ?1 AND owner = ?2").bind(id, user.uuid).run();
  if (!done.meta.changes) return fail("forbidden", "Only its author can delete a pack", 403);
  await env.PROFILES.delete(`pack:${id}`);
  await env.DB.batch(["pack_likes", "pack_views", "pack_downloads", "pack_reports"].map((t) => env.DB.prepare(`DELETE FROM ${t} WHERE pack = ?1`).bind(id)));
  return json({ ok: true });
}

// ------------------------------------------------------------------ pack profiles

const PROFILE_PACKS = 32;
const PROFILES_PER_DAY = 10;
const PACK_ID = /^[0-9a-f]{16}$/;
let profilesReady = false;

async function ensureProfiles(env) {
  if (profilesReady) return;
  await env.DB.batch([
    env.DB.prepare(
      `CREATE TABLE IF NOT EXISTS pack_profiles (id TEXT PRIMARY KEY, owner TEXT NOT NULL, author TEXT NOT NULL, name TEXT NOT NULL,
       packs TEXT NOT NULL, created INTEGER NOT NULL, uses INTEGER NOT NULL DEFAULT 0, reports INTEGER NOT NULL DEFAULT 0, hidden INTEGER NOT NULL DEFAULT 0)`
    ),
    env.DB.prepare("CREATE INDEX IF NOT EXISTS pack_profiles_owner ON pack_profiles (owner, created)"),
    env.DB.prepare("CREATE TABLE IF NOT EXISTS pack_profile_uses (profile TEXT NOT NULL, user TEXT NOT NULL, PRIMARY KEY (profile, user))"),
    env.DB.prepare("CREATE TABLE IF NOT EXISTS pack_profile_reports (profile TEXT NOT NULL, user TEXT NOT NULL, PRIMARY KEY (profile, user))"),
  ]);
  // tables made before item styles were shared: add the column once (fails harmlessly when it is there)
  try {
    await env.DB.prepare("ALTER TABLE pack_profiles ADD COLUMN items TEXT NOT NULL DEFAULT ''").run();
  } catch {}
  profilesReady = true;
}

/** One pack of a profile: its file name in resourcepacks (or a built-in pack id), and the community id when it has one. */
function profilePack(p) {
  if (!p || typeof p !== "object") return null;
  // § stays: it is part of real file names (« §aReimagined.zip »), stripping it would point to a file that does not exist
  const name = String(p.name || "").replace(/[\u0000-\u001f]/g, "").trim();
  if (name.length < 1 || name.length > 120 || name.includes("..")) return null;
  const out = { name };
  if (typeof p.id === "string" && PACK_ID.test(p.id)) out.id = p.id;
  return out;
}

const ITEM_KEY = /^(cat:[a-z0-9_]{1,40}|item:[a-z0-9_.-]{1,40}:[a-z0-9_./-]{1,80})$/;

/** Item styles of a profile: { map: "cat:x=Pack.zip;…", packs: [{ name, id? }] }, "" when none, null when invalid. */
function profileItems(raw) {
  if (raw == null) return "";
  if (typeof raw !== "object" || typeof raw.map !== "string" || raw.map.length > 8000) return null;
  const entries = raw.map.split(";").filter(Boolean);
  if (entries.length > 200) return null;
  for (const e of entries) {
    const [k, v, extra] = e.split("=");
    if (extra !== undefined || !ITEM_KEY.test(k || "") || !v || v.length > 120 || v.includes("..") || /[\u0000-\u001f/\\]/.test(v)) return null;
  }
  if (!entries.length) return "";
  const packs = Array.isArray(raw.packs) ? raw.packs.slice(0, PROFILE_PACKS).map(profilePack) : [];
  if (packs.some((p) => !p)) return null;
  return JSON.stringify({ map: entries.join(";"), packs });
}

async function profileList(req, env, user) {
  const sort = new URL(req.url).searchParams.get("sort") === "new" ? "created DESC" : "uses DESC, created DESC";
  const { results } = await env.DB.prepare(
    `SELECT id, owner, author, name, packs, items, created, uses FROM pack_profiles WHERE hidden = 0 ORDER BY ${sort} LIMIT 60`
  ).all();
  return json({
    profiles: results.map((p) => ({
      id: p.id, author: p.author, name: p.name, packs: JSON.parse(p.packs), items: p.items ? JSON.parse(p.items) : null,
      created: p.created, uses: p.uses, mine: p.owner === user.uuid,
    })),
  });
}

async function profilePublish(req, env, user) {
  let body;
  try {
    body = await req.json();
  } catch {
    return fail("bad_request", "Invalid body");
  }
  const name = cleanName(body && body.name);
  if (!name) return fail("bad_name", "The name must be 3 to 40 characters");
  if (!Array.isArray(body.packs) || body.packs.length > PROFILE_PACKS) return fail("bad_profile", "A profile has up to 32 packs");
  const list = body.packs.map(profilePack);
  if (list.some((p) => !p)) return fail("bad_profile", "Invalid pack in this profile");
  const items = profileItems(body.items);
  if (items === null) return fail("bad_profile", "Invalid item styles in this profile");
  if (!list.length && !items) return fail("bad_profile", "This profile is empty: add packs or item styles");
  // shared again under the same name: that folder is updated (same id, its uses kept), not listed twice
  const same = await env.DB.prepare("SELECT id FROM pack_profiles WHERE owner = ?1 AND name = ?2 AND hidden = 0 ORDER BY created DESC LIMIT 1")
    .bind(user.uuid, name).first();
  if (same) {
    await env.DB.prepare("UPDATE pack_profiles SET packs = ?2, items = ?3, author = ?4, created = ?5 WHERE id = ?1")
      .bind(same.id, JSON.stringify(list), items, user.name, Date.now()).run();
    return json({ id: same.id, updated: true });
  }
  const today = await env.DB.prepare("SELECT COUNT(*) AS n FROM pack_profiles WHERE owner = ?1 AND created > ?2").bind(user.uuid, Date.now() - DAY).first();
  if (today.n >= PROFILES_PER_DAY) return fail("limit", "You can share 10 profiles per day", 429);
  const id = crypto.randomUUID().replace(/-/g, "").slice(0, 16);
  await env.DB.prepare("INSERT INTO pack_profiles (id, owner, author, name, packs, items, created) VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7)")
    .bind(id, user.uuid, user.name, name, JSON.stringify(list), items, Date.now()).run();
  return json({ id });
}

async function profileAction(env, user, id, action) {
  if (action === "use") {
    const first = await env.DB.prepare("INSERT OR IGNORE INTO pack_profile_uses (profile, user) VALUES (?1, ?2)").bind(id, user.uuid).run();
    if (first.meta.changes) await env.DB.prepare("UPDATE pack_profiles SET uses = uses + 1 WHERE id = ?1").bind(id).run();
    return json({ ok: true });
  }
  if (action === "report") {
    const first = await env.DB.prepare("INSERT OR IGNORE INTO pack_profile_reports (profile, user) VALUES (?1, ?2)").bind(id, user.uuid).run();
    if (first.meta.changes) {
      await env.DB.prepare("UPDATE pack_profiles SET reports = reports + 1, hidden = CASE WHEN reports + 1 >= ?2 THEN 1 ELSE hidden END WHERE id = ?1")
        .bind(id, REPORT_LIMIT).run();
    }
    return json({ ok: true });
  }
  const done = await env.DB.prepare("DELETE FROM pack_profiles WHERE id = ?1 AND owner = ?2").bind(id, user.uuid).run();
  if (!done.meta.changes) return fail("forbidden", "Only its author can delete a profile", 403);
  await env.DB.batch(["pack_profile_uses", "pack_profile_reports"].map((t) => env.DB.prepare(`DELETE FROM ${t} WHERE profile = ?1`).bind(id)));
  return json({ ok: true });
}

export async function packs(req, env, user, pathname) {
  if (pathname.startsWith("/v2/packs/profiles")) {
    await ensureProfiles(env);
    if (pathname === "/v2/packs/profiles") {
      if (req.method === "GET") return profileList(req, env, user);
      if (req.method === "POST") return profilePublish(req, env, user);
      return null;
    }
    const pm = pathname.match(/^\/v2\/packs\/profiles\/([0-9a-f]{16})\/(use|report|delete)$/);
    return pm && req.method === "POST" ? profileAction(env, user, pm[1], pm[2]) : null;
  }
  if (pathname === "/v2/packs") {
    if (req.method === "GET") return list(req, env, user);
    if (req.method === "POST") return publish(req, env, user);
  }
  if (req.method === "POST" && pathname === "/v2/packs/views") return views(req, env, user);
  const m = pathname.match(/^\/v2\/packs\/([0-9a-f]{16})\/(file|like|report|delete)$/);
  if (!m) return null;
  if (m[2] === "file" && req.method === "GET") return download(env, user, m[1]);
  if (req.method !== "POST") return null;
  if (m[2] === "like") return like(env, user, m[1]);
  if (m[2] === "report") return report(env, user, m[1]);
  if (m[2] === "delete") return remove(env, user, m[1]);
  return null;
}
