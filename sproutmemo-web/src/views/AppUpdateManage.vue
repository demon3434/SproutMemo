<template>
  <div v-if="!isAdmin" class="apk-empty-box">
    仅系统管理员可访问 Android 客户端版本管理页面。
  </div>

  <div v-else class="apk-manage-view">
    <header class="apk-page-header">
      <div>
        <h2 class="apk-page-title">
          <AppIcon name="smartphone" :size="22" />
          <span>客户端版本更新管理</span>
        </h2>
        <p class="apk-page-desc">
          上传托管最新签名 Release APK，支持手机端启动自动检测更新与扫码直下（仅保留最新 1 版）
        </p>
      </div>
      <button type="button" class="btn btn-secondary apk-toolbar-btn" :disabled="loading" @click="loadCurrent">
        <AppIcon name="reset" :size="15" />
        <span>刷新状态</span>
      </button>
    </header>

    <div v-if="notice" class="apk-notice" :class="notice.type">
      {{ notice.text }}
    </div>

    <div class="apk-grid-layout">
      <div class="apk-left-col">
        <!-- 1. 紧凑只读当前线上版本卡片 -->
        <section class="apk-panel">
          <div class="apk-panel-head">
            <div class="apk-head-group">
              <span class="apk-card-title">当前线上版本</span>
              <span v-if="release?.has_release" class="apk-status-pill online">已发布</span>
              <span v-else class="apk-status-pill empty">暂未发布</span>
            </div>
            <div v-if="release?.has_release" class="apk-head-actions">
              <button type="button" class="apk-btn-sm" @click="notesModalOpen = true">
                仅改当前说明
              </button>
              <button
                type="button"
                class="apk-btn-sm danger"
                :disabled="deleting"
                @click="handleDeleteRelease"
              >
                {{ deleting ? '删除中...' : '下架删除' }}
              </button>
            </div>
          </div>

          <div v-if="loading" class="apk-empty-tip">正在读取服务端版本信息...</div>

          <div v-else-if="release?.has_release" class="apk-release-body">
            <div class="apk-version-inline">
              <span class="apk-ver-title">v{{ release.version_name }}</span>
              <span class="apk-ver-build">Build {{ release.version_code }}</span>
              <span class="apk-ver-meta">{{ formatApkSize(release.file_size) }}</span>
              <span class="apk-ver-meta">{{ release.abi_list?.length ? release.abi_list.join(', ') : '通用 / 无 .so' }}</span>
              <span class="apk-ver-meta">{{ formatApkTime(release.uploaded_at) }}</span>
            </div>

            <div class="apk-meta-chips">
              <span class="apk-chip">包名：<code>{{ release.package_name }}</code></span>
              <button
                type="button"
                class="apk-chip clickable"
                title="点击复制完整 SHA-256"
                @click="release.sha256 && copyText(release.sha256, '已复制 SHA-256 校验值')"
              >
                SHA-256：<code>{{ (release.sha256 || '').slice(0, 14) }}…</code>
              </button>
              <button
                v-if="release.cert_sha256"
                type="button"
                class="apk-chip clickable"
                title="点击复制签名证书 SHA-256"
                @click="copyText(release.cert_sha256, '已复制签名证书指纹')"
              >
                证书：<code>{{ release.cert_sha256.slice(0, 12) }}…</code>
              </button>
            </div>

            <div class="apk-readonly-notes">
              <span class="apk-notes-label">当前版本说明：</span>
              <span :class="{ 'apk-notes-empty': !release.release_notes }">{{ release.release_notes || '暂无更新说明' }}</span>
            </div>
          </div>

          <div v-else class="apk-empty-tip">
            当前服务端尚未发布任何 Android 安装包，请直接在下方上传发布首版。
          </div>
        </section>

        <!-- 2. 页面唯一常驻发布新版本表单 -->
        <section class="apk-panel apk-publish-panel">
          <div class="apk-panel-head">
            <span class="apk-card-title">
              <AppIcon name="upload" :size="17" />
              <span>发布新版本</span>
            </span>
            <span class="apk-guide-pill">
              {{ release?.has_release ? '无需先下架旧包，直接上传即自动覆盖' : '上传签名 Release APK 发布首版' }}
            </span>
          </div>

          <div class="apk-step-block">
            <div class="apk-step-label">1. 选择签名 Release APK 安装包</div>
            <div
              class="apk-dropzone"
              :class="{ dragging: isDragging, 'has-file': !!selectedFile }"
              @dragover.prevent="isDragging = true"
              @dragleave.prevent="isDragging = false"
              @drop.prevent="handleDrop"
              @click="fileInputRef?.click()"
            >
              <input
                ref="fileInputRef"
                type="file"
                accept=".apk"
                class="apk-hidden-input"
                @change="handleFileSelect"
              />
              <template v-if="selectedFile">
                <div class="apk-picked-name">{{ selectedFile.name }}</div>
                <div class="apk-picked-meta">{{ formatApkSize(selectedFile.size) }} · 点击可重新选择</div>
                <div v-if="parsingApk" class="apk-hint">正在读取新包版本信息...</div>
                <div v-else-if="isPackageMismatch && parsedApk" class="apk-hint is-danger">
                  包名不匹配：检测到 {{ parsedApk.packageName }}（期望 {{ EXPECTED_PACKAGE_NAME }}）
                </div>
                <div v-else-if="isNotHigherThanCurrent && parsedApk" class="apk-hint is-warning">
                  待发布版本 v{{ parsedApk.versionName }} (Build {{ parsedApk.versionCode }})（不高于当前线上版本，上传时将弹出确认）
                </div>
                <div v-else-if="parsedApk" class="apk-hint">
                  已就绪 · 待发布新版本 v{{ parsedApk.versionName }} (Build {{ parsedApk.versionCode }})<template v-if="parsedApk.abiList.length"> · {{ parsedApk.abiList.join(', ') }}</template>
                </div>
                <div v-else-if="parseFailed" class="apk-hint">
                  已就绪 · 点击下方按钮上传并由服务端自动识别版本号
                </div>
              </template>
              <template v-else>
                <div class="apk-drop-icon"><AppIcon name="smartphone" :size="30" /></div>
                <div class="apk-drop-title">拖拽 .apk 文件到此处，或点击浏览选择</div>
                <div class="apk-drop-sub">浏览器秒级预解析版本，服务端自动校验包名 {{ EXPECTED_PACKAGE_NAME }} 并计算 SHA-256</div>
              </template>
            </div>
          </div>

          <div class="apk-step-block">
            <label class="apk-step-label" for="apkUploadNotes">2. 新版本更新说明（可选）</label>
            <textarea
              id="apkUploadNotes"
              v-model="uploadNotes"
              rows="3"
              maxlength="4000"
              class="form-control apk-textarea"
              placeholder="例如：1. 新增应用内自动检测与断点续传；2. 支持外网切内网无缝续传"
            />
          </div>

          <div v-if="uploading" class="apk-progress-wrap">
            <div class="apk-progress-bar">
              <div class="apk-progress-fill" :style="{ width: `${uploadProgress}%` }" />
            </div>
            <div class="apk-progress-text">
              {{ uploadProgress < 100 ? `正在流式上传安装包 ${uploadProgress}%` : '正在服务端校验 APK 清单与签名...' }}
            </div>
          </div>

          <div class="apk-upload-actions">
            <button
              type="button"
              class="btn btn-secondary apk-action-btn"
              :disabled="uploading || !selectedFile"
              @click="clearPickedFile"
            >
              清空选择
            </button>
            <button
              type="button"
              class="btn btn-primary apk-action-btn apk-main-btn"
              :disabled="uploading || !selectedFile"
              @click="performUpload(false)"
            >
              {{ publishButtonText }}
            </button>
          </div>

          <p class="apk-sign-tip">
            提示：Android 覆盖安装要求新旧包签名一致，请使用 <code>node scripts/build_release.js</code> 生成的签名包。
          </p>
        </section>
      </div>

      <AppQrDownloadCard :version-name="release?.version_name || ''" @copy="copyText" />
    </div>

    <AppReleaseNotesModal
      v-if="release?.has_release"
      v-model="notesModalOpen"
      :version-name="release.version_name || ''"
      :version-code="Number(release.version_code || 0)"
      :initial-notes="release.release_notes || ''"
      :saving="savingNotes"
      @save="handleSaveCurrentNotes"
    />
  </div>
