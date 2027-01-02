import { createClient } from "npm:@supabase/supabase-js@2.89.0";

const corsHeaders = { "Content-Type": "application/json" };
const json = (body: Record<string, unknown>, status = 200) =>
  new Response(JSON.stringify(body), { status, headers: corsHeaders });

function base64url(input: Uint8Array | string): string {
  const bytes = typeof input === "string" ? new TextEncoder().encode(input) : input;
  let binary = "";
  for (const byte of bytes) binary += String.fromCharCode(byte);
  return btoa(binary).replace(/=/g, "").replace(/\+/g, "-").replace(/\//g, "_");
}
function pemToBytes(pem: string): Uint8Array<ArrayBuffer> {
  const clean = pem.replace(/-----BEGIN PRIVATE KEY-----|-----END PRIVATE KEY-----|\s/g, "");
  const binary = atob(clean);
  const bytes = new Uint8Array(binary.length);
  for (let i = 0; i < binary.length; i++) bytes[i] = binary.charCodeAt(i);
  return bytes;
}
async function secretFingerprint(value: string): Promise<string> {
  const digest = new Uint8Array(await crypto.subtle.digest("SHA-256", new TextEncoder().encode(value)));
  return Array.from(digest, byte => byte.toString(16).padStart(2, "0")).join("");
}
function constantTimeEqual(a: string, b: string): boolean {
  const aa = new TextEncoder().encode(a), bb = new TextEncoder().encode(b);
  if (aa.length !== bb.length) return false;
  let diff = 0;
  for (let i = 0; i < aa.length; i++) diff |= aa[i] ^ bb[i];
  return diff === 0;
}
function parseFirebaseServiceAccount(raw: string): {
  project_id: string; client_email: string; private_key: string;
} {
  try {
    return JSON.parse(raw);
  } catch {
    // Escape literal PEM line breaks only when they occur inside private_key.
    const repaired = raw.replace(
      /("private_key"\s*:\s*")([\s\S]*?)("\s*[,}])/,
      (_match, prefix, value, suffix) =>
        prefix + value.replace(/\r\n|\n|\r/g, "\\n") + suffix
    );
    try {
      return JSON.parse(repaired);
    } catch {
      throw new Error("firebase_service_account_json_invalid");
    }
  }
}

let cachedGoogleToken: { identity: string; token: string; expiresAt: number } | null = null;

async function getGoogleAccessToken(serviceAccount: {
  project_id: string; client_email: string; private_key: string;
}): Promise<string> {
  const identity = await secretFingerprint(
    serviceAccount.project_id + "\\n" + serviceAccount.client_email + "\\n" + serviceAccount.private_key
  );
  if (cachedGoogleToken && cachedGoogleToken.identity === identity &&
      Date.now() < cachedGoogleToken.expiresAt - 60_000) {
    return cachedGoogleToken.token;
  }
  const now = Math.floor(Date.now() / 1000);
  const header = base64url(JSON.stringify({ alg: "RS256", typ: "JWT" }));
  const claim = base64url(JSON.stringify({
    iss: serviceAccount.client_email,
    scope: "https://www.googleapis.com/auth/firebase.messaging",
    aud: "https://oauth2.googleapis.com/token",
    iat: now,
    exp: now + 3600,
  }));
  const unsigned = header + "." + claim;
  const key = await crypto.subtle.importKey(
    "pkcs8", pemToBytes(serviceAccount.private_key),
    { name: "RSASSA-PKCS1-v1_5", hash: "SHA-256" }, false, ["sign"]
  );
  const signature = new Uint8Array(await crypto.subtle.sign(
    "RSASSA-PKCS1-v1_5", key, new TextEncoder().encode(unsigned)
  ));
  const assertion = unsigned + "." + base64url(signature);
  const response = await fetch("https://oauth2.googleapis.com/token", {
    method: "POST",
    headers: { "Content-Type": "application/x-www-form-urlencoded" },
    body: new URLSearchParams({
      grant_type: "urn:ietf:params:oauth:grant-type:jwt-bearer",
      assertion,
    }),
  });
  const data = await response.json().catch(() => ({}));
  if (!response.ok || typeof data.access_token !== "string") {
    console.error("Google OAuth token exchange failed", response.status);
    throw new Error("google_oauth_failed");
  }
  const expiresIn = Number.isFinite(Number(data.expires_in))
    ? Math.max(60, Number(data.expires_in))
    : 3600;
  cachedGoogleToken = {
    identity,
    token: data.access_token,
    expiresAt: Date.now() + expiresIn * 1000,
  };
  return data.access_token;
}

