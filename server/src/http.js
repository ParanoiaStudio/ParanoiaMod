export function json(data, status = 200) {
  return new Response(JSON.stringify(data), {
    status,
    headers: { "content-type": "application/json; charset=utf-8" },
  });
}

export const fail = (code, message, status = 400) => json({ error: code, message }, status);

/** The live hub (Durable Object, see hub.js), or null where the binding is missing (old deployment, tests). */
export function hub(env) {
  return env.HUB ? env.HUB.get(env.HUB.idFromName("hub")) : null;
}

/** Asks these players' clients to fetch now (see Hub.nudge); a hub failure never fails the caller. */
export async function nudge(env, to, what) {
  const h = hub(env);
  if (!h || !to.length) return;
  try {
    await h.fetch("https://hub/nudge", { method: "POST", body: JSON.stringify({ to, what }) });
  } catch {}
}
