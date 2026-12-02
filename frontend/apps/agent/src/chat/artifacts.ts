export type Visualization =
  | { kind: "image"; src: string }
  | { kind: "link"; src: string; downloadSrc: string; pngSrc?: string };

export interface ReportArtifact {
  id: string;
  label: string;
}

const ARTIFACT_ID = /^[0-9a-f]{32}$/;
const RASTER_DATA = /^data:image\/(?:png|jpeg|gif|webp|bmp|avif);base64,[a-z0-9+/]+=*$/i;

export function normalizeVisualization(value: unknown): Visualization | undefined {
  if (!value || typeof value !== "object") return undefined;
  const { kind, src, artifact_id: id, png_available: pngAvailable } = value as Record<string, unknown>;
  // 工具输出也属于不可信数据。使用标识拼接受控路由，避免把任意 URL 带进界面。
  if (typeof id === "string" && ARTIFACT_ID.test(id)) {
    const path = `/visualizations/${id}`;
    if (kind === "link") {
      return {
        kind, src: path, downloadSrc: `${path}?download=1`,
        ...(pngAvailable === true ? { pngSrc: `${path}/png` } : {}),
      };
    }
    if (kind === "image") return { kind, src: path };
  }
  if (kind === "image" && typeof src === "string" && RASTER_DATA.test(src)) {
    return { kind, src };
  }
  return undefined;
}

export function normalizeReport(value: unknown): ReportArtifact | undefined {
  if (!value || typeof value !== "object") return undefined;
  const { report_id: id, label } = value as Record<string, unknown>;
  if (typeof id !== "string" || !ARTIFACT_ID.test(id)) return undefined;
  return { id, label: typeof label === "string" && label.trim() ? label : "下载分析报告" };
}

export function reportDownloadUrl(report: ReportArtifact, userId: string): string {
  return `/analysis/reports/${report.id}?user_id=${encodeURIComponent(userId)}`;
}
