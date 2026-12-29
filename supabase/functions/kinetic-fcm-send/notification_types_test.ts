import { assertEquals } from "https://deno.land/std@0.224.0/assert/mod.ts";
import { classifyPushNotification } from "./notification_types.ts";

Deno.test("classifies supported maintenance, oil, document, and account aliases", () => {
  const cases: Array<[string, string]> = [
    ["maintenance", "maintenance"],
    ["maintenance_reminder", "maintenance"],
    ["service_due", "maintenance"],
    ["oil", "oil"],
    ["oil_change", "oil"],
    ["oil_reminder", "oil"],
    ["document", "documents"],
    ["documents", "documents"],
    ["document_expiry", "documents"],
    ["account", "account"],
    ["general", "account"],
  ];
  for (const [type, category] of cases) {
    const result = classifyPushNotification({ type });
    assertEquals(result.ok, true, type);
    if (result.ok) assertEquals(result.category, category, type);
  }
});

Deno.test("keeps the diagnostic test type distinct", () => {
  assertEquals(classifyPushNotification({ type: "fcm_test" }), {
    ok: true,
    category: "test",
    type: "fcm_test",
  });
});

Deno.test("rejects missing and unknown notification types", () => {
  assertEquals(classifyPushNotification({}), { ok: false, reason: "missing_type" });
  assertEquals(classifyPushNotification({ type: "oil_due" }), { ok: false, reason: "unknown_type" });
  assertEquals(classifyPushNotification({ category: "maintenance_v2" }), { ok: false, reason: "unknown_type" });
});

Deno.test("rejects conflicting type and category declarations", () => {
  assertEquals(classifyPushNotification({ type: "oil_change", category: "maintenance" }), {
    ok: false,
    reason: "conflicting_type",
  });
});
