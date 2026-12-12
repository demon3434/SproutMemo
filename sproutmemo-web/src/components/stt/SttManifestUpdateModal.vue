<template>
  <div v-if="modelValue" class="manifest-backdrop" v-on="backdropClose">
    <div class="manifest-card" role="dialog" aria-modal="true">
      <div class="manifest-header">
        <h3>远端模型清单订阅与更新检查</h3>
        <button type="button" class="close-btn" @click="close">✕</button>
      </div>

      <div class="manifest-body">
        <div v-if="errorMsg" class="manifest-error">{{ errorMsg }}</div>

        <div class="manifest-hint">
          说明：此处仅订阅<strong>远端模型目录清单 JSON</strong>（模型名称、版本号与镜像地址配置，默认指向 SproutMemo 仓库）；实际语音模型权重文件始终从各模型配置的国内公开镜像站（ModelScope 魔搭 / HF-Mirror / k2-fsa 官方归档）直接拉取，也可随时通过下方输入框或首页「上传 ZIP」自定义。
        </div>

        <label class="field">
          <span>远端清单订阅地址列表（每行一个，按顺序自动回退）</span>
          <textarea v-model="urlsText" rows="3" class="form-control manifest-textarea" />
        </label>

        <div class="action-bar">
          <button type="button" class="btn btn-secondary stt-btn-auto" @click="handleSaveUrls" :disabled="savingUrls">
            {{ savingUrls ? '保存中...' : '保存订阅地址' }}
          </button>
          <button type="button" class="btn btn-primary stt-btn-auto" @click="handleCheck" :disabled="checking">
            {{ checking ? '正在拉取比对...' : '立即检查远端更新' }}
          </button>
        </div>

        <div v-if="checkResult" class="diff-box">
          <div class="diff-summary">
            来源：<code>{{ checkResult.source_url }}</code>（清单日期：{{ checkResult.manifest_updated_at || '-' }}）
            ｜ 新增 <strong>{{ checkResult.added_count }}</strong> 项，变更 <strong>{{ checkResult.updated_count }}</strong> 项
          </div>

          <div class="diff-list">
            <label
              v-for="item in checkResult.items"
              :key="item.id"
              class="diff-row"
              :class="item.diff_type"
            >
              <input
                type="checkbox"
                :checked="selectedIds.includes(item.id)"
                @change="toggleSelect(item.id)"
              />
              <div class="diff-info">
                <div class="diff-title">
                  <span class="tag" :class="item.diff_type">
                    {{ item.diff_type === 'added' ? '新增' : item.diff_type === 'updated' ? '有更新' : '一致' }}
                  </span>
                  <strong>{{ item.remote_model.name }}</strong>
                  <code>{{ item.id }}</code>
                </div>
                <div class="diff-meta">
                  引擎：{{ item.remote_model.engine_type }} ｜ 版本：{{ item.local_version || '无' }} → {{ item.remote_version }}
                  <span v-if="item.changed_fields.length"> ｜ 变更项：{{ item.changed_fields.join(', ') }}</span>
                </div>
              </div>
            </label>
          </div>

          <label class="opt-check">
            <input type="checkbox" v-model="triggerDownload" />
            应用更新后立即自动在后台拉取新增/变更的模型权重
          </label>
        </div>
      </div>

      <div class="manifest-footer">
        <button type="button" class="btn btn-secondary stt-btn-auto" @click="close">关闭</button>
        <button
          v-if="checkResult"
          type="button"
          class="btn btn-primary stt-btn-auto"
          :disabled="applying || !selectedIds.length"
          @click="handleApply"
        >
          {{ applying ? '应用中...' : `应用已选 (${selectedIds.length})` }}
        </button>
      </div>
    </div>
  </div>
</template>

<script setup>
import { ref, watch, onMounted, onUnmounted } from 'vue';
import { applyRemoteManifest, checkRemoteManifest, updateManifestUrls } from '../../services/sttModels.js';
import { useBackdropClose } from '../../composables/useBackdropClose.js';

const props = defineProps({
  modelValue: { type: Boolean, default: false },
  manifestUrls: { type: Array, default: () => [] }
});

const emit = defineEmits(['update:modelValue', 'applied', 'notify']);
const backdropClose = useBackdropClose(() => close());

const urlsText = ref('');
const checking = ref(false);
const savingUrls = ref(false);
const applying = ref(false);
const triggerDownload = ref(true);
const checkResult = ref(null);
const selectedIds = ref([]);
const errorMsg = ref('');

watch(
  () => props.modelValue,
  (open) => {
    if (!open) return;
    errorMsg.value = '';
    urlsText.value = (props.manifestUrls || []).join('\n');
    checkResult.value = null;
    selectedIds.value = [];
  }
);

function close() {
  if (checking.value || applying.value) return;
  emit('update:modelValue', false);
}

function onKeyDown(e) {
  if (e.key === 'Escape' && props.modelValue) close();
}

onMounted(() => window.addEventListener('keydown', onKeyDown));
onUnmounted(() => window.removeEventListener('keydown', onKeyDown));

