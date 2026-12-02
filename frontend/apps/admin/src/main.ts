import { createApp } from "vue";
import { createPinia } from "pinia";
import Antd from "ant-design-vue";

// 顺序重要：先 Ant Design Vue reset，再共享设计 token，最后应用自身样式。
import "ant-design-vue/dist/reset.css";
import "@shared/styles/design-tokens.css";
import "./styles/admin.css";

import App from "./App.vue";
import router from "./router";

createApp(App).use(createPinia()).use(router).use(Antd).mount("#app");
