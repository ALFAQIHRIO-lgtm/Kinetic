const corsHeaders = {
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Headers": "authorization, apikey, content-type, x-client-info",
  "Access-Control-Allow-Methods": "POST, OPTIONS",
  "Content-Type": "application/json",
};
const json = (body: Record<string, unknown>, status = 200) =>
  new Response(JSON.stringify(body), { status, headers: corsHeaders });

function parseNamedKeys(raw: string): Record<string, unknown> {
  const parsed: unknown = JSON.parse(raw);
  if (typeof parsed !== "object" || parsed === null || Array.isArray(parsed)) {
    throw new Error("Supabase named API keys must be a JSON object");
  }
  return parsed as Record<string, unknown>;
}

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

  const supabaseUrl = (Deno.env.get("SUPABASE_URL") ?? "").replace(/\/+$/, "");
  const dispatchSecret = Deno.env.get("FCM_DISPATCH_SECRET") ?? "";

  // Keep legacy JWT keys compatible, but also support the current named-key
  // environment injected by Supabase Edge Functions.
  let publicKey = Deno.env.get("SUPABASE_ANON_KEY") ??
    Deno.env.get("SUPABASE_PUBLISHABLE_KEY") ?? "";
  let serviceKey = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY") ?? "";
  const legacyServiceKey = serviceKey.length > 0;

  try {
    if (!publicKey) {
      const rawPublishableKeys = Deno.env.get("SUPABASE_PUBLISHABLE_KEYS");
      if (rawPublishableKeys) {
        const publishableKeys = parseNamedKeys(rawPublishableKeys);
        const candidate = publishableKeys.default;
        if (typeof candidate === "string") publicKey = candidate;
      }
    }
    if (!serviceKey) {
      const rawSecretKeys = Deno.env.get("SUPABASE_SECRET_KEYS");
      if (rawSecretKeys) {
        const secretKeys = parseNamedKeys(rawSecretKeys);
        const candidate = secretKeys.default;
        if (typeof candidate === "string") serviceKey = candidate;
      }
    }
  } catch (error) {
    console.error("FCM test notification has invalid Supabase API-key configuration",
      error instanceof Error ? error.message : "unknown");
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

    // Check for a registered device before claiming the cooldown. A user with
    // no target device should be able to retry after registering one immediately.
    const rateLimitHeaders: Record<string, string> = {
      apikey: serviceKey,
      "Content-Type": "application/json",
    };
    if (legacyServiceKey) rateLimitHeaders.Authorization = "Bearer " + serviceKey;
    const devicesResponse = await fetch(
      supabaseUrl + "/rest/v1/user_fcm_tokens?user_id=eq." + encodeURIComponent(userId) + "&select=token&limit=1",
      { method: "GET", headers: rateLimitHeaders },
    );
    if (!devicesResponse.ok) {
      console.error("FCM test device lookup failed", devicesResponse.status);
      return json({ error: "device_lookup_unavailable" }, 503);
    }
    const registeredDevices: unknown = await devicesResponse.json().catch(() => null);
    if (!Array.isArray(registeredDevices)) {
      return json({ error: "device_lookup_unavailable" }, 503);
    }
    if (registeredDevices.length === 0) {
      return json({ sent: 0, failed: 0, reason: "no_registered_devices" });
    }

    // Claim the per-user cooldown atomically in PostgreSQL.
    const rateLimitResponse = await fetch(
      supabaseUrl + "/rest/v1/rpc/claim_fcm_test_rate_limit",
      {
        method: "POST",
        headers: rateLimitHeaders,
        body: JSON.stringify({ p_user_id: userId }),
      },
    );
    if (!rateLimitResponse.ok) {
      console.error("FCM test rate-limit claim failed", rateLimitResponse.status);
      return json({ error: "rate_limit_unavailable" }, 503);
    }
    const rateLimitRows: unknown = await rateLimitResponse.json().catch(() => null);
    const rateLimit = Array.isArray(rateLimitRows) ? rateLimitRows[0] : rateLimitRows;
    if (typeof rateLimit !== "object" || rateLimit === null ||
      typeof (rateLimit as { allowed?: unknown }).allowed !== "boolean") {
      console.error("FCM test rate-limit RPC returned an invalid response");
      return json({ error: "rate_limit_unavailable" }, 503);
    }
    const claim = rateLimit as { allowed: boolean; retry_after_seconds?: unknown };
    if (!claim.allowed) {
      const retryAfter = Number(claim.retry_after_seconds);
      return json({
        error: "rate_limited",
        retry_after_seconds: Number.isFinite(retryAfter) ? Math.max(1, retryAfter) : 60,
      }, 429);
    }

    // Capture the exact timestamp owned by this claim so a failed dispatch can
    // release only its own cooldown, never a newer concurrent request's claim.
    const claimStateResponse = await fetch(
      supabaseUrl + "/rest/v1/user_fcm_test_rate_limits?user_id=eq." +
        encodeURIComponent(userId) + "&select=last_requested_at&limit=1",
      { method: "GET", headers: rateLimitHeaders },
    );
    const claimStateRows: unknown = await claimStateResponse.json().catch(() => null);
    const claimedAt = Array.isArray(claimStateRows) &&
      typeof claimStateRows[0]?.last_requested_at === "string"
        ? claimStateRows[0].last_requested_at as string
        : null;
    if (!claimStateResponse.ok || !claimedAt) {
      console.error("FCM test claim state lookup failed", claimStateResponse.status);
      return json({ error: "rate_limit_state_unavailable" }, 503);
    }
    const releaseClaim = async () => {
      const response = await fetch(
        supabaseUrl + "/rest/v1/rpc/release_fcm_test_rate_limit",
        {
          method: "POST",
          headers: rateLimitHeaders,
          body: JSON.stringify({ p_user_id: userId, p_claimed_at: claimedAt }),
        },
      );
      if (!response.ok) console.error("FCM test cooldown release failed", response.status);
    };

    // Fixed test content; the client cannot choose a recipient or message.
    let dispatchResponse: Response;
    try {
      dispatchResponse = await fetch(
        supabaseUrl + "/functions/v1/kinetic-fcm-send",
        {
          method: "POST",
          headers: {
            "Content-Type": "application/json",
            "x-fcm-dispatch-secret": await secretFingerprint(dispatchSecret),
          },
          body: JSON.stringify({
            user_id: userId,
            title: "Kinetic Car",
            body: "هذا إشعار تجريبي، تم تفعيل استقبال الإشعارات بنجاح.",
            data: { type: "fcm_test" },
          }),
        },
      );
    } catch (error) {
      await releaseClaim();
      console.error("FCM test dispatch request failed", error instanceof Error ? error.message : "unknown");
      return json({ error: "dispatch_failed" }, 502);
    }
    const dispatch = await dispatchResponse.json().catch(() => ({}));
    if (!dispatchResponse.ok) {
      await releaseClaim();
      console.error("FCM test dispatch failed", dispatchResponse.status);
      return json({ error: "dispatch_failed" }, 502);
    }
    const sent = Number.isInteger(dispatch?.sent) ? dispatch.sent : 0;
    const failed = Number.isInteger(dispatch?.failed) ? dispatch.failed : 0;
    if (dispatch?.reason === "no_registered_devices") {
      await releaseClaim();
      return json({ sent: 0, failed: 0, reason: "no_registered_devices" });
    }
    if (sent <= 0) await releaseClaim();
    return json({ sent, failed, reason: sent > 0 ? "sent" : "not_sent" }, sent > 0 ? 200 : 502);
  } catch (error) {
    console.error("FCM test notification failed", error instanceof Error ? error.message : "unknown");
    return json({ error: "test_notification_failed" }, 500);
  }
});
