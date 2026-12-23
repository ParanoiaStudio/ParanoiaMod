/**
 * Inviter des amis dans son monde solo (façon Essential). Le jeu passe par le tunnel e4mc embarqué
 * dans le mod ; ici on ne garde que les invitations : qui est invité, et à quelle adresse e4mc.
 */
import { json, fail, nudge } from "./http.js";

const INVITE_MS = 6 * 3600000;
const UUID = /^[0-9a-f]{32}$/;
const ADDRESS = /^[a-z0-9.-]{1,120}(:\d{1,5})?$/;

/** Routes /v2/host/*, ou null. */
export async function host(request, env, user, pathname) {
  const now = Date.now();
  if (request.method === "POST" && pathname === "/v2/host/invite") {
    const b = await request.json().catch(() => ({}));
    const to = String(b.to || "").replace(/-/g, "").toLowerCase();
    const address = String(b.address || "").toLowerCase();
    if (!UUID.test(to)) return fail("bad", "Joueur invalide");
    if (!ADDRESS.test(address)) return fail("bad", "Adresse invalide");
    const friend = await env.DB.prepare("SELECT 1 FROM friendships WHERE a = ?1 AND b = ?2").bind(user.uuid, to).first();
    if (!friend) return fail("not_friend", "Vous n'êtes pas amis", 403);
    await env.DB.prepare(
      `INSERT INTO invites (host, guest, address, created) VALUES (?1, ?2, ?3, ?4)
       ON CONFLICT(host, guest) DO UPDATE SET address = ?3, created = ?4`
    ).bind(user.uuid, to, address, now).run();
    await nudge(env, [to], "social");
    return json({ ok: true });
  }
  if (request.method === "POST" && pathname === "/v2/host/close") {
    await env.DB.prepare("DELETE FROM invites WHERE host = ?1 OR created < ?2").bind(user.uuid, now - INVITE_MS).run();
    return json({ ok: true });
  }
  return null;
}

/** Invitations reçues dont l'hôte est encore en ligne (pour /v2/sync). */
export async function invitesFor(env, uuid, onlineSince) {
  const { results } = await env.DB.prepare(
    `SELECT u.uuid, u.name, i.address FROM invites i JOIN users u ON u.uuid = i.host
     WHERE i.guest = ?1 AND i.created > ?2 AND u.last_seen > ?3`
  ).bind(uuid, Date.now() - INVITE_MS, onlineSince).all();
  return results.map((r) => ({ uuid: r.uuid, name: r.name, address: r.address }));
}