</template>

<script setup>
import { computed, inject, onMounted, onUnmounted, ref } from 'vue';
import AppIcon from '../components/AppIcon.vue';
import AppQrDownloadCard from '../components/appupdate/AppQrDownloadCard.vue';
import AppReleaseNotesModal from '../components/appupdate/AppReleaseNotesModal.vue';
import { showConfirm } from '../services/dialog.js';
import {
  deleteAdminAppRelease,
  fetchAdminAppRelease,
  formatApkSize,
  formatApkTime,
  updateAdminAppReleaseNotes,
  uploadAdminAppApk
} from '../services/appUpdate.js';
import { parseApkManifest } from '../utils/apkManifest.js';

const EXPECTED_PACKAGE_NAME = 'com.sproutmemo.android';

const currentUser = inject('currentUser', ref(null));
const isAdmin = computed(() => currentUser.value?.role === 'ADMIN');

const loading = ref(false);
const release = ref(null);
const notice = ref(null);
const notesModalOpen = ref(false);
const savingNotes = ref(false);
const deleting = ref(false);

const selectedFile = ref(null);
const parsedApk = ref(null);
const parsingApk = ref(false);
const parseFailed = ref(false);
const uploadNotes = ref('');
const isDragging = ref(false);
const uploading = ref(false);
const uploadProgress = ref(0);
const fileInputRef = ref(null);

