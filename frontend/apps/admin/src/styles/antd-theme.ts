import { theme } from "ant-design-vue";
import type { ThemeConfig } from "ant-design-vue/es/config-provider/context";

const SHARED_FONT = '"Inter", "PingFang SC", "Hiragino Sans GB", "Microsoft YaHei", system-ui, -apple-system, sans-serif';

export function createAntdTheme(isDark: boolean): ThemeConfig {
  if (isDark) {
    return {
      algorithm: theme.darkAlgorithm,
      token: {
        colorPrimary: "#3b82f6",
        colorInfo: "#3b82f6",
        colorSuccess: "#22c55e",
        colorWarning: "#f59e0b",
        colorError: "#ef4444",
        colorBgBase: "#141416",
        colorBgContainer: "#1c1d21",
        colorBgElevated: "#23252b",
        colorBgLayout: "#111215",
        colorBorder: "#2d3038",
        colorBorderSecondary: "#252830",
        fontFamily: SHARED_FONT,
        fontSize: 13.5,
        borderRadius: 8,
        controlHeight: 34,
      },
      components: {
        Card: { borderRadiusLG: 12 },
        Drawer: { colorBgElevated: "#1c1d21" },
      },
    };
  }

  return {
    algorithm: theme.defaultAlgorithm,
    token: {
      colorPrimary: "#1677ff",
      colorPrimaryHover: "#4096ff",
      colorInfo: "#1677ff",
      colorSuccess: "#16a34a",
      colorWarning: "#d97706",
      colorError: "#dc2626",
      colorText: "#18181b",
      colorTextSecondary: "#52525b",
      colorTextTertiary: "#71717a",
      colorBorder: "#e4e4e7",
      colorBorderSecondary: "#f0f1f5",
      colorBgContainer: "#ffffff",
      colorBgLayout: "#f4f6f9",
      colorFillAlter: "#f8fafc",
      controlOutline: "rgba(22, 119, 255, 0.18)",
      fontFamily: SHARED_FONT,
      fontSize: 13.5,
      borderRadius: 8,
      controlHeight: 34,
    },
    components: {
      Card: { borderRadiusLG: 12 },
    },
  };
}

export const antdTheme = createAntdTheme(false);
