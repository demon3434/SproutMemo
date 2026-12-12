<template>
  <div v-if="modelValue" class="stt-modal-backdrop" v-on="backdropClose">
    <div class="stt-modal-card" role="dialog" aria-modal="true">
      <div class="stt-modal-header">
        <h3>{{ editingModel ? `编辑模型：${editingModel.name}` : '新增端侧离线语音模型' }}</h3>
        <button type="button" class="stt-close-btn" @click="close" :disabled="saving">✕</button>
      </div>

      <div class="stt-modal-body">
        <div v-if="errorMsg" class="stt-error-banner">{{ errorMsg }}</div>

        <div class="stt-form-grid">
          <label class="stt-field">
            <span>模型 ID（唯一英文标识）*</span>
            <input v-model="form.id" type="text" class="form-control" :disabled="!!editingModel" placeholder="如 whisper_tiny_zh" />
          </label>
          <label class="stt-field">
            <span>展示名称 *</span>
            <input v-model="form.name" type="text" class="form-control" placeholder="如 Whisper Tiny 中文版" />
          </label>
          <label class="stt-field">
            <span>引擎家族 (engine_type) *</span>
            <select v-model="form.engine_type" class="form-control">
              <option v-for="opt in engineTypes" :key="opt.value" :value="opt.value">
                {{ opt.label }}
              </option>
            </select>
          </label>
          <label class="stt-field">
            <span>版本号 / 日期标记</span>
            <input v-model="form.version" type="text" class="form-control" placeholder="如 2024-07-17" />
          </label>
          <label class="stt-field">
            <span>标签徽标 (badge)</span>
            <input v-model="form.badge" type="text" class="form-control" placeholder="如 推荐 · 中文高精" />
          </label>
          <div class="stt-inline-pair">
            <label class="stt-field">
              <span>预估体积 (MB)</span>
              <input v-model.number="form.approx_size_mb" type="number" min="1" class="form-control" />
            </label>
            <label class="stt-field">
              <span>最小校验 (MB)</span>
              <input v-model.number="form.min_onnx_mb" type="number" min="1" class="form-control" />
            </label>
          </div>
        </div>

        <label class="stt-field">
          <span>简介说明</span>
          <input v-model="form.description" type="text" class="form-control" placeholder="给手机端用户展示的模型特点与适用场景" />
        </label>

        <label class="stt-field">
          <span>必需文件清单（每行一个，须含 .onnx 与 tokens.txt）*</span>
          <textarea v-model="form.required_files_text" rows="2" class="form-control stt-textarea" placeholder="model.int8.onnx&#10;tokens.txt" />
        </label>

        <label class="stt-field">
          <span>单文件镜像源基址（每行一个，如魔搭/HF-Mirror 目录 URL）</span>
          <textarea v-model="form.file_mirrors_text" rows="2" class="form-control stt-textarea" placeholder="https://modelscope.cn/models/.../resolve/master" />
        </label>

        <label class="stt-field">
          <span>.tar.bz2 归档镜像源（每行一个）</span>
          <textarea v-model="form.tar_urls_text" rows="2" class="form-control stt-textarea" placeholder="https://modelscope.cn/models/.../xxx.tar.bz2" />
        </label>

        <div class="stt-check-row">
          <label><input type="checkbox" v-model="form.recommended" /> 标记为手机端推荐模型</label>
          <label><input type="checkbox" v-model="form.prefer_tar_first" /> 优先拉取 .tar.bz2 归档源</label>
          <label>
            <input type="checkbox" v-model="triggerDownload" />
            {{ editingModel ? '保存后立即强制重新拉取' : '保存后立即后台拉取' }}
          </label>
        </div>
      </div>

      <div class="stt-modal-footer">
        <button type="button" class="btn btn-secondary stt-btn-auto" @click="close" :disabled="saving">取消</button>
        <button type="button" class="btn btn-primary stt-btn-auto" @click="handleSubmit" :disabled="saving">
          {{ saving ? '保存中...' : '保存配置' }}
        </button>
      </div>
    </div>
  </div>
</template>

<script setup>
import { reactive, ref, watch, onMounted, onUnmounted } from 'vue';
import { createAdminSttModel, updateAdminSttModel } from '../../services/sttModels.js';
import { useBackdropClose } from '../../composables/useBackdropClose.js';

const props = defineProps({
  modelValue: { type: Boolean, default: false },
  editingModel: { type: Object, default: null },
  engineTypes: { type: Array, default: () => [] }
});

const emit = defineEmits(['update:modelValue', 'saved', 'notify']);
const backdropClose = useBackdropClose(() => close());

const saving = ref(false);
const errorMsg = ref('');
const triggerDownload = ref(true);

const form = reactive({
  id: '',
  name: '',
  version: '1.0',
  engine_type: 'offline_sensevoice',
  badge: '',
  description: '',
  approx_size_mb: 80,
  min_onnx_mb: 10,
  recommended: false,
  prefer_tar_first: false,
  required_files_text: 'model.int8.onnx\ntokens.txt',
  file_mirrors_text: '',
  tar_urls_text: ''
});

