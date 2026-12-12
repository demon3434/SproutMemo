<template>
  <div v-if="!isAdmin" class="stt-empty-box">
    仅系统管理员可访问端侧语音模型管理页面。
  </div>

  <div v-else class="stt-models-view">
    <header class="stt-page-header">
      <div>
        <h2 class="stt-page-title">
          <AppIcon name="mic" :size="22" />
          <span>端侧语音模型管理</span>
        </h2>
        <p class="stt-subtitle">
          统一管理 Android 端侧离线语音模型目录、国内镜像拉取缓存、远端清单订阅与本地 ZIP 上传托管（服务端不运行推理容器）。
        </p>
      </div>
      <div class="stt-header-actions">
        <button type="button" class="btn btn-secondary stt-toolbar-btn" @click="loadModels(false)" :disabled="loading">
          刷新状态
        </button>
        <button type="button" class="btn btn-secondary stt-toolbar-btn" @click="isManifestOpen = true">
          检查远端清单
        </button>
        <button type="button" class="btn btn-secondary stt-toolbar-btn" @click="handleResetDefaults">
          恢复默认
        </button>
        <button type="button" class="btn btn-primary stt-toolbar-btn" @click="openCreate">
          + 新增模型
        </button>
      </div>
    </header>

    <div v-if="notice" class="stt-notice" :class="notice.type">
      {{ notice.text }}
    </div>

    <div class="stt-stats-bar">
      <div class="stt-stat-pill">已配置模型：<strong>{{ models.length }}</strong></div>
      <div class="stt-stat-pill ok">服务端已就绪：<strong>{{ readyCount }}</strong></div>
      <div v-if="downloadingCount > 0" class="stt-stat-pill warn">
        后台拉取中：<strong>{{ downloadingCount }}</strong>
      </div>
    </div>

    <div v-if="loading && !models.length" class="stt-empty-box">正在加载模型清单...</div>

    <div v-else-if="!models.length" class="stt-empty-box">
      暂无模型配置，点击右上角「+ 新增模型」或「恢复默认」。
    </div>

    <div v-else class="stt-models-grid">
      <div v-for="m in models" :key="m.id" class="stt-model-card">
        <div class="stt-card-top">
          <div>
            <div class="stt-title-line">
              <h3>{{ m.name }}</h3>
              <span v-if="m.recommended" class="stt-pill rec">推荐</span>
              <span v-if="m.badge" class="stt-pill badge">{{ m.badge }}</span>
            </div>
            <div class="stt-id-line">
              <code>{{ m.id }}</code>
              <span>· 版本 {{ m.version || '-' }}</span>
              <span>· {{ engineLabel(m.engine_type) }}</span>
            </div>
          </div>
          <span class="stt-status-tag" :class="m.status">
            {{ statusLabel(m) }}
          </span>
        </div>

        <p v-if="m.description" class="stt-desc">{{ m.description }}</p>

        <div v-if="m.status === 'downloading'">
          <progress :value="Math.max(5, m.download_progress)" max="100" style="width: 100%;" />
        </div>

        <div v-if="m.error_message" class="stt-err-banner">{{ m.error_message }}</div>

        <div class="stt-meta-grid">
          <div>缓存体积：<strong>{{ formatSize(m.size_bytes) }}</strong>（预估 {{ m.approx_size_mb }} MB）</div>
          <div>必需文件：<code>{{ (m.required_files || []).join(', ') }}</code></div>
          <div>镜像源数：单文件 {{ (m.file_mirror_bases || []).length }} 条 / 归档 {{ (m.fallback_tar_bz2_urls || []).length }} 条</div>
          <div>更新时间：{{ m.file_updated_at || '-' }}</div>
          <div class="stt-meta-full">下载镜像：<code>{{ mirrorHosts(m) }}</code></div>
          <div v-if="m.sha256" class="stt-meta-full stt-sha-row">
            <span>SHA256：</span>
            <code class="stt-sha-code">{{ m.sha256 }}</code>
            <button type="button" class="stt-copy-btn" @click="copySha256(m.sha256)">复制</button>
          </div>
        </div>

        <div class="stt-card-actions">
          <button type="button" class="stt-btn-sm" @click="openEdit(m)">编辑配置</button>
          <button type="button" class="stt-btn-sm primary" @click="handleRedownload(m)" :disabled="m.status === 'downloading'">
            强制重拉
          </button>
          <button type="button" class="stt-btn-sm" @click="openUpload(m)">上传 ZIP</button>
          <button v-if="m.available_on_server" type="button" class="stt-btn-sm warn" @click="handleClearCache(m)">
            清缓存
          </button>
          <button type="button" class="stt-btn-sm danger" @click="handleDeleteModel(m)">删除</button>
        </div>
      </div>
    </div>

    <SttModelFormModal
      v-model="isFormOpen"
      :editing-model="editingModel"
      :engine-types="engineTypes"
      @saved="loadModels(true)"
      @notify="pushNotice"
    />
    <SttManifestUpdateModal
      v-model="isManifestOpen"
      :manifest-urls="manifestUrls"
      @applied="loadModels(true)"
      @notify="pushNotice"
    />
    <SttUploadZipModal
      v-model="isUploadOpen"
      :target-model="uploadTarget"
      @uploaded="loadModels(true)"
      @notify="pushNotice"
    />
  </div>
