import { createClient } from "npm:@supabase/supabase-js@2.89.0";

const corsHeaders = {
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Headers": "authorization, apikey, content-type, x-client-info",
  "Access-Control-Allow-Methods": "POST, OPTIONS",
  "Content-Type": "application/json",
};
const json = (body: Record<string, unknown>, status = 200) => new Response(JSON.stringify(body), { status, headers: corsHeaders });

function getSecretKey(): string {
  const raw = Deno.env.get("SUPABASE_SECRET_KEYS");
  if (raw) {
    const parsed = JSON.parse(raw);
    const key = parsed.default ?? Object.values(parsed)[0];
    if (typeof key === "string" && key.length > 20) return key;
  }
  const legacy = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY");
  if (legacy) return legacy;
  throw new Error("Supabase server secret key is not available");
}

Deno.serve(async (req: Request) => {
  if (req.method === "OPTIONS") return new Response("ok", { headers: corsHeaders });
  if (req.method !== "POST") return json({ error: "method_not_allowed" }, 405);
  const match = (req.headers.get("Authorization") ?? "").match(/^Bearer\s+(.+)$/i);
  if (!match) return json({ error: "missing_bearer_token" }, 401);
  const url = Deno.env.get("SUPABASE_URL");
  if (!url) return json({ error: "server_not_configured" }, 500);
  let body: { action?: string; token?: string; device_id?: string };
  try { body = await req.json(); } catch { return json({ error: "invalid_json" }, 400); }
  const token = typeof body.token === "string" ? body.token.trim() : "";
  if (token.length < 20 || token.length > 4096) return json({ error: "invalid_fcm_token" }, 400);
  const action = body.action ?? "register";
  if (action !== "register" && action !== "unregister") return json({ error: "invalid_action" }, 400);
  try {
    const keys = JSON.parse(Deno.env.get("SUPABASE_PUBLISHABLE_KEYS") ?? "{}");
    const publishableKey = keys.default ?? Object.values(keys)[0];
    if (typeof publishableKey !== "string") throw new Error("Publishable key missing");
    const userClient = createClient(url, publishableKey, { auth: { persistSession: false, autoRefreshToken: false } });
    const { data: userData, error: userError } = await userClient.auth.getUser(match[1]);
    if (userError || !userData.user) return json({ error: "invalid_user_session" }, 401);
    const admin = createClient(url, getSecretKey(), { auth: { persistSession: false, autoRefreshToken: false } });
    if (action === "unregister") {
      const { error } = await admin.from("user_fcm_tokens").delete().eq("token", token).eq("user_id", userData.user.id);
      if (error) throw error;
      return json({ unregistered: true });
    }
    const deviceId = typeof body.device_id === "string" && /^[0-9a-f]{8}-[0-9a-f]{4}-[1-8][0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/i.test(body.device_id) ? body.device_id : null;
    const timestamp = new Date().toISOString();
    // Preserve the first authenticated owner of each globally unique FCM token.
    const { error: insertError } = await admin.from("user_fcm_tokens").upsert({ token, user_id: userData.user.id, platform: "android", device_id: deviceId, updated_at: timestamp, last_seen_at: timestamp }, { onConflict: "token", ignoreDuplicates: true });
    if (insertError) throw insertError;
    const { data: existing, error: lookupError } = await admin.from("user_fcm_tokens").select("user_id").eq("token", token).maybeSingle();
    if (lookupError) throw lookupError;
    if (!existing || existing.user_id !== userData.user.id) return json({ error: "fcm_token_owned_by_another_user" }, 409);
    const { error: updateError } = await admin.from("user_fcm_tokens").update({ platform: "android", device_id: deviceId, updated_at: timestamp, last_seen_at: timestamp }).eq("token", token).eq("user_id", userData.user.id);
    if (updateError) throw updateError;
    return json({ registered: true });
  } catch (error) {
    console.error("FCM token registration failed", error instanceof Error ? error.message : "unknown");
    return json({ error: "token_registration_failed" }, 500);
  }
});
