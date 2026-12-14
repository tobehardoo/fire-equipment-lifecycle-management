import { requestJson } from "@shared/src/http";

export type SettingService = "deepseek" | "search" | "chart";

export interface ConnectionSettings {
  deepseek: { model: string; base_url?: string; key_configured: boolean };
  search: { url: string; token_configured: boolean };
  chart: { url: string; token_configured: boolean };
}

interface McpDraft {
  url?: string;
  token?: string;
}

export interface SettingsDraft {
  deepseek?: { model?: string; base_url?: string; key?: string };
  search?: McpDraft;
  chart?: McpDraft;
}

export function getSettings(signal?: AbortSignal): Promise<ConnectionSettings> {
  return requestJson("/agent-settings", { signal });
}

export function saveSettings(patch: SettingsDraft, signal?: AbortSignal): Promise<ConnectionSettings> {
  return requestJson("/agent-settings", {
    method: "PATCH",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify(patch),
    signal,
  });
}

export function testConnection(
  service: SettingService,
  draft: SettingsDraft,
  signal?: AbortSignal,
): Promise<{ ok: boolean; message: string }> {
  return requestJson(`/agent-settings/test/${service}`, {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify(draft),
    signal,
  });
}
