<template>
  <ChatBubble role="assistant">
    <span class="animate-pulse font-italic" role="status"
      >{{ $t('aiIsTypingMessage')
      }}<span class="typing-dots" aria-hidden="true"
        ><span>.</span><span>.</span><span>.</span></span
      ></span
    >
  </ChatBubble>
</template>

<script setup lang="ts">
  import ChatBubble from './ChatBubble.vue'
</script>

<style scoped>
  .animate-pulse {
    animation: pulse-effect 2s cubic-bezier(0.4, 0, 0.6, 1) infinite;
  }

  @keyframes pulse-effect {
    0%,
    100% {
      opacity: 1;
    }

    50% {
      opacity: 0.4;
    }
  }

  .typing-dots span {
    animation: blink 1.4s infinite both;
  }

  .typing-dots span:nth-child(2) {
    animation-delay: 0.2s;
  }

  .typing-dots span:nth-child(3) {
    animation-delay: 0.4s;
  }

  @keyframes blink {
    0%,
    100% {
      opacity: 0.2;
    }

    20% {
      opacity: 1;
    }
  }
</style>
