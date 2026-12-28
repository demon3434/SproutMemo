<template>
  <div v-if="modelValue" class="notes-backdrop" v-on="backdropClose">
    <div class="notes-card" role="dialog" aria-modal="true" aria-label="修改当前线上版本说明">
      <div class="notes-head">
        <h3>修改当前线上版本说明</h3>
        <button type="button" class="notes-close" :disabled="saving" aria-label="关闭" @click="close">
          <AppIcon name="close" :size="18" />
        </button>
      </div>

      <div class="notes-body">
        <p class="notes-tip">
          仅修改当前线上 <strong>v{{ versionName }} (Build {{ versionCode }})</strong> 的文字说明，<strong>不会</strong>上传或替换 APK 安装包。
        </p>
        <textarea
          v-model="draftNotes"
          rows="5"
          maxlength="4000"
          class="form-control notes-textarea"
          placeholder="填写当前版本的更新亮点与修复内容..."
        />
      </div>

      <div class="notes-foot">
        <button type="button" class="btn btn-secondary notes-btn" :disabled="saving" @click="close">取消</button>
        <button
          type="button"
          class="btn btn-primary notes-btn"
          :disabled="saving || !hasChanges"
          @click="handleSave"
        >
          {{ saving ? '保存中...' : '保存说明（不换包）' }}
        </button>
      </div>
    </div>
  </div>
</template>

<script setup>
import { computed, onMounted, onUnmounted, ref, watch } from 'vue';
import AppIcon from '../AppIcon.vue';
import { useBackdropClose } from '../../composables/useBackdropClose.js';

const props = defineProps({
  modelValue: { type: Boolean, default: false },
  versionName: { type: String, default: '' },
  versionCode: { type: Number, default: 0 },
  initialNotes: { type: String, default: '' },
  saving: { type: Boolean, default: false }
});

const emit = defineEmits(['update:modelValue', 'save']);
const backdropClose = useBackdropClose(() => close());

const draftNotes = ref('');

watch(
  () => props.modelValue,
  (isOpen) => {
    if (isOpen) draftNotes.value = props.initialNotes || '';
  },
  { immediate: true }
);

const hasChanges = computed(
  () => draftNotes.value.trim() !== (props.initialNotes || '').trim()
);

function close() {
  if (props.saving) return;
  emit('update:modelValue', false);
}

function handleSave() {
  if (props.saving || !hasChanges.value) return;
  emit('save', draftNotes.value.trim());
}

function onKeyDown(e) {
  if (e.key === 'Escape' && props.modelValue) close();
}

onMounted(() => window.addEventListener('keydown', onKeyDown));
onUnmounted(() => window.removeEventListener('keydown', onKeyDown));
</script>

<style scoped>
.notes-backdrop {
  position: fixed;
  inset: 0;
  background: var(--overlay-scrim);
  backdrop-filter: blur(4px);
  display: flex;
  align-items: center;
  justify-content: center;
  z-index: 1250;
  padding: 16px;
}

.notes-card {
  width: 100%;
  max-width: 500px;
  background: var(--bg-card);
  border: 2px solid var(--border);
  border-radius: var(--radius-lg);
  box-shadow: 0 6px 0 0 var(--color-edge), var(--shadow-lg);
  overflow: hidden;
}

.notes-head,
.notes-foot {
  padding: 14px 18px;
  background: var(--color-paper-2);
  display: flex;
  align-items: center;
  justify-content: space-between;
  border-bottom: 1.5px dashed var(--border);
}

.notes-foot {
  border-bottom: none;
  border-top: 1.5px dashed var(--border);
  justify-content: flex-end;
  gap: 10px;
}

.notes-head h3 { margin: 0; font-size: 1rem; font-weight: 800; }
.notes-close { border: none; background: transparent; color: var(--text-muted); cursor: pointer; display: inline-flex; }
.notes-body { padding: 16px 18px; display: flex; flex-direction: column; gap: 10px; }
.notes-tip { margin: 0; font-size: 0.84rem; color: var(--text-muted); line-height: 1.55; }
.notes-textarea { margin-bottom: 0; resize: vertical; font-size: 0.88rem; }
.notes-btn { width: auto; min-height: 36px; padding: 0 16px; font-size: 0.84rem; }
</style>

