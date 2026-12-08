import { computed, reactive, ref, watch } from "vue";

export type ThemeMode = "light" | "dark";

const THEME_KEY = "fe_admin_theme";
const COLLAPSED_KEY = "fe_admin_sider_collapsed";

function readStorage(key: string): string | null {
  try {
    return typeof localStorage !== "undefined" ? localStorage.getItem(key) : null;
  } catch {
    return null;
  }
}

function writeStorage(key: string, value: string) {
  try {
    if (typeof localStorage !== "undefined") localStorage.setItem(key, value);
  } catch {
    // 隐私模式或无存储环境忽略持久化
  }
}

const mode = ref<ThemeMode>(readStorage(THEME_KEY) === "dark" ? "dark" : "light");
const collapsed = ref<boolean>(readStorage(COLLAPSED_KEY) === "1");
const isDark = computed(() => mode.value === "dark");

function applyDomTheme(next: ThemeMode) {
  if (typeof document !== "undefined") {
    document.documentElement.dataset.theme = next;
  }
}

applyDomTheme(mode.value);

watch(mode, (next) => {
  applyDomTheme(next);
  writeStorage(THEME_KEY, next);
});

watch(collapsed, (next) => {
  writeStorage(COLLAPSED_KEY, next ? "1" : "0");
});

function toggleTheme() {
  mode.value = mode.value === "dark" ? "light" : "dark";
}

function toggleCollapsed() {
  collapsed.value = !collapsed.value;
}

const themeStore = reactive({
  mode,
  isDark,
  collapsed,
  toggleTheme,
  toggleCollapsed,
});

export function useThemeStore() {
  return themeStore;
}
