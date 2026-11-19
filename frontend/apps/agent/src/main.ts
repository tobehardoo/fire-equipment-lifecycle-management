import { createApp } from "vue";
import { createPinia } from "pinia";
import "@shared/styles/design-tokens.css";
import App from "./App.vue";

// Agent 侧鉴权同样依赖同源 httponly Cookie，前端不持有 token。
createApp(App).use(createPinia()).mount("#app");
