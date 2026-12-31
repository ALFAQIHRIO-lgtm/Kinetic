export type PushCategory = "maintenance" | "oil" | "documents" | "account" | "test";

export type NotificationClassification =
  | { ok: true; category: PushCategory; type: string }
  | { ok: false; reason: "missing_type" | "unknown_type" | "conflicting_type" };

const TYPE_TO_CATEGORY: Readonly<Record<string, PushCategory>> = Object.freeze({
  maintenance: "maintenance",
  maintenance_reminder: "maintenance",
  service_due: "maintenance",
  oil: "oil",
  oil_change: "oil",
  oil_reminder: "oil",
  document: "documents",
  documents: "documents",
  document_expiry: "documents",
  account: "account",
  general: "account",
  fcm_test: "test",
});

/**
 * Classifies only explicitly supported push types.
 * Unknown values are rejected rather than silently falling back to account notifications.
 */
export function classifyPushNotification(
  data: Record<string, unknown> | null | undefined,
): NotificationClassification {
  const rawType = typeof data?.type === "string" ? data.type.trim().toLowerCase() : "";
  const rawCategory = typeof data?.category === "string" ? data.category.trim().toLowerCase() : "";

  if (!rawType && !rawCategory) return { ok: false, reason: "missing_type" };

  const typeCategory = rawType ? TYPE_TO_CATEGORY[rawType] : undefined;
  const explicitCategory = rawCategory ? TYPE_TO_CATEGORY[rawCategory] : undefined;

  if ((rawType && !typeCategory) || (rawCategory && !explicitCategory)) {
    return { ok: false, reason: "unknown_type" };
  }
  if (typeCategory && explicitCategory && typeCategory !== explicitCategory) {
    return { ok: false, reason: "conflicting_type" };
  }

  const category = typeCategory ?? explicitCategory!;
  return { ok: true, category, type: rawType || rawCategory };
}

export const PUSH_CATEGORY_PREFERENCE: Readonly<Record<Exclude<PushCategory, "test">, string>> =
  Object.freeze({
    maintenance: "maintenance_enabled",
    oil: "oil_enabled",
    documents: "documents_enabled",
    account: "account_enabled",
  });
