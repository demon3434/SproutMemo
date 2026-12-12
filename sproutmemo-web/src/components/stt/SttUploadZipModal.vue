<template>
  <div v-if="modelValue && targetModel" class="upload-backdrop" v-on="backdropClose">
    <div class="upload-card" role="dialog" aria-modal="true">
      <div class="upload-header">
        <h3>手动上传模型 ZIP：{{ targetModel.name }}</h3>
        <button type="button" class="close-btn" @click="close" :disabled="uploading">✕</button>
      </div>

      <div class="upload-body">
        <div v-if="errorMsg" class="upload-error">{{ errorMsg }}</div>
        <p class="hint">
          当公网镜像站不可用或需替换自定义权重时，可直接上传包含以下必需文件的 <code>.zip</code> 压缩包（支持根目录或单层子目录）：
        </p>
        <div class="req-files">
          <code v-for="fn in targetModel.required_files" :key="fn">{{ fn }}</code>
        </div>

        <input type="file" accept=".zip" class="form-control" :disabled="uploading" @change="onFileChange" />

        <div v-if="selectedFile" class="file-meta">
          已选择：<strong>{{ selectedFile.name }}</strong>（{{ (selectedFile.size / 1024 / 1024).toFixed(1) }} MB）
        </div>

        <div v-if="uploading" class="progress-wrap">
          <progress :value="progress" max="100" style="width: 100%;" />
          <span>{{ progress < 99 ? `正在流式上传 ${progress}%` : '服务端正在校验完整性并原子重打包...' }}</span>
        </div>
      </div>

      <div class="upload-footer">
        <button type="button" class="btn btn-secondary stt-btn-auto" @click="close" :disabled="uploading">取消</button>
        <button
          type="button"
          class="btn btn-primary stt-btn-auto"
          :disabled="!selectedFile || uploading"
          @click="handleUpload"
        >
          {{ uploading ? '上传处理中...' : '开始上传并生效' }}
        </button>
      </div>
    </div>
  </div>
</template>

<script setup>
import { ref, watch, onMounted, onUnmounted } from 'vue';
import { uploadAdminSttModelZip } from '../../services/sttModels.js';
import { useBackdropClose } from '../../composables/useBackdropClose.js';

const props = defineProps({
  modelValue: { type: Boolean, default: false },
  targetModel: { type: Object, default: null }
});

const emit = defineEmits(['update:modelValue', 'uploaded', 'notify']);
const backdropClose = useBackdropClose(() => close());

const selectedFile = ref(null);
const uploading = ref(false);
const progress = ref(0);
const errorMsg = ref('');

watch(
  () => props.modelValue,
  (open) => {
    if (open) {
      selectedFile.value = null;
      progress.value = 0;
      errorMsg.value = '';
    }
  }
);

function close() {
  if (uploading.value) return;
  emit('update:modelValue', false);
}

function onKeyDown(e) {
  if (e.key === 'Escape' && props.modelValue) close();
}

onMounted(() => window.addEventListener('keydown', onKeyDown));
onUnmounted(() => window.removeEventListener('keydown', onKeyDown));

function onFileChange(e) {
  errorMsg.value = '';
  const input = e.target;
  const f = input.files?.[0] || null;
  if (f && !f.name.toLowerCase().endsWith('.zip')) {
    errorMsg.value = '仅支持选择 .zip 格式的模型压缩包';
    input.value = '';
    selectedFile.value = null;
    return;
  }
  selectedFile.value = f;
}

async function handleUpload() {
  if (!props.targetModel || !selectedFile.value || uploading.value) return;
  errorMsg.value = '';
  uploading.value = true;
  progress.value = 1;
  try {
    const res = await uploadAdminSttModelZip(props.targetModel.id, selectedFile.value, (pct) => {
      progress.value = pct;
    });
    progress.value = 100;
    emit('notify', { text: res?.message || '上传并校验生效成功', type: 'success' });
    emit('uploaded');
    emit('update:modelValue', false);
  } catch (err) {
    errorMsg.value = err.message || '模型包上传失败';
  } finally {
    uploading.value = false;
  }
}
</script>

<style scoped>
.upload-backdrop {
  position: fixed;
  inset: 0;
  background: var(--overlay-scrim);
  backdrop-filter: blur(4px);
  display: flex;
  align-items: center;
  justify-content: center;
  z-index: 1200;
  padding: 16px;
}
.upload-card {
  width: 100%;
  max-width: 520px;
  background: var(--bg-card);
  border: 2px solid var(--border);
  border-radius: var(--radius-lg);
  box-shadow: 0 5px 0 0 var(--color-edge), var(--shadow-lg);
  overflow: hidden;
}
.upload-header,
.upload-footer {
  padding: 14px 20px;
  display: flex;
  justify-content: space-between;
  align-items: center;
  background: var(--color-paper-2);
  border-bottom: 1.5px dashed var(--border);
}
.upload-footer {
  border-bottom: none;
  border-top: 1.5px dashed var(--border);
  justify-content: flex-end;
  gap: 10px;
}
.upload-header h3 {
  margin: 0;
  font-size: 1.02rem;
  font-weight: 800;
}
.close-btn {
  background: transparent;
  border: none;
  color: var(--text-muted);
  font-size: 1.15rem;
  cursor: pointer;
}
.upload-body {
  padding: 18px 20px;
  display: flex;
  flex-direction: column;
  gap: 12px;
}
.upload-error {
  padding: 10px 12px;
  border-radius: var(--radius-sm);
  background: rgba(200, 35, 35, 0.1);
  border: 1.5px solid var(--danger);
  color: var(--danger);
  font-size: 0.88rem;
  font-weight: 700;
}
.hint {
  margin: 0;
  font-size: 0.88rem;
  color: var(--text-muted);
}
.req-files {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}
.req-files code {
  padding: 3px 9px;
  border-radius: var(--radius-pill);
  background: var(--color-paper-2);
  border: 1px solid var(--border);
  font-size: 0.82rem;
}
.file-meta {
  font-size: 0.88rem;
  color: var(--text-main);
}
.progress-wrap {
  display: flex;
  flex-direction: column;
  gap: 6px;
  font-size: 0.84rem;
  color: var(--primary);
  font-weight: 700;
}
.stt-btn-auto {
  width: auto;
  min-height: 38px;
  padding: 0 18px;
}
</style>

