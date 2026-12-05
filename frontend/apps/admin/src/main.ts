import { createApp } from "vue";
import { createPinia } from "pinia";
import { Alert, Button, Drawer, Dropdown, Form, Input, InputNumber, Menu, Modal, Pagination, Select, Table, Tag } from "ant-design-vue";

// 顺序重要：先 Ant Design Vue reset，再共享设计 token，最后应用自身样式。
import "ant-design-vue/dist/reset.css";
import "@shared/styles/design-tokens.css";
import "./styles/admin.css";

import App from "./App.vue";
import router from "./router";

const app = createApp(App).use(createPinia()).use(router);
for (const component of [Alert, Button, Drawer, Dropdown, Form, Input, InputNumber, Menu, Modal, Pagination, Select, Table, Tag]) {
  app.use(component);
}
app.mount("#app");
