<script setup lang="ts">
import { onMounted } from 'vue'
import { RouterView } from 'vue-router'
import { bootstrap } from './stores/console'

onMounted(() => {
  void bootstrap()
})
</script>

<template>
  <RouterView />
</template>