let parseSeq = 0;
let noticeTimer = null;

function pushNotice(text, type = 'info') {
  notice.value = { text, type };
  if (noticeTimer) window.clearTimeout(noticeTimer);
  noticeTimer = window.setTimeout(() => {
    notice.value = null;
  }, 4500);
}

const isPackageMismatch = computed(
  () => !!parsedApk.value && parsedApk.value.packageName !== EXPECTED_PACKAGE_NAME
);

const isNotHigherThanCurrent = computed(() => {
  if (!parsedApk.value || isPackageMismatch.value || !release.value?.has_release) return false;
  return parsedApk.value.versionCode <= Number(release.value.version_code || 0);
});

const publishButtonText = computed(() => {
  if (uploading.value) return '上传发布中...';
  if (!selectedFile.value) return '请先选择 .apk 安装包';
  return release.value?.has_release ? '上传并覆盖发布新版' : '上传并发布首版';
});

async function loadCurrent() {
  if (!isAdmin.value) return;
  loading.value = true;
  try {
    release.value = await fetchAdminAppRelease();
  } catch (err) {
    pushNotice(err?.message || '读取线上版本失败', 'error');
  } finally {
    loading.value = false;
  }
}

function handleFileSelect(evt) {
  applyPickedFile(evt.target?.files?.[0] || null);
}

function handleDrop(evt) {
  isDragging.value = false;
  applyPickedFile(evt.dataTransfer?.files?.[0] || null);
}