Deno.serve(async (req: Request) => {
  if (req.method !== "POST") return json({ error: "method_not_allowed" }, 405);
  const dispatchSecret = Deno.env.get("FCM_DISPATCH_SECRET") ?? "";
  const supplied = req.headers.get("x-fcm-dispatch-secret") ?? "";
  if (!dispatchSecret || !constantTimeEqual(supplied, await secretFingerprint(dispatchSecret))) {
    return json({ error: "unauthorized" }, 401);
  }

  let input: { user_id?: string; title?: string; body?: string; data?: Record<string, string> };
  try { input = await req.json(); } catch { return json({ error: "invalid_json" }, 400); }
  const userId = typeof input.user_id === "string" ? input.user_id : "";
  const title = typeof input.title === "string" ? input.title.trim() : "";
  const body = typeof input.body === "string" ? input.body.trim() : "";
  if (!/^[0-9a-f]{8}-[0-9a-f]{4}-[1-8][0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/i.test(userId) ||
      !title || title.length > 100 || !body || body.length > 500) {
    return json({ error: "invalid_notification" }, 400);
  }

  try {
    const rawServiceAccount = Deno.env.get("FIREBASE_SERVICE_ACCOUNT_JSON");
    if (!rawServiceAccount) return json({ error: "firebase_service_account_not_configured" }, 503);
    const account = parseFirebaseServiceAccount(rawServiceAccount);
    if (!account.project_id || !account.client_email || !account.private_key) {
      return json({ error: "invalid_firebase_service_account" }, 503);
    }
    let secretKeys: Record<string, string> = {};
    const rawSecretKeys = Deno.env.get("SUPABASE_SECRET_KEYS") ?? "{}";
    try {
      const parsed: unknown = JSON.parse(rawSecretKeys);
      if (parsed && typeof parsed === "object" && !Array.isArray(parsed)) {
        secretKeys = Object.fromEntries(
          Object.entries(parsed).filter((entry): entry is [string, string] => typeof entry[1] === "string")
        );
      } else {
        throw new Error("supabase_secret_keys_invalid");
      }
    } catch {
      return json({ error: "supabase_secret_keys_invalid" }, 503);
    }
    const supabaseKey = secretKeys.default ?? Object.values(secretKeys)[0] ?? Deno.env.get("SUPABASE_SERVICE_ROLE_KEY");
    const supabaseUrl = Deno.env.get("SUPABASE_URL");
    if (!supabaseUrl || typeof supabaseKey !== "string") throw new Error("supabase_admin_not_configured");

    const admin = createClient(supabaseUrl, supabaseKey, { auth: { persistSession: false, autoRefreshToken: false } });
    const notificationType = typeof input.data?.type === "string"
      ? input.data.type.trim().toLowerCase()
      : typeof input.data?.category === "string" ? input.data.category.trim().toLowerCase() : "general";
    const categoryPreference: Record<string, string> = {
      maintenance: "maintenance_enabled",
      maintenance_reminder: "maintenance_enabled",
      service_due: "maintenance_enabled",
      oil: "oil_enabled",
      oil_change: "oil_enabled",
      oil_reminder: "oil_enabled",
      document: "documents_enabled",
      documents: "documents_enabled",
      document_expiry: "documents_enabled",
      account: "account_enabled",
      general: "account_enabled",
    };
    // Diagnostic test pushes deliberately bypass user preferences so the delivery
    // channel can still be tested when ordinary notifications are disabled.
    if (notificationType !== "fcm_test") {
      const { data: preferences, error: preferencesError } = await admin
        .from("user_push_preferences")
        .select("push_enabled,maintenance_enabled,oil_enabled,documents_enabled,account_enabled")
        .eq("user_id", userId)
        .maybeSingle();
      if (preferencesError) throw preferencesError;
      const preferenceKey = categoryPreference[notificationType] ?? "account_enabled";
      if (preferences && (
        preferences.push_enabled === false ||
        preferences[preferenceKey as keyof typeof preferences] === false
      )) {
        return json({
          sent: 0,
          failed: 0,
          reason: preferences.push_enabled === false ? "notifications_disabled" : "category_disabled",
        });
      }
    }

    const { data: rows, error } = await admin.from("user_fcm_tokens")
      .select("token").eq("user_id", userId).limit(100);
    if (error) throw error;
    if (!rows?.length) return json({ sent: 0, failed: 0, reason: "no_registered_devices" });

    const accessToken = await getGoogleAccessToken(account);
    const messageData = {
      ...Object.fromEntries(Object.entries(input.data ?? {})
        .filter(([k, v]) => /^[a-zA-Z][a-zA-Z0-9_]{0,39}$/.test(k) && typeof v === "string")
        .slice(0, 10)),
      title,
      body,
    };
    let sent = 0, failed = 0;
    const sendOne = async (row: { token: string }): Promise<boolean> => {
      try {
        const response = await fetch(
          "https://fcm.googleapis.com/v1/projects/" + encodeURIComponent(account.project_id) + "/messages:send",
          {
            method: "POST",
            headers: { "Authorization": "Bearer " + accessToken, "Content-Type": "application/json" },
            body: JSON.stringify({
              message: {
                token: row.token,
                // Data-only delivery ensures Android's FirebaseMessagingService receives
                // the push while the app is backgrounded, so it can persist in-app history
                // and render the system notification itself.
                data: messageData,
                android: { priority: "HIGH" },
              },
            }),
          }
        );
        if (response.ok) return true;
        const failure = await response.json().catch(() => ({}));
        const code = failure?.error?.details?.find?.((x: { errorCode?: string }) =>
          x?.errorCode === "UNREGISTERED")?.errorCode;
        if (code === "UNREGISTERED" || response.status === 404) {
          await admin.from("user_fcm_tokens").delete().eq("token", row.token);
        }
        console.error("FCM send failed", response.status, failure?.error?.status ?? "unknown");
        return false;
      } catch (error) {
        console.error("FCM send request failed", error instanceof Error ? error.message : "unknown");
        return false;
      }
    };
    // Bound concurrency to avoid serial latency without flooding FCM or Supabase.
    for (let offset = 0; offset < rows.length; offset += 5) {
      const outcomes = await Promise.all(rows.slice(offset, offset + 5).map(sendOne));
      sent += outcomes.filter(Boolean).length;
      failed += outcomes.length - outcomes.filter(Boolean).length;
    }
    return json({ sent, failed });
  } catch (error) {
    console.error("FCM dispatch failed", error instanceof Error ? error.message : "unknown");
    return json({ error: "fcm_dispatch_failed" }, 500);
  }
});
