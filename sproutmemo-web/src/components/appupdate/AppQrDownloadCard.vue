<template>
  <aside class="apk-qr-aside">
    <section class="apk-panel">
      <div class="apk-panel-head">
        <span class="apk-card-title">
          <AppIcon name="qrcode" :size="18" />
          <span>手机扫码下载</span>
        </span>
      </div>

      <p class="apk-qr-desc">
        二维码指向干净落地页 <code>/app/download</code>，微信/QQ 扫码会自动提示在默认浏览器中打开。
      </p>

      <QrCodeBox
        :url="downloadPageUrl"
        :size="200"
        :download-filename="`SproutMemo-${versionName || 'latest'}-qr.png`"
      />

      <div class="apk-origin-box">
        <label class="apk-field-label" for="apkOriginInput">二维码访问域名 / 地址前缀</label>
        <div class="apk-origin-row">
          <input
            id="apkOriginInput"
            v-model="originInput"
            type="text"
            class="form-control apk-origin-input"
            placeholder="例如：https://memo.example.com"
          />
          <button type="button" class="btn btn-secondary apk-sm-btn" @click="resetOrigin">恢复当前</button>
        </div>
        <p class="apk-origin-hint">在内网访问后台时，可临时改为外网域名生成二维码发给家人。</p>
      </div>

      <div class="apk-quick-links">
        <a :href="downloadPageUrl" target="_blank" rel="noopener" class="btn btn-secondary apk-link-btn">
          <AppIcon name="arrow-up-right" :size="15" />
          <span>打开下载落地页</span>
        </a>
        <button
          type="button"
          class="btn btn-secondary apk-link-btn"
          @click="$emit('copy', directApkUrl, '已复制 APK 直链')"
        >
          <AppIcon name="link" :size="15" />
          <span>复制 APK 直链</span>
        </button>
      </div>
    </section>
  </aside>
</template>

<script setup>
import { computed, ref } from 'vue';
import AppIcon from '../AppIcon.vue';
import QrCodeBox from '../QrCodeBox.vue';

defineProps({
  versionName: { type: String, default: '' }
});

defineEmits(['copy']);

const originInput = ref(window.location.origin);

const normalizedOrigin = computed(() => {
  const raw = (originInput.value || '').trim().replace(/\/+$/, '');
  return raw || window.location.origin;
});

const downloadPageUrl = computed(() => `${normalizedOrigin.value}/app/download`);
const directApkUrl = computed(() => `${normalizedOrigin.value}/api/v1/app-update/download`);

function resetOrigin() {
  originInput.value = window.location.origin;
}
</script>

<style scoped>
.apk-panel {
  background: var(--bg-card);
  border: 2px solid var(--border);
  border-radius: var(--radius-md);
  box-shadow: 0 4px 0 0 var(--color-edge), var(--shadow-sm);
  padding: 18px 20px;
  display: flex;
  flex-direction: column;
  gap: 13px;
}

.apk-panel-head { display: flex; align-items: center; justify-content: space-between; }
.apk-card-title { display: inline-flex; align-items: center; gap: 7px; font-weight: 800; font-size: 0.98rem; color: var(--text-main); }
.apk-qr-desc { margin: 0; font-size: 0.82rem; color: var(--text-muted); line-height: 1.55; }
.apk-origin-box { display: flex; flex-direction: column; gap: 6px; }
.apk-field-label { font-size: 0.8rem; font-weight: 800; color: var(--text-main); }
.apk-origin-row { display: flex; gap: 8px; }
.apk-origin-input { margin-bottom: 0; min-height: 36px; font-size: 0.84rem; }
.apk-sm-btn { width: auto; min-height: 36px; padding: 0 11px; font-size: 0.78rem; white-space: nowrap; }
.apk-origin-hint { margin: 0; font-size: 0.75rem; color: var(--text-muted); }
.apk-quick-links { display: flex; flex-direction: column; gap: 8px; }
.apk-link-btn {
  width: 100%; min-height: 38px; text-decoration: none;
  display: inline-flex; align-items: center; justify-content: center; gap: 6px; font-size: 0.84rem;
}
</style>

