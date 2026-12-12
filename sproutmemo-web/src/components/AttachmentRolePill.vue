<template>
  <button
    v-if="role"
    type="button"
    class="attachment-role-pill"
    :class="{ interactive, compact }"
    :style="pillStyle"
    :title="interactive ? `${role.name}（点击切换用途）` : role.name"
    :disabled="!interactive"
    @click.stop="handleClick"
  >
    <span class="role-dot" :style="{ backgroundColor: roleColor }"></span>
    <span class="role-label">{{ compact ? role.short_label : role.name }}</span>
  </button>
</template>

<script setup>
import { computed } from 'vue';
import { resolveRoleColorVar } from '../composables/useAttachmentRoles.js';

const props = defineProps({
  role: { type: Object, default: null },
  interactive: { type: Boolean, default: false },
  compact: { type: Boolean, default: true }
});

const emit = defineEmits(['cycle']);

const roleColor = computed(() => resolveRoleColorVar(props.role?.color_token));

const pillStyle = computed(() => ({
  '--role-color': roleColor.value
}));

function handleClick() {
  if (props.interactive) {
    emit('cycle');
  }
}
</script>

<style scoped>
.attachment-role-pill {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  padding: 2px 8px;
  border-radius: var(--radius-pill, 999px);
  border: 1.5px solid var(--role-color, var(--color-ink));
  background: color-mix(in srgb, var(--role-color, var(--color-ink)) 12%, var(--color-card, #FEFDF9));
  color: var(--role-color, var(--color-ink));
  font-size: 11px;
  font-weight: 800;
  line-height: 1.35;
  letter-spacing: 0.02em;
  box-shadow: 0 1px 0 color-mix(in srgb, var(--role-color, var(--color-ink)) 25%, transparent);
  user-select: none;
}

.attachment-role-pill.interactive {
  cursor: pointer;
  transition: transform var(--dur-micro, 120ms) var(--ease-snap, ease), background-color var(--dur-micro, 120ms) ease;
}

.attachment-role-pill.interactive:hover {
  transform: translateY(-1px);
  background: color-mix(in srgb, var(--role-color, var(--color-ink)) 20%, var(--color-card, #FEFDF9));
}

.attachment-role-pill.interactive:active {
  transform: translateY(1px);
}

.attachment-role-pill:disabled {
  cursor: default;
}

.role-dot {
  width: 6px;
  height: 6px;
  border-radius: 50%;
  flex-shrink: 0;
}
</style>