watch(
  () => props.modelValue,
  (open) => {
    if (!open) return;
    errorMsg.value = '';
    const m = props.editingModel;
    if (m) {
      form.id = m.id;
      form.name = m.name;
      form.version = m.version || '1.0';
      form.engine_type = m.engine_type;
      form.badge = m.badge || '';
      form.description = m.description || '';
      form.approx_size_mb = m.approx_size_mb || 80;
      form.min_onnx_mb = Math.max(1, Math.round((m.min_total_onnx_bytes || 10485760) / 1024 / 1024));
      form.recommended = !!m.recommended;
      form.prefer_tar_first = !!m.prefer_tar_first;
      form.required_files_text = (m.required_files || []).join('\n');
      form.file_mirrors_text = (m.file_mirror_bases || []).join('\n');
      form.tar_urls_text = (m.fallback_tar_bz2_urls || []).join('\n');
      triggerDownload.value = false;
    } else {
      form.id = '';
      form.name = '';
      form.version = '1.0';
      form.engine_type = props.engineTypes[0]?.value || 'offline_sensevoice';
      form.badge = '';
      form.description = '';
      form.approx_size_mb = 80;
      form.min_onnx_mb = 10;
      form.recommended = false;
      form.prefer_tar_first = false;
      form.required_files_text = 'model.int8.onnx\ntokens.txt';
      form.file_mirrors_text = '';
      form.tar_urls_text = '';
      triggerDownload.value = true;
    }
  }
);

function parseLines(text) {
  return String(text || '').split(/\r?\n/).map((s) => s.trim()).filter(Boolean);
}

function close() {
  if (saving.value) return;
  emit('update:modelValue', false);
}

function onKeyDown(e) {
  if (e.key === 'Escape' && props.modelValue) close();
}

onMounted(() => window.addEventListener('keydown', onKeyDown));
onUnmounted(() => window.removeEventListener('keydown', onKeyDown));

async function handleSubmit() {
  if (saving.value) return;
  errorMsg.value = '';
  const payload = {
    id: form.id.trim().toLowerCase(),
    name: form.name.trim(),
    version: form.version.trim() || '1.0',
    engine_type: form.engine_type,
    badge: form.badge.trim(),
    description: form.description.trim(),
    approx_size_mb: Math.max(1, Number(form.approx_size_mb) || 50),
    recommended: form.recommended,
    required_files: parseLines(form.required_files_text),
    min_total_onnx_bytes: Math.max(1, Number(form.min_onnx_mb) || 5) * 1024 * 1024,
    file_mirror_bases: parseLines(form.file_mirrors_text),
    fallback_tar_bz2_urls: parseLines(form.tar_urls_text),
    prefer_tar_first: form.prefer_tar_first
  };

  if (!payload.id || !payload.name) {
    errorMsg.value = '请填写模型标识 ID 与展示名称';
    return;
  }

  saving.value = true;
  try {
    const res = props.editingModel
      ? await updateAdminSttModel(props.editingModel.id, payload, triggerDownload.value)
      : await createAdminSttModel(payload, triggerDownload.value);
    emit('notify', { text: res?.message || '模型配置已保存', type: 'success' });
    emit('saved');
    emit('update:modelValue', false);
  } catch (err) {
    errorMsg.value = err.message || '保存模型配置失败';
  } finally {
    saving.value = false;
  }
}
</script>

<style scoped>
.stt-modal-backdrop {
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
.stt-modal-card {
  width: 100%;
  max-width: 720px;
  max-height: 90vh;
  display: flex;
  flex-direction: column;
  background: var(--bg-card);
  border: 2px solid var(--border);
  border-radius: var(--radius-lg);
  box-shadow: 0 5px 0 0 var(--color-edge), var(--shadow-lg);
  overflow: hidden;
}
.stt-modal-header,
.stt-modal-footer {
  padding: 14px 20px;
  display: flex;
  justify-content: space-between;
  align-items: center;
  background: var(--color-paper-2);
  border-bottom: 1.5px dashed var(--border);
}
.stt-modal-footer {
  border-bottom: none;
  border-top: 1.5px dashed var(--border);
  justify-content: flex-end;
  gap: 10px;
}
.stt-modal-header h3 {
  margin: 0;
  font-size: 1.05rem;
  font-weight: 800;
}
.stt-close-btn {
  background: transparent;
  border: none;
  color: var(--text-muted);
  font-size: 1.15rem;
  cursor: pointer;
}
.stt-modal-body {
  padding: 18px 20px;
  overflow-y: auto;
  display: flex;
  flex-direction: column;
  gap: 12px;
}
.stt-error-banner {
  padding: 10px 12px;
  border-radius: var(--radius-sm);
  background: rgba(200, 35, 35, 0.1);
  border: 1.5px solid var(--danger);
  color: var(--danger);
  font-size: 0.88rem;
  font-weight: 700;
}
.stt-form-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 12px;
}
.stt-inline-pair {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 8px;
}
.stt-field {
  display: flex;
  flex-direction: column;
  gap: 5px;
  font-size: 0.85rem;
  font-weight: 700;
  color: var(--text-muted);
}
.stt-textarea {
  min-height: 64px;
  padding: 8px 10px;
  font-family: var(--font-outlier);
  font-size: 0.82rem;
}
.stt-check-row {
  display: flex;
  flex-wrap: wrap;
  gap: 16px;
  font-size: 0.88rem;
  font-weight: 700;
  color: var(--text-main);
}
.stt-check-row label {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  cursor: pointer;
}
.stt-btn-auto {
  width: auto;
  min-height: 38px;
  padding: 0 18px;
}
@media (max-width: 640px) {
  .stt-form-grid {
    grid-template-columns: 1fr;
  }
}
</style>