</template>

<script setup>
import { ref, computed, inject, onMounted, onUnmounted } from 'vue';
import AppIcon from '../components/AppIcon.vue';
import SttModelFormModal from '../components/stt/SttModelFormModal.vue';
import SttManifestUpdateModal from '../components/stt/SttManifestUpdateModal.vue';
import SttUploadZipModal from '../components/stt/SttUploadZipModal.vue';
import { showConfirm } from '../services/dialog.js';
import {
  clearAdminSttModelCache,
  deleteAdminSttModel,
  fetchAdminSttModels,
  formatFileSizeMB as formatSize,
  redownloadAdminSttModel,
  resetDefaultSttModels
} from '../services/sttModels.js';

const currentUser = inject('currentUser', ref(null));
const isAdmin = computed(() => currentUser.value?.role === 'ADMIN');

const loading = ref(false);
const models = ref([]);
const manifestUrls = ref([]);
const engineTypes = ref([]);
const notice = ref(null);

const isFormOpen = ref(false);
const editingModel = ref(null);
const isManifestOpen = ref(false);
const isUploadOpen = ref(false);
const uploadTarget = ref(null);

let pollTimer = null;
let noticeTimer = null;

const readyCount = computed(() => models.value.filter((m) => m.available_on_server).length);
const downloadingCount = computed(() => models.value.filter((m) => m.status === 'downloading').length);

function pushNotice({ text, type = 'info' }) {
  notice.value = { text, type };
  if (noticeTimer) window.clearTimeout(noticeTimer);
  noticeTimer = window.setTimeout(() => {
    notice.value = null;
  }, 4500);
}

function engineLabel(val) {
  return engineTypes.value.find((e) => e.value === val)?.label || val;
}

function mirrorHosts(m) {
  const urls = [...(m.file_mirror_bases || []), ...(m.fallback_tar_bz2_urls || [])];
  const hosts = [];
  for (const raw of urls) {
    try {
      const host = new URL(raw).hostname;
      if (host && !hosts.includes(host)) hosts.push(host);
    } catch {
      // Ignore malformed URLs in UI display
    }
  }
  return hosts.length ? hosts.join(' · ') : '-';
}

