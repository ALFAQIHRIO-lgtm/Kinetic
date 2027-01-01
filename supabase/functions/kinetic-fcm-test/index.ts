import { createClient } from "npm:@supabase/supabase-js@2.89.0";
const corsHeaders = {
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Headers": "authorization, apikey, content-type, x-client-info",
  "Access-Control-Allow-Methods": "POST, OPTIONS",
  "Content-Type": "application/json",
};
const json = (body: Record<string, unknown>, status = 200) =>
  new Response(JSON.stringify(body), { status, headers: corsHeaders });
async function secretFingerprint(value: string): Promise<string> {
  const digest = new Uint8Array(await crypto.subtle.digest("SHA-256", new TextEncoder().encode(value)));
  return Array.from(digest, byte => byte.toString(16).padStart(2, "0")).join("");
}

Deno.serve(async (req: Request) => {
  // A 204 response must not contain a body; null avoids a Deno runtime exception.
  if (req.method === "OPTIONS") return new Response(null, { status: 204, headers: corsHeaders });
  if (req.method !== "POST") return json({ error: "method_not_allowed" }, 405);

  const authorization = req.headers.get("authorization") ?? "";
  if (!/^Bearer\s+\S+$/i.test(authorization)) return json({ error: "unauthorized" }, 401);

  const supabaseUrl = Deno.env.get("SUPABASE_URL") ?? "";
  const publicKey = Deno.env.get("SUPABASE_ANON_KEY") ?? Deno.env.get("SUPABASE_PUBLISHABLE_KEY") ?? "";
  const dispatchSecret = Deno.env.get("FCM_DISPATCH_SECRET") ?? "";
  const rawSecretKeys = Deno.env.get("SUPABASE_SECRET_KEYS") ?? "{}";
  let serviceKey = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY") ?? "";
  try {
    const secretKeys = JSON.parse(rawSecretKeys);
    const candidate = secretKeys.default ?? Object.values(secretKeys)[0];
    if (typeof candidate === "string" && candidate.length > 20) serviceKey = candidate;
  } catch {
    console.error("FCM test notification has invalid Supabase secret-key configuration");
    return json({ error: "server_not_configured" }, 503);
  }
  if (!supabaseUrl || !publicKey || !dispatchSecret || !serviceKey) {
    console.error("FCM test notification is missing required server configuration");
    return json({ error: "server_not_configured" }, 503);
  }

  try {
    // Resolve the caller from the access token; never accept a user_id from the client.
    const userResponse = await fetch(supabaseUrl + "/auth/v1/user", {
      method: "GET",
      headers: { apikey: publicKey, Authorization: authorization },
    });
    if (!userResponse.ok) return json({ error: "unauthorized" }, 401);
    const user = await userResponse.json().catch(() => null);
    const userId = typeof user?.id === "string" ? user.id : "";
    if (!/^[0-9a-f]{8}-[0-9a-f]{4}-[1-8][0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/i.test(userId)) {
      return json({ error: "unauthorized" }, 401);
    }

    // Claim the per-user cooldown in PostgreSQL. The RPC uses one atomic
    // conditional upsert, so parallel requests and separate Edge isolates share
    // the same 60-second limit.
    const admin = createClient(supabaseUrl, serviceKey, {
      auth: { persistSession: false, autoRefreshToken: false },
    });
    const { data: rateLimitRows, error: rateLimitError } = await admin
      .rpc("claim_fcm_test_rate_limit", { p_user_id: userId });
    if (rateLimitError) {
      console.error("FCM test rate-limit claim failed", rateLimitError.message);
      return json({ error: "rate_limit_unavailable" }, 503);
    }
    const rateLimit = Array.isArray(rateLimitRows) ? rateLimitRows[0] : rateLimitRows;
    if (rateLimit?.allowed !== true) {
      const retryAfter = Number(rateLimit?.retry_after_seconds);
      return json({
        error: "rate_limited",
        retry_after_seconds: Number.isFinite(retryAfter) ? Math.max(1, retryAfter) : 60,
      }, 429);
    }

    // Fixed test content; the client cannot choose a recipient or message.
    const dispatchResponse = await fetch(supabaseUrl + "/functions/v1/kinetic-fcm-send", {
      method: "POST",
      headers: { "Content-Type": "application/json", "x-fcm-dispatch-secret": await secretFingerprint(dispatchSecret) },
      body: JSON.stringify({
        user_id: userId,
        title: "Kinetic Car",
        body: "هذا إشعار تجريبي، تم تفعيل استقبال الإشعارات بنجاح.",
        data: { type: "fcm_test" },
      }),
    });
    const dispatch = await dispatchResponse.json().catch(() => ({}));
    if (!dispatchResponse.ok) {
      console.error("FCM test dispatch failed", dispatchResponse.status);
      return json({ error: "dispatch_failed" }, 502);
    }
    const sent = Number.isInteger(dispatch?.sent) ? dispatch.sent : 0;
    const failed = Number.isInteger(dispatch?.failed) ? dispatch.failed : 0;
    if (dispatch?.reason === "no_registered_devices") {
      return json({ sent: 0, failed: 0, reason: "no_registered_devices" });
    }
    return json({ sent, failed, reason: sent > 0 ? "sent" : "not_sent" }, sent > 0 ? 200 : 502);
  } catch (error) {
    console.error("FCM test notification failed", error instanceof Error ? error.message : "unknown");
    return json({ error: "test_notification_failed" }, 500);
  }
});