async function handleSaveUrls() {
  errorMsg.value = '';
  const urls = urlsText.value.split(/\r?\n/).map((s) => s.trim()).filter(Boolean);
  if (!urls.length) {
    errorMsg.value = '请至少填写一个远端清单 URL';
    return;
  }
  savingUrls.value = true;
  try {
    await updateManifestUrls(urls);
    emit('notify', { text: '远端清单订阅地址已保存', type: 'success' });
    emit('applied');
  } catch (err) {
    errorMsg.value = err.message || '保存订阅地址失败';
  } finally {
    savingUrls.value = false;
  }
}

async function handleCheck() {
  errorMsg.value = '';
  checking.value = true;
  checkResult.value = null;
  try {
    const firstUrl = urlsText.value.split(/\r?\n/).map((s) => s.trim()).filter(Boolean)[0] || '';
    const res = await checkRemoteManifest(firstUrl);
    checkResult.value = res;
    selectedIds.value = res.items.filter((it) => it.diff_type !== 'unchanged').map((it) => it.id);
    if (res.added_count === 0 && res.updated_count === 0) {
      emit('notify', { text: '远端清单已是最新，暂无新增或变更项', type: 'info' });
    }
  } catch (err) {
    errorMsg.value = err.message || '检查远端清单失败';
  } finally {
    checking.value = false;
  }
}

function toggleSelect(id) {
  const idx = selectedIds.value.indexOf(id);
  if (idx >= 0) selectedIds.value.splice(idx, 1);
  else selectedIds.value.push(id);
}

async function handleApply() {
  if (!checkResult.value || !selectedIds.value.length) {
    errorMsg.value = '请先勾选至少一个需要应用的模型条目';
    return;
  }
  errorMsg.value = '';
  const chosen = checkResult.value.items
    .filter((it) => selectedIds.value.includes(it.id))
    .map((it) => it.remote_model);

  applying.value = true;
  try {
    const res = await applyRemoteManifest(chosen, triggerDownload.value);
    emit('notify', {
      text: `已应用 ${res.applied_count} 项模型配置` + (res.download_triggered ? '，正在后台拉取更新' : ''),
      type: 'success'
    });
    emit('applied');
    emit('update:modelValue', false);
  } catch (err) {
    errorMsg.value = err.message || '应用远端清单失败';
  } finally {
    applying.value = false;
  }
}
</script>

<style scoped>
.manifest-backdrop {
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
.manifest-card {
  width: 100%;
  max-width: 720px;
  max-height: 88vh;
  display: flex;
  flex-direction: column;
  background: var(--bg-card);
  border: 2px solid var(--border);
  border-radius: var(--radius-lg);
  box-shadow: 0 5px 0 0 var(--color-edge), var(--shadow-lg);
  overflow: hidden;
}
.manifest-header,
.manifest-footer {
  padding: 14px 20px;
  display: flex;
  justify-content: space-between;
  align-items: center;
  background: var(--color-paper-2);
  border-bottom: 1.5px dashed var(--border);
}
.manifest-footer {
  border-bottom: none;
  border-top: 1.5px dashed var(--border);
  justify-content: flex-end;
  gap: 10px;
}
.manifest-header h3 {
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
.manifest-body {
  padding: 18px 20px;
  overflow-y: auto;
  display: flex;
  flex-direction: column;
  gap: 14px;
}
.manifest-error {
  padding: 10px 12px;
  border-radius: var(--radius-sm);
  background: rgba(200, 35, 35, 0.1);
  border: 1.5px solid var(--danger);
  color: var(--danger);
  font-size: 0.88rem;
  font-weight: 700;
}
.manifest-hint {
  padding: 10px 12px;
  border-radius: var(--radius-sm);
  background: var(--color-paper-2);
  border: 1px solid var(--border);
  color: var(--text-muted);
  font-size: 0.82rem;
  line-height: 1.55;
}
.field {
  display: flex;
  flex-direction: column;
  gap: 6px;
  font-size: 0.86rem;
  font-weight: 700;
  color: var(--text-muted);
}
.manifest-textarea {
  min-height: 76px;
  padding: 8px 10px;
  font-family: var(--font-outlier);
  font-size: 0.82rem;
}
.action-bar {
  display: flex;
  flex-wrap: wrap;
  gap: 10px;
}
.diff-box {
  display: flex;
  flex-direction: column;
  gap: 10px;
}
.diff-summary {
  font-size: 0.84rem;
  color: var(--text-muted);
  word-break: break-all;
}
.diff-list {
  display: flex;
  flex-direction: column;
  gap: 8px;
}
.diff-row {
  display: flex;
  align-items: flex-start;
  gap: 10px;
  padding: 10px 12px;
  border: 1.5px solid var(--border);
  border-radius: var(--radius-sm);
  background: var(--color-paper-2);
  cursor: pointer;
}
.diff-title {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
  font-size: 0.92rem;
}
.diff-meta {
  font-size: 0.8rem;
  color: var(--text-muted);
  margin-top: 3px;
}
.tag {
  padding: 2px 8px;
  border-radius: var(--radius-pill);
  font-size: 0.74rem;
  font-weight: 800;
}
.tag.added { background: rgba(21, 128, 61, 0.14); color: var(--primary); }
.tag.updated { background: rgba(180, 83, 9, 0.14); color: var(--warning); }
.tag.unchanged { background: var(--bg-card); color: var(--text-muted); border: 1px solid var(--border); }
.opt-check {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  font-size: 0.86rem;
  font-weight: 700;
  cursor: pointer;
}
.stt-btn-auto {
  width: auto;
  min-height: 38px;
  padding: 0 16px;
}
</style>