async function applyPickedFile(file) {
  if (!file) return;
  if (!file.name.toLowerCase().endsWith('.apk')) {
    pushNotice('仅支持选择 .apk 格式的 Android 安装包', 'error');
    return;
  }
  const currentSeq = ++parseSeq;
  selectedFile.value = file;
  parsedApk.value = null;
  parseFailed.value = false;
  parsingApk.value = true;
  try {
    const info = await parseApkManifest(file);
    if (currentSeq !== parseSeq) return;
    parsedApk.value = info;
  } catch {
    if (currentSeq !== parseSeq) return;
    parseFailed.value = true;
  } finally {
    if (currentSeq === parseSeq) parsingApk.value = false;
  }
}

function clearPickedFile() {
  parseSeq += 1;
  selectedFile.value = null;
  parsedApk.value = null;
  parsingApk.value = false;
  parseFailed.value = false;
  if (fileInputRef.value) fileInputRef.value.value = '';
}

async function copyText(text, tip) {
  try {
    if (navigator.clipboard && window.isSecureContext) {
      await navigator.clipboard.writeText(text);
    } else {
      const textarea = document.createElement('textarea');
      textarea.value = text;
      textarea.setAttribute('readonly', '');
      textarea.style.position = 'fixed';
      textarea.style.left = '-9999px';
      document.body.appendChild(textarea);
      textarea.select();
      document.execCommand('copy');
      document.body.removeChild(textarea);
    }
    pushNotice(tip, 'success');
  } catch {
    pushNotice('复制失败，请手动复制', 'error');
  }
}

async function performUpload(allowDowngrade) {
  if (!selectedFile.value || uploading.value) return;
  uploading.value = true;
  uploadProgress.value = 0;

  try {
    const res = await uploadAdminAppApk(selectedFile.value, uploadNotes.value.trim(), allowDowngrade, (pct) => {
      uploadProgress.value = pct;
    });
    release.value = res;
    uploadNotes.value = '';
    clearPickedFile();
    pushNotice(`已成功发布 v${res.version_name} (Build ${res.version_code})`, 'success');
  } catch (err) {
    if (err?.status === 409 && err?.conflict?.code === 'VERSION_NOT_HIGHER' && !allowDowngrade) {
      uploading.value = false;
      const d = err.conflict;
      const confirmed = await showConfirm(
        `待上传包 v${d.incoming_version_name} (Build ${d.incoming_version_code}) 不高于当前线上版本 v${d.current_version_name} (Build ${d.current_version_code})。确定要强制覆盖替换吗？`,
        '确认覆盖现有版本？'
      );
      if (confirmed) {
        await performUpload(true);
      }
      return;
    }
    pushNotice(err?.message || '上传失败，请检查 APK 文件后重试', 'error');
  } finally {
    uploading.value = false;
    uploadProgress.value = 0;
  }
}

async function handleSaveCurrentNotes(nextNotes) {
  if (!release.value?.has_release || savingNotes.value) return;
  savingNotes.value = true;
  try {
    release.value = await updateAdminAppReleaseNotes(nextNotes);
    notesModalOpen.value = false;
    pushNotice('当前版本说明已更新（未替换 APK）', 'success');
  } catch (err) {
    pushNotice(err?.message || '更新版本说明失败', 'error');
  } finally {
    savingNotes.value = false;
  }
}

async function handleDeleteRelease() {
  if (!release.value?.has_release || deleting.value) return;
  const confirmed = await showConfirm(
    `确定要下架并永久删除线上版本 v${release.value.version_name} (Build ${release.value.version_code}) 吗？删除后手机端将无法检查或扫码下载。`,
    '下架客户端安装包'
  );
  if (!confirmed) return;

  deleting.value = true;
  try {
    const res = await deleteAdminAppRelease();
    pushNotice(res?.message || '已下架安装包', 'success');
    await loadCurrent();
  } catch (err) {
    pushNotice(err?.message || '下架失败', 'error');
  } finally {
    deleting.value = false;
  }
}

onMounted(loadCurrent);
onUnmounted(() => {
  if (noticeTimer) window.clearTimeout(noticeTimer);
});
</script>

<style scoped src="./AppUpdateManage.css"></style>

