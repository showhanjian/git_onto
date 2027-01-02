import { createRouter, createWebHistory } from 'vue-router'
import WorkbenchView from '../views/WorkbenchView.vue'

export default createRouter({
  history: createWebHistory(),
  routes: [
    { path: '/', name: 'workbench', component: WorkbenchView },
    { path: '/:pathMatch(.*)*', redirect: (to) => ({ path: '/', query: to.query }) }
  ]
})