async function copySha256(sha) {
  if (!sha) return;
  try {
    if (navigator.clipboard && window.isSecureContext) {
      await navigator.clipboard.writeText(sha);
    } else {
      const el = document.createElement('textarea');
      el.value = sha;
      el.setAttribute('readonly', '');
      el.style.position = 'fixed';
      el.style.left = '-9999px';
      document.body.appendChild(el);
      el.select();
      const copied = document.execCommand('copy');
      document.body.removeChild(el);
      if (!copied) throw new Error('浏览器禁止复制');
    }
    pushNotice({ text: '已复制完整 SHA256', type: 'success' });
  } catch (err) {
    pushNotice({ text: err.message || '复制 SHA256 失败', type: 'error' });
  }
}

function statusLabel(m) {
  if (m.status === 'ready') return '已就绪';
  if (m.status === 'downloading') return `拉取中 ${m.download_progress}%`;
  if (m.status === 'failed') return '拉取失败';
  return '未缓存';
}

async function loadModels(silent = false) {
  if (!isAdmin.value) return;
  if (!silent) loading.value = true;
  try {
    const res = await fetchAdminSttModels();
    models.value = res.models || [];
    manifestUrls.value = res.manifest_urls || [];
    engineTypes.value = res.supported_engine_types || [];
    schedulePolling();
  } catch (err) {
    if (!silent) pushNotice({ text: err.message || '加载失败', type: 'error' });
  } finally {
    if (!silent) loading.value = false;
  }
}

function schedulePolling() {
  if (pollTimer) {
    window.clearTimeout(pollTimer);
    pollTimer = null;
  }
  if (downloadingCount.value > 0) {
    pollTimer = window.setTimeout(() => loadModels(true), 2500);
  }
}

function openCreate() {
  editingModel.value = null;
  isFormOpen.value = true;
}

function openEdit(m) {
  editingModel.value = m;
  isFormOpen.value = true;
}

function openUpload(m) {
  uploadTarget.value = m;
  isUploadOpen.value = true;
}

async function handleRedownload(m) {
  try {
    const res = await redownloadAdminSttModel(m.id);
    pushNotice({ text: res?.message || '已触发后台重新拉取', type: 'info' });
    await loadModels(true);
  } catch (err) {
    pushNotice({ text: err.message || '触发重拉失败', type: 'error' });
  }
}

async function handleClearCache(m) {
  const ok = await showConfirm(
    `确定要删除服务器硬盘中「${m.name}」的缓存压缩包吗？（配置条目保留，后续可随时重新拉取）`,
    '清理本地模型缓存'
  );
  if (!ok) return;
  try {
    const res = await clearAdminSttModelCache(m.id);
    pushNotice({ text: res?.message || '缓存已清理', type: 'success' });
    await loadModels(true);
  } catch (err) {
    pushNotice({ text: err.message || '清理缓存失败', type: 'error' });
  }
}

async function handleDeleteModel(m) {
  const ok = await showConfirm(
    `确定要删除模型「${m.name} (${m.id})」及其服务器缓存压缩包吗？删除后手机端将不再展示该模型。`,
    '删除语音模型配置'
  );
  if (!ok) return;
  try {
    const res = await deleteAdminSttModel(m.id, true);
    pushNotice({ text: res?.message || '已删除模型', type: 'success' });
    await loadModels(true);
  } catch (err) {
    pushNotice({ text: err.message || '删除模型失败', type: 'error' });
  }
}

async function handleResetDefaults() {
  const ok = await showConfirm(
    '确定要将模型配置与远端清单订阅地址恢复为内置默认值吗？（已下载就绪的模型文件不会被删除）',
    '恢复默认模型清单'
  );
  if (!ok) return;
  try {
    const res = await resetDefaultSttModels();
    pushNotice({ text: res?.message || '已恢复默认清单', type: 'success' });
    await loadModels(false);
  } catch (err) {
    pushNotice({ text: err.message || '恢复默认清单失败', type: 'error' });
  }
}

onMounted(() => loadModels(false));
onUnmounted(() => {
  if (pollTimer) window.clearTimeout(pollTimer);
  if (noticeTimer) window.clearTimeout(noticeTimer);
});
</script>

<style scoped src="./SttModelsManage.css"></style>

