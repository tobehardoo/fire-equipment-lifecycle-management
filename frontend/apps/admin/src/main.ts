import { createApp } from "vue";
import { createPinia } from "pinia";
import ElementPlus from "element-plus";

// 顺序重要：先 Element Plus 默认样式，再 design tokens（覆盖 --el-* 变量），最后应用自身样式。
import "element-plus/dist/index.css";
import "@shared/styles/design-tokens.css";
import "./styles/admin.css";

import App from "./App.vue";
import router from "./router";

createApp(App).use(createPinia()).use(router).use(ElementPlus).mount("#app");
