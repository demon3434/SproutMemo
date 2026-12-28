<template>
  <div v-if="modelValue" class="apk-modal-backdrop" v-on="backdropClose">
    <div class="apk-modal-card" role="dialog" aria-modal="true" aria-label="下载 Android 客户端">
      <div class="apk-modal-head">
        <div class="apk-modal-title">
          <AppIcon name="smartphone" :size="20" />
          <h3>下载知拾 Android 客户端</h3>
        </div>
        <button type="button" class="apk-close-btn" aria-label="关闭" @click="close">
          <AppIcon name="close" :size="18" />
        </button>
      </div>

      <div class="apk-modal-body">
        <div v-if="loading" class="apk-state-box">正在读取最新客户端版本...</div>

        <template v-else-if="activeRelease?.has_release">
          <div class="apk-ver-row">
            <span class="apk-ver-badge">v{{ activeRelease.version_name }}</span>
            <span class="apk-ver-meta">Build {{ activeRelease.version_code }} · {{ formatApkSize(activeRelease.file_size) }}</span>
          </div>

          <div v-if="activeRelease.release_notes" class="apk-notes-box">{{ activeRelease.release_notes }}</div>

          <QrCodeBox
            :url="downloadPageUrl"
            :size="184"
            :download-filename="`SproutMemo-${activeRelease.version_name || 'latest'}-qr.png`"
          />

          <div class="apk-actions">
            <a
              :href="directApkUrl"
              class="btn btn-primary apk-dl-btn"
              :download="activeRelease.file_name || 'SproutMemo.apk'"
            >
              <AppIcon name="download" :size="16" />
              <span>直接下载 APK 安装包</span>
            </a>
            <a :href="downloadPageUrl" target="_blank" rel="noopener" class="apk-page-link">
              打开手机扫码落地页 ↗
            </a>
          </div>
        </template>

        <div v-else class="apk-empty-state">
          <div class="apk-empty-icon"><AppIcon name="sprout" :size="30" /></div>
          <p><strong>服务端暂未发布 Android 客户端安装包</strong></p>
          <p class="apk-empty-sub">{{ errorMsg || '请联系管理员上传签名 Release APK 后再来下载。' }}</p>
          <button
            v-if="isAdmin"
            type="button"
            class="btn btn-primary apk-goto-btn"
            @click="handleGoManage"
          >
            <AppIcon name="upload" :size="16" />
            <span>前往客户端更新上传</span>
          </button>
        </div>
      </div>
    </div>
  </div>
</template>

<script setup>
import { computed, onMounted, onUnmounted, ref, watch } from 'vue';
import AppIcon from '../AppIcon.vue';
import QrCodeBox from '../QrCodeBox.vue';
import { useBackdropClose } from '../../composables/useBackdropClose.js';
import { fetchPublicLatestApp, formatApkSize } from '../../services/appUpdate.js';

const props = defineProps({
  modelValue: { type: Boolean, default: false },
  initialRelease: { type: Object, default: null },
  isAdmin: { type: Boolean, default: false }
});

const emit = defineEmits(['update:modelValue', 'go-manage']);
const backdropClose = useBackdropClose(() => close());

const loading = ref(false);
const errorMsg = ref('');
const fetchedRelease = ref(null);

const activeRelease = computed(() => {
  if (props.initialRelease?.has_release) return props.initialRelease;
  return fetchedRelease.value;
});

const downloadPageUrl = computed(() => `${window.location.origin}/app/download`);
const directApkUrl = computed(() => `${window.location.origin}/api/v1/app-update/download`);

function close() {
  emit('update:modelValue', false);
}

function handleGoManage() {
  close();
  emit('go-manage');
}

async function loadLatest() {
  if (props.initialRelease?.has_release) return;
  loading.value = true;
  errorMsg.value = '';
  try {
    fetchedRelease.value = await fetchPublicLatestApp();
  } catch (err) {
    fetchedRelease.value = null;
    errorMsg.value = err?.message || '暂时无法连接到服务端检查安装包';
  } finally {
    loading.value = false;
  }
}

watch(
  () => props.modelValue,
  (isOpen) => {
    if (isOpen) loadLatest();
  }
);

function onKeyDown(e) {
  if (e.key === 'Escape' && props.modelValue) close();
}

onMounted(() => window.addEventListener('keydown', onKeyDown));
onUnmounted(() => window.removeEventListener('keydown', onKeyDown));
</script>

<style scoped>
.apk-modal-backdrop {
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

.apk-modal-card {
  width: 100%;
  max-width: 410px;
  background: var(--bg-card);
  border: 2px solid var(--border);
  border-radius: var(--radius-lg);
  box-shadow: 0 6px 0 0 var(--color-edge), var(--shadow-lg);
  overflow: hidden;
}

.apk-modal-head {
  padding: 14px 18px;
  background: var(--color-paper-2);
  border-bottom: 1.5px dashed var(--border);
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
}

.apk-modal-title { display: inline-flex; align-items: center; gap: 8px; color: var(--primary); }
.apk-modal-title h3 { margin: 0; font-size: 1rem; font-weight: 800; color: var(--text-main); }
.apk-close-btn { border: none; background: transparent; color: var(--text-muted); cursor: pointer; padding: 4px; display: inline-flex; }
.apk-modal-body { padding: 18px 20px 20px; display: flex; flex-direction: column; align-items: center; gap: 13px; text-align: center; }
.apk-state-box { padding: 28px 12px; color: var(--text-muted); font-weight: 700; font-size: 0.9rem; }
.apk-ver-row { display: flex; align-items: center; justify-content: center; gap: 8px; flex-wrap: wrap; }
.apk-ver-badge {
  padding: 3px 11px; border-radius: 999px; font-size: 0.84rem; font-weight: 800;
  background: var(--sunny-soft); border: 1.5px dashed var(--sunny-border); color: var(--sunny-ink);
}
.apk-ver-meta { font-size: 0.82rem; font-weight: 700; color: var(--text-muted); }
.apk-notes-box {
  width: 100%; max-height: 112px; overflow-y: auto; text-align: left; white-space: pre-wrap;
  font-size: 0.83rem; line-height: 1.55; color: var(--text-main); padding: 10px 12px;
  border-radius: var(--radius-sm); background: var(--color-paper-2); border: 1.5px dashed var(--border);
}
.apk-actions { width: 100%; display: flex; flex-direction: column; align-items: center; gap: 8px; }
.apk-dl-btn { width: 100%; min-height: 44px; text-decoration: none; display: inline-flex; align-items: center; justify-content: center; gap: 6px; }
.apk-page-link { font-size: 0.82rem; font-weight: 700; color: var(--primary); text-decoration: none; }
.apk-page-link:hover { text-decoration: underline; }
.apk-empty-state { padding: 16px 8px; display: flex; flex-direction: column; align-items: center; gap: 8px; }
.apk-empty-icon { color: var(--primary); }
.apk-empty-sub { margin: 0; font-size: 0.84rem; color: var(--text-muted); }
.apk-goto-btn { margin-top: 8px; width: auto; min-height: 40px; padding: 0 18px; display: inline-flex; align-items: center; gap: 6px; }
</style>

