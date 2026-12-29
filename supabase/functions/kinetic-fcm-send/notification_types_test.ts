import { classifyPushNotification } from "./notification_types.ts";

function assertEqual(actual: unknown, expected: unknown, label: string): void {
  if (JSON.stringify(actual) !== JSON.stringify(expected)) {
    throw new Error(label + ": expected " + JSON.stringify(expected) + ", got " + JSON.stringify(actual));
  }
}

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
    if (!result.ok) throw new Error(type + " should be supported");
    assertEqual(result.category, category, type);
  }
});

Deno.test("keeps the diagnostic test type distinct", () => {
  assertEqual(classifyPushNotification({ type: "fcm_test" }), {
    ok: true,
    category: "test",
    type: "fcm_test",
  }, "fcm_test");
});

Deno.test("rejects missing and unknown notification types", () => {
  assertEqual(classifyPushNotification({}), { ok: false, reason: "missing_type" }, "missing type");
  assertEqual(classifyPushNotification({ type: "oil_due" }), { ok: false, reason: "unknown_type" }, "unknown type");
  assertEqual(classifyPushNotification({ category: "maintenance_v2" }), { ok: false, reason: "unknown_type" }, "unknown category");
});

Deno.test("rejects conflicting type and category declarations", () => {
  assertEqual(classifyPushNotification({ type: "oil_change", category: "maintenance" }), {
    ok: false,
    reason: "conflicting_type",
  }, "conflicting values");
});
