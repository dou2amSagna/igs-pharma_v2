<template>
  <div class="pageHead">
    <div><h2>{{ title }}</h2><p>{{ sub }}</p></div>
    <div class="actions"><slot /></div>
  </div>
</template>

<script setup>
defineProps({ title: String, sub: String });
</script>
